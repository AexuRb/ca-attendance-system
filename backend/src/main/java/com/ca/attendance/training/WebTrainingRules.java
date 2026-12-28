package com.ca.attendance.training;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.user.UserSummary;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Set;

@Service
@Profile("web")
public class WebTrainingRules {
    private final JdbcTemplate jdbc;
    private final TrainingQueryService queries;
    private final OperationLogService logs;

    public WebTrainingRules(JdbcTemplate jdbc, TrainingQueryService queries, OperationLogService logs) {
        this.jdbc = jdbc;
        this.queries = queries;
        this.logs = logs;
    }

    BigDecimal hours(TrainingSessionItem session) {
        BigDecimal configured = jdbc.query("SELECT duration_hours FROM web_training_rules WHERE session_id=?",
                rs -> rs.next() ? rs.getBigDecimal(1) : null, session.id());
        return configured != null ? configured : TrainingService.timeBasedHours(session);
    }

    @Transactional(readOnly = true)
    public Preview preview(long id) {
        var role = AuthContext.current().role();
        if (role != Role.ADMIN && role != Role.PRESIDENT) throw ApiException.forbidden("无权管理培训时长");
        var session = session(id);
        long revision = jdbc.queryForObject("""
                SELECT COALESCE((SELECT revision FROM web_training_rules WHERE session_id=?),0)
                """, Long.class, id);
        // 统计人数只计正时长，覆盖预览必须包含零时长记录。
        long participants = jdbc.queryForObject(
                "SELECT COUNT(*) FROM training_participants WHERE session_id=?", Long.class, id);
        return new Preview(id, revision, participants, hours(session), session.totalDurationHours());
    }

    @Transactional
    public Preview change(long id, Change change) {
        var before = preview(id);
        if (change.durationHours == null || change.durationHours.signum() < 0
                || change.durationHours.compareTo(new BigDecimal("999.99")) > 0) {
            throw ApiException.badRequest("请填写 0 至 999.99 小时的培训时长");
        }
        if (!change.confirmOverwrite || change.revision == null || change.revision != before.revision
                || change.participants == null || change.participants != before.participants) {
            throw ApiException.conflict("请刷新并确认覆盖本场所有参与记录，包括单独调整的时长");
        }
        BigDecimal value = change.durationHours.setScale(2, RoundingMode.HALF_UP);
        int changed = jdbc.update("""
                INSERT INTO web_training_rules(session_id,duration_hours) VALUES(?,?)
                ON CONFLICT(session_id) DO UPDATE SET duration_hours=excluded.duration_hours,revision=revision+1
                WHERE revision=?
                """, id, value, before.revision);
        if (changed != 1) throw ApiException.conflict("培训已变化，请重新确认");
        int count = jdbc.update("""
                UPDATE training_participants SET duration_hours=?,updated_by=?,updated_at=datetime('now','localtime')
                WHERE session_id=?
                """, value, AuthContext.current().id(), id);
        if (count != before.participants) throw ApiException.conflict("名单已变化，请重新确认");
        jdbc.update("UPDATE web_devices SET revision=revision+1 WHERE training_id=?", id);
        var after = preview(id);
        logs.log("TRAINING_DURATION_OVERRIDE", "training_sessions", id, before, after, "统一覆盖全场培训时长");
        return after;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public Registration register(long sessionId, UserSummary member) {
        TrainingSessionItem session = session(sessionId);
        if (!Set.of("PLANNED","COMPLETED").contains(session.status())) throw ApiException.conflict("该场次已停用");
        BigDecimal value = hours(session);
        Long participant = jdbc.query("""
                INSERT INTO training_participants(session_id,user_id,student_no_snapshot,name_snapshot,duration_hours,source)
                SELECT ?,?,?,?,?,'KIOSK' WHERE NOT EXISTS (
                    SELECT 1 FROM training_participants WHERE session_id=? AND user_id=?
                ) ON CONFLICT(session_id,student_no_snapshot) DO NOTHING RETURNING id
                """, rs -> rs.next() ? rs.getLong(1) : null, sessionId, member.id(), member.studentNo(), member.name(),
                value, sessionId, member.id());
        if (participant == null) throw ApiException.conflict("本场培训已登记");
        return new Registration(participant, value);
    }

    private TrainingSessionItem session(long id) {
        return queries.findSession(id).orElseThrow(() -> ApiException.notFound("培训不存在"));
    }

    public StationInfo stationInfo(long id) {
        var item = session(id);
        int count = jdbc.queryForObject("SELECT COUNT(*) FROM training_participants WHERE session_id=?", Integer.class, id);
        return new StationInfo(item.title(), item.trainingDate(), item.startTime(), item.endTime(), hours(item), count);
    }
    public record StationInfo(String title, java.time.LocalDate trainingDate, java.time.LocalTime startTime,
                              java.time.LocalTime endTime, BigDecimal durationHours, int count) {}

    public record Preview(long sessionId, long revision, long participants, BigDecimal durationHours, BigDecimal totalHours) {}
    public record Change(Long revision, Long participants, BigDecimal durationHours, boolean confirmOverwrite) {}
    public record Registration(long participantId, BigDecimal hours) {}
}
