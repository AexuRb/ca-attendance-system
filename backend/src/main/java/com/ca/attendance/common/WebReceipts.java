package com.ca.attendance.common;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.function.Supplier;

@Service
@Profile("web")
public class WebReceipts {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final Clock clock;

    public WebReceipts(JdbcTemplate jdbc, ObjectMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** 调用者先检查当前身份和权限。回执与业务共享同一写事务，入参需有稳定的字段顺序。 */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T once(String scope, String requestId, Object input, Class<T> type, Supplier<T> submit) {
        if (requestId == null || !requestId.matches("[a-zA-Z0-9_-]{8,80}")) {
            throw ApiException.badRequest("提交编号无效");
        }
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper.writeValueAsBytes(input)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
        jdbc.update("DELETE FROM web_receipts WHERE created_at<?", clock.millis() - Duration.ofDays(30).toMillis());
        var existing = jdbc.query("""
                SELECT fingerprint,result FROM web_receipts WHERE scope=? AND request_id=?
                """, (rs, n) -> {
            if (!hash.equals(rs.getString(1))) throw ApiException.conflict("提交编号已用于其他操作");
            return mapper.readValue(rs.getString(2), type);
        }, scope, requestId);
        if (!existing.isEmpty()) return existing.getFirst();
        T result = submit.get();
        JdbcWriteChecks.requireOne(jdbc.update("""
                INSERT INTO web_receipts(scope,request_id,fingerprint,result,created_at) VALUES (?,?,?,?,?)
                """, scope, requestId, hash, mapper.writeValueAsString(result), clock.millis()), "提交回执未保存");
        return result;
    }
}
