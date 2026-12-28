package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.user.UserRepository;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Map;

@Service
public class AuthenticationEventService {
    private final JdbcTemplate jdbc;
    private final OperationLogService logs;

    public AuthenticationEventService(JdbcTemplate jdbc, OperationLogService logs) {
        this.jdbc = jdbc;
        this.logs = logs;
    }

    @Transactional
    public long recordSuccess(UserRepository.UserLoginRow user,
                              String attemptedAccount,
                              AuthService.LoginContext context) {
        int updated = jdbc.update(
                """
                UPDATE users SET last_login_at = ?
                WHERE id = ? AND student_no = ? AND password_hash = ? AND role = ? AND status = 'ACTIVE'
                """, LocalDateTime.now(), user.id(), user.studentNo(), user.passwordHash(), user.role().name()
        );
        if (updated != 1) {
            throw ApiException.unauthorized("账号状态已经变化，请重新登录");
        }
        if (context.web()) {
            return logs.logWebAuthentication("WEB_LOGIN_SUCCESS", user, attemptedAccount,
                    context.clientAddress(), context.userAgent(), "登录成功");
        }
        logs.logAuthentication(
                OperationLogService.AuthenticationOutcome.SUCCESS,
                context.remote(),
                user,
                attemptedAccount,
                context.clientAddress(),
                context.userAgent(),
                context.remote() ? "远程后台登录成功" : "本机后台登录成功"
        );
        return 0;
    }

    @Transactional
    public void recordVerificationFailure(UserRepository.UserLoginRow user, AuthService.LoginContext context, boolean limited) {
        logs.logWebAuthentication(limited ? "VERIFY_LOCKED" : "VERIFY_FAILURE", user, user.studentNo(),
                context.clientAddress(), context.userAgent(), limited ? "身份确认失败，触发访问限制" : "身份确认失败");
    }

    @Transactional
    public void recordFailure(UserRepository.UserLoginRow user,
                              String attemptedAccount,
                              AuthService.LoginContext context,
                              String reason,
                              boolean lockedNow) {
        if (context.web()) {
            logs.logWebAuthentication(lockedNow ? "WEB_LOGIN_LOCKED" : "WEB_LOGIN_FAILURE", user, attemptedAccount,
                    context.clientAddress(), context.userAgent(), reason);
            return;
        }
        logs.logAuthentication(
                lockedNow
                        ? OperationLogService.AuthenticationOutcome.LOCKED
                        : OperationLogService.AuthenticationOutcome.FAILURE,
                context.remote(),
                user,
                attemptedAccount,
                context.clientAddress(),
                context.userAgent(),
                reason
        );
    }

    @Transactional
    public void recordPasswordChange(UserRepository.UserLoginRow user) {
        logs.log(
                "CHANGE_PASSWORD",
                "users",
                user.id(),
                Map.of("mustChangePassword", user.mustChangePassword()),
                Map.of("mustChangePassword", false),
                "修改登录密码"
        );
    }
}
