package com.ca.attendance.verification;

import com.ca.attendance.AttendanceApplication;
import com.ca.attendance.access.RemoteAccessPolicy;
import com.ca.attendance.attendance.AttendanceRepository;
import com.ca.attendance.attendance.AttendanceService;
import com.ca.attendance.attendance.PublicMemberSelectionService;
import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthenticationEventService;
import com.ca.attendance.auth.AuthService;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.auth.LoginAttemptGuard;
import com.ca.attendance.auth.TokenService;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.config.StoragePaths;
import com.ca.attendance.maintenance.BackupService;
import com.ca.attendance.repair.RepairCaseService;
import com.ca.attendance.user.UserRepository;
import com.ca.attendance.user.UserService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(classes = {AttendanceApplication.class, ExistingDatabaseImportVerificationTest.ProtectedDatabase.class},
        webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = "spring.main.allow-bean-definition-overriding=true")
@EnabledIfSystemProperty(named = "verify.original.concurrency", matches = "true")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ExistingDatabaseConcurrencyVerificationTest {
    private static final String ADMIN = "00987660130101";
    private static final String MEMBER = "00987660130102";
    private static final String ORIGINAL_PASSWORD = "Fixture-Original-13";
    private static final String RESET_PASSWORD = "Fixture-Reset-13";

    @Autowired ExistingDatabaseRollbackDataSource protectedDatabase;
    @Autowired JdbcTemplate jdbc;
    @Autowired AttendanceService attendance;
    @Autowired AttendanceRepository attendanceRecords;
    @Autowired RepairCaseService repairs;
    @Autowired UserService users;
    @Autowired UserRepository userRepository;
    @Autowired PasswordEncoder passwords;
    @Autowired AuthService auth;
    @Autowired AuthenticationEventService authEvents;
    @Autowired TokenService tokens;
    @Autowired PublicMemberSelectionService selections;
    @Autowired TransactionTemplate transactions;
    @Autowired ObjectMapper json;
    @TempDir Path artifacts;
    private long memberId;
    private long adminId;

    @DynamicPropertySource
    static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.storage.root", () -> ExistingDatabaseImportVerificationTest.root().toString());
    }

    @BeforeEach
    void useOnlyReversibleFixtures() throws Exception {
        protectedDatabase.rollbackAll();
        assertEquals(13, jdbc.queryForObject("PRAGMA user_version", Integer.class));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE student_no IN (?, ?)", Integer.class, ADMIN, MEMBER));
        String hash = passwords.encode(ORIGINAL_PASSWORD);
        adminId = account(ADMIN, Role.ADMIN, hash);
        memberId = account(MEMBER, Role.MEMBER, hash);
        AuthContext.set(new AuthUser(adminId, ADMIN, "并发验收账号", Role.ADMIN, Instant.now().plusSeconds(600)));
    }

    @AfterEach
    void undoFixtures() throws Exception {
        AuthContext.clear();
        tokens.revokeAll();
        selections.invalidateAll();
        protectedDatabase.rollbackAll();
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE student_no IN (?, ?)", Integer.class, ADMIN, MEMBER));
    }

    @Test
    void kioskReplayAndBothStaleAttendanceFormsUseRealSqlite() {
        var original = attendance.lookupByInput(MEMBER);
        var second = attendance.lookupByInput(MEMBER);
        var checkIn = attendance.submitPublicSelection(original.memberToken(), "verify-concurrent-in");
        var replay = attendance.submitPublicSelection(original.memberToken(), "verify-concurrent-in");
        assertEquals(checkIn.recordId(), replay.recordId());
        assertEquals(checkIn.action(), replay.action());
        var opened = attendanceRecords.findById(checkIn.recordId()).orElseThrow();
        var latest = attendance.lookupByInput(MEMBER);
        var checkOut = attendance.submitPublicSelection(latest.memberToken(), "verify-concurrent-out");
        assertEquals("CHECK_OUT", checkOut.action());
        assertEquals(409, assertThrows(ApiException.class, () -> attendance.submitPublicSelection(
                second.memberToken(), "verify-concurrent-stale-in")).status().value());
        assertEquals(409, assertThrows(ApiException.class, () -> attendance.manualUpdate(opened.id(),
                new AttendanceService.ManualUpdateRequest(opened.checkInTime(), null, "PENDING", "NOT_SUBMITTED",
                        "过期表单验收", false, opened.revision()))).status().value());
        assertNotNull(attendanceRecords.findById(opened.id()).orElseThrow().checkOutTime());
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM attendance_records WHERE user_id = ?", Integer.class, memberId));
    }

    @Test
    void repairRetryAndAuditFailureDoNotProduceExtraCasesOrReceipts() {
        var request = repair("重试验收维修");
        String key = "verify-concurrent-repair";
        var first = repairs.create(request, key);
        var replay = repairs.create(request, key);
        assertEquals(first.id(), replay.id());
        assertEquals(first.caseNo(), replay.caseNo());
        assertEquals(1, jdbc.queryForObject(
                "SELECT COUNT(*) FROM operation_logs WHERE target_id=? AND action_type='CREATE_REPAIR_CASE'",
                Integer.class, first.id()));
        assertEquals(409, assertThrows(ApiException.class, () -> repairs.create(repair("不同表单内容"), key)).status().value());

        jdbc.execute("""
                CREATE TEMP TRIGGER verify_concurrent_repair_audit_failure
                BEFORE INSERT ON operation_logs
                WHEN NEW.action_type = 'CREATE_REPAIR_CASE'
                BEGIN SELECT RAISE(ABORT, 'intentional fixture audit failure'); END
                """);
        assertThrows(DataAccessException.class, () -> repairs.create(repair("审计回滚验收维修"), "verify-repair-audit-failure"));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM repair_cases WHERE owner_name='审计回滚验收维修'", Integer.class));
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_creation_receipts WHERE request_id='verify-repair-audit-failure'", Integer.class));
    }

    @Test
    void passwordResetDuringPasswordVerificationRejectsPendingLogin() throws Exception {
        String previousToken = auth.login(MEMBER, ORIGINAL_PASSWORD).token();
        var verifying = new CountDownLatch(1);
        var passwordReset = new CountDownLatch(1);
        var paused = new PasswordEncoder() {
            @Override public String encode(CharSequence value) { return passwords.encode(value); }
            @Override public boolean matches(CharSequence raw, String encoded) {
                boolean result = passwords.matches(raw, encoded);
                verifying.countDown();
                try {
                    assertTrue(passwordReset.await(5, TimeUnit.SECONDS));
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
                return result;
            }
        };
        var pendingAuth = new AuthService(userRepository, jdbc, paused, tokens, new RemoteAccessPolicy(8081),
                new LoginAttemptGuard(), authEvents);
        try (var worker = Executors.newSingleThreadExecutor()) {
            var pending = worker.submit(() -> assertThrows(ApiException.class,
                    () -> pendingAuth.login(MEMBER, ORIGINAL_PASSWORD)));
            try {
                assertTrue(verifying.await(5, TimeUnit.SECONDS));
                users.resetPassword(memberId, new UserService.ResetPasswordRequest(RESET_PASSWORD, "凭据并发验收"));
            } finally {
                passwordReset.countDown();
            }
            assertEquals(401, pending.get(5, TimeUnit.SECONDS).status().value());
        }
        assertThrows(ApiException.class, () -> tokens.require(previousToken));
        var next = auth.login(MEMBER, RESET_PASSWORD);
        assertEquals(memberId, tokens.require(next.token()).id());
        assertTrue(next.mustChangePassword());
    }

    @Test
    void realBackupRestoreClearsSessionsAndKeepsRepairReceipts() throws Exception {
        var paths = new StoragePaths(artifacts.toString());
        var backups = new BackupService(jdbc, json, transactions, tokens, paths, selections, 12, 512L * 1024 * 1024);
        var repair = repairs.create(repair("备份验收维修"), "verify-backup-repair");
        var confirmation = attendance.lookupByInput(MEMBER);
        String token = tokens.issue(memberId, MEMBER, "并发验收账号", Role.MEMBER);
        var backup = transactions.execute(status -> backups.create());
        assertNotNull(backup);
        byte[] bytes = Files.readAllBytes(paths.backupDirectory().resolve(backup.filename()));
        var file = new MockMultipartFile("file", backup.filename(), "application/zip", bytes);
        var review = backups.reviewRestore(file);
        var result = backups.restore(file, review.phoneCount() + review.qqCount() > 0, review.fileHash());
        assertTrue(Files.isRegularFile(paths.backupDirectory().resolve(result.safetyBackup().filename())));
        assertThrows(ApiException.class, () -> tokens.require(token));
        assertThrows(ApiException.class, () -> selections.resolve(confirmation.memberToken()));
        assertEquals(repair.id(), jdbc.queryForObject("SELECT case_id FROM repair_creation_receipts "
                + "WHERE operator_student_no=? AND request_id='verify-backup-repair'", Long.class, ADMIN));
    }

    @Test
    @EnabledIfSystemProperty(named = "verify.original.committed.v13", matches = "true")
    void independentManualBackupIgnoresUncommittedWritesToTheProjectDatabase() throws Exception {
        Path original = ExistingDatabaseImportVerificationTest.root().resolve("data/attendance.db");
        var paths = new StoragePaths(artifacts.toString()) {
            @Override public Path databaseFile() { return original; }
        };
        var backups = new BackupService(jdbc, json, transactions, tokens, paths, selections, 12, 512L * 1024 * 1024);
        var operator = AuthContext.current();
        try (var worker = Executors.newSingleThreadExecutor()) {
            var pending = worker.submit(() -> {
                AuthContext.set(operator);
                try {
                    return backups.create();
                } finally {
                    AuthContext.clear();
                }
            });
            var backup = pending.get(10, TimeUnit.SECONDS);
            try (var archive = new ZipFile(paths.backupDirectory().resolve(backup.filename()).toFile())) {
                assertNotNull(archive.getEntry("repair_creation_receipts.json"));
                try (var users = archive.getInputStream(archive.getEntry("users.json"))) {
                    var payload = json.readTree(users);
                    for (var account : payload) assertNotEquals(MEMBER, account.get("student_no").asText());
                }
            }
        }
    }

    private long account(String studentNo, Role role, String hash) {
        return jdbc.queryForObject("""
                INSERT INTO users(student_no, name, role, status, password_hash, must_change_password)
                VALUES (?, '并发验收账号', ?, 'ACTIVE', ?, 0) RETURNING id
                """, Long.class, studentNo, role.name(), hash);
    }

    private RepairCaseService.RepairCaseRequest repair(String owner) {
        return new RepairCaseService.RepairCaseRequest(
                "PERSONAL_DEVICE", owner, null, null, "电脑", null, null, null, null, "无法开机", null,
                true, true, true, "REPAIRING", LocalDateTime.now(), null, adminId, "并发验收账号", null
        );
    }
}
