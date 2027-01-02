package com.ca.attendance.auth;

import com.ca.attendance.maintenance.WebOperationGate;
import jakarta.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/** 会话撤销在提交后生效。独占写入期间追加结束事件，避免在令牌锁内访问数据库。 */
@Component
@Profile("web")
public class SessionJournal {
    private final TokenService tokens;
    private final JdbcTemplate db;
    private final WebOperationGate gate;
    private final Clock clock;

    public SessionJournal(TokenService tokens, JdbcTemplate db, WebOperationGate gate, Clock clock) {
        this.tokens = tokens;
        this.db = db;
        this.gate = gate;
        this.clock = clock;
    }

    void flush() {
        try {
            for (var event = tokens.pendingEnd(); event != null; event = tokens.pendingEnd()) {
                db.update("""
                    INSERT INTO operation_logs(operator_user_id,operator_student_no,operator_name,action_type,
                        target_type,target_id,reason,created_at)
                    SELECT operator_user_id,operator_student_no,operator_name,'WEB_LOGOUT','login_session',id,?,?
                    FROM operation_logs WHERE id=? AND action_type='WEB_LOGIN_SUCCESS'
                      AND NOT EXISTS (SELECT 1 FROM operation_logs WHERE target_type='login_session' AND target_id=?)
                    """, event.reason(), LocalDateTime.ofInstant(event.at(),clock.getZone())
                        .format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")), event.loginId(), event.loginId());
                tokens.recorded(event);
            }
        } catch (org.springframework.dao.DataAccessException ex) {
            LoggerFactory.getLogger(SessionJournal.class).warn("会话结束记录待重试");
        }
    }

    @Scheduled(initialDelay = 30000, fixedDelay = 30000)
    public void expire() {
        tokens.activeLogins();
        if (tokens.pendingEnd() == null) return;
        var lock = gate.enter(false);
        try { flush(); } finally { lock.unlock(); }
    }

    @PreDestroy
    void closing() {
        tokens.shutdown();
        flush();
    }
}
