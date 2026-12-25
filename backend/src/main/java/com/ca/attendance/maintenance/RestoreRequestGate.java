package com.ca.attendance.maintenance;

import com.ca.attendance.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

@Component
public class RestoreRequestGate implements HandlerInterceptor {
    private static final String LEASE = RestoreRequestGate.class.getName() + ".lease";
    private final ReentrantReadWriteLock access = new ReentrantReadWriteLock();

    @Target(ElementType.METHOD)
    @Retention(RetentionPolicy.RUNTIME)
    public @interface Exclusive {}

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        boolean restore = handler instanceof HandlerMethod method && method.hasMethodAnnotation(Exclusive.class);
        Lock lease = restore ? access.writeLock() : access.readLock();
        if (lease.tryLock()) {
            request.setAttribute(LEASE, lease);
            return true;
        }
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, restore
                ? "仍有业务请求正在处理，请稍后再恢复备份"
                : "系统正在恢复备份，请稍后再试");
    }

    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response, Object handler, Exception ex) {
        if (request.getAttribute(LEASE) instanceof Lock lease) {
            request.removeAttribute(LEASE);
            lease.unlock();
        }
    }
}
