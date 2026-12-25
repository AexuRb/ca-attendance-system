package com.ca.attendance.repair;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class RepairTransactionIntegrationTest {
    private static final Path STORAGE_ROOT = createStorageRoot();
    private static final DateTimeFormatter CASE_DAY = DateTimeFormatter.BASIC_ISO_DATE;

    @Autowired
    private RepairCaseService repairs;

    @Autowired
    private JdbcTemplate jdbc;

    private long adminId;

    @DynamicPropertySource
    static void storageProperties(DynamicPropertyRegistry registry) {
        registry.add("app.storage.root", STORAGE_ROOT::toString);
    }

    @BeforeEach
    void setUp() {
        dropAuditTrigger();
        jdbc.update("DELETE FROM operation_logs");
        jdbc.update("DELETE FROM repair_cases WHERE owner_name LIKE '事务维修%'");

        List<Long> existingAdminIds = jdbc.queryForList(
                "SELECT id FROM users WHERE student_no = 'tx-repair-admin'",
                Long.class
        );
        adminId = existingAdminIds.isEmpty()
                ? requiredId(jdbc.queryForObject("""
                    INSERT INTO users (student_no, name, password_hash, role, status, must_change_password)
                    VALUES ('tx-repair-admin', '维修事务管理员', 'test-hash', 'ADMIN', 'ACTIVE', 0)
                    RETURNING id
                    """, Long.class))
                : existingAdminIds.getFirst();
        AuthContext.set(new AuthUser(
                adminId,
                "tx-repair-admin",
                "维修事务管理员",
                Role.ADMIN,
                Instant.now().plusSeconds(3600)
        ));
    }

    @AfterEach
    void tearDown() {
        AuthContext.clear();
        dropAuditTrigger();
    }

    @Test
    void createRollsBackCaseAndSequenceWhenAuditLogFails() {
        int sequenceBefore = todaySequence();
        failAudit("CREATE_REPAIR_CASE");

        assertThrows(DataAccessException.class,
                () -> repairs.create(repairRequest("事务维修新增"), "repair-rollback-test-key"));

        assertEquals(0, repairCount("事务维修新增"));
        assertEquals(sequenceBefore, todaySequence());
        assertEquals(0, jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_creation_receipts WHERE request_id = 'repair-rollback-test-key'",
                Integer.class));
    }

    @Test
    void retriesWithSameKeyReturnTheSameRepairWithoutAdvancingSequence() {
        String key = "repair-timeout-test-key";
        var request = repairRequest("超时重试维修单");
        var original = repairs.create(request, key);
        int sequence = todaySequence();

        assertEquals(original.id(), repairs.create(request, key).id());
        assertEquals(sequence, todaySequence());
        assertEquals(1, repairCount("超时重试维修单"));
        var conflict = assertThrows(com.ca.attendance.common.ApiException.class,
                () -> repairs.create(repairRequest("重新填写的维修单"), key));
        assertEquals(409, conflict.status().value());
        assertEquals(0, repairCount("重新填写的维修单"));
    }

    @Test
    void updateRollsBackWhenAuditLogFails() {
        RepairCaseItem repair = repairs.create(repairRequest("事务维修修改前"));
        failAudit("UPDATE_REPAIR_CASE");

        assertThrows(DataAccessException.class, () -> repairs.update(
                repair.id(),
                repairRequest("事务维修修改后")
        ));

        assertEquals("事务维修修改前", ownerName(repair.id()));
    }

    @Test
    void updateRejectsAnIgnoredDatabaseWriteWithoutLoggingSuccess() {
        RepairCaseItem repair = repairs.create(repairRequest("事务维修零行更新"));
        jdbc.execute("""
                CREATE TRIGGER ignore_repair_update
                BEFORE UPDATE ON repair_cases
                WHEN OLD.id = %d
                BEGIN
                  SELECT RAISE(IGNORE);
                END
                """.formatted(repair.id()));

        assertThrows(ApiException.class, () -> repairs.update(
                repair.id(),
                repairRequest("事务维修不应成功")
        ));

        assertEquals("事务维修零行更新", ownerName(repair.id()));
        assertEquals(0, actionCount("UPDATE_REPAIR_CASE"));
    }

    @Test
    void purgeRejectsAnIgnoredDeleteWithoutLoggingSuccess() {
        RepairCaseItem repair = repairs.create(repairRequest("事务维修零行永久删除"));
        repairs.moveToRecycleBin(repair.id());
        jdbc.update("DELETE FROM operation_logs");
        jdbc.execute("""
                CREATE TRIGGER ignore_repair_purge
                BEFORE DELETE ON repair_cases
                WHEN OLD.id = %d
                BEGIN
                  SELECT RAISE(IGNORE);
                END
                """.formatted(repair.id()));

        assertThrows(ApiException.class, () -> repairs.purge(repair.id(), repair.caseNo()));

        assertEquals(1, deletedRepairCount(repair.id()));
        assertEquals(0, actionCount("PURGE_REPAIR_CASE"));
    }

    @Test
    void agreementsAreSelfContainedAndUseTheStoredAgreementType() {
        RepairCaseItem repair = repairs.create(repairRequest("事务维修协议"));
        RepairCaseService.AgreementFile repairFile = repairs.agreement(repair.id());
        String repairHtml = new String(repairFile.bytes(), StandardCharsets.UTF_8);

        assertTrue(repairFile.filename().startsWith("维修协议_"));
        assertTrue(repairHtml.contains("计算机协会个人电脑维修协议书"));
        assertTrue(repairHtml.contains(repair.caseNo()));
        assertTrue(repairHtml.contains("事务维修协议"));
        assertTrue(repairHtml.contains("window.print()"));
        assertFalse(repairHtml.contains("http://"));
        assertFalse(repairHtml.contains("https://"));

        RepairCaseItem disclaimer = repairs.create(repairRequest("事务维修免责", "PUBLIC_DEVICE"));
        RepairCaseService.AgreementFile disclaimerFile = repairs.agreement(disclaimer.id());
        String disclaimerHtml = new String(disclaimerFile.bytes(), StandardCharsets.UTF_8);

        assertTrue(disclaimerFile.filename().startsWith("免责协议_"));
        assertTrue(disclaimerHtml.contains("计算机协会设备维修协议书"));
        assertTrue(disclaimerHtml.contains(disclaimer.caseNo()));
    }

    @Test
    void createDefaultsMissingRiskAndPrivacyAcknowledgementsToFalse() {
        RepairCaseService.RepairCaseRequest request = repairRequest(
                "事务维修确认缺省",
                "PERSONAL_DEVICE",
                null,
                null,
                "REPAIRING",
                LocalDateTime.now(),
                null,
                adminId,
                "维修事务管理员"
        );

        RepairCaseItem created = repairs.create(request);

        assertFalse(created.riskAcknowledged());
        assertFalse(created.privacyAcknowledged());
    }

    @Test
    void createRejectsMissingHandlerInsteadOfAssigningCurrentOperator() {
        RepairCaseService.RepairCaseRequest request = repairRequest(
                "事务维修负责人缺失",
                "PERSONAL_DEVICE",
                true,
                true,
                "REPAIRING",
                LocalDateTime.now(),
                null,
                null,
                null
        );

        var exception = assertThrows(com.ca.attendance.common.ApiException.class, () -> repairs.create(request));

        assertTrue(exception.getMessage().contains("请选择负责人"));
        assertEquals(0, repairCount("事务维修负责人缺失"));
    }

    @Test
    void createRejectsCompletedTimeNotAfterReceivedTime() {
        LocalDateTime receivedAt = LocalDateTime.of(2026, 8, 21, 14, 0);
        RepairCaseService.RepairCaseRequest request = repairRequest(
                "事务维修完成时间倒置",
                "PERSONAL_DEVICE",
                true,
                true,
                "COMPLETED",
                receivedAt,
                receivedAt.minusMinutes(1),
                adminId,
                "维修事务管理员"
        );

        var exception = assertThrows(com.ca.attendance.common.ApiException.class, () -> repairs.create(request));

        assertTrue(exception.getMessage().contains("完成时间必须晚于受理时间"));
        assertEquals(0, repairCount("事务维修完成时间倒置"));
    }

    @Test
    void agreementEscapesApostrophesAndHtmlMarkup() {
        RepairCaseItem repair = repairs.create(repairRequest("事务维修 O'Brien <script>"));

        String html = new String(repairs.agreement(repair.id()).bytes(), StandardCharsets.UTF_8);

        assertTrue(html.contains("O&#39;Brien &lt;script&gt;"));
        assertFalse(html.contains("O'Brien <script>"));
    }

    private RepairCaseService.RepairCaseRequest repairRequest(String ownerName) {
        return repairRequest(ownerName, "PERSONAL_DEVICE");
    }

    private RepairCaseService.RepairCaseRequest repairRequest(String ownerName, String agreementType) {
        return repairRequest(
                ownerName,
                agreementType,
                true,
                true,
                "REPAIRING",
                LocalDateTime.now(),
                null,
                adminId,
                "维修事务管理员"
        );
    }

    private RepairCaseService.RepairCaseRequest repairRequest(
            String ownerName,
            String agreementType,
            Boolean riskAcknowledged,
            Boolean privacyAcknowledged,
            String status,
            LocalDateTime receivedAt,
            LocalDateTime completedAt,
            Long handlerUserId,
            String handlerName
    ) {
        return new RepairCaseService.RepairCaseRequest(
                agreementType,
                ownerName,
                "13800000000",
                null,
                "笔记本电脑",
                "测试品牌",
                "测试型号",
                null,
                "电源适配器",
                "无法开机",
                null,
                true,
                riskAcknowledged,
                privacyAcknowledged,
                status,
                receivedAt,
                completedAt,
                handlerUserId,
                handlerName,
                null
        );
    }

    private void failAudit(String actionType) {
        dropAuditTrigger();
        jdbc.execute("""
                CREATE TRIGGER fail_repair_audit
                BEFORE INSERT ON operation_logs
                WHEN NEW.action_type = '%s'
                BEGIN
                  SELECT RAISE(ABORT, 'forced audit failure');
                END
                """.formatted(actionType));
    }

    private void dropAuditTrigger() {
        jdbc.execute("DROP TRIGGER IF EXISTS fail_repair_audit");
        jdbc.execute("DROP TRIGGER IF EXISTS ignore_repair_update");
        jdbc.execute("DROP TRIGGER IF EXISTS ignore_repair_purge");
    }

    private int actionCount(String actionType) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM operation_logs WHERE action_type = ?",
                Integer.class,
                actionType
        );
    }

    private int deletedRepairCount(long id) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_cases WHERE id = ? AND deleted_at IS NOT NULL",
                Integer.class,
                id
        );
    }

    private int repairCount(String ownerName) {
        return jdbc.queryForObject(
                "SELECT COUNT(*) FROM repair_cases WHERE owner_name = ?",
                Integer.class,
                ownerName
        );
    }

    private String ownerName(long id) {
        return jdbc.queryForObject("SELECT owner_name FROM repair_cases WHERE id = ?", String.class, id);
    }

    private int todaySequence() {
        List<Integer> values = jdbc.queryForList(
                "SELECT last_value FROM repair_case_sequences WHERE sequence_date = ?",
                Integer.class,
                LocalDate.now().format(CASE_DAY)
        );
        return values.isEmpty() ? 0 : values.getFirst();
    }

    private long requiredId(Long id) {
        if (id == null) {
            throw new IllegalStateException("测试管理员创建失败");
        }
        return id;
    }

    private static Path createStorageRoot() {
        try {
            return Files.createTempDirectory("ca-repair-transaction-test-");
        } catch (IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }
}
