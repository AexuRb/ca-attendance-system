package com.ca.attendance.web;

import com.ca.attendance.auth.TokenService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.web.origin=https://ca.example")
@ActiveProfiles("web")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
abstract class WebTestSupport {
    @TempDir static Path root;
    @DynamicPropertySource static void storage(DynamicPropertyRegistry registry) {
        registry.add("app.storage.root", () -> root.toString());
    }
    @Autowired WebApplicationContext context;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder encoder;
    @Autowired TokenService tokens;
    @Autowired ObjectMapper json;
    MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).build();
        tokens.revokeAll();
        for (String table : List.of("repair_cases", "web_devices", "web_receipts", "operation_logs", "public_attendance_submissions",
                "attendance_records", "training_sessions", "web_announcements")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("DELETE FROM app_settings WHERE setting_key LIKE 'web.%'");
        jdbc.update("DELETE FROM users");
        String password = encoder.encode("test-only");
        for (String role : List.of("MEMBER", "MINISTER", "PRESIDENT", "ADMIN")) {
            jdbc.update("""
                    INSERT INTO users(student_no,name,password_hash,role,status,must_change_password)
                    VALUES (?,?,?,?,'ACTIVE',0)
                    """, role, "测试" + role, password, role);
        }
    }

    Browser login(String user, Cookie... prior) throws Exception {
        var request = post("/api/auth/login").header("Origin", "https://ca.example")
                .contentType("application/json")
                .content("{\"studentNo\":\"" + user + "\",\"password\":\"test-only\"}");
        if (prior.length > 0) request.cookie(prior);
        var response = mvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.token").doesNotExist()).andReturn().getResponse();
        assertThat(response.getHeader("Set-Cookie")).contains("Secure", "HttpOnly", "SameSite=Strict", "Path=/")
                .doesNotContain("Max-Age", "Domain=");
        return new Browser(response.getCookie("__Host-ca-session"),
                json.readTree(response.getContentAsByteArray()).get("sessionVersion").asString());
    }

    JsonNode call(Browser user, AbstractMockHttpServletRequestBuilder<?> request,
                  Object body, int expected) throws Exception {
        if (user != null) user.with(request);
        else request.header("Origin", "https://ca.example");
        if (body != null) request.contentType("application/json").content(json.writeValueAsBytes(body));
        var result = mvc.perform(request).andReturn().getResponse();
        assertThat(result.getStatus()).as("%s", result.getContentAsString()).isEqualTo(expected);
        return json.readTree(result.getContentAsByteArray());
    }

    record Browser(Cookie cookie, String version) {
        AbstractMockHttpServletRequestBuilder<?> with(AbstractMockHttpServletRequestBuilder<?> request) {
            return request.cookie(cookie).header("Origin", "https://ca.example").header("X-Session-Version", version);
        }
    }
}
