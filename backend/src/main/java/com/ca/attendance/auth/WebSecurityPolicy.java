package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.TransactionCommitActions;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.settings.WebSettingsStore;
import com.ca.attendance.settings.WebSettingsStore.Versioned;
import com.ca.attendance.user.UserRepository;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.time.Instant;
import java.util.Locale;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;

@Profile("web")
@RestController
@RequestMapping("/api/settings/security")
public class WebSecurityPolicy {
    public static final String KEY = "web.security";
    private static final Rules DEFAULT = new Rules(12, 3, 8, 5, 10, 5);
    private final WebSettingsStore store;
    private final TokenService tokens;
    private final LoginAttemptGuard attempts;
    private final UserRepository users;
    private final OperationLogService logs;
    private final JdbcTemplate jdbc;
    private final HttpServletRequest request;

    public WebSecurityPolicy(WebSettingsStore store, TokenService tokens, LoginAttemptGuard attempts,
                             UserRepository users, OperationLogService logs, JdbcTemplate jdbc,
                             HttpServletRequest request) {
        this.request = request;
        this.store = store;
        this.tokens = tokens;
        this.attempts = attempts;
        this.users = users;
        this.logs = logs;
        this.jdbc = jdbc;
    }

    public Rules current() {
        return store.read(KEY, Rules.class, DEFAULT).value();
    }

    @GetMapping
    public Versioned<Rules> settings() {
        WebSettingsStore.requireAdmin();
        return store.read(KEY, Rules.class, DEFAULT);
    }

    @PutMapping
    @Transactional
    public Versioned<Rules> update(@RequestBody Versioned<Rules> body) {
        WebSettingsStore.requireAdmin();
        if (body.value() == null) throw ApiException.badRequest("请填写安全策略");
        var result = store.update(KEY, body.revision(), body.value(), Rules.class, DEFAULT);
        TransactionCommitActions.runAfterCommit(tokens::securityChanged);
        return result;
    }

    public void requireRecentVerification() {
        var session = tokens.session(WebCookies.token(request));
        if (!tokens.recentlyVerified(session, current().verifyMinutes())) {
            throw new ApiException(HttpStatus.PRECONDITION_REQUIRED, "请重新验证当前密码");
        }
    }

    @GetMapping("/locks")
    public List<LockView> locks() {
        WebSettingsStore.requireAdmin();
        var locked = attempts.lockedAccounts();
        if (locked.isEmpty()) return List.of();
        // 未知账号的输入不会进入后台列表。
        return jdbc.query("SELECT id,student_no FROM users", (rs,n) -> new LockView(rs.getLong(1),
                locked.get(rs.getString(2).toLowerCase(Locale.ROOT))))
                .stream().filter(item -> item.until() != null).toList();
    }

    public record LockView(long userId, Instant until) {}

    @GetMapping("/events")
    public List<Map<String,Object>> events(@RequestParam(defaultValue = "50") int limit) {
        WebSettingsStore.requireAdmin();
        return jdbc.queryForList("""
                SELECT id, created_at, action_type, operator_user_id, target_id, target_type
                FROM %s WHERE
                """.formatted(com.ca.attendance.log.AuditKinds.WEB_LOGS) + com.ca.attendance.log.AuditKinds.SECURITY + " ORDER BY id DESC LIMIT ?", Math.clamp(limit, 1, 200));
    }

    @PostMapping("/unlock/{id}")
    @Transactional
    public void unlock(@PathVariable long id) {
        WebSettingsStore.requireAdmin();
        var user = users.findSummaryById(id).orElseThrow(() -> ApiException.notFound("账号不存在"));
        logs.log("UNLOCK_USER", "users", id, null, null, "管理员解除登录限制");
        TransactionCommitActions.runAfterCommit(() -> attempts.unlock(user.studentNo()));
    }

    public record Rules(int sessionHours, int maxSessions, int passwordLength,
                        int maxFailures, int lockMinutes, int verifyMinutes) {
        public Rules {
            if (sessionHours < 1 || sessionHours > 12 || maxSessions < 1 || maxSessions > 10
                    || passwordLength < 8 || passwordLength > 32 || maxFailures < 3 || maxFailures > 10
                    || lockMinutes < 1 || lockMinutes > 60 || verifyMinutes < 1 || verifyMinutes > 15) {
                throw ApiException.badRequest("安全策略超出允许范围");
            }
        }
        public void validatePassword(String password) {
            if (password == null || password.isBlank() || password.codePointCount(0, password.length()) < passwordLength
                    || password.length() > 64 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
                throw ApiException.badRequest("新密码至少 " + passwordLength + " 个字符，最多 64 个字符且不超过 72 字节");
            }
        }
    }
}
