package com.ca.attendance.web;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class WebConflictTest extends WebTestSupport {
    private static final String REPAIRS = "/api/repairs";
    private static final String PENDING = "/api/attendance/reviews/pending";
    private static final String BULK = "/api/attendance/reviews/bulk";
    private static final String VERSION = "X-Record-Version";

    @Test void concurrentRetryReturnsOneCaseAndConcurrentEditHasOneWinner() throws Exception {
        var minister = login("MINISTER");
        var president = login("PRESIDENT");
        var body = Map.of("ownerName","模拟人员","deviceType","测试机","faultDescription","屏幕故障",
                "handlerUserId", jdbc.queryForObject("SELECT id FROM users WHERE role='MINISTER'",Long.class));
        String key = "request_001";
        call(minister, post(REPAIRS), body, 400);
        Callable<JsonNode> create = () -> call(minister,post(REPAIRS).header("Idempotency-Key",key),body,200);
        var results = race(create, create);
        var row = results.getFirst();
        assertThat(results.getLast()).isEqualTo(row);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM repair_cases",Integer.class)).isOne();
        call(minister,post(REPAIRS).header("Idempotency-Key",key),Map.of("remark","变更"),409);
        String path = REPAIRS+"/"+row.get("id").asLong();
        String revision = row.get("revision").asString();
        assertThat(race(() -> edit(minister,path,revision,"甲"), () -> edit(president,path,revision,"乙")))
                .containsExactlyInAnyOrder(200,409);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM operation_logs WHERE action_type='UPDATE_REPAIR_CASE'",
                Integer.class)).isOne();
        call(minister,delete(path).header(VERSION,revision),null,403);
        call(president,delete(path).header(VERSION,revision),null,409);
    }

    private int edit(Browser user, String path, String revision, String value) throws Exception {
        return mvc.perform(user.with(put(path).header(VERSION,revision)).contentType("application/json")
                .content(json.writeValueAsBytes(Map.of("remark", value)))).andReturn().getResponse().getStatus();
    }

    @Test void reviewRestrictsRoleAndRejectsStaleQueueAndParallelDecision() throws Exception {
        jdbc.update("""
                INSERT INTO attendance_records(user_id,student_no_snapshot,name_snapshot,duty_date,duty_weekday,
                  is_duty_day,within_duty_period,check_in_time,check_out_time,check_in_status,check_out_status,
                  effective_status,source)
                SELECT id,student_no,name,'2026-08-12',3,1,1,'2026-08-12 14:00:00','2026-08-12 16:00:00',
                  'PENDING','APPROVED','PENDING','PUBLIC' FROM users
                """);
        var minister = login("MINISTER");
        var president = login("PRESIDENT");
        var queue = call(minister,get(PENDING),null,200);
        assertThat(queue.get("recordCount").asInt()).isOne();
        var member = queue.get("items").get(0);
        assertThat(member.get("userRole").asString()).isEqualTo("MEMBER");
        var all = call(president,get(PENDING),null,200);
        assertThat(all.get("items").size()).isEqualTo(4);
        long protectedId = jdbc.queryForObject("SELECT id FROM attendance_records WHERE student_no_snapshot='ADMIN'",Long.class);
        var decision = Map.of("part","CHECK_IN","action","APPROVE");
        call(minister,post("/api/attendance/"+protectedId+"/review"),decision,403);
        call(minister,post(BULK),Map.of("ids",List.of(protectedId),"part","ALL"),403);
        var wins = race(() -> approve(minister,member,decision), () -> approve(president,member,decision));
        assertThat(wins).containsExactlyInAnyOrder(200,409);
        call(president,post(BULK),Map.of("scope","ALL_PENDING","part","ALL",
                "queueRevision",all.get("queueRevision").asString()),409);
        var remaining = call(president,get(PENDING),null,200);
        assertThat(remaining.get("recordCount").asInt()).isEqualTo(3);
        assertThat(call(president,post(BULK),Map.of("scope","ALL_PENDING","part","ALL",
                "queueRevision",remaining.get("queueRevision").asString()),200).get("reviewed").asInt()).isEqualTo(3);
        assertThat(call(president,get(PENDING),null,200).get("items").isEmpty()).isTrue();
    }

    private int approve(Browser user, JsonNode row, Object decision) throws Exception {
        return mvc.perform(user.with(post("/api/attendance/"+row.get("id").asLong()+"/review")
                .header(VERSION,row.get("revision").asString())).contentType("application/json")
                .content(json.writeValueAsBytes(decision))).andReturn().getResponse().getStatus();
    }

    private <T> List<T> race(Callable<T> a, Callable<T> b) throws Exception {
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var ready = new CountDownLatch(2);
            var first = pool.submit(() -> { ready.countDown(); ready.await(); return a.call(); });
            var second = pool.submit(() -> { ready.countDown(); ready.await(); return b.call(); });
            return List.of(first.get(8, TimeUnit.SECONDS), second.get(8, TimeUnit.SECONDS));
        }
    }
}
