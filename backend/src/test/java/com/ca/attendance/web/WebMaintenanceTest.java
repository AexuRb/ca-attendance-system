package com.ca.attendance.web;

import com.ca.attendance.config.StoragePaths;
import com.ca.attendance.maintenance.WebMaintenance;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockMultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WebMaintenanceTest extends WebTestSupport {
    static final String POLICY = "/api/settings/security";
    static final String MAINTENANCE = "/api/settings/maintenance";
    static final String BACKUPS = "/api/maintenance/backups";
    @Autowired StoragePaths paths;
    @Autowired WebMaintenance jobs;
    @Autowired AdjustableTime clock;

    @TestConfiguration
    static class Config {
        @Bean @Primary AdjustableTime adjustableClock() { return new AdjustableTime(); }
    }

    static class AdjustableTime extends Clock {
        Instant now = Instant.now();
        public Instant instant() { return now; }
        public ZoneId getZone() { return ZoneId.systemDefault(); }
        public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
    }

    @Test void changingSecurityRevokesSessionsAndLockoutNeedsAuditedUnlock() throws Exception {
        var admin = login("ADMIN");
        var boss = login("PRESIDENT");
        call(boss, get(POLICY), null, 403);
        call(boss, get(POLICY + "/events"), null, 403);
        var policy = call(admin, get(POLICY), null, 200);
        var rules = (tools.jackson.databind.node.ObjectNode) policy.get("value");
        rules.put("maxFailures", 2);
        call(admin, put(POLICY), policy, 400);
        rules.put("maxFailures", 3).put("maxSessions", 1).put("passwordLength", 12).put("sessionHours", 1);
        call(admin, put(POLICY), policy, 200);
        call(boss, get("/api/auth/me"), null, 401);
        call(admin, get(POLICY), null, 401);
        admin = login("ADMIN");
        for (int i=0; i<4; i++) {
            call(null, post("/api/auth/login"), Map.of("studentNo","MEMBER","password","incorrect"), i<3 ? 401 : 429);
        }
        long id = jdbc.queryForObject("SELECT id FROM users WHERE role='MEMBER'", Long.class);
        assertThat(call(admin,get(POLICY+"/locks"),null,200).get(0).get("userId").asLong()).isEqualTo(id);
        mvc.perform(admin.with(post(POLICY + "/unlock/" + id))).andExpect(status().isOk());
        assertThat(call(admin,get(POLICY+"/locks"),null,200).isEmpty()).isTrue();
        var first = login("MEMBER");
        var second = login("MEMBER");
        call(first, get("/api/auth/me"), null, 401);
        call(second, post("/api/auth/change-password"), Map.of("oldPassword","test-only","newPassword","too-short"),400);
        // 受限尝试归入登录日志，管理员解锁单独归入安全事件。
        assertThat(call(admin, get(POLICY+"/events"), null, 200).toString()).contains("UNLOCK_USER")
                .doesNotContain("WEB_LOGIN_LOCKED", "test-only", "incorrect");
        var attempts = call(admin, get("/api/logs/page?tab=LOGIN"), null, 200).get("items");
        assertThat(attempts.toString()).contains("WEB_LOGIN_LOCKED", "WEB_LOGIN_FAILURE")
                .doesNotContain("UNLOCK_USER", "test-only", "incorrect");
        clock.now = clock.now.plusSeconds(301);
        call(admin, multipart(BACKUPS+"/restore/preview"), null, 428);
        call(admin, post("/api/exports/excel"), Map.of("source","logs","fields",java.util.List.of("actionType")),428);
        call(admin, post("/api/auth/verify"), Map.of("password", "wrong"), 401);
        mvc.perform(admin.with(post("/api/auth/verify")).contentType("application/json")
                .content("{\"password\":\"test-only\"}")).andExpect(status().isOk());
        call(admin, post(POLICY + "/unlock/9999999"), null, 404);
        clock.now = clock.now.plusSeconds(3300);
        call(admin, get(POLICY), null, 401);
    }

    @Test void maintenanceStopsBusinessButLeavesRecoveryAndLoginAvailable() throws Exception {
        var admin = login("ADMIN");
        var president = login("PRESIDENT");
        call(president, get("/api/maintenance/runtime"), null, 403);
        call(president, get(MAINTENANCE), null, 403);
        var setting = call(admin, get(MAINTENANCE), null, 200);
        var value = (tools.jackson.databind.node.ObjectNode) setting.get("value");
        value.put("enabled",true).put("message","演练中").put("backupHours", 24).put("logDays", 90);
        var enabled = call(admin, put(MAINTENANCE), setting, 200);
        assertThat(call(null, get("/api/public/maintenance"), null, 200).get("message").asString()).isEqualTo("演练中");
        call(null, post("/api/kiosk/pair"), Map.of(),503);
        call(president, put("/api/settings/calendar"), Map.of(),503);
        call(admin, put("/api/devices/limit"), Map.of(),503);
        login("MEMBER");
        var metrics = call(admin, get("/api/maintenance/runtime"), null, 200);
        assertThat(metrics.get("onlineUsers").asLong()).isEqualTo(3);
        assertThat(metrics.get("schemaVersion").asInt()).isEqualTo(14);
        assertThat(call(admin, get("/api/maintenance/integrity"), null,200).get("foreignKeys").asBoolean()).isTrue();
        var saved = call(admin, post(BACKUPS),null,200);
        ((tools.jackson.databind.node.ObjectNode) enabled.get("value")).put("enabled",false);
        call(admin, put(MAINTENANCE),enabled,200);
        // 同时老化登录尝试和备份审计，只有登录尝试应受登录保留天数影响。
        call(null, post("/api/auth/login"), Map.of("studentNo","MEMBER","password","incorrect"), 401);
        int backups = jdbc.update("UPDATE operation_logs SET created_at='2000-01-01' WHERE action_type='CREATE_BACKUP'");
        assertThat(backups).isPositive();
        assertThat(jdbc.update("UPDATE operation_logs SET created_at='2000-01-01' WHERE action_type='WEB_LOGIN_FAILURE'")).isPositive();
        jobs.runJobs();
        jobs.runJobs();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_logs WHERE action_type='PRUNE_LOGS'",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_logs WHERE created_at='2000-01-01' AND action_type='WEB_LOGIN_FAILURE'", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_logs WHERE created_at='2000-01-01' AND action_type='CREATE_BACKUP'", Integer.class)).isEqualTo(backups);
        assertThat(call(admin, get("/api/maintenance/runtime"),null,200).get("jobFailed").asBoolean()).isFalse();
        assertThat(Files.exists(paths.backupDirectory().resolve(saved.get("filename").asString()))).isTrue();
    }

    @Test void filePublicationAndDeleteRollBackOnAuditFailure() throws Exception {
        var admin = login("ADMIN");
        String file = call(admin, post(BACKUPS), null,200).get("filename").asString();
        int count = call(admin, get(BACKUPS),null,200).size();
        jdbc.execute("""
                CREATE TRIGGER block_files BEFORE INSERT ON operation_logs
                WHEN NEW.target_type='maintenance_backups' BEGIN SELECT RAISE(ABORT,'test'); END
                """);
        try {
            call(admin,post(BACKUPS),null,500);
            call(admin,delete(BACKUPS+"/"+file),null,500);
            assertThat(call(admin, get(BACKUPS),null,200).size()).isEqualTo(count);
            assertThat(Files.exists(paths.backupDirectory().resolve(file))).isTrue();
        } finally {
            jdbc.execute("DROP TRIGGER block_files");
        }
        mvc.perform(admin.with(delete(BACKUPS+"/"+file))).andExpect(status().isOk());
        assertThat(Files.exists(paths.backupDirectory().resolve(file))).isFalse();
    }

    @Test void backupDownloadIsCompleteAndInvalidSettingsAreRejectedBeforeRestore() throws Exception {
        var admin = login("ADMIN");
        var setting = call(admin,get(MAINTENANCE),null,200);
        ((tools.jackson.databind.node.ObjectNode)setting.get("value")).put("message","仅后台保留");
        var saved = call(admin,put(MAINTENANCE),setting,200);
        String file = call(admin,post(BACKUPS),null,200).get("filename").asString();
        var bytes = mvc.perform(admin.with(get(BACKUPS+"/"+file))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(bytes).isEqualTo(Files.readAllBytes(paths.backupDirectory().resolve(file)));
        var logs = call(admin,get("/api/logs?actionType=DOWNLOAD_BACKUP"),null,200);
        assertThat(logs.toString()).contains("DOWNLOAD_BACKUP");
        jdbc.update("DELETE FROM app_settings WHERE setting_key='web.maintenance'");
        call(admin,multipart(BACKUPS+"/restore").file(new MockMultipartFile(
                "file","backup.zip","application/zip",bytes)),null,200);
        admin=login("ADMIN");
        assertThat(call(admin,get(MAINTENANCE),null,200)).isEqualTo(saved);

        // 模拟外来备份中的损坏配置，不能使登录或维护开关不可用。
        jdbc.update("INSERT INTO app_settings(setting_key,setting_value) VALUES('web.security','{}')");
        String damaged = call(admin,post(BACKUPS),null,200).get("filename").asString();
        jdbc.update("DELETE FROM app_settings WHERE setting_key='web.security'");
        var upload = new MockMultipartFile("file","invalid.zip","application/zip",
                Files.readAllBytes(paths.backupDirectory().resolve(damaged)));
        call(admin,multipart(BACKUPS+"/restore").file(upload),null,400);
        call(admin,get(POLICY),null,200);
        assertThat(call(admin,get(MAINTENANCE),null,200)).isEqualTo(saved);
    }

    @Test void restoreBlocksOverlappingWritesAndInvalidatesOldSessions() throws Exception {
        var admin = login("ADMIN");
        String file = call(admin, post(BACKUPS), null,200).get("filename").asString();
        var inRestore = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var upload = new MockMultipartFile("file","backup.zip","application/zip",
                Files.readAllBytes(paths.backupDirectory().resolve(file))) {
            @Override public InputStream getInputStream() throws IOException {
                inRestore.countDown();
                try {
                    if (!resume.await(5, TimeUnit.SECONDS)) throw new IOException();
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IOException(ex);
                }
                return super.getInputStream();
            }
        };
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var restoring = pool.submit(() -> mvc.perform(admin.with(multipart(BACKUPS+"/restore").file(upload)))
                    .andReturn().getResponse().getStatus());
            try {
                assertThat(inRestore.await(5,TimeUnit.SECONDS)).isTrue();
                call(admin, post(BACKUPS),null,503);
                call(null,post("/api/kiosk/pair"),Map.of(),503);
            } finally {
                resume.countDown();
            }
            assertThat(restoring.get(5,TimeUnit.SECONDS)).isEqualTo(200);
        }
        call(admin, get(BACKUPS),null,401);
        login("ADMIN");
    }
}
