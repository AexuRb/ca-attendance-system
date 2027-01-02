package com.ca.attendance.access;

import com.ca.attendance.auth.AuthService;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Arrays;
import java.util.Set;

@Component
public class RemoteAccessPolicy {
    private static final int MAX_HEADER_LENGTH = 255;
    private static final Set<String> PERSONAL_READ = Set.of(
            "/api/auth/me", "/api/attendance/me", "/api/trainings/me", "/api/settings/credits");
    private static final Set<String> MINISTER_READ = Set.of(
            "/api/attendance", "/api/attendance/page", "/api/repairs",
            "/api/stats/summary", "/api/stats/weekly-detail", "/api/stats/member-detail",
            "/api/stats/dashboard", "/api/stats/export", "/api/schedules",
            "/api/public/schedules/today", "/api/public/schedules/week",
            "/api/public/duty-periods", "/api/public/duty-weekdays");
    private final int remotePort;

    private boolean web;
    private boolean trustedLocalProxy;

    @org.springframework.beans.factory.annotation.Autowired
    void detectWebProfile(org.springframework.core.env.Environment env) {
        web = env.matchesProfiles("web");
        trustedLocalProxy = web && env.getProperty("app.web.trust-local-proxy", Boolean.class, false);
    }

    public RemoteAccessPolicy(@Value("${app.remote.port:8081}") int remotePort) {
        this.remotePort = remotePort;
    }

    public boolean isRemote(HttpServletRequest request) {
        return web || remotePort > 0 && request.getLocalPort() == remotePort;
    }

    public boolean roleAllowed(Role role) {
        return RolePermissionPolicy.allows(role, RolePermissionPolicy.Permission.REMOTE_ADMIN);
    }

    /** The request connector determines access, including tokens issued at the local entry. */
    public void requireOperationAllowed(HttpServletRequest request, Role role) {
        if (!isRemote(request) || role == Role.PRESIDENT || role == Role.ADMIN) return;
        String path = request.getRequestURI();
        String method = request.getMethod();
        if ("GET".equals(method) || "HEAD".equals(method)) {
            if (PERSONAL_READ.contains(path)) return;
            if (role == Role.MINISTER && (MINISTER_READ.contains(path)
                    || path.matches("/api/repairs/[0-9]+/agreement"))) return;
        }
        if (("PUT".equals(method) && path.equals("/api/me/profile"))
                || ("POST".equals(method) && (path.equals("/api/auth/change-password")
                || path.equals("/api/auth/logout")))) return;
        throw ApiException.forbidden(role == Role.MINISTER
                ? "远程部长无权执行此操作" : "当前账号无权访问此功能");
    }

    public AuthService.LoginContext loginContext(HttpServletRequest request) {
        boolean remote = isRemote(request);
        return new AuthService.LoginContext(
                remote,
                remote ? remoteClientAddress(request) : "127.0.0.1",
                limited(request.getHeader("User-Agent")), web
        );
    }

    public AccessContext context(HttpServletRequest request) {
        boolean remote = isRemote(request);
        if (web) return new AccessContext("WEB", false, Arrays.stream(Role.values()).map(Role::name).toList());
        return new AccessContext(
                remote ? "REMOTE_ADMIN" : "LOCAL",
                !remote,
                remote ? Arrays.stream(Role.values()).filter(this::roleAllowed).map(Role::name).toList() : List.of()
        );
    }

    private String remoteClientAddress(HttpServletRequest request) {
        String peer = limited(request.getRemoteAddr());
        if (!trustedLocalProxy || !"127.0.0.1".equals(peer)) return peer;
        // 只在明确启用且代理覆盖此头时使用。拒绝地址列表、主机名和带作用域的地址。
        var values = request.getHeaders("X-Real-IP");
        String ip = values.hasMoreElements() ? values.nextElement() : "";
        if (values.hasMoreElements() || ip.length() > 45) throw ApiException.badRequest("反向代理来源地址无效");
        if (ip.matches("[0-9]{1,3}(?:[.][0-9]{1,3}){3}")) {
            String[] parts = ip.split("[.]");
            for (int i = 0; i < parts.length; i++) {
                int number = Integer.parseInt(parts[i]);
                if (number > 255) throw ApiException.badRequest("反向代理来源地址无效");
                parts[i] = Integer.toString(number);
            }
            return String.join(".", parts);
        }
        if (ip.contains(":") && ip.matches("[0-9a-fA-F:.]+")) {
            try {
                return java.net.InetAddress.getByName(ip).getHostAddress();
            } catch (java.net.UnknownHostException invalid) {
                // 代理启用后不回退到可被客户端伪造的其他头。
            }
        }
        throw ApiException.badRequest("反向代理来源地址无效");
    }

    private String limited(String value) {
        if (value == null || value.isBlank()) {
            return "unknown";
        }
        String clean = value.replace("\r", "").replace("\n", "").trim();
        return clean.substring(0, Math.min(clean.length(), MAX_HEADER_LENGTH));
    }

    public record AccessContext(String mode, boolean kioskAvailable, List<String> allowedRemoteRoles) {
    }
}
