package com.ca.attendance.repair;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.log.OperationLogService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class RepairCreationReceiptTest {
    @Test
    void committedReceiptReplaysOnlyForTheOriginalPayload() throws Exception {
        var jdbc = mock(JdbcTemplate.class);
        var cases = mock(RepairCaseQueryService.class);
        var logs = mock(OperationLogService.class);
        var service = new RepairCaseService(jdbc, logs, null, null, cases, null, null);
        var original = request("原始维修");
        String key = "test-repair-creation-key";
        String caseNo = "JXWX20261123-0001";
        var existing = mock(RepairCaseItem.class);
        var row = mock(ResultSet.class);
        String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(new ObjectMapper().writeValueAsBytes(original)));
        when(row.next()).thenReturn(true);
        when(row.getString("request_hash")).thenReturn(hash);
        when(row.getLong("case_id")).thenReturn(10L);
        when(row.getString("case_no")).thenReturn(caseNo);
        when(existing.caseNo()).thenReturn(caseNo);
        when(cases.findCase(10L)).thenReturn(Optional.of(existing));
        when(jdbc.query(contains("FROM repair_creation_receipts"), any(ResultSetExtractor.class),
                eq("fixture-admin"), eq(key))).thenAnswer(call ->
                ((ResultSetExtractor<?>) call.getArgument(1)).extractData(row));
        AuthContext.set(new AuthUser(1, "fixture-admin", "测试操作员", Role.ADMIN, Instant.now().plusSeconds(600)));

        try {
            assertThat(service.create(original, key)).isSameAs(existing);
            assertThatThrownBy(() -> service.create(request("修改后的维修"), key))
                    .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.status()).isEqualTo(HttpStatus.CONFLICT));
            verifyNoInteractions(logs);
        } finally {
            AuthContext.clear();
        }
    }

    private RepairCaseService.RepairCaseRequest request(String owner) {
        return new RepairCaseService.RepairCaseRequest(
                "REPAIR", owner, null, null, "电脑", null, null, null, null, "无显示", null,
                false, false, false, "REPAIRING", LocalDateTime.of(2026, 11, 23, 10, 0), null, 1L, "测试操作员", null
        );
    }
}
