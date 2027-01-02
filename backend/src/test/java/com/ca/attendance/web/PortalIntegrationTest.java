package com.ca.attendance.web;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

class PortalIntegrationTest extends WebTestSupport {
    private static final String NEWS = "/api/announcements";
    private static final String PUBLIC = "/api/public/announcements";

    @Test
    void visibleAudienceAndPublicationWindowAreEnforcedOnEveryRead() throws Exception {
        Browser writer = login("PRESIDENT");
        Browser member = login("MEMBER");
        long now = System.currentTimeMillis();
        Map<String,Object> draft = Map.of("title","草稿","content","内容","publicVisible",true);
        call(writer,post(NEWS),draft,200);
        call(member,post(NEWS),draft,403);
        call(login("MINISTER"),get(NEWS+"/manage"),null,403);
        call(writer,post(NEWS),Map.of("title","内部","content","私有","state","PUBLISHED","pinned",true),200);
        call(writer,post(NEWS),Map.of("title","未到","content","明天","state","PUBLISHED",
                "publicVisible",true,"startsAt",now+60000),200);
        call(writer,post(NEWS),Map.of("title","过期","content","旧","state","PUBLISHED",
                "publicVisible",true,"startsAt",now-60000,"endsAt",now),200);
        JsonNode row = call(writer,post(NEWS),Map.of("title","公开","content","全员","state","PUBLISHED",
                "publicVisible",true),200);
        String path = NEWS+"/"+row.get("notice").get("id").asLong();
        var open = call(null,get(PUBLIC),null,200);
        assertThat(open.size()).isOne();
        assertThat(open.get(0).get("title").asString()).isEqualTo("公开");
        assertThat(open.toString()).doesNotContain("updatedAt","revision","publicVisible");
        var internal = call(member,get(NEWS),null,200);
        assertThat(internal.size()).isEqualTo(2);
        assertThat(internal.get(0).get("title").asString()).isEqualTo("内部");
        assertThat(call(writer,get(NEWS+"/manage"),null,200).toString()).contains("DRAFT","EXPIRED","SCHEDULED");
        call(writer,post(path+"/withdraw?revision=1"),null,200);
        call(writer,put(path),Map.of("title","覆盖","content","内容","revision",1),409);
        assertThat(call(null,get(PUBLIC),null,200).size()).isZero();
        call(writer,delete(path+"?revision=2"),null,403);
        call(login("ADMIN"),delete(path+"?revision=2"),null,200);
    }

    @Test
    void personalSummaryIgnoresSuppliedUserIdAndPreferencesNeverChangeGlobalTheme() throws Exception {
        Browser member = login("MEMBER");
        var other = login("MINISTER");
        jdbc.update("INSERT INTO training_sessions(id,title,training_date) VALUES(1,'测试','2026-07-01')");
        jdbc.update("""
                INSERT INTO training_participants(session_id,user_id,student_no_snapshot,name_snapshot,duration_hours)
                SELECT 1,id,student_no,name,CASE WHEN role='MEMBER' THEN 1.25 ELSE 7 END FROM users
                """);
        String preferences = "/api/me/preferences";
        String global = call(null,get("/api/public/appearance"),null,200).get("appearance").asString();
        call(member,put(preferences),Map.of("theme","ROSE","animations",false),200);
        var summary = call(member,get("/api/me/home?userId=123&from=2026-07-01&to=2026-07-01"),null,200);
        assertThat(summary.get("member").get("studentNo").asString()).isEqualTo("MEMBER");
        assertThat(summary.get("totalHours").asDouble()).isEqualTo(1.25);
        assertThat(summary.get("preferences").get("effectiveTheme").asString()).isEqualTo("ROSE");
        assertThat(summary.get("preferences").get("animations").asBoolean()).isFalse();
        assertThat(call(other,get(preferences),null,200).get("effectiveTheme").asString()).isEqualTo(global);
        assertThat(call(null,get("/api/public/appearance"),null,200).get("appearance").asString()).isEqualTo(global);
        assertThat(call(member,put(preferences),Map.of(),200).get("effectiveTheme").asString()).isEqualTo(global);
        call(member,get("/api/me/home?from=2026-12-31&to=2026-01-01"),null,400);
    }

    @Test
    void schoolYearDatesAreSharedByMemberHistoryStatisticsAndExport() throws Exception {
        Browser manager = login("PRESIDENT");
        Browser member = login("MEMBER");
        int year = java.time.LocalDate.now().getYear();
        String path = "/api/settings/calendar";
        var first = Map.of("year",year-1,"name","秋季","from",(year-1)+"-09-01","to",(year-1)+"-12-31");
        var second = Map.of("year",year-1,"name","春季","from",year+"-01-01","to",year+"-06-30");
        var terms = Map.of("revision","0","value",Map.of("terms",java.util.List.of(second,first)));
        call(member,put(path),terms,403);
        call(manager,put(path),terms,200);
        call(manager,put(path),terms,409);
        var ranges = call(member,get("/api/settings/date-ranges"),null,200);
        assertThat(ranges.get("currentTerm").get("from").asString()).isEqualTo(year+"-01-01");
        assertThat(ranges.get("previousTerm").get("to").asString()).isEqualTo((year-1)+"-12-31");
        assertThat(ranges.get("schoolYear").get("to").asString()).isEqualTo(year+"-06-30");
        call(member,get("/api/attendance/me?range=CURRENT_TERM"),null,200);
        call(member,get("/api/trainings/me?range=PREVIOUS_TERM"),null,200);
        call(member,get("/api/me/home?range=SCHOOL_YEAR"),null,200);
        call(manager,get("/api/stats/summary?range=SCHOOL_YEAR"),null,200);
        call(manager,get("/api/stats/summary?range=SCHOOL_YEAR&from="+year+"-01-01"),null,400);
        var export = mvc.perform(manager.with(get("/api/stats/export?range=CURRENT_TERM"))).andReturn().getResponse();
        assertThat(export.getStatus()).isEqualTo(200);
        assertThat(export.getContentAsByteArray()).startsWith((byte) 'P', (byte) 'K');
    }

    @Test
    void onlyAdminCanPublishBrandAndInvalidImagesAreRejected() throws Exception {
        String path = "/api/settings/brand";
        var admin = login("ADMIN");
        var good = Map.of("revision","0","value",Map.of("systemName","值班系统","associationName","协会"));
        call(login("PRESIDENT"),put(path),good,403);
        call(admin,put(path),Map.of("revision","0","value",Map.of("systemName","值班系统","associationName","协会",
                "logoPng","aW52YWxpZA==")),400);
        call(admin,put(path),good,200);
        assertThat(call(null,get("/api/public/brand"),null,200).get("systemName").asString()).isEqualTo("值班系统");
    }
}
