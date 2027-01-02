package com.ca.attendance.maintenance;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.auth.TokenService;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.config.SQLiteDataSourceConfiguration;
import com.ca.attendance.config.StoragePaths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.zip.ZipFile;

import static org.assertj.core.api.Assertions.*;

class WebMigrationTest {
    @TempDir Path temp;
    private final SQLiteDataSourceConfiguration sqlite = new SQLiteDataSourceConfiguration();
    private final ObjectMapper json = new ObjectMapper();
    private final TokenService tokens = new TokenService(12);

    @AfterEach void clear() { AuthContext.clear(); }

    private void populate(JdbcTemplate jdbc) {
        jdbc.update("""
                INSERT INTO users(id,student_no,name,password_hash,role,status)
                VALUES(1,'99000000','测试管理员','hash','ADMIN','ACTIVE')
                """);
        jdbc.update("INSERT INTO training_sessions(id,title,training_date) VALUES(1,'测试','2026-12-01')");
        jdbc.update("""
                INSERT INTO training_participants(session_id,student_no_snapshot,name_snapshot,duration_hours)
                VALUES(1,'legacy','历史外部',2.5)
                """);
        AuthContext.set(new AuthUser(1, "99000000", "测试管理员", Role.ADMIN, Instant.MAX));
    }

    private BackupService service(JdbcTemplate jdbc, StoragePaths paths, boolean web) {
        var env = new MockEnvironment();
        if (web) env.setActiveProfiles("web");
        return new BackupService(jdbc, json, new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())),
                tokens, paths, env, 50, 100_000_000L);
    }

    private MockMultipartFile upload(Path zip) throws Exception {
        return new MockMultipartFile("file", "backup.zip", "application/zip", Files.readAllBytes(zip));
    }

    @Test
    void upgradeAndRestoreRoundTripNeverImportsDeviceAuthority() throws Exception {
        var paths = new StoragePaths(temp.toString());
        Path v5;
        try (var ds = sqlite.open(paths, false)) {
            var jdbc = new JdbcTemplate(ds);
            populate(jdbc);
            assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isEqualTo(12);
            v5 = paths.backupDirectory().resolve(service(jdbc, paths, false).create().filename());
        }
        try (var ds = sqlite.open(paths, true)) {
            var jdbc = new JdbcTemplate(ds);
            assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isEqualTo(14);
            assertThat(jdbc.queryForObject("SELECT duration_hours FROM training_participants WHERE user_id IS NULL",
                    Double.class)).isEqualTo(2.5);
            var service = service(jdbc, paths, true);
            jdbc.update("INSERT INTO web_devices(id,name,public_key,state,created_at) VALUES('d','test','k','ACTIVE',0)");
            jdbc.update("INSERT INTO web_preferences(user_id,theme) VALUES(1,'PINE')");
            jdbc.update("INSERT INTO web_training_rules(session_id,duration_hours,revision) VALUES(1,3,23)");
            jdbc.update("""
                    INSERT INTO web_announcements(title,content,state,starts_at,updated_at)
                    VALUES ('test','body','PUBLISHED',100,100)
                    """);
            Path v7 = paths.backupDirectory().resolve(service.create().filename());
            try (var zip = new ZipFile(v7.toFile())) {
                assertThat(zip.getEntry("web_devices.json")).isNull();
                assertThat(zip.getEntry("web_receipts.json")).isNull();
                try (var in = zip.getInputStream(zip.getEntry("metadata.json"))) {
                    var metadata = json.readTree(in);
                    assertThat(metadata.get("schemaVersion").asInt()).isEqualTo(7);
                    assertThat(metadata.get("databaseVersion").asInt()).isEqualTo(14);
                }
            }
            var token = tokens.issue(1,"99000000","测试管理员",Role.ADMIN);
            jdbc.update("DELETE FROM web_announcements");
            jdbc.execute("""
                    CREATE TRIGGER stop_restore BEFORE INSERT ON operation_logs
                    WHEN NEW.action_type='RESTORE_BACKUP' BEGIN SELECT RAISE(ABORT,'test'); END
                    """);
            assertThatThrownBy(() -> service.restore(upload(v7))).isInstanceOf(ApiException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM web_devices", Integer.class)).isOne();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM web_announcements", Integer.class)).isZero();
            assertThat(tokens.require(token).id()).isEqualTo(1);
            jdbc.execute("DROP TRIGGER stop_restore");
            service.restore(upload(v7));
            assertThatThrownBy(() -> tokens.require(token)).isInstanceOf(ApiException.class);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM web_devices", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT title FROM web_announcements", String.class)).isEqualTo("test");
            assertThat(jdbc.queryForObject("SELECT revision FROM web_training_rules", Integer.class)).isEqualTo(23);
            assertThat(jdbc.queryForObject("SELECT theme FROM web_preferences", String.class)).isEqualTo("PINE");
            int backups = service.list().size();
            assertThatThrownBy(() -> service.reviewRestore(upload(v5))).isInstanceOf(ApiException.class).hasMessageContaining("V14");
            assertThatThrownBy(() -> service.restore(upload(v5))).isInstanceOf(ApiException.class).hasMessageContaining("V14");
            assertThat(service.list()).hasSize(backups);
            assertThat(jdbc.queryForObject("SELECT theme FROM web_preferences", String.class)).isEqualTo("PINE");
            assertThat(jdbc.queryForObject("SELECT title FROM web_announcements", String.class)).isEqualTo("test");
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM training_participants", Integer.class)).isOne();
            assertThat(jdbc.queryForList("PRAGMA foreign_key_check")).isEmpty();
            assertThat(jdbc.queryForObject("PRAGMA integrity_check", String.class)).isEqualTo("ok");
        }
        assertThatThrownBy(() -> sqlite.open(paths, false)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void archivedSchemaAndInterruptedScriptAreNotPublished() throws Exception {
        var paths = new StoragePaths(temp.toString());
        try (var ds = sqlite.open(paths, false)) {
            var jdbc = new JdbcTemplate(ds);
            populate(jdbc);
            jdbc.execute("CREATE TABLE web_preferences(id INTEGER)");
        }
        assertThatThrownBy(() -> sqlite.open(paths, true)).isInstanceOf(IllegalStateException.class);
        try (var ds = sqlite.open(paths, false)) {
            var jdbc = new JdbcTemplate(ds);
            assertThat(jdbc.queryForObject("PRAGMA user_version", Integer.class)).isEqualTo(12);
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM sqlite_master WHERE name='web_devices'", Integer.class)).isZero();
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class)).isOne();
            jdbc.execute("DROP TABLE web_preferences");
            jdbc.execute("PRAGMA user_version=13");
        }
        assertThatThrownBy(() -> sqlite.open(paths, true)).isInstanceOf(IllegalStateException.class);
    }
}
