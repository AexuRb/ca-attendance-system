package com.ca.attendance.access;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.Role;
import com.ca.attendance.schedule.application.FixedScheduleCalendarService;
import com.ca.attendance.schedule.domain.FixedScheduleDay;
import org.springframework.context.annotation.Profile;
import org.springframework.web.bind.annotation.*;

import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import static com.ca.attendance.access.RolePermissionPolicy.Permission.*;

@RestController
@Profile("web")
public class WebModules {
    private final FixedScheduleCalendarService calendar;
    private final Clock clock;

    public WebModules(FixedScheduleCalendarService calendar, Clock clock) {
        this.calendar = calendar;
        this.clock = clock;
    }

    @GetMapping("/api/me/modules")
    public List<Module> modules() {
        Role role = AuthContext.current().role();
        return Arrays.stream(Module.values()).filter(m -> RolePermissionPolicy.allows(role, m.permission)).toList();
    }

    @GetMapping("/api/schedules/week")
    public List<FixedScheduleDay> week(@RequestParam(required = false) LocalDate date) {
        RolePermissionPolicy.require(AuthContext.current().role(), SCHEDULE_VIEW, "无权查看排班");
        return calendar.week(date == null ? LocalDate.now(clock) : date);
    }

    public enum Module {
        OVERVIEW(STATS_VIEW), REVIEWS(ATTENDANCE_MANAGE), ANNOUNCEMENTS(MEMBERS_MANAGE),
        KIOSKS(DUTY_SETTINGS_MANAGE), ATTENDANCE(ATTENDANCE_MANAGE), STATISTICS(STATS_VIEW),
        SCHEDULES(SCHEDULE_VIEW), MEMBERS(MEMBERS_MANAGE), SKILLS(SKILL_ASSESSMENT_CONDUCT),
        REPAIRS(REPAIR_MANAGE), TRAINING(TRAINING_MANAGE), SETTINGS(DUTY_SETTINGS_MANAGE),
        DEVICES(DUTY_SETTINGS_MANAGE), DATA(DATA_CENTER), BACKUP(BACKUPS), LOGS(OPERATION_LOGS), MAINTENANCE(OPERATION_LOGS);

        private final RolePermissionPolicy.Permission permission;
        Module(RolePermissionPolicy.Permission permission) { this.permission = permission; }
    }
}
