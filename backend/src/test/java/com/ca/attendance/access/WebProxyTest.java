package com.ca.attendance.access;

import com.ca.attendance.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.*;

class WebProxyTest {
    @Test void onlyConfiguredLoopbackProxyCanSupplyOneNumericAddress() {
        var env = new MockEnvironment();
        env.setActiveProfiles("web");
        var policy = new RemoteAccessPolicy(0);
        var request = new MockHttpServletRequest();
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Forwarded-For","192.0.2.10");
        request.addHeader("X-Real-IP","192.0.2.20");
        policy.detectWebProfile(env);
        assertThat(policy.loginContext(request).clientAddress()).isEqualTo("127.0.0.1");
        policy.detectWebProfile(env.withProperty("app.web.trust-local-proxy","true"));
        assertThat(policy.loginContext(request).clientAddress()).isEqualTo("192.0.2.20");
        request.setRemoteAddr("192.0.2.30");
        assertThat(policy.loginContext(request).clientAddress()).isEqualTo("192.0.2.30");
        request.setRemoteAddr("127.0.0.1");
        request.addHeader("X-Real-IP","192.0.2.40");
        assertThatThrownBy(() -> policy.loginContext(request)).isInstanceOf(ApiException.class);
        request.removeHeader("X-Real-IP");
        request.addHeader("X-Real-IP","arbitrary.invalid");
        assertThatThrownBy(() -> policy.loginContext(request)).isInstanceOf(ApiException.class);
    }
}
