package com.ca.attendance.settings;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.JdbcWriteChecks;
import com.ca.attendance.common.Role;
import com.ca.attendance.log.OperationLogService;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/** 固定键由各模块定义，无通用配置读写 API。 */
@Component
@Profile("web")
public class WebSettingsStore {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final OperationLogService logs;

    public WebSettingsStore(JdbcTemplate jdbc, ObjectMapper json, OperationLogService logs) {
        this.jdbc = jdbc;
        this.json = json;
        this.logs = logs;
    }

    public <T> Versioned<T> read(String key, Class<T> type, T fallback) {
        return jdbc.query("SELECT setting_value FROM app_settings WHERE setting_key=?", (rs,n) -> {
            var stored = json.readTree(rs.getString(1));
            return new Versioned<>(stored.get("revision").asString(), json.treeToValue(stored.get("value"),type));
        }, key).stream().findFirst().orElse(new Versioned<>("0", fallback));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> Versioned<T> update(String key, String revision, T value, Class<T> type, T fallback) {
        var before = read(key, type, fallback);
        if (!before.revision.equals(revision)) throw ApiException.conflict("配置已变化，请刷新后核对");
        var saved = new Versioned<>(UUID.randomUUID().toString(), value);
        JdbcWriteChecks.requireOne(jdbc.update("""
                INSERT INTO app_settings(setting_key,setting_value,updated_by) VALUES(?,?,?)
                ON CONFLICT(setting_key) DO UPDATE SET setting_value=excluded.setting_value,
                  updated_by=excluded.updated_by, updated_at=datetime('now','localtime')
                WHERE json_extract(setting_value,'$.revision')=?
                """, key, json.writeValueAsString(saved), AuthContext.current().id(), revision), "配置已变化");
        // 只对明确可审计的设置保留内容，品牌图片、模板及维修表单仅记版本。
        boolean includeValues = key.equals("web.security") || key.equals("web.maintenance") || key.equals("web.calendar");
        logs.log("UPDATE_WEB_SETTING","app_settings",null, includeValues ? before.value : before.revision,
                includeValues ? saved.value : saved.revision, key);
        return saved;
    }

    public static void requireAdmin() {
        if (AuthContext.current().role() != Role.ADMIN) throw ApiException.forbidden("仅管理员可操作");
    }

    public record Versioned<T>(String revision, T value) {}
}
