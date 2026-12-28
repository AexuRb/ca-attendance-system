package com.ca.attendance.maintenance;

import com.ca.attendance.access.RolePermissionPolicy;
import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.auth.TokenService;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.config.DatabaseMigrator;
import com.ca.attendance.config.StoragePaths;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class BackupService {
    private static final String BACKUP_README = """
            计算机协会本地管理系统数据备份

            本备份由系统后台生成，包含成员、签到、培训、排班、维修、日志和设置等核心数据。
            请勿把包含真实成员信息的备份文件上传到公开仓库。
            """;

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactions;
    private final TokenService tokenService;
    private final DatabaseBackupExporter exporter;
    private final BackupArchiveReader archiveReader;
    private final BackupArchiveWriter archiveWriter;
    private final BackupRestoreValidator restoreValidator;
    private final DatabaseRestoreExecutor restoreExecutor;
    private final BackupFileStore files;
    private final boolean web;
    @Autowired(required = false)
    private com.ca.attendance.kiosk.DeviceProofs deviceProofs;

    public BackupService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            TokenService tokenService,
            StoragePaths storagePaths
    ) {
        this(jdbc, objectMapper, transactionTemplate, tokenService, storagePaths, BackupRetentionPolicy.defaults(), false);
    }

    @Autowired
    public BackupService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            TokenService tokenService,
            StoragePaths storagePaths,
            org.springframework.core.env.Environment environment,
            @Value("${app.backup.retention.max-files:50}") int maxBackupFiles,
            @Value("${app.backup.retention.max-total-bytes:5368709120}") long maxBackupBytes
    ) {
        this(
                jdbc,
                objectMapper,
                transactionTemplate,
                tokenService,
                storagePaths,
                new BackupRetentionPolicy(maxBackupFiles, maxBackupBytes), environment.matchesProfiles("web")
        );
    }

    private BackupService(
            JdbcTemplate jdbc,
            ObjectMapper objectMapper,
            TransactionTemplate transactionTemplate,
            TokenService tokenService,
            StoragePaths storagePaths,
            BackupRetentionPolicy retentionPolicy, boolean web
    ) {
        this.web = web;
        this.jdbc = jdbc;
        this.objectMapper = objectMapper;
        this.transactions = transactionTemplate;
        this.tokenService = tokenService;
        this.exporter = new DatabaseBackupExporter(jdbc, transactionTemplate, web);
        this.archiveReader = new BackupArchiveReader(Path.of(System.getProperty("java.io.tmpdir")), BackupRestoreLimits.forProfile(web));
        this.archiveWriter = new BackupArchiveWriter(objectMapper, BackupCreationLimits.forProfile(web));
        this.restoreValidator = new BackupRestoreValidator(objectMapper, web);
        this.restoreExecutor = new DatabaseRestoreExecutor(jdbc, objectMapper, web);
        this.files = new BackupFileStore(storagePaths, retentionPolicy);
    }

    public BackupItem create() {
        AuthUser current = AuthContext.current();
        RolePermissionPolicy.require(
                current.role(),
                RolePermissionPolicy.Permission.BACKUPS,
                "只有会长或管理员可以备份数据"
        );
        return createBackup(current.studentNo(), current.name(), "后台手动备份");
    }

    public BackupItem createSystemBackup(String reason) {
        return createBackup("LOCAL_SYSTEM", "本机系统", reason);
    }

    public List<BackupItem> list() {
        RolePermissionPolicy.require(
                AuthContext.current().role(),
                RolePermissionPolicy.Permission.BACKUPS,
                "只有会长或管理员可以查看备份"
        );
        return files.list().stream().map(this::toItem).toList();
    }

    public BackupFile download(String filename) {
        RolePermissionPolicy.require(
                AuthContext.current().role(),
                web ? RolePermissionPolicy.Permission.BACKUP_ADMIN : RolePermissionPolicy.Permission.BACKUPS,
                web ? "只有管理员可以下载完整备份" : "只有会长或管理员可以下载备份"
        );
        BackupFileStore.StoredFile stored = files.open(filename);
        if (web) auditFile("DOWNLOAD_BACKUP", AuthContext.current().studentNo(), AuthContext.current().name(), filename);
        return new BackupFile(stored.filename(), stored.size(), stored.path());
    }

    public void delete(String filename) {
        RolePermissionPolicy.require(
                AuthContext.current().role(),
                RolePermissionPolicy.Permission.BACKUP_ADMIN,
                "只有管理员可以删除备份"
        );
        if (web) {
            var user = AuthContext.current();
            files.deleteWithAudit(filename, () -> auditFile("DELETE_BACKUP", user.studentNo(), user.name(), filename));
        } else files.delete(filename);
    }

    public RestoreResult restore(MultipartFile file) {
        return restore(file, false, "");
    }

    public ContactReview reviewRestore(MultipartFile file) {
        RolePermissionPolicy.require(AuthContext.current().role(), RolePermissionPolicy.Permission.BACKUP_ADMIN,
                "只有管理员可以校验恢复备份");
        try (ExtractedBackupArchive archive = archiveReader.extract(file, restoreValidator.supportedEntries())) {
            BackupRestorePayload payload = restoreValidator.parse(archive);
            return BackupContactPolicy.review(file, payload.tableFiles().get("users"), objectMapper);
        }
    }

    public RestoreResult restore(MultipartFile file, boolean clearInvalidContacts, String reviewHash) {
        AuthUser current = AuthContext.current();
        RolePermissionPolicy.require(
                current.role(),
                RolePermissionPolicy.Permission.BACKUP_ADMIN,
                "只有管理员可以恢复备份"
        );
        try (ExtractedBackupArchive archive = archiveReader.extract(file, restoreValidator.supportedEntries())) {
            BackupRestorePayload parsed = restoreValidator.parse(archive);
            ContactReview review = BackupContactPolicy.review(file, parsed.tableFiles().get("users"), objectMapper);
            if ((clearInvalidContacts || (reviewHash != null && !reviewHash.isBlank()))
                    && !review.fileHash().equals(reviewHash)) {
                throw ApiException.badRequest("备份文件与校验结果不一致，请重新选择并校验");
            }
            if (review.phoneCount() + review.qqCount() > 0 && !clearInvalidContacts) {
                throw ApiException.badRequest("备份包含格式错误的联系方式，请先校验并明确确认清空后恢复");
            }
            BackupRestorePayload payload = new BackupRestorePayload(parsed.tableFiles(), clearInvalidContacts,
                    review.phoneCount(), review.qqCount());
            if (web) requireSpace(payload);
            RestoreResult result = transactions.execute(status -> {
                BackupItem safetyBackup = createBackup(
                        current.studentNo(),
                        current.name(),
                        "恢复前安全备份", true
                );
                try {
                    return restorePayload(payload, safetyBackup, current);
                } catch (DataAccessException ex) {
                    status.setRollbackOnly();
                    throw ApiException.badRequest("备份数据不符合当前数据库约束，未修改现有数据");
                } catch (RuntimeException ex) {
                    status.setRollbackOnly();
                    throw ex;
                }
            });
            tokenService.revokeAll();
            if (deviceProofs != null) deviceProofs.reset();
            return result;
        }
    }

    private void requireSpace(BackupRestorePayload payload) {
        try {
            long bytes = 0;
            for (Path file : payload.tableFiles().values()) bytes += java.nio.file.Files.size(file);
            long pageBytes = jdbc.queryForObject("PRAGMA page_size", Long.class);
            long current = pageBytes * jdbc.queryForObject("PRAGMA page_count", Long.class);
            Path database = Path.of(jdbc.queryForObject("SELECT file FROM pragma_database_list WHERE name='main'", String.class));
            if (java.nio.file.Files.getFileStore(database).getUsableSpace() < (current + bytes) * 3 + 16L * 1024 * 1024) {
                throw ApiException.badRequest("可用空间不足，无法安全恢复");
            }
        } catch (IOException ex) {
            throw ApiException.badRequest("无法核实磁盘可用空间");
        }
    }

    private void auditFile(String action, String number, String name, String filename) {
        transactions.executeWithoutResult(status -> {
            int inserted = jdbc.update("""
                    INSERT INTO operation_logs(operator_student_no,operator_name,action_type,target_type,reason)
                    VALUES (?,?,?,'maintenance_backups',?)
                    """, number, name, action, filename);
            if (inserted != 1) throw new IllegalStateException("备份审计失败");
        });
    }

    private BackupItem createBackup(String number, String name, String reason) {
        return createBackup(number, name, reason, false);
    }

    private synchronized BackupItem createBackup(
            String operatorStudentNo,
            String operatorName,
            String reason, boolean safety
    ) {
        BackupFileStore.PendingBackup pending = null;
        try {
            pending = files.prepare();
            archiveWriter.write(
                    pending.temporary(),
                    metadata(operatorStudentNo, operatorName, reason),
                    exporter,
                    BACKUP_README
            );
            if (!web) {
                files.publish(pending);
                return toItem(files.describe(pending.target()));
            }
            files.moveIntoPlace(pending);
            BackupItem item;
            try {
                item = toItem(files.describe(pending.target()));
                // 安全备份由恢复审计关联。即使恢复失败也保留，且不触发旧文件淘汰。
                if (!safety) auditFile("CREATE_BACKUP", operatorStudentNo, operatorName, item.filename());
            } catch (RuntimeException | Error ex) {
                java.nio.file.Files.deleteIfExists(pending.target());
                throw ex;
            }
            if (!safety) {
                var published = pending;
                com.ca.attendance.common.TransactionCommitActions.runAfterCommit(() -> files.prune(published));
            }
            return item;
        } catch (RuntimeException ex) {
            files.discard(pending);
            throw ex;
        } catch (IOException ex) {
            files.discard(pending);
            throw ApiException.badRequest("生成备份失败");
        }
    }

    private RestoreResult restorePayload(
            BackupRestorePayload payload,
            BackupItem safetyBackup,
            AuthUser current
    ) {
        Map<String, Integer> restoredRows = restoreExecutor.restore(payload);
        RestoreResult result = new RestoreResult(
                safetyBackup,
                restoredRows,
                restoredRows.values().stream().mapToInt(Integer::intValue).sum(),
                payload.clearedPhoneCount(), payload.clearedQqCount()
        );
        logRestore(current, result);
        return result;
    }

    private void logRestore(AuthUser current, RestoreResult result) {
        Long operatorId = userIdExists(current.id()) ? current.id() : null;
        int inserted = jdbc.update("""
                INSERT INTO operation_logs (
                  operator_user_id, operator_student_no, operator_name, action_type, target_type,
                  target_id, before_data, after_data, reason
                )
                VALUES (?, ?, ?, 'RESTORE_BACKUP', 'maintenance_backups', NULL, NULL, ?, ?)
                """,
                operatorId,
                current.studentNo(),
                current.name(),
                toJson(result),
                "管理员恢复备份，恢复前自动备份：" + result.safetyBackup().filename()
        );
        if (inserted != 1) throw ApiException.badRequest("恢复审计失败，未修改原数据");
    }

    private boolean userIdExists(long id) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, id);
        return count != null && count > 0;
    }

    private String toJson(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return objectMapper.writeValueAsString(value);
        } catch (JacksonException ex) {
            return "{\"error\":\"json_encode_failed\"}";
        }
    }

    private Map<String, Object> metadata(
            String operatorStudentNo,
            String operatorName,
            String reason
    ) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("system", "计算机协会本地管理系统");
        metadata.put("database", "SQLite");
        metadata.put("schemaVersion", web ? BackupSchema.WEB_SCHEMA_VERSION : BackupSchema.SCHEMA_VERSION);
        if (web) {
            Integer version = jdbc.queryForObject("PRAGMA user_version", Integer.class);
            if (!Integer.valueOf(DatabaseMigrator.WEB_VERSION).equals(version)) {
                throw ApiException.badRequest("数据库版本不匹配，无法生成 Web 备份");
            }
            metadata.put("databaseVersion", version);
        }
        metadata.put("createdAt", LocalDateTime.now());
        metadata.put("operatorStudentNo", operatorStudentNo);
        metadata.put("operatorName", operatorName);
        metadata.put("reason", reason);
        metadata.put("tables", exporter.tableNames());
        return metadata;
    }

    private BackupItem toItem(BackupFileStore.StoredBackup stored) {
        return new BackupItem(stored.filename(), stored.size(), stored.createdAt());
    }

    public record BackupItem(String filename, long size, Instant createdAt) {
    }

    public record BackupFile(String filename, long size, Path path) {
    }

    public record RestoreResult(
            BackupItem safetyBackup,
            Map<String, Integer> restoredRows,
            int totalRows,
            int clearedPhoneCount,
            int clearedQqCount
    ) {
    }
    public record ContactIssue(int rowNumber, String field, String reason) {}
    public record ContactReview(String fileHash, int phoneCount, int qqCount, List<ContactIssue> issues, boolean truncated) {}
}
