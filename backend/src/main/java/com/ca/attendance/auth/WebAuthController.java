package com.ca.attendance.auth;

import com.ca.attendance.access.RemoteAccessPolicy;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.common.TransactionCommitActions;
import com.ca.attendance.log.AuditKinds;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.user.UserSummary;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;

@RestController
@Profile("web")
@RequestMapping("/api/auth")
public class WebAuthController {
    private final AuthService auth;
    private final TokenService tokens;
    private final RemoteAccessPolicy access;
    private final JdbcTemplate jdbc;
    private final OperationLogService logs;

    private final WebSecurityPolicy security;
    private final LoginAttemptGuard attempts;

    public WebAuthController(AuthService auth, TokenService tokens, RemoteAccessPolicy access,
                             JdbcTemplate jdbc, OperationLogService logs,
                             WebSecurityPolicy security, LoginAttemptGuard attempts) {
        this.security = security;
        this.attempts = attempts;
        this.auth = auth;
        this.tokens = tokens;
        this.access = access;
        this.jdbc = jdbc;
        this.logs = logs;
    }

    @PostMapping("/login")
    public Identity login(@Valid @RequestBody AuthController.LoginRequest input,
                          HttpServletRequest request, HttpServletResponse response) {
        String old = WebCookies.token(request);
        var context = access.loginContext(request);
        var rules = security.current();
        attempts.configure(rules);
        var result = auth.login(input.studentNo(), input.password(), context);
        var session = tokens.bindBrowser(result.token(), old, context.userAgent(), rules);
        WebCookies.issue(response, result.token());
        return identity(session, result.mustChangePassword(), rules.passwordLength());
    }

    @GetMapping("/session")
    public Identity session(HttpServletRequest request) {
        return identity(tokens.session(WebCookies.token(request)), auth.me().mustChangePassword(), security.current().passwordLength());
    }

    private Identity identity(TokenService.Session session, boolean mustChange, int minimum) {
        AuthUser user = session.user();
        return new Identity(user.id(), user.role(), mustChange, session.version(), user.expiresAt(), minimum);
    }

    @GetMapping("/me")
    public UserSummary me() {
        return auth.me();
    }

    @PostMapping("/logout")
    public void logout(HttpServletRequest request) {
        // 仅撤销请求绑定的旧会话，不下发可能在换号后抵达的删除 Cookie 响应头。
        tokens.logout(WebCookies.token(request));
    }

    @PostMapping("/change-password")
    public void changePassword(@Valid @RequestBody AuthController.ChangePasswordRequest input,
                               HttpServletRequest request) {
        var rules = security.current();
        rules.validatePassword(input.newPassword());
        attempts.configure(rules);
        auth.verifyCurrent(input.oldPassword(), access.loginContext(request));
        if (input.oldPassword().equals(input.newPassword())) throw ApiException.badRequest("新密码不能与原密码相同");
        auth.changePassword(input.oldPassword(), input.newPassword());
    }

    @PostMapping("/verify")
    public void verify(@Valid @RequestBody Verification input, HttpServletRequest request) {
        attempts.configure(security.current());
        auth.verifyCurrent(input.password(), access.loginContext(request));
        String token = WebCookies.token(request);
        logs.log("VERIFY_PASSWORD", "users", AuthContext.current().id(), null, null, "敏感操作身份确认");
        tokens.verified(token);
    }

    public record Verification(@jakarta.validation.constraints.NotBlank
                               @jakarta.validation.constraints.Size(max=128) String password) {}

    @GetMapping("/sessions")
    public List<SessionView> sessions(@RequestParam(defaultValue = "false") boolean all, HttpServletRequest request) {
        var user = AuthContext.current();
        if (all && user.role() != Role.ADMIN) throw ApiException.forbidden("仅管理员可查看全部会话");
        var current = tokens.session(WebCookies.token(request));
        return tokens.sessions(all ? null : user.id()).stream()
                .map(s -> new SessionView(s.id(), s.user().id(), s.user().name(), WebAudit.deviceLabel(s.agent()), s.started(),
                        s.user().expiresAt(), s.id().equals(current.id()))).toList();
    }

    @Transactional
    @DeleteMapping("/sessions/{id}")
    public void revoke(@PathVariable String id) {
        var user = AuthContext.current();
        var target = tokens.sessions(user.role() == Role.ADMIN ? null : user.id()).stream()
                .filter(s -> s.id().equals(id)).findFirst().orElseThrow(() -> ApiException.notFound("会话不存在"));
        logs.log("REVOKE_SESSION", "users", target.user().id(), null, null, "撤销登录会话");
        TransactionCommitActions.runAfterCommit(() -> tokens.revokeId(id));
    }

    @GetMapping("/history")
    public List<Map<String, Object>> history(@RequestParam(required = false) Long userId,
                                              @RequestParam(defaultValue = "50") int limit) {
        var user = AuthContext.current();
        if (userId != null && userId != user.id() && user.role() != Role.ADMIN) {
            throw ApiException.forbidden("仅管理员可查看其他账号的登录历史");
        }
        return jdbc.queryForList("""
                SELECT action_type, created_at, user_agent FROM %s
                WHERE login_event AND target_type='authentication' AND target_id=? AND operator_student_no=(
                  SELECT student_no FROM users WHERE id=?)
                ORDER BY created_at DESC, id DESC LIMIT ?
                """.formatted(AuditKinds.WEB_LOGS), userId == null ? user.id() : userId, userId == null ? user.id() : userId,
                Math.clamp(limit, 1, 100));
    }

    public record Identity(long id, Role role, boolean mustChangePassword, String sessionVersion, Instant expiresAt,
                           int minimumPasswordLength) {}
    public record SessionView(String id, long userId, String name, String agent, Instant started,
                              Instant expiresAt, boolean current) {}
}
