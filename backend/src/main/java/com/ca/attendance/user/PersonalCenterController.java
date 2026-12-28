package com.ca.attendance.user;

import com.ca.attendance.settings.ReportingPeriod;
import com.ca.attendance.settings.AcademicCalendar;
import org.springframework.beans.factory.annotation.Autowired;
import com.ca.attendance.announcement.AnnouncementService;
import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthService;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.settings.AppearanceService;
import com.ca.attendance.settings.AppearanceService.Appearance;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;

@Profile("web")
@RestController
@RequestMapping("/api/me")
public class PersonalCenterController {
    @Autowired(required = false)
    private AcademicCalendar calendar;

    private final JdbcTemplate jdbc;
    private final AuthService auth;
    private final AnnouncementService announcements;
    private final AppearanceService appearance;
    private final OperationLogService logs;
    private final Clock clock;

    public PersonalCenterController(JdbcTemplate jdbc, AuthService auth, AnnouncementService announcements,
                                    AppearanceService appearance, OperationLogService logs, Clock clock) {
        this.jdbc = jdbc;
        this.auth = auth;
        this.announcements = announcements;
        this.appearance = appearance;
        this.logs = logs;
        this.clock = clock;
    }

    @GetMapping("/home")
    @Transactional(readOnly = true)
    public Home home(@ModelAttribute ReportingPeriod period) {
        var dates = period.resolve(calendar, false);
        LocalDate from = dates.from();
        LocalDate to = dates.to();
        long user = AuthContext.current().id();
        LocalDate end = to == null ? LocalDate.now(clock) : to;
        LocalDate start = from == null ? end.withDayOfYear(1) : from;
        if (start.isAfter(end)) throw ApiException.badRequest("开始日期不能晚于结束日期");
        BigDecimal duty = jdbc.queryForObject("""
                SELECT COALESCE(SUM(valid_hours),0) FROM attendance_records
                WHERE user_id=? AND effective_status='VALID' AND duty_date BETWEEN ? AND ?
                """, BigDecimal.class, user, start.toString(), end.toString());
        BigDecimal training = jdbc.queryForObject("""
                SELECT COALESCE(SUM(p.duration_hours),0) FROM training_participants p
                JOIN training_sessions s ON s.id=p.session_id
                WHERE p.user_id=? AND s.status<>'ARCHIVED' AND p.duration_hours>0 AND s.training_date BETWEEN ? AND ?
                """, BigDecimal.class, user, start.toString(), end.toString()).setScale(2, RoundingMode.HALF_UP);
        return new Home(auth.me(), start, end, duty, training, duty.add(training), preferences(),
                announcements.visible(false,1,10));
    }

    @GetMapping("/preferences")
    public Preferences preferences() {
        var fallback = appearance.current().appearance();
        return jdbc.query("SELECT theme,animations FROM web_preferences WHERE user_id=?", (rs,n) -> {
            String value = rs.getString("theme");
            Appearance theme = value == null ? null : Appearance.valueOf(value);
            boolean animations = rs.getBoolean("animations");
            return new Preferences(theme, rs.wasNull() ? null : animations, theme == null ? fallback : theme);
        }, AuthContext.current().id()).stream().findFirst().orElse(new Preferences(null,null,fallback));
    }

    @PutMapping("/preferences")
    @Transactional
    public Preferences change(@RequestBody Change input) {
        long user = AuthContext.current().id();
        var before = preferences();
        if (input.theme == null && input.animations == null) {
            jdbc.update("DELETE FROM web_preferences WHERE user_id=?", user);
        } else {
            jdbc.update("""
                    INSERT INTO web_preferences(user_id,theme,animations) VALUES(?,?,?)
                    ON CONFLICT(user_id) DO UPDATE SET theme=excluded.theme,animations=excluded.animations
                    """, user, input.theme == null ? null : input.theme.name(), input.animations);
        }
        var after = preferences();
        logs.log("PERSONAL_PREFERENCES","web_preferences",user,before,after,"更新个人外观");
        return after;
    }

    public record Change(Appearance theme, Boolean animations) {}
    public record Preferences(Appearance theme, Boolean animations, Appearance effectiveTheme) {}
    public record Home(UserSummary member, LocalDate from, LocalDate to, BigDecimal dutyHours, BigDecimal trainingHours,
                       BigDecimal totalHours, Preferences preferences, List<AnnouncementService.Notice> announcements) {}
}
