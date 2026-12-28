package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

final class WebCookies {
    static final String NAME = "__Host-ca-session";
    static final String VERSION = "X-Session-Version";

    static String token(HttpServletRequest request) {
        String found = null;
        if (request.getCookies() != null) {
            for (var cookie : request.getCookies()) {
                if (NAME.equals(cookie.getName())) {
                    if (found != null) throw ApiException.unauthorized("请重新登录");
                    found = cookie.getValue();
                }
            }
        }
        return found == null ? "" : found;
    }

    static void issue(HttpServletResponse response, String token) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(NAME, token)
                .secure(true).httpOnly(true).sameSite("Strict").path("/").build().toString());
    }

    private WebCookies() {}
}
