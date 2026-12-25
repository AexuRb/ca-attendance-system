package com.ca.attendance.config;

import com.ca.attendance.auth.AuthInterceptor;
import com.ca.attendance.maintenance.RestoreRequestGate;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {
    private final AuthInterceptor authInterceptor;
    private final RestoreRequestGate restoreRequestGate;

    public WebConfig(AuthInterceptor authInterceptor, RestoreRequestGate restoreRequestGate) {
        this.authInterceptor = authInterceptor;
        this.restoreRequestGate = restoreRequestGate;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(restoreRequestGate).addPathPatterns("/api/**");
        registry.addInterceptor(authInterceptor).addPathPatterns("/api/**");
    }
}
