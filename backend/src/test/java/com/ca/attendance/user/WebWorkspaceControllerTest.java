package com.ca.attendance.user;

import com.ca.attendance.access.WebModules;
import com.ca.attendance.access.WebWorkspaceController;
import com.ca.attendance.attendance.AttendanceRepository;
import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.common.Role;
import com.ca.attendance.common.WebRevisions;
import com.ca.attendance.settings.DutyWeekdayService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/** Explicit opt-in only. Never create, migrate or log a copy of the local user's data. */
@EnabledIfSystemProperty(named = "workspace.existing.readonly", matches = "true")
class WebWorkspaceControllerTest {
    @AfterEach
    void clearIdentity() {
        AuthContext.clear();
    }

    @ParameterizedTest
    @EnumSource(Role.class)
    @SuppressWarnings("unchecked")
    void workspaceIsScopedToAccount(Role role) throws Exception {
        var path = Path.of("../data/attendance.db").toRealPath();
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:sqlite:" + path.toUri() + "?mode=ro&busy_timeout=3000"));
        assertEquals(14, db.queryForObject("PRAGMA user_version", Integer.class));
        var env = new StandardEnvironment();
        env.setActiveProfiles("web");
        var users = new UserRepository(db);
        users.profile(env);
        var service = new UserService(users, db, null, null, null, null, null);
        var records = new AttendanceRepository(db);
        var controller = new WebWorkspaceController(db, new DutyWeekdayService(db, null), new ObjectMapper(),
                new WebModules(null, Clock.systemUTC()), service, records,
                new com.ca.attendance.schedule.DutyScheduleService(db,null,null),
                new com.ca.attendance.training.TrainingQueryService(db),
                new com.ca.attendance.repair.RepairCaseQueryService(db,users));
        var accounts = db.queryForList("""
                SELECT id FROM users WHERE status='ACTIVE' AND role=? AND must_change_password=0 ORDER BY id LIMIT 1
                """, Long.class, role.name());
        assumeFalse(accounts.isEmpty(), "No eligible account for this role");
        long id = accounts.getFirst();
        var user = users.findSummaryById(id).orElseThrow();
        AuthContext.set(new AuthUser(id, user.studentNo(), user.name(), role, Instant.now().plusSeconds(60)));
        var state = controller.workspace();
        var members = (List<Map<String,Object>>) state.get("members");
        var duties = (List<Map<String,Object>>) state.get("duties");
        var sessions = (List<Map<String,Object>>) state.get("sessions");
        assertTrue(members.stream().anyMatch(r -> ((Number) r.get("id")).longValue() == id));
        assertTrue(members.stream().noneMatch(r -> r.containsKey("password_hash") || r.containsKey("passwordHash")));
        assertEquals(role == Role.ADMIN, state.containsKey("logs"));
        var modules = (List<?>)state.get("modules");
        assertEquals(role == Role.ADMIN, modules.contains(WebModules.Module.MAINTENANCE));
        for (var module : List.of(WebModules.Module.DEVICES,WebModules.Module.KIOSKS,WebModules.Module.TRAINING))
            assertEquals(role == Role.ADMIN || role == Role.PRESIDENT, modules.contains(module));
        if (role != Role.ADMIN) assertTrue(members.stream().noneMatch(r -> "ADMIN".equals(r.get("role"))));
        if (role == Role.MEMBER || role == Role.MINISTER) assertEquals(1, members.size());
        else assertTrue(members.stream().allMatch(r -> r.get("webRevision") != null));
        for (String key : List.of("shifts", "sessions", "repairs")) {
            if (!state.containsKey(key) || role == Role.MEMBER || role == Role.MINISTER && !key.equals("repairs")) continue;
            var rows = (List<Map<String,Object>>)state.get(key);
            assertTrue(rows.stream().allMatch(r -> r.get("webRevision") != null));
        }
        if (role == Role.MEMBER) {
            assertTrue(((List<?>) state.get("modules")).isEmpty());
            assertFalse(state.containsKey("repairs") || state.containsKey("shifts") || state.containsKey("recordPeople"));
            assertFalse(state.containsKey("queueRevision"));
            assertTrue(duties.stream().allMatch(r -> ((Number) r.get("userId")).longValue() == id));
        } else {
            assertTrue(duties.stream().allMatch(r -> r.get("webRevision") != null));
            var pending = records.allPendingForReviewer(id, role == Role.MINISTER);
            assertEquals(pending.size(), state.get("queueCount"));
            assertEquals(WebRevisions.fingerprint(pending), state.get("queueRevision"));
        }
        if (role == Role.MEMBER || role == Role.MINISTER) {
            for (var course : sessions) {
                var roster = (List<Map<String,Object>>) course.get("roster");
                for (var row : roster) {
                    if (((Number) row.get("userId")).longValue() == id) continue;
                    assertEquals(Role.MINISTER, role);
                    assertFalse(row.containsKey("name") || row.containsKey("remark") || row.containsKey("studentNo"));
                }
            }
        }
    }
}
