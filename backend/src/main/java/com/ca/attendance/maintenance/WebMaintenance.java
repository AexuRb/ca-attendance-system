package com.ca.attendance.maintenance;

import com.ca.attendance.auth.TokenService;
import com.ca.attendance.log.AuditKinds;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.config.StoragePaths;
import com.ca.attendance.config.WebPoolMetrics;
import com.ca.attendance.settings.WebSettingsStore;
import com.ca.attendance.settings.WebSettingsStore.Versioned;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;

@Profile("web")
@EnableScheduling
@RestController
public class WebMaintenance {
    public static final String KEY = "web.maintenance";
    private static final Policy DEFAULT = new Policy(false, "", 0, 0, 0);
    private final WebSettingsStore store;
    private final WebOperationGate gate;
    private final TokenService tokens;
    private final JdbcTemplate jdbc;
    private final BackupService backups;
    private final StoragePaths paths;
    private final Clock clock;
    private final WebPoolMetrics pool;
    private final TransactionTemplate transactions;
    private volatile Instant lastSuccess;
    private volatile Instant lastCleanup;
    private volatile Instant lastBackup;
    private volatile Instant retryAfter;
    private volatile boolean jobFailed;

    public WebMaintenance(WebSettingsStore store, WebOperationGate gate, TokenService tokens,
                          JdbcTemplate jdbc, BackupService backups, StoragePaths paths, Clock clock,
                          TransactionTemplate transactions, WebPoolMetrics pool) {
        this.pool = pool;
        this.store = store;
        this.gate = gate;
        this.tokens = tokens;
        this.jdbc = jdbc;
        this.backups = backups;
        this.paths = paths;
        this.clock = clock;
        this.transactions = transactions;
    }

    @GetMapping("/api/public/maintenance")
    public Notice notice() {
        var p = store.read(KEY, Policy.class, DEFAULT).value();
        return new Notice(p.enabled, p.enabled ? p.message : "");
    }

    @GetMapping("/api/settings/maintenance")
    public Versioned<Policy> policy() {
        WebSettingsStore.requireAdmin();
        return store.read(KEY, Policy.class, DEFAULT);
    }

    @PutMapping("/api/settings/maintenance")
    @Transactional
    public Versioned<Policy> update(@RequestBody Versioned<Policy> body) {
        WebSettingsStore.requireAdmin();
        if (body.value() == null) throw ApiException.badRequest("请填写维护设置");
        return store.update(KEY, body.revision(), body.value(), Policy.class, DEFAULT);
    }

    @GetMapping("/api/maintenance/runtime")
    public Metrics runtime() throws IOException {
        WebSettingsStore.requireAdmin();
        var runtime = Runtime.getRuntime();
        var disk = Files.getFileStore(paths.databaseFile());
        var files = backups.list();
        return new Metrics(ManagementFactory.getRuntimeMXBean().getUptime(), runtime.totalMemory()-runtime.freeMemory(),
                runtime.maxMemory(), disk.getUsableSpace(), disk.getTotalSpace(), size(paths.databaseFile()),
                size(Path.of(paths.databaseFile()+"-wal")), jdbc.queryForObject("PRAGMA user_version", Integer.class),
                files.size(), files.stream().mapToLong(BackupService.BackupItem::size).sum(),
                tokens.onlineUsers(), gate.stats(), pool.snapshot(), lastSuccess, jobFailed);
    }

    private long size(Path path) throws IOException {
        return Files.exists(path) ? Files.size(path) : 0;
    }

