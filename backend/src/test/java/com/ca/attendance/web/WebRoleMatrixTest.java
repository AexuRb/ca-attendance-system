package com.ca.attendance.web;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class WebRoleMatrixTest extends WebTestSupport {
    private static final String PERIOD = "?from=2026-01-01&to=2026-01-07";
    private static final Map<String,String> ROUTES = Map.ofEntries(
            Map.entry("OVERVIEW","stats/dashboard"), Map.entry("REVIEWS","attendance/reviews/pending"),
            Map.entry("ANNOUNCEMENTS","announcements/manage"), Map.entry("KIOSKS","settings/weekdays"),
            Map.entry("ATTENDANCE","attendance/page"+PERIOD), Map.entry("STATISTICS","stats/summary"+PERIOD),
            Map.entry("SCHEDULES","schedules/week"), Map.entry("MEMBERS","users/page"),
            Map.entry("SKILLS","skill-assessments/today"), Map.entry("REPAIRS","repairs"),
            Map.entry("TRAINING","trainings/page"), Map.entry("SETTINGS","settings/calendar"),
            Map.entry("DEVICES","devices"), Map.entry("DATA","exports/options"),
            Map.entry("BACKUP","maintenance/backups"), Map.entry("LOGS","logs"),
            Map.entry("MAINTENANCE","maintenance/runtime"));

    @Test void fourRolesHaveExactlyTheirListedModulesAndApiGrants() throws Exception {
        assertThat(ROUTES).hasSize(17);
        for (String role : List.of("MEMBER","MINISTER","PRESIDENT","ADMIN")) {
            var auth = login(role);
            Set<String> expected = switch (role) {
                case "MEMBER" -> Set.of();
                case "MINISTER" -> Set.of("OVERVIEW","REVIEWS","ATTENDANCE","STATISTICS","SCHEDULES","SKILLS","REPAIRS");
                case "PRESIDENT" -> ROUTES.keySet().stream()
                        .filter(m -> !Set.of("SKILLS","LOGS","MAINTENANCE").contains(m)).collect(Collectors.toSet());
                default -> ROUTES.keySet().stream().filter(m -> !m.equals("SKILLS")).collect(Collectors.toSet());
            };
            var modules = call(auth,get("/api/me/modules"),null,200);
            assertThat(json.treeToValue(modules,String[].class)).containsExactlyInAnyOrderElementsOf(expected);
            for (var route : ROUTES.entrySet()) {
                var result = mvc.perform(auth.with(get("/api/" + route.getValue())
                        .header("User-Agent","Mobile"))).andReturn().getResponse();
                assertThat(result.getStatus()).as("%s %s", role, route.getKey())
                        .isEqualTo(expected.contains(route.getKey()) ? 200 : 403);
            }
            assertThat(call(auth,get("/api/me/home"),null,200).get("member").get("role").asString()).isEqualTo(role);
        }
    }

    @Test void sensitiveFieldsAndActionsCannotBeReachedByLowerRoles() throws Exception {
        var member = login("MEMBER");
        var minister = login("MINISTER");
        var president = login("PRESIDENT");
        var admin = login("ADMIN");
        for (String url : List.of("logs","logs/export","settings/security","maintenance/integrity",
                "maintenance/runtime","maintenance/backups/test.zip","auth/sessions?all=true")) {
            call(president,get("/api/"+url),null,403);
        }
        for (String url : List.of("schedules","schedules/assignee-candidates","settings/brand",
                "settings/duty-periods","repairs/recycle-bin","attendance/manual-candidates","users/grades")) {
            call(minister,get("/api/"+url),null,403);
        }
        call(member,get("/api/stats/member-detail"+PERIOD+"&userId=1"),null,403);
        call(member,get("/api/stats/export"+PERIOD),null,403);
        call(member,get("/api/skill-assessments/overview"),null,403);
        var policy = call(president,get("/api/settings/attendance-policy"),null,200);
        call(president,put("/api/settings/attendance-policy"),policy,403);
        call(admin,put("/api/settings/attendance-policy"),policy,200);
        call(president,put("/api/settings/appearance"),Map.of("appearance","CLASSIC"),403);
        var users = call(president,get("/api/users/page"),null,200);
        assertThat(users.get("total").asInt()).isEqualTo(3);
        assertThat(users.toString()).doesNotContain("ADMIN","password_hash","passwordHash");
        assertThat(call(admin,get("/api/users/page"),null,200).get("total").asInt()).isEqualTo(4);
        var preview = Map.of("source","members","fields",List.of("name","role"));
        var roster = call(president,post("/api/exports/preview"),preview,200);
        assertThat(roster.get("totalRows").asInt()).isEqualTo(3);
        call(president,post("/api/exports/preview"),Map.of("source","members","fields",List.of("lastLoginAt")),403);
        assertThat(call(president,get("/api/maintenance/summary"),null,200).toString()).doesNotContain("operation_logs");
        assertThat(call(admin,get("/api/maintenance/summary"),null,200).toString()).contains("operation_logs");
    }

    @Test void resetAndDisableRevokeSessionsAndPreserveHistory() throws Exception {
        var admin = login("ADMIN");
        var president = login("PRESIDENT");
        var member = login("MEMBER");
        var profile = call(member,get("/api/auth/me"),null,200);
        long id = profile.get("id").asLong();
        String path = "/api/users/"+id;
        var reset = Map.of("newPassword","temporary-test");
        call(president,post(path+"/reset-password"),reset,403);
        mvc.perform(admin.with(post(path+"/reset-password")).contentType("application/json")
                .content(json.writeValueAsBytes(reset))).andExpect(status().isOk());
        call(member,get("/api/auth/session"),null,401);
        var credentials = Map.of("studentNo","MEMBER","password","temporary-test");
        assertThat(call(null,post("/api/auth/login"),credentials,200).get("mustChangePassword").asBoolean()).isTrue();
        var fresh = call(admin,get("/api/users?role=MEMBER"),null,200).get(0);
        var updated = call(president,put(path).header("X-Record-Version",fresh.get("revision").asString()),
                Map.of("status","DISABLED"),200);
        assertThat(updated.get("status").asString()).isEqualTo("DISABLED");
        call(admin,put(path).header("X-Record-Version",fresh.get("revision").asString()),Map.of("name","旧表单"),409);
        call(null,post("/api/auth/login"),credentials,403);
        assertThat(call(admin,get("/api/auth/history?userId="+id),null,200).size()).isGreaterThanOrEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_logs WHERE action_type='RESET_PASSWORD'",Long.class)).isOne();
    }
}
