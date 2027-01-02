package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

@Component
public class LoginAttemptGuard {
    static final int REMOTE_MAX_FAILURES = 5;
    static final int REMOTE_GLOBAL_MAX_FAILURES = 30;

    private static final Policy REMOTE_POLICY = new Policy(
            REMOTE_MAX_FAILURES,
            Duration.ofMinutes(15),
            Duration.ofMinutes(10),
            "远程登录尝试次数过多，请 10 分钟后再试"
    );
    private static final Policy REMOTE_GLOBAL_POLICY = new Policy(
            REMOTE_GLOBAL_MAX_FAILURES,
            Duration.ofMinutes(15),
            Duration.ofMinutes(10),
            "远程登录失败次数过多，请 10 分钟后再试"
    );
    private static final String REMOTE_GLOBAL_KEY = "REMOTE|*";
    private static final int MAX_TRACKED_KEYS = 2048;

    private final Map<String, AttemptState> attempts = new HashMap<>();
    private final Clock clock;
    private static final Policy SOURCE_POLICY = new Policy(15, Duration.ofMinutes(1),
            Duration.ofSeconds(15), "此来源短时间内失败次数过多，请稍后重试");
    private boolean web;
    private Policy accountPolicy = REMOTE_POLICY;
    private Policy globalPolicy = REMOTE_GLOBAL_POLICY;

    // Web 登录、确认身份和修改密码均在同一写入门内执行。
    synchronized void configure(WebSecurityPolicy.Rules rules) {
        web = true;
        globalPolicy = new Policy(30, Duration.ofMinutes(1), Duration.ofSeconds(10),
                "短时间内失败次数过多，请稍后再试");
        accountPolicy = new Policy(rules.maxFailures(), Duration.ofMinutes(15),
                Duration.ofMinutes(rules.lockMinutes()), "尝试次数过多，请稍后重试或联系管理员");
    }

    synchronized Map<String, Instant> lockedAccounts() {
        var result = new HashMap<String, Instant>();
        var now = clock.instant();
        attempts.forEach((k, v) -> {
            if (k.startsWith("ACCOUNT|") && v.blockedUntil() != null && v.blockedUntil().isAfter(now)) {
                result.put(k.substring("ACCOUNT|".length()), v.blockedUntil());
            }
        });
        return Map.copyOf(result);
    }

    synchronized void unlock(String account) {
        attempts.remove(key(account));
    }

    @Autowired
    public LoginAttemptGuard() {
        this(Clock.systemUTC());
    }

    LoginAttemptGuard(Clock clock) {
        this.clock = clock;
    }

    public synchronized void requireAllowed(String account, AuthService.LoginContext context) {
        if (!context.remote()) {
            return;
        }
        Instant now = clock.instant();
        requireAllowed(REMOTE_GLOBAL_KEY, globalPolicy, now);
        if (separateSource(context)) requireAllowed("SOURCE|" + context.clientAddress(), SOURCE_POLICY, now);
        requireAllowed(key(account), accountPolicy, now);
    }

    private void requireAllowed(String key, Policy policy, Instant now) {
        AttemptState state = attempts.get(key);
        if (state == null) {
            return;
        }

        if (state.blockedUntil() != null) {
            if (state.blockedUntil().isAfter(now)) {
                throw ApiException.tooManyRequests(policy.blockedMessage());
            }
            attempts.remove(key);
            return;
        }
        if (!state.lastAttempt().plus(state.window()).isAfter(now)) {
            attempts.remove(key);
        }
    }

    public synchronized FailureResult recordFailure(String account, AuthService.LoginContext context) {
        if (!context.remote()) {
            return new FailureResult(0, false, null);
        }
        Instant now = clock.instant();
        FailureResult accountFailure = recordFailure(key(account), accountPolicy, now);
        FailureResult globalFailure = recordFailure(REMOTE_GLOBAL_KEY, globalPolicy, now);
        FailureResult sourceFailure = separateSource(context)
                ? recordFailure("SOURCE|" + context.clientAddress(), SOURCE_POLICY, now)
                : new FailureResult(0, false, null);
        cleanup(now);
        return new FailureResult(
                accountFailure.failures(),
                accountFailure.lockedNow() || globalFailure.lockedNow() || sourceFailure.lockedNow(),
                latest(accountFailure.blockedUntil(), latest(globalFailure.blockedUntil(), sourceFailure.blockedUntil()))
        );
    }

    private FailureResult recordFailure(String key, Policy policy, Instant now) {
        AttemptState previous = attempts.get(key);
        boolean previousExpired = previous == null || expired(previous, now);
        int failures = previousExpired ? 1 : previous.failures() + 1;
        boolean lockedNow = failures == policy.maxFailures();
        Instant blockedUntil = failures >= policy.maxFailures() ? now.plus(policy.blockDuration()) : null;
        attempts.put(key, new AttemptState(failures, now, blockedUntil, policy.attemptWindow()));
        return new FailureResult(failures, lockedNow, blockedUntil);
    }

    public synchronized void recordSuccess(String account, AuthService.LoginContext context) {
        attempts.remove(key(account));
    }

    private boolean separateSource(AuthService.LoginContext context) {
        return web && !"127.0.0.1".equals(context.clientAddress());
    }

    private String key(String account) {
        String normalizedAccount = account == null ? "" : account.trim().toLowerCase(Locale.ROOT);
        return "ACCOUNT|" + normalizedAccount;
    }

    private Instant latest(Instant left, Instant right) {
        if (left == null) {
            return right;
        }
        if (right == null) {
            return left;
        }
        return left.isAfter(right) ? left : right;
    }

    private void cleanup(Instant now) {
        if (attempts.size() <= MAX_TRACKED_KEYS) {
            return;
        }
        attempts.entrySet().removeIf(entry -> expired(entry.getValue(), now));
        while (attempts.size() > MAX_TRACKED_KEYS) {
            String oldest = attempts.entrySet().stream()
                    .min(Map.Entry.comparingByValue((left, right) -> left.lastAttempt().compareTo(right.lastAttempt())))
                    .map(Map.Entry::getKey)
                    .orElse(null);
            if (oldest == null) {
                return;
            }
            attempts.remove(oldest);
        }
    }

    private boolean expired(AttemptState state, Instant now) {
        if (state.blockedUntil() != null) {
            return !state.blockedUntil().isAfter(now);
        }
        return !state.lastAttempt().plus(state.window()).isAfter(now);
    }

    public record FailureResult(int failures, boolean lockedNow, Instant blockedUntil) {
    }

    private record Policy(int maxFailures, Duration attemptWindow, Duration blockDuration, String blockedMessage) {
    }

    private record AttemptState(int failures, Instant lastAttempt, Instant blockedUntil, Duration window) {
    }
}
