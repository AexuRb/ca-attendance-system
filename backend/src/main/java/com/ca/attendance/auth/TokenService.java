package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class TokenService {
    // Cookie、标签页校验值和管理列表编号各自独立，任何列表都不返回前两项。
    private final Map<String, Session> tokens = new LinkedHashMap<>();
    private final java.util.Queue<End> ended = new java.util.concurrent.ConcurrentLinkedQueue<>();
    record End(long loginId, Instant at, String reason) {}
    private final long tokenHours;
    private final Clock clock;

    public TokenService(long tokenHours) {
        this(tokenHours, Clock.systemUTC());
    }

    @Autowired
    public TokenService(@Value("${app.auth.token-hours:12}") long tokenHours, Clock clock) {
        this.tokenHours = tokenHours;
        this.clock = clock;
    }

    public synchronized String issue(long id, String studentNo, String name, Role role) {
        return issue(id, studentNo, name, role, 0);
    }

    synchronized String issue(long id, String studentNo, String name, Role role, long loginId) {
        Instant now = clock.instant();
        prune(now);
        String token = random();
        var user = new AuthUser(id, studentNo, name, role, now.plus(tokenHours, ChronoUnit.HOURS));
        tokens.put(token, new Session(user, random(), random(), now, now, "", loginId));
        return token;
    }

    synchronized Session bindBrowser(String token, String previous, String agent, WebSecurityPolicy.Rules rules) {
        Session issued = session(token);
        if (!token.equals(previous)) finish(tokens.remove(previous), "同一浏览器重新登录");
        var user = issued.user();
        var limited = new AuthUser(user.id(), user.studentNo(), user.name(), user.role(),
                issued.started().plus(rules.sessionHours(), ChronoUnit.HOURS));
        Session bound = new Session(limited, issued.id(), issued.version(), issued.started(), issued.started(), agent, issued.loginId);
        tokens.put(token, bound);
        List<Session> owned = tokens.values().stream().filter(s -> s.user.id() == issued.user.id()).toList();
        for (int i = 0; i < owned.size() - rules.maxSessions(); i++) revokeId(owned.get(i).id(), "超出登录设备上限");
        return bound;
    }

    public synchronized AuthUser require(String token) {
        return session(token).user();
    }

    synchronized Session session(String token) {
        Session session = tokens.get(token);
        if (session == null || !clock.instant().isBefore(session.user.expiresAt())) {
            finish(tokens.remove(token), "会话到期");
            throw ApiException.unauthorized("登录已过期，请重新登录");
        }
        return session;
    }

    synchronized List<Session> sessions(Long owner) {
        prune(clock.instant());
        return tokens.values().stream()
                .filter(s -> owner == null || s.user.id() == owner)
                .sorted(Comparator.comparing(Session::started).reversed()).toList();
    }

    private void finish(Session s, String reason) {
        if (s == null || s.loginId == 0) return;
        Instant now = clock.instant();
        boolean expired = !now.isBefore(s.user.expiresAt());
        ended.add(new End(s.loginId, expired ? s.user.expiresAt() : now, expired ? "会话到期" : reason));
    }

    private void endMatching(java.util.function.Predicate<Session> predicate, String reason) {
        tokens.values().removeIf(s -> {
            if (!predicate.test(s)) return false;
            finish(s, reason);
            return true;
        });
    }

    synchronized void logout(String token) {
        finish(tokens.remove(token), "主动退出");
    }

    public synchronized void revoke(String token) {
        finish(tokens.remove(token), "账号状态变更");
    }

    synchronized void revokeId(String id) {
        revokeId(id, "强制下线");
    }

    private void revokeId(String id, String reason) {
        endMatching(s -> s.id.equals(id), reason);
    }

    public synchronized void revokeUser(long userId) {
        endMatching(s -> s.user.id() == userId, "账号或密码变更");
    }

    synchronized void securityChanged() {
        endMatching(s -> true, "安全策略变更");
    }

    public synchronized void revokeAll() {
        // 恢复后日志主键可能被复用，禁止把旧库中的会话关联至新库。
        tokens.clear();
        ended.clear();
    }

    synchronized void shutdown() {
        endMatching(s -> true, "服务停止");
    }

    End pendingEnd() { return ended.peek(); }
    void recorded(End event) { ended.remove(event); }

    synchronized java.util.Set<Long> activeLogins() {
        prune(clock.instant());
        return tokens.values().stream().map(Session::loginId).filter(id -> id > 0)
                .collect(java.util.stream.Collectors.toSet());
    }

    synchronized int activeTokenCount() {
        return tokens.size();
    }

    private void prune(Instant now) {
        endMatching(s -> !now.isBefore(s.user.expiresAt()), "会话到期");
    }

    private static String random() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    synchronized void verified(String token) {
        Session s = session(token);
        tokens.put(token, new Session(s.user, s.id, s.version, s.started, clock.instant(), s.agent, s.loginId));
    }

    synchronized boolean recentlyVerified(Session session, int minutes) {
        return clock.instant().isBefore(session.verified.plus(minutes, ChronoUnit.MINUTES));
    }

    public synchronized long onlineUsers() {
        prune(clock.instant());
        return tokens.values().stream().map(s -> s.user.id()).distinct().count();
    }

    record Session(AuthUser user, String id, String version, Instant started, Instant verified, String agent, long loginId) {}
}
