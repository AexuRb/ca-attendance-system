package com.ca.attendance.access;

import com.ca.attendance.settings.DutyWeekdayService;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;
import com.ca.attendance.attendance.AttendanceRepository;
import com.ca.attendance.user.UserService;
import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.Role;
import com.ca.attendance.common.WebRevisions;
import com.ca.attendance.repair.RepairCaseQueryService;
import com.ca.attendance.repair.RepairIntake;
import com.ca.attendance.training.TrainingQueryService;
import com.ca.attendance.schedule.DutyScheduleService;
import java.util.*;
import java.util.stream.Collectors;

@RestController
@Profile("web")
public class WebWorkspaceController {
    private final DutyScheduleService schedules;
    private final TrainingQueryService training;
    private final RepairCaseQueryService repairs;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final WorkspaceQuery query;
    private final WebModules modules;
    private final UserService users;
    private final AttendanceRepository attendance;

    public WebWorkspaceController(JdbcTemplate jdbc, DutyWeekdayService weekdays, ObjectMapper json, WebModules modules,
                                  UserService users, AttendanceRepository attendance, DutyScheduleService schedules,
                                  TrainingQueryService training, RepairCaseQueryService repairs) {
        this.schedules = schedules;
        this.training = training;
        this.repairs = repairs;
        this.jdbc = jdbc;
        this.json = json;
        this.users = users;
        this.attendance = attendance;
        this.query = new WorkspaceQuery(jdbc, weekdays, json);
        this.modules = modules;
    }

    @Transactional(readOnly = true)
    @SuppressWarnings("unchecked")
    @GetMapping("/api/me/workspace")
    public Map<String, Object> workspace() {
        var result = query.snapshot(true);
        var grants = modules.modules();
        result.put("modules", grants);
        // Use the same record versions as the mutation endpoints, within the same read transaction.
        if (grants.contains(WebModules.Module.MEMBERS)) {
            var byId = index((List<Map<String,Object>>) result.get("members"));
            for (int page = 1; ; page++) {
                var part = users.searchPage(null, null, null, null, page, 100);
                for (var member : part.items()) {
                    var row = byId.get(member.id());
                    if (row == null) continue;
                    row.put("webRevision", member.revision());
                    row.put("mustChangePassword", member.mustChangePassword());
                }
                if (part.items().isEmpty() || (long) page * part.pageSize() >= part.total()) break;
            }
        }
        if (grants.contains(WebModules.Module.ATTENDANCE)) {
            var me = AuthContext.current();
            var pending = attendance.allPendingForReviewer(me.id(), me.role() == Role.MINISTER);
            result.put("queueRevision", WebRevisions.fingerprint(pending));
            result.put("queueCount", pending.size());
            var byId = index((List<Map<String,Object>>) result.get("duties"));
            var ids = new ArrayList<>(byId.keySet());
            for (int i = 0; i < ids.size(); i += 500) {
                for (var record : attendance.findAllByIds(ids.subList(i, Math.min(i+500, ids.size())))) {
                    byId.get(record.id()).put("webRevision", record.revision());
                }
            }
        }
        if (grants.contains(WebModules.Module.KIOSKS)) {
            var slots = index((List<Map<String,Object>>) result.get("shifts"));
            for (var slot : schedules.list()) slots.get(slot.id()).put("webRevision", slot.revision());
        }
        if (grants.contains(WebModules.Module.TRAINING)) {
            var sessions = index((List<Map<String,Object>>) result.get("sessions"));
            var participants = new HashMap<Long,Map<String,Object>>();
            for (var course : training.activeSessions()) {
                var row = sessions.get(course.id());
                row.put("webRevision", course.revision());
                participants.putAll(index((List<Map<String,Object>>)row.get("roster")));
            }
            for (var row : training.activeParticipants()) participants.get(row.id()).put("webRevision", row.revision());
        }
        if (grants.contains(WebModules.Module.REPAIRS)) {
            var cases = index((List<Map<String,Object>>) result.get("repairs"));
            for (var item : repairs.activeCases()) {
                var row = cases.get(item.id());
                row.put("webRevision", item.revision());
                row.put("intakeRevision", "0");
                row.put("status", item.status());
                row.put("receivedAt", item.receivedAt());
                row.put("completedAt", item.completedAt());
            }
            jdbc.query("SELECT setting_key,setting_value FROM app_settings WHERE setting_key LIKE ?", rs -> {
                String key = rs.getString(1);
                var row = cases.get(Long.parseLong(key.substring(RepairIntake.PREFIX.length())));
                if (row != null) {
                    var setting = json.readTree(rs.getString(2));
                    row.put("intakeRevision", setting.get("revision").asString());
                    row.put("intake", setting.get("value"));
                }
            }, RepairIntake.PREFIX + "%");
        }
        return result;
    }

    private static Map<Long,Map<String,Object>> index(List<Map<String,Object>> rows) {
        return rows.stream().collect(Collectors.toMap(r -> ((Number)r.get("id")).longValue(), r -> r));
    }
}
