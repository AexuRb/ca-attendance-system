package com.ca.attendance.common;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** 基于读取快照计算版本。秒级时间戳不能识别同一秒内的多次修改。 */
@Profile("web")
@Component
public class WebRevisions {
    // 独立序列化器不安装下方的混入，避免计算版本时再次调用 revision()。
    private static final JsonMapper SNAPSHOT = JsonMapper.builder().build();
    private final HttpServletRequest request;
    private final WebReceipts receipts;

    public WebRevisions(HttpServletRequest request, WebReceipts receipts) {
        this.request = request;
        this.receipts = receipts;
    }

    public interface Row {
        default String revision() { return fingerprint(this); }
    }

    private interface WithRevision {
        @JsonProperty(value = "revision", access = JsonProperty.Access.READ_ONLY)
        String revision();
    }

    @Bean
    static SimpleModule rowVersions() {
        var module = new SimpleModule("WebRowVersions");
        module.setMixInAnnotation(Row.class, WithRevision.class);
        return module;
    }

    public static String fingerprint(Object snapshot) {
        try {
            var bytes = SNAPSHOT.writeValueAsBytes(snapshot);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public void check(Row row) {
        require(row.revision(), request.getHeader("X-Record-Version"));
    }

    public void require(String current, String expected) {
        if (!current.equals(expected)) throw ApiException.conflict("记录已变化或未提供版本，请刷新核对后重新提交");
    }

    public <T> T createOnce(String scope, Object input, Class<T> type, java.util.function.Supplier<T> create) {
        return receipts.once(scope, request.getHeader("Idempotency-Key"), input, type, create);
    }
}
