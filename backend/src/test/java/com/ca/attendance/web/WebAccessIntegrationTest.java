package com.ca.attendance.web;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class WebAccessIntegrationTest extends WebTestSupport {
    @Test
    void noLocalPrivilegesAndNoBearerFallback() throws Exception {
        mvc.perform(get("/api/access/context")).andExpect(jsonPath("$.mode").value("WEB"))
                .andExpect(jsonPath("$.kioskAvailable").value(false));
        mvc.perform(get("/api/health")).andExpect(jsonPath("$.databaseType").doesNotExist());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " +
                tokens.issue(1, "MEMBER", "测试", com.ca.attendance.common.Role.MEMBER)))
                .andExpect(status().isUnauthorized());
        var admin = login("ADMIN");
        for (String path : List.of("/api/setup/status", "/api/public/attendance/lookup", "/api/public/schedules/week")) {
            mvc.perform(admin.with(get(path))).andExpect(status().is4xxClientError());
        }
        mvc.perform(admin.with(post("/api/desktop/shutdown"))).andExpect(status().is4xxClientError());
        mvc.perform(admin.with(post("/api/setup/initialize"))).andExpect(status().is4xxClientError());
        mvc.perform(post("/api/auth/login").header("Origin", "https://other.example"))
                .andExpect(status().isForbidden());
    }

    @Test
    void versionBindsOldFormsToOriginalCookieAndRejectsCrossSiteRequests() throws Exception {
        var a = login("MEMBER");
        var b = login("MINISTER", a.cookie());
        mvc.perform(a.with(get("/api/auth/me"))).andExpect(status().isUnauthorized())
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/auth/logout").cookie(b.cookie()).header("Origin", "https://ca.example")
                .header("X-Session-Version", a.version())).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/logout").cookie(b.cookie()).header("X-Session-Version", b.version()))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/session").cookie(b.cookie())).andExpect(jsonPath("$.sessionVersion").value(b.version()));
        mvc.perform(b.with(get("/api/auth/me"))).andExpect(jsonPath("$.role").value("MINISTER"));
        mvc.perform(b.with(post("/api/auth/logout"))).andExpect(status().isOk())
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(b.with(get("/api/auth/me"))).andExpect(status().isUnauthorized());
    }

    @Test
    void firstLoginMustRotateAndAllExistingSessionsAreRevoked() throws Exception {
        jdbc.update("UPDATE users SET must_change_password=1 WHERE role='MEMBER'");
        var a = login("MEMBER");
        var b = login("MEMBER");
        mvc.perform(a.with(get("/api/auth/me"))).andExpect(status().isForbidden());
        mvc.perform(a.with(post("/api/auth/change-password")).contentType("application/json")
                .content("{\"oldPassword\":\"test-only\",\"newPassword\":\"rotated-test\"}")).andExpect(status().isOk());
        mvc.perform(b.with(get("/api/auth/session"))).andExpect(status().isUnauthorized());
        mvc.perform(a.with(get("/api/auth/session"))).andExpect(status().isUnauthorized());
    }

    @Test
    void membersOnlySeeTheirSessionsAndAdminsCanRevoke() throws Exception {
        var member = login("MEMBER");
        var president = login("PRESIDENT");
        var admin = login("ADMIN");
        mvc.perform(member.with(get("/api/auth/sessions"))).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(member.with(get("/api/auth/history"))).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(member.with(get("/api/auth/history?userId=0"))).andExpect(status().isForbidden());
        mvc.perform(member.with(get("/api/schedules"))).andExpect(status().isForbidden());
        mvc.perform(president.with(get("/api/auth/sessions?all=true"))).andExpect(status().isForbidden());
        mvc.perform(admin.with(get("/api/auth/sessions?all=true"))).andExpect(jsonPath("$.length()").value(3));
        String id = json.readTree(mvc.perform(president.with(get("/api/auth/sessions")))
                .andReturn().getResponse().getContentAsByteArray()).get(0).get("id").asString();
        mvc.perform(member.with(delete("/api/auth/sessions/" + id))).andExpect(status().isNotFound());
        mvc.perform(admin.with(delete("/api/auth/sessions/" + id))).andExpect(status().isOk());
        mvc.perform(president.with(get("/api/auth/me"))).andExpect(status().isUnauthorized());
    }

    @Test
    void presidentCanCreateButNotDownloadBackupOrResetPassword() throws Exception {
        var president = login("PRESIDENT");
        var admin = login("ADMIN");
        String name = json.readTree(mvc.perform(president.with(post("/api/maintenance/backups")))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).get("filename").asString();
        mvc.perform(president.with(get("/api/maintenance/backups/" + name))).andExpect(status().isForbidden());
        mvc.perform(president.with(post("/api/users/1/reset-password"))).andExpect(status().isForbidden());
        mvc.perform(admin.with(get("/api/maintenance/backups/" + name))).andExpect(status().isOk());
    }

    @Test
    void webCreationAndImportGenerateInitialsButReimportPreservesExistingHash() throws Exception {
        var admin = login("ADMIN");
        mvc.perform(admin.with(post("/api/users")).contentType("application/json")
                .content("{\"studentNo\":\"1004123456\",\"name\":\"李华\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(true));
        String query = "SELECT password_hash FROM users WHERE student_no=?";
        String hash = jdbc.queryForObject(query, String.class, "1004123456");
        assertThat(encoder.matches("lh123456", hash)).isTrue();
        assertThat(encoder.matches("123456", hash)).isFalse();
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook();
             var bytes = new java.io.ByteArrayOutputStream()) {
            var sheet = book.createSheet("成员");
            int i = 0;
            for (String[] values : List.of(new String[]{"学号","姓名","手机号","学院","年级","QQ"},
                    new String[]{"1004123456","李明"}, new String[]{"99000001","张三"})) {
                var row = sheet.createRow(i++);
                for (int j = 0; j < values.length; j++) row.createCell(j).setCellValue(values[j]);
            }
            book.write(bytes);
            var file = new org.springframework.mock.web.MockMultipartFile(
                    "file", "members.xlsx", "application/octet-stream", bytes.toByteArray());
            mvc.perform(admin.with(multipart("/api/users/import").file(file))).andExpect(status().isConflict());
            String token=json.readTree(mvc.perform(admin.with(multipart("/api/users/import/preview").file(file)))
                    .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).get("token").asString();
            mvc.perform(admin.with(multipart("/api/users/import").file(file).param("previewToken",token)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.created").value(1))
                    .andExpect(jsonPath("$.updated").value(1));
        }
        assertThat(jdbc.queryForObject(query, String.class, "1004123456")).isEqualTo(hash);
        assertThat(encoder.matches("zs000001", jdbc.queryForObject(query, String.class, "99000001"))).isTrue();
    }

    @Test
    void disabledAndDemotedUsersLoseSessionsAndNewDeviceLimitEvictsOldest() throws Exception {
        var first = login("MEMBER");
        var second = login("MEMBER");
        login("MEMBER");
        login("MEMBER");
        mvc.perform(first.with(get("/api/auth/me"))).andExpect(status().isUnauthorized());
        mvc.perform(second.with(get("/api/auth/me"))).andExpect(status().isOk());
        jdbc.update("UPDATE users SET status='DISABLED' WHERE role='MEMBER'");
        mvc.perform(second.with(get("/api/auth/me"))).andExpect(status().isUnauthorized());
        var leader = login("PRESIDENT");
        jdbc.update("UPDATE users SET role='MEMBER' WHERE role='PRESIDENT'");
        mvc.perform(leader.with(get("/api/maintenance/backups"))).andExpect(status().isUnauthorized());
    }

}
