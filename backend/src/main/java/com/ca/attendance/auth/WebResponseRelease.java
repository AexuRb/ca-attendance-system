package com.ca.attendance.auth;

import org.springframework.context.annotation.Profile;
import org.springframework.core.MethodParameter;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.http.server.ServletServerHttpRequest;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyAdvice;

/** 控制器事务已经结束。已物化的响应不占用读写锁等待客户端接收。 */
@RestControllerAdvice
@Profile("web")
public class WebResponseRelease implements ResponseBodyAdvice<Object> {
    private final WebAccess access;
    public WebResponseRelease(WebAccess access) { this.access = access; }

    @Override
    public boolean supports(MethodParameter type, Class<? extends HttpMessageConverter<?>> converter) {
        return true;
    }

    @Override
    public Object beforeBodyWrite(Object body, MethodParameter type, MediaType mediaType,
            Class<? extends HttpMessageConverter<?>> converter, ServerHttpRequest request, ServerHttpResponse response) {
        if (request instanceof ServletServerHttpRequest servlet) {
            if (body instanceof FileSystemResource file) {
                // 获取稳定的文件句柄后即释放门锁，由 Spring 负责关闭响应流。
                return new InputStreamResource(() -> {
                    var input = java.nio.file.Files.newInputStream(file.getFile().toPath(),
                            java.nio.file.LinkOption.NOFOLLOW_LINKS);
                    access.release(servlet.getServletRequest());
                    return input;
                });
            }
            if (!(body instanceof Resource)) access.release(servlet.getServletRequest());
        }
        return body;
    }
}
