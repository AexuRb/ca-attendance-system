package com.ca.attendance.web;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class KioskIntegrationTest extends WebTestSupport {
    private Browser manager;

    @BeforeEach void prepare() throws Exception {
        manager = login("PRESIDENT");
        jdbc.update("""
                INSERT INTO users(student_no,name,password_hash,role,status)
                VALUES ('10000001','测试甲','unused','MEMBER','ACTIVE'),
                       ('10000002','测试甲','unused','MEMBER','ACTIVE')
                """);
        jdbc.update("""
                INSERT INTO training_sessions(id,title,training_date,start_time,end_time)
                VALUES (1,'培训甲','2026-06-01','08:00:00','10:00:00'),(2,'培训乙','2026-06-02',NULL,NULL)
                """);
    }

    @Test
    void oneUseApprovalLastSlotAndTransactionalReplacement() throws Exception {
        call(manager, put("/api/devices/limit"), Map.of("limit", 5), 403);
        call(login("MINISTER"), get("/api/devices"), null, 403);
        call(login("ADMIN"), put("/api/devices/limit"), Map.of("limit", 1), 200);
        var a = new Station();
        var b = new Station();
        assertThat(call(manager, post("/api/devices/preview"), Map.of("code", a.code), 200)
                .get("deviceId").asString()).isEqualTo(a.id);
        assertThat(race(() -> a.approveCode(), () -> b.approveCode())).containsExactlyInAnyOrder(200,409);
        var winner = jdbc.queryForObject("SELECT id FROM web_devices", String.class).equals(a.id) ? a : b;
        var other = winner == a ? b : a;
        call(manager, post("/api/devices"), winner.approval(), 400);
        Map<String,Object> replace = new HashMap<>(other.approval());
        replace.put("replaceId",winner.id);
        replace.put("replaceRevision",1);
        jdbc.execute("""
                CREATE TRIGGER stop_approval BEFORE INSERT ON operation_logs
                WHEN NEW.action_type='DEVICE_APPROVED' BEGIN SELECT RAISE(ABORT,'test'); END
                """);
        try {
            call(manager, post("/api/devices"), replace, 500);
            assertThat(jdbc.queryForObject("SELECT state FROM web_devices",String.class)).isEqualTo("ACTIVE");
        } finally {
            jdbc.execute("DROP TRIGGER stop_approval");
        }
        call(manager, post("/api/devices"), replace, 200);
        call(null, post("/api/kiosk/challenge"), Map.of("deviceId",winner.id), 403);
        assertThat(call(manager,get("/api/devices"),null,200).get("occupied").asInt()).isEqualTo(1);
    }

    @Test
    void temporaryGrantExpiresAndCannotBeReactivatedByEditing() throws Exception {
        var a = new Station();
        Map<String,Object> temporary = new HashMap<>(a.approval());
        temporary.put("expiresAt",System.currentTimeMillis()+60000);
        call(manager,post("/api/devices"),temporary,200);
        call(manager,post("/api/devices/preview"),Map.of("code",a.qr),400);
        a.task(0,false);
        a.lease = a.run(Map.of("op","ACQUIRE"),200).get("lease").asString();
        var signed = a.sign(Map.of("op","LOOKUP","query","10000001"));
        jdbc.update("UPDATE web_devices SET expires_at=0 WHERE id=?",a.id);
        call(null,post("/api/kiosk/execute"),signed,403);
        call(manager,put("/api/devices/"+a.id),Map.of("revision",a.revision,"state","ACTIVE","name","测试"),409);
        assertThat(call(manager,get("/api/devices"),null,200).get("occupied").asInt()).isZero();
    }

    @Test
    void failedDeviceAuditRollsBackAttendanceAndReceiptsAndAllowsRetry() throws Exception {
        var a = configured(0);
        var command = a.confirm("10000001","CHECK_IN");
        jdbc.execute("""
                CREATE TRIGGER stop_checkin BEFORE INSERT ON operation_logs
                WHEN NEW.action_type='KIOSK_CHECK_IN' BEGIN SELECT RAISE(ABORT,'test'); END
                """);
        try {
            a.run(command,500);
            for (var table : List.of("attendance_records","web_receipts","public_attendance_submissions")) {
                assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class)).isZero();
            }
        } finally {
            jdbc.execute("DROP TRIGGER stop_checkin");
        }
        a.run(command,200);
        Map<String,Object> changed = new HashMap<>(command);
        changed.put("action","CHECK_OUT");
        a.run(changed,409);
        call(manager,put("/api/devices/"+a.id),Map.of("revision",a.revision,"state","REVOKED"),200);
        call(null,post("/api/kiosk/challenge"),Map.of("deviceId",a.id),403);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_records",Integer.class)).isOne();
    }

    @Test
    void proofsRejectReplayTamperAndOldTabsAndTasks() throws Exception {
        var a = new Station();
        call(null, post("/api/kiosk/challenge"),Map.of("deviceId",a.id),404);
        a.approve();
        var proof = a.sign(Map.of("op","ACQUIRE"));
        a.lease = call(null, post("/api/kiosk/execute"), proof, 200).get("lease").asString();
        call(null, post("/api/kiosk/execute"), proof, 403);
        a.run(Map.of("op","LOOKUP","query","10000001"),409);
        a.run(Map.of("op","ACQUIRE"),409);
        var tampered = a.sign(Map.of("op","TAKEOVER"));
        tampered.put("payload","{\"op\":\"RELEASE\"}");
        call(null,post("/api/kiosk/execute"),tampered,403);
        String oldLease = a.lease;
        String next = a.run(Map.of("op","TAKEOVER"),200).get("lease").asString();
        a.run(Map.of("op","STATUS"),403);
        assertThat(next).isNotEqualTo(oldLease);
        a.lease = next;
        a.task(1,false);
        var confirm = a.confirm("10000001","TRAINING");
        a.task(2,false);
        a.run(confirm,409);
        a.task(0,true);
        a.run(Map.of("op","BOARD"),409);
        a.task(0,false);
        a.run(Map.of("op","BOARD"),200);
        call(manager,put("/api/devices/"+a.id),Map.of("name","设备甲","revision",a.revision,"state","SUSPENDED"),200);
        call(null,post("/api/kiosk/challenge"),Map.of("deviceId",a.id),403);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM training_participants",Integer.class)).isZero();
    }

    @Test
    void twoStationsCannotTurnConcurrentCheckInsIntoCheckout() throws Exception {
        var a = configured(0);
        var b = configured(0);
        var same = a.run(Map.of("op","LOOKUP","query","测试甲"),200);
        assertThat(same.size()).isEqualTo(2);
        assertThat(same.toString()).doesNotContain("10000001","10000002");
        var first = a.confirm("10000001","CHECK_IN");
        var second = b.confirm("10000001","CHECK_IN");
        var codes = race(() -> a.send(first), () -> b.send(second));
        assertThat(codes).containsExactlyInAnyOrder(200,409);
        var winner = codes.getFirst() == 200 ? a : b;
        var operation = winner == a ? first : second;
        winner.run(operation,200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM attendance_records",Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT check_out_time FROM attendance_records",String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT check_in_status FROM attendance_records",String.class)).isEqualTo("PENDING");
        var checkout = a.confirm("10000001","CHECK_OUT");
        a.run(checkout,200);
        a.run(checkout,200);
        assertThat(jdbc.queryForObject("SELECT check_out_time FROM attendance_records",String.class)).isNotNull();
    }

    @Test
    void editingAnOpenRecordInvalidatesTheDisplayedCheckout() throws Exception {
        var station = configured(0);
        station.run(station.confirm("10000001","CHECK_IN"),200);
        var checkout = station.confirm("10000001","CHECK_OUT");
        jdbc.update("UPDATE attendance_records SET check_in_time=datetime(check_in_time,'-1 minute')");
        station.run(checkout,409);
        assertThat(jdbc.queryForObject("SELECT check_out_time FROM attendance_records",String.class)).isNull();
        station.run(station.confirm("10000001","CHECK_OUT"),200);
    }

    @Test
    void concurrentTrainingAndRetriesDoNotTouchDutyOrDoubleCount() throws Exception {
        var a = configured(0);
        var b = configured(1);
        a.run(a.confirm("10000001","CHECK_IN"),200);
        b.run(Map.of("op","BOARD"),403);
        b.run(Map.of("op","LOOKUP","query","9999999"),404);
        a.task(1,false);
        var one = a.confirm("10000001","TRAINING");
        var two = b.confirm("10000001","TRAINING");
        var codes = race(() -> a.send(one), () -> b.send(two));
        assertThat(codes).containsExactlyInAnyOrder(200,409);
        (codes.getFirst()==200 ? a : b).run(codes.getFirst()==200 ? one : two,200);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM training_participants", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT duration_hours FROM training_participants", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT check_out_time FROM attendance_records",String.class)).isNull();
        assertThat(jdbc.queryForObject("SELECT source FROM training_participants",String.class)).isEqualTo("KIOSK");
    }

    private List<Integer> race(Callable<Integer> a, Callable<Integer> b) throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(a);
            var second = pool.submit(b);
            return List.of(first.get(15,TimeUnit.SECONDS),second.get(15,TimeUnit.SECONDS));
        }
    }

    private Station configured(int session) throws Exception {
        var station = new Station();
        station.approve();
        station.task(session,false);
        station.lease = station.run(Map.of("op","ACQUIRE"),200).get("lease").asString();
        return station;
    }

    private class Station {
        final KeyPair key;
        final String id;
        final String code;
        final String qr;
        String lease;
        long revision = 1;

        Station() throws Exception {
            KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
            gen.initialize(new ECGenParameterSpec("secp256r1"));
            key = gen.generateKeyPair();
            var pair = call(null,post("/api/kiosk/pair"),Map.of(
                    "publicKey",encode(key.getPublic().getEncoded()),"description","实验室"),200);
            id = pair.get("deviceId").asString();
            code = pair.get("code").asString();
            qr = pair.get("qrPayload").asString();
            assertThat(call(manager,post("/api/devices/preview"),Map.of("code",qr),200)
                    .get("deviceId").asString()).isEqualTo(id);
        }

        Map<String,Object> approval() { return Map.of("code",code,"deviceId",id,"name","签到台"); }

        void approve() throws Exception { call(manager,post("/api/devices"),approval(),200); }

        int approveCode() throws Exception {
            return mvc.perform(manager.with(post("/api/devices")).contentType("application/json")
                    .content(json.writeValueAsBytes(approval()))).andReturn().getResponse().getStatus();
        }

        void task(int session,boolean paused) throws Exception {
            Map<String,Object> payload = new HashMap<>(Map.of("mode",session==0?"DUTY":"TRAINING",
                    "revision",revision,"paused",paused));
            if (session!=0) payload.put("trainingId",session);
            revision = call(manager,put("/api/devices/"+id+"/task"),payload,200).get("revision").asLong();
        }

        Map<String,Object> sign(Map<String,Object> command) throws Exception {
            var challenge = call(null,post("/api/kiosk/challenge"),Map.of("deviceId",id),200);
            String nonce = challenge.get("nonce").asString();
            Map<String,Object> fields = new HashMap<>(command);
            if (lease != null) fields.put("lease",lease);
            fields.put("revision", revision);
            String payload = json.writeValueAsString(fields);
            var signer = Signature.getInstance("SHA256withECDSAinP1363Format");
            signer.initSign(key.getPrivate());
            signer.update(String.join("\n","https://ca.example",id,nonce,
                    Long.toString(challenge.get("expiresAt").asLong()),payload).getBytes(StandardCharsets.UTF_8));
            return new HashMap<>(Map.of("deviceId",id,"nonce",nonce,"payload",payload,"signature",encode(signer.sign())));
        }

        int send(Map<String,Object> command) throws Exception {
            return mvc.perform(post("/api/kiosk/execute").header("Origin","https://ca.example")
                    .contentType("application/json").content(json.writeValueAsBytes(sign(command))))
                    .andReturn().getResponse().getStatus();
        }

        JsonNode run(Map<String,Object> command,int status) throws Exception {
            return call(null,post("/api/kiosk/execute"),sign(command),status);
        }

        Map<String,Object> confirm(String query,String action) throws Exception {
            var option = run(Map.of("op","LOOKUP","query",query),200).get(0);
            assertThat(option.get("action").asString()).isEqualTo(action);
            return Map.of("op","SUBMIT","action",action,"selection",option.get("selection").asString(),
                    "requestId",java.util.UUID.randomUUID().toString());
        }

        String encode(byte[] bytes) { return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes); }
    }
}