    @GetMapping("/api/maintenance/integrity")
    @Transactional(readOnly = true)
    public Integrity check() {
        WebSettingsStore.requireAdmin();
        boolean ok = jdbc.queryForList("PRAGMA integrity_check(1)", String.class).equals(List.of("ok"));
        boolean links = jdbc.query("PRAGMA foreign_key_check", (org.springframework.jdbc.core.ResultSetExtractor<Boolean>) rs -> !rs.next());
        return new Integrity(ok, links);
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    public void runJobs() {
        try {
            var lock = gate.enter(false);
            try {
                var p = store.read(KEY, Policy.class, DEFAULT).value();
                if (p.enabled) return;
                var now = clock.instant();
                if (retryAfter != null && now.isBefore(retryAfter)) return;
                boolean backup = p.backupHours > 0 && (lastBackup == null ||
                        !now.isBefore(lastBackup.plus(p.backupHours, ChronoUnit.HOURS)));
                boolean cleanup = (p.logDays > 0 || p.businessDays > 0) && (lastCleanup == null ||
                        !now.isBefore(lastCleanup.plus(1, ChronoUnit.DAYS)));
                if (!backup && !cleanup) return;
                if (cleanup && !expired(p)) {
                    lastCleanup = now;
                    cleanup = false;
                    if (!backup) return;
                }
                // 仅在备份成功后清理。删除与清理审计必须同事务提交。
                backups.createSystemBackup("Web 定时维护");
                lastBackup = now;
                if (cleanup) {
                    transactions.executeWithoutResult(status -> prune(p));
                    lastCleanup = now;
                }
                retryAfter = null;
                lastSuccess = now;
                jobFailed = false;
            } finally {
                lock.unlock();
            }
        } catch (RuntimeException ex) {
            retryAfter = clock.instant().plus(1, ChronoUnit.HOURS);
            jobFailed = true;
            LoggerFactory.getLogger(WebMaintenance.class).warn("定时维护未完成 ({})", ex.getClass().getSimpleName());
        }
    }

    static final String EXPIRED = """
        ((? > 0 AND datetime(created_at) < datetime('now','localtime',?)
        AND (""" + AuditKinds.LOGIN + " OR " + AuditKinds.SESSION + ")) OR " +
        "(? > 0 AND datetime(created_at) < datetime('now','localtime',?) AND " + AuditKinds.BUSINESS_EXPIRABLE +
        " AND NOT " + AuditKinds.SECURITY + "))";

    private Object[] limits(Policy policy) {
        return new Object[]{policy.logDays, "-" + policy.logDays + " days",
                policy.businessDays, "-" + policy.businessDays + " days"};
    }

    private boolean expired(Policy p) {
        return Boolean.TRUE.equals(jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM operation_logs WHERE " + EXPIRED + ")",
                Boolean.class, limits(p)));
    }

    private void prune(Policy p) {
        int count = jdbc.update("DELETE FROM operation_logs WHERE " + EXPIRED, limits(p));
        if (count > 0 && jdbc.update("""
                INSERT INTO operation_logs(operator_student_no,operator_name,action_type,target_type,reason)
                VALUES ('LOCAL_SYSTEM','系统','PRUNE_LOGS','operation_logs',?)
                """, "已备份并清理过期日志 " + count + " 条，登录保留天数 " + p.logDays +
                "，业务保留天数 " + p.businessDays + "，0 表示长期保留") != 1) {
            throw new IllegalStateException("清理日志审计失败");
        }
    }

    public record Policy(boolean enabled, String message, int backupHours, int logDays, Integer businessDays) {
        public Policy {
            if (businessDays == null) businessDays = logDays == 0 ? 0 : Math.max(1095, logDays);
            if (message == null || message.length() > 200 || enabled && message.isBlank()
                    || businessDays != 0 && (businessDays < 30 || businessDays > 3650)
                    || backupHours < 0 || backupHours > 720 || logDays != 0 && (logDays < 30 || logDays > 3650)) {
                throw ApiException.badRequest("请核对维护提示、备份间隔及日志保留天数");
            }
        }
    }
    public record Notice(boolean enabled, String message) {}
    public record Integrity(boolean database, boolean foreignKeys) {}
    public record Metrics(long uptimeMillis, long heapUsed, long heapMax, long diskAvailable, long diskTotal,
                          long databaseBytes, long walBytes, int schemaVersion, int backupCount, long backupBytes,
                          long onlineUsers, WebOperationGate.Stats gate, WebPoolMetrics.Snapshot pool, Instant lastJob, boolean jobFailed) {}
}
