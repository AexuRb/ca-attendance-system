package com.ca.attendance.web;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class WebTrainingIntegrationTest extends WebTestSupport {
    private static final String URL = "/api/trainings/1";
    private static final String PARTICIPANTS = URL + "/participants";
    private Browser manager;

    @BeforeEach void setupSession() throws Exception {
        manager = login("PRESIDENT");
        jdbc.update("""
                INSERT INTO training_sessions(id,title,training_date,start_time,end_time)
                VALUES (1,'测试','2026-12-01','08:00:00','10:00:00')
                """);
        jdbc.update("""
                INSERT INTO users(student_no,name,password_hash,role,status)
                VALUES('10000001','测试甲','test','MEMBER','ACTIVE'),
                      ('10000002','测试乙','test','MEMBER','ACTIVE')
                """);
    }

    @Test
    void rejectUnknownManualOrExcelParticipantsWithoutPartialWrites() throws Exception {
        call(manager, post(PARTICIPANTS),Map.of("name","外部人员","studentNo","9999999"),400);
        byte[] contents;
        try (var workbook = new XSSFWorkbook(); var stream = new ByteArrayOutputStream()) {
            var sheet = workbook.createSheet("参与名单");
            int i = 0;
            for (var values : List.of(List.of("学号","姓名","时长"),List.of("10000001","测试甲","2"),
                    List.of("9999999","外部人员","1"))) {
                var row = sheet.createRow(i++);
                for (int j = 0; j < values.size(); j++) row.createCell(j).setCellValue(values.get(j));
            }
            workbook.write(stream);
            contents = stream.toByteArray();
        }
        for (String type : List.of("import/preview","import")) {
            var upload = multipart(PARTICIPANTS+"/"+type).file(new MockMultipartFile(
                    "file","training.xlsx","application/octet-stream",contents));
            var result = call(manager, upload, null, type.equals("import") ? 400 : 200);
            assertThat(result.toString()).contains("第 3 行","未建档");
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM training_participants",Integer.class)).isZero();
    }

    @Test
    void overrideIncludesZeroDurationsRejectsStalePreviewAndRollsBackWithAudit() throws Exception {
        String path = URL+"/duration";
        call(login("MINISTER"),get(path),null,403);
        Map<String,Object> member = Map.of("studentNo","10000001","name","测试甲");
        var row = call(manager,post(PARTICIPANTS),member,200);
        assertThat(row.get("durationHours").asDouble()).isEqualTo(2);
        var stale = call(manager,get(path),null,200);
        var individual = Map.of("studentNo","10000001","name","测试甲","durationHours",0);
        String itemPath = PARTICIPANTS+"/"+row.get("id").asLong();
        var edited = call(manager,put(itemPath).header("X-Record-Version",row.get("revision").asString()),individual,200);
        call(manager,put(path),change(stale),409);
        var snapshot = call(manager,get(path),null,200);
        assertThat(snapshot.get("participants").asInt()).isOne();
        jdbc.execute("""
                CREATE TRIGGER fail_duration BEFORE INSERT ON operation_logs
                WHEN NEW.action_type='TRAINING_DURATION_OVERRIDE' BEGIN SELECT RAISE(ABORT,'test'); END
                """);
        try {
            call(manager,put(path),change(snapshot),500);
            assertThat(call(manager,get(path),null,200)).isEqualTo(snapshot);
        } finally {
            jdbc.execute("DROP TRIGGER fail_duration");
        }
        var after = call(manager,put(path),change(snapshot),200);
        assertThat(after.get("totalHours").asDouble()).isEqualTo(3);
        var second = call(manager,post(PARTICIPANTS),Map.of("studentNo","10000002","name","测试乙"),200);
        assertThat(second.get("durationHours").asDouble()).isEqualTo(3);
        call(manager,put(itemPath).header("X-Record-Version",edited.get("revision").asString()),individual,409);
        var items = call(manager,get(PARTICIPANTS+"/page"),null,200).get("items");
        var current = items.get(0).get("id").equals(row.get("id")) ? items.get(0) : items.get(1);
        call(manager,put(itemPath).header("X-Record-Version",current.get("revision").asString()),individual,200);
        assertThat(call(manager,get(path),null,200).get("totalHours").asDouble()).isEqualTo(3);
    }

    private Map<String,Object> change(JsonNode snapshot) {
        return Map.of("durationHours",3,"confirmOverwrite",true,
                "participants",snapshot.get("participants").asLong(),"revision",snapshot.get("revision").asLong());
    }
}
