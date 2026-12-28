package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.maintenance.WebMaintenance;
import com.ca.attendance.maintenance.WebOperationGate;
import com.ca.attendance.settings.WebSettingsStore;
import com.ca.attendance.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.web.servlet.AsyncHandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.net.URI;
import java.util.Set;
import java.util.concurrent.locks.Lock;


/** Web 版不继承回环地址、旧端口或 Bearer 令牌的信任。 */
@Configuration(proxyBeanMethods = false)
@Profile("web")
public class WebAccess implements WebMvcConfigurer, AsyncHandlerInterceptor {
    private static final Set<String> OPEN = Set.of("/api/auth/login", "/api/access/context",
            "/api/public/maintenance", "/api/public/appearance", "/api/public/brand", "/api/public/announcements", "/api/health", "/api/kiosk/pair", "/api/kiosk/challenge", "/api/kiosk/execute");
    private static final Set<String> FIRST_LOGIN = Set.of("/api/auth/session", "/api/auth/logout",
            "/api/auth/change-password");
    private static final Set<String> PERSONAL = Set.of("/api/auth/verify", "/api/auth/me", "/api/auth/sessions",
            "/api/auth/sessions/{id}", "/api/auth/history", "/api/me/profile", "/api/attendance/me",
            "/api/trainings/me", "/api/settings/credits", "/api/announcements", "/api/me/modules", "/api/me/workspace", "/api/me/home", "/api/me/preferences",
            "/api/auth/login-history", "/api/settings/date-ranges", "/api/settings/about");
    private static final String HELD = WebAccess.class.getName() + ".held";
    private final SessionJournal journal;
    private final TokenService tokens;
    private final UserRepository users;
    private final String origin;
    private final WebSecurityPolicy security;
    private final WebOperationGate gate;
    private final WebMaintenance maintenance;
    private static final String RESTORE = "/api/maintenance/backups/restore";

    public WebAccess(TokenService tokens, UserRepository users, WebSecurityPolicy security,
                     WebOperationGate gate, WebMaintenance maintenance, SessionJournal journal, @Value("${app.web.origin}") String origin) {
        this.journal = journal;
        this.gate = gate;
        this.maintenance = maintenance;
        this.security = security;
        this.tokens = tokens;
        this.users = users;
        this.origin = validateOrigin(origin);
    }

    public static String validateOrigin(String origin) {
        URI uri = URI.create(origin);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || !origin.equals("https://" + uri.getRawAuthority())) {
            throw new IllegalArgumentException("APP_WEB_ORIGIN 必须是无路径的 HTTPS 站点地址");
        }
        return origin;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        response.setHeader("Cache-Control", "no-store");
        String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        boolean read = "GET".equals(request.getMethod()) || "HEAD".equals(request.getMethod());
        String source = request.getHeader("Origin");
        if ((!read || source != null) && !origin.equals(source)) {
            throw ApiException.forbidden("请求来源不匹配");
        }
        if (path.startsWith("/api/setup/") || path.startsWith("/api/desktop/")
                || (path.startsWith("/api/public/") && !OPEN.contains(path))) {
            throw ApiException.forbidden("Web 版未开放此入口");
        }
        // 单进程下从身份复核至写入提交互斥。写请求排队后再查会话，恢复前等待在途请求退出。
        Lock lock = gate.enter(read);
        request.setAttribute(HELD, lock);
        try {
            if (!OPEN.contains(path)) authenticate(request, path);
            if (!read && !path.startsWith("/api/auth/") && !path.equals("/api/settings/maintenance")
                    && !path.startsWith("/api/maintenance/backups") && !path.startsWith("/api/maintenance/updates")) {
                var notice = maintenance.notice();
                if (notice.enabled()) throw WebOperationGate.unavailable(notice.message());
            }
            if (RESTORE.equals(path) && "POST".equals(request.getMethod())) {
                WebSettingsStore.requireAdmin();
                gate.restoring(true);
                request.setAttribute(RESTORE, true);
            }
            return true;
        } catch (RuntimeException | Error ex) {
            release(request);
            throw ex;
        }
    }

    private void authenticate(HttpServletRequest request, String path) {
        String token = WebCookies.token(request);
        TokenService.Session session = tokens.session(token);
        if (!path.equals("/api/auth/session") && !session.version().equals(request.getHeader(WebCookies.VERSION))) {
            throw ApiException.forbidden("登录已切换，请重新加载页面");
        }
        var issued = session.user();
        var user = users.findSummaryById(issued.id()).orElse(null);
        if (user == null || !"ACTIVE".equals(user.status()) || issued.role() != user.role()
                || !issued.studentNo().equals(user.studentNo())) {
            tokens.revoke(token);
            throw ApiException.unauthorized("账号状态已变化，请重新登录");
        }
        if (user.mustChangePassword() && !FIRST_LOGIN.contains(path)) {
            throw ApiException.forbidden("请先修改初始密码");
        }
        if (user.role() == Role.MEMBER && !PERSONAL.contains(path) && !FIRST_LOGIN.contains(path)) {
            throw ApiException.forbidden("无权访问此功能");
        }
        boolean updates = path.startsWith("/api/maintenance/updates");
        if (user.role() != Role.ADMIN && (updates || path.equals("/api/maintenance/backups/{filename}")
                || path.equals("/api/users/{id}/reset-password"))) {
            throw ApiException.forbidden("仅管理员可操作");
        }
        if (user.role() == Role.MINISTER && (path.equals("/api/schedules")
                || path.equals("/api/settings/calendar") || path.equals("/api/settings/brand")
                || path.equals("/api/settings/duty-periods") || path.equals("/api/settings/weekdays"))) {
            throw ApiException.forbidden("无权访问此管理入口");
        }
        boolean sensitive = path.equals("/api/maintenance/updates/install")
                || path.equals("/api/maintenance/updates/rollback")
                || path.equals("/api/maintenance/backups/{filename}")
                || path.startsWith("/api/maintenance/backups/restore")
                || path.equals("/api/users/{id}/reset-password")
                || path.equals("/api/repairs/{id}/purge")
                || path.equals("/api/logs/export") || path.equals("/api/logs/export-filtered")
                || ("DELETE".equals(request.getMethod()) && path.equals("/api/users/{id}"))
                || (!request.getMethod().equals("GET") && (path.startsWith("/api/settings/security")
                    || path.startsWith("/api/settings/maintenance") || path.equals("/api/devices/limit")));
        if (sensitive) security.requireRecentVerification();
        AuthContext.set(new AuthUser(user.id(), user.studentNo(), user.name(), user.role(), issued.expiresAt()));
    }

    @Override
    public void afterCompletion(HttpServletRequest req, HttpServletResponse res, Object handler, Exception ex) {
        release(req);
    }

    @Override
    public void afterConcurrentHandlingStarted(HttpServletRequest req, HttpServletResponse res, Object handler) {
        release(req);
    }

    void release(HttpServletRequest request) {
        AuthContext.clear();
        if (request.getAttribute(HELD) instanceof Lock held) {
            request.removeAttribute(HELD);
            if (Boolean.TRUE.equals(request.getAttribute(RESTORE))) gate.restoring(false);
            try {
                if (!"GET".equals(request.getMethod()) && !"HEAD".equals(request.getMethod())) journal.flush();
            } finally {
                held.unlock();
            }
        }
    }
}
