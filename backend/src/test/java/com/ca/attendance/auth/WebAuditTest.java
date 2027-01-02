package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.maintenance.WebMaintenance;
import com.ca.attendance.user.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.Map;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class WebAuditTest {
    @Test void wrongPasswordLinksTheAccountWithoutExposingTheReason() {
        var users = mock(UserRepository.class);
        var account = new UserRepository.UserLoginRow(42L,"test","Test","hash",Role.MEMBER,"ACTIVE",false);
        when(users.findLoginByStudentNo("test")).thenReturn(Optional.of(account));
        var logs = mock(OperationLogService.class);
        var events = new AuthenticationEventService(mock(JdbcTemplate.class), logs);
        var service = new AuthService(users,null,mock(PasswordEncoder.class),null,null,new LoginAttemptGuard(),events);
        var ctx = new AuthService.LoginContext(true,"127.0.0.1","browser",true);
        assertThatThrownBy(() -> service.login("test","incorrect",ctx)).hasMessage("学号或密码错误");
        assertThatThrownBy(() -> service.login("missing","incorrect",ctx)).hasMessage("学号或密码错误");
        verify(logs).logWebAuthentication("WEB_LOGIN_FAILURE",account,"test","127.0.0.1","browser","学号或密码错误");
        verify(logs).logWebAuthentication("WEB_LOGIN_FAILURE",null,"missing","127.0.0.1","browser","学号或密码错误");
        events.recordVerificationFailure(account,ctx,false);
        verify(logs).logWebAuthentication("VERIFY_FAILURE",account,"test","127.0.0.1","browser","身份确认失败");
    }

    @Test void loginFailureKeepsTargetButDoesNotClaimTheAccountActed() {
        var db = mock(JdbcTemplate.class);
        when(db.queryForObject(anyString(),eq(Long.class),any(Object[].class))).thenReturn(1L);
        var logs = new OperationLogService(db,new ObjectMapper());
        var account = new UserRepository.UserLoginRow(42L,"test","Test","hash",Role.MEMBER,"ACTIVE",false);
        for (var action : new String[]{"WEB_LOGIN_FAILURE","WEB_LOGIN_LOCKED","WEB_LOGIN_SUCCESS","VERIFY_FAILURE"}) {
            logs.logWebAuthentication(action,account,"test","ip","browser","reason");
            var args = org.mockito.ArgumentCaptor.forClass(Object[].class);
            verify(db).queryForObject(anyString(),eq(Long.class),args.capture());
            assertThat(args.getValue()[5]).isEqualTo(42L);
            if (action.equals("WEB_LOGIN_FAILURE") || action.equals("WEB_LOGIN_LOCKED"))
                assertThat(args.getValue()[0]).isNull();
            else assertThat(args.getValue()[0]).isEqualTo(42L);
            clearInvocations(db);
        }
    }

    @Test void exportLeavesUnknownDurationsBlankAndCountsOnlineTime() {
        var now = java.time.LocalDateTime.parse("2026-12-28T00:10:00");
        String start = "2026-12-27 23:00:00";
        assertThat(WebAudit.duration(start,null,"",now)).isEmpty();
        assertThat(WebAudit.duration(start,null,"已失效",now)).isEmpty();
        assertThat(WebAudit.duration(start,null,"在线",now)).isEqualTo("1 小时 10 分钟");
        assertThat(WebAudit.duration(start,"2026-12-27 23:00:30","已退出",now)).isEqualTo("30 秒");
    }

    @Test void sessionLifecycleUsesIndependentLogIdsAndActualExpiry() {
        Clock clock = mock(Clock.class);
        Instant start = Instant.parse("2026-12-01T00:00:00Z");
        when(clock.instant()).thenReturn(start);
        TokenService tokens = new TokenService(12,clock);
        var rules = new WebSecurityPolicy.Rules(1,1,8,5,10,5);
        String first = tokens.issue(1,"test","Test",Role.MEMBER,241L);
        tokens.bindBrowser(first,"","agent",rules);
        tokens.verified(first);
        String second = tokens.issue(1,"test","Test",Role.MEMBER,242L);
        tokens.bindBrowser(second,"","agent",rules);
        assertThat(tokens.activeLogins()).containsExactly(242L);
        assertThat(tokens.pendingEnd()).isEqualTo(new TokenService.End(241,start,"超出登录设备上限"));
        tokens.recorded(tokens.pendingEnd());
        when(clock.instant()).thenReturn(start.plusSeconds(3900));
        assertThat(tokens.activeLogins()).isEmpty();
        assertThat(tokens.pendingEnd()).isEqualTo(new TokenService.End(242,start.plusSeconds(3600),"会话到期"));
        tokens.recorded(tokens.pendingEnd());
        String last = tokens.issue(1,"test","Test",Role.MEMBER,243L);
        tokens.logout(last);
        tokens.logout(last);
        assertThat(tokens.pendingEnd().reason()).isEqualTo("主动退出");
        tokens.recorded(tokens.pendingEnd());
        assertThat(tokens.pendingEnd()).isNull();
    }

    @Test void personalHistoryDoesNotRevealTheFullAddressOrRawAgent() {
        assertThat(WebAudit.masked("198.51.100.12")).isEqualTo("198.51.100.*");
        assertThat(WebAudit.masked("2001:db8:1::1")).isEqualTo("2001:db8:*");
        assertThat(WebAudit.masked("::1")).isEqualTo("***");
        assertThat(WebAudit.browser("Chrome/131.0.0 Safari/537.36 Edg/133.2")).isEqualTo("Edge 133.2");
        assertThat(WebAudit.browser("custom value")).isEmpty();
    }

    @Test void adminOnlyOperationsRejectOtherRolesBeforeReading() {
        var api = new WebAudit(null,null,null);
        for (Role role : new Role[]{Role.MEMBER,Role.PRESIDENT,Role.MINISTER}) {
            AuthContext.set(new AuthUser(1,"test","Test",role,Instant.MAX));
            try {
                assertThatThrownBy(() -> api.list(Map.of(),1,null)).isInstanceOf(ApiException.class);
                assertThatThrownBy(() -> api.export(Map.of(),1,1)).isInstanceOf(ApiException.class);
            } finally { AuthContext.clear(); }
        }
    }

    @Test void legacyPolicyRemainsReadableAndDisabledJobsStayDisabled() {
        var json = new ObjectMapper();
        var policy = json.readValue("{\"enabled\":false,\"message\":\"\",\"backupHours\":12,\"logDays\":0}",WebMaintenance.Policy.class);
        assertThat(policy.businessDays()).isZero();
        assertThat(policy.backupHours()).isEqualTo(12);
        assertThatThrownBy(() -> new WebMaintenance.Policy(false,"",0,365,29)).isInstanceOf(ApiException.class);
    }
}
