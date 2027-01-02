package com.ca.attendance.auth;

import com.ca.attendance.access.RolePermissionPolicy;
import com.ca.attendance.common.*;
import com.ca.attendance.config.SecurityBeans;
import com.ca.attendance.user.UserRepository;
import com.sun.net.httpserver.HttpExchange;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;

/** Authentication for the loopback-only V14 reader. No demo identities and no writes to users. */
public final class LocalAccess {
    private static final String COOKIE="__Host-ca-local-read";
    private static final WebSecurityPolicy.Rules RULES=new WebSecurityPolicy.Rules(2,3,8,5,10,5);
    private static final AuthService.LoginContext SOURCE=new AuthService.LoginContext(true,"127.0.0.1","local reader");
    private final UserRepository users;
    private final LoginAttemptGuard guard=new LoginAttemptGuard();
    private final TokenService tokens=new TokenService(RULES.sessionHours());
    private final PasswordEncoder passwords=new SecurityBeans().passwordEncoder();
    private final String unknown=passwords.encode(UUID.randomUUID().toString());
    private final JsonMapper json=JsonMapper.builder().build();
    public LocalAccess(JdbcTemplate db) {
        users=new UserRepository(db);
        guard.configure(RULES);
    }

    private String cookie(HttpExchange x) {
        String token=null;
        for (String header:x.getRequestHeaders().getOrDefault("Cookie",List.of())) {
            for (String pair:header.split(";")) {
                String part=pair.trim();
                if (part.startsWith(COOKIE+"=")) {
                    if (token!=null) throw ApiException.unauthorized("请重新登录");
                    token=part.substring(COOKIE.length()+1);
                }
            }
        }
        return Objects.toString(token,"");
    }
    public record Credentials(String studentNo,String password) {}
    private UserRepository.UserLoginRow verify(String number,String password) {
        if (number==null || !number.matches("[0-9]{1,32}") || password==null || password.isBlank() || password.length()>256)
            throw ApiException.badRequest("请输入学号和密码");
        guard.requireAllowed(number,SOURCE);
        var row=users.findLoginByStudentNo(number);
        boolean matches=passwords.matches(password,row.map(UserRepository.UserLoginRow::passwordHash).orElse(unknown));
        if (!matches || row.isEmpty() || !"ACTIVE".equals(row.get().status())) {
            guard.recordFailure(number,SOURCE);
            throw ApiException.unauthorized("账号或密码不正确，或账号已停用");
        }
        guard.recordSuccess(number,SOURCE);
        if (row.get().mustChangePassword()) throw ApiException.forbidden("账号需要先修改初始密码，请使用已完成改密的账号");
        RolePermissionPolicy.require(row.get().role(),RolePermissionPolicy.Permission.REMOTE_ADMIN,"账号无权登录");
        return row.get();
    }
    public byte[] login(HttpExchange x,byte[] body) {
        var input=json.readValue(body,Credentials.class);
        var row=verify(input.studentNo(),input.password());
        String token=tokens.issue(row.id(),row.studentNo(),row.name(),row.role());
        var session=tokens.bindBrowser(token,cookie(x),"本机只读",RULES);
        x.getResponseHeaders().set("Set-Cookie",COOKIE+"="+token+"; Path=/; HttpOnly; Secure; SameSite=Strict");
        return identity(session);
    }
    private byte[] identity(TokenService.Session session) {
        return json.writeValueAsBytes(Map.of("id",session.user().id(),"role",session.user().role(),
                "sessionVersion",session.version(),"expiresAt",session.user().expiresAt().toEpochMilli()));
    }
    public byte[] authorize(HttpExchange x,boolean restore) {
        var session=tokens.session(cookie(x));
        var account=session.user();
        if(!restore && !session.version().equals(x.getRequestHeaders().getFirst("X-Session-Version")))
            throw ApiException.unauthorized("登录已切换");
        var row=users.findLoginByStudentNo(account.studentNo()).orElseThrow(()->ApiException.unauthorized("账号失效"));
        if (row.id()!=account.id() || row.role()!=account.role() || row.mustChangePassword() || !"ACTIVE".equals(row.status())) {
            tokens.revoke(cookie(x));
            throw ApiException.unauthorized("账号状态已变化");
        }
        AuthContext.set(account);
        return identity(session);
    }
    public void confirm(HttpExchange x,byte[] body) {
        var current=AuthContext.current();
        try { verify(current.studentNo(),json.readTree(body).path("password").asString("")); }
        catch(ApiException ex) { if(ex.status().value()==401) throw ApiException.forbidden("验证失败"); throw ex; }
        tokens.verified(cookie(x));
    }
    public void sensitive(HttpExchange x) {
        if (!tokens.recentlyVerified(tokens.session(cookie(x)), RULES.verifyMinutes()))
            throw new ApiException(org.springframework.http.HttpStatus.PRECONDITION_REQUIRED,"请重新验证");
    }
    public void logout(HttpExchange x) {
        tokens.revoke(cookie(x));
        x.getResponseHeaders().set("Set-Cookie",COOKIE+"=; Max-Age=0; Path=/; HttpOnly; Secure; SameSite=Strict");
    }
}
