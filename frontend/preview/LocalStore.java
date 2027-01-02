package com.ca.attendance.export;

import com.ca.attendance.access.RolePermissionPolicy;
import com.ca.attendance.access.WorkspaceQuery;
import com.ca.attendance.auth.*;
import com.ca.attendance.common.*;
import com.ca.attendance.settings.DutyWeekdayService;
import com.sun.net.httpserver.HttpExchange;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;

import static com.ca.attendance.access.RolePermissionPolicy.Permission.*;
import static com.ca.attendance.export.ReportEngine.*;

/** Loopback only. Opens an existing V14 database in SQLite read-only mode. Never starts migrations. */
public final class LocalStore {
    private final JsonMapper json=JsonMapper.builder().build();
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final LocalAccess access;
    private final CustomExportService reports;
    private final DutyWeekdayService weekdays;
    private final WorkspaceQuery workspace;
    public LocalStore(Path file) throws IOException {
        if(!Files.isRegularFile(file) || Files.isSymbolicLink(file)) throw new IOException("请指定已有的项目数据库");
        var ds=new DriverManagerDataSource("jdbc:sqlite:"+file.toRealPath().toUri()+"?mode=ro&busy_timeout=2500");
        db=new JdbcTemplate(ds);
        tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        if(db.queryForObject("PRAGMA user_version",Integer.class)!=com.ca.attendance.config.DatabaseMigrator.WEB_VERSION)
            throw new IOException("本机只读入口仅适用于 V14");
        access=new LocalAccess(db);
        reports=new CustomExportService(db,null,null);
        weekdays=new DutyWeekdayService(db,null);
        workspace=new WorkspaceQuery(db,weekdays,json);
    }
    private boolean allowed(RolePermissionPolicy.Permission p) {
        return RolePermissionPolicy.allows(AuthContext.current().role(),p);
    }
    private List<Map<String,Object>> rows(String source,Map<String,String> range) {
        var rows=reports.reportRows(source,range);
        if (source.equals("members") && !allowed(OPERATION_LOGS))
            return rows.stream().filter(r->!"管理员".equals(r.get("role"))).toList();
        return rows;
    }
    private Map<String,String> range(Config c) {
        LocalDate now=LocalDate.now(ZoneId.of("Asia/Shanghai"));
        var monday=now.minusDays(now.getDayOfWeek().getValue()-1);
        return switch(c.range()) {
            case "ALL" -> Map.of();
            case "CUSTOM" -> Map.of("from",c.from(),"to",c.to());
            case "WEEK" -> Map.of("from",monday.toString(),"to",monday.plusDays(6).toString());
            case "MONTH" -> Map.of("from",now.withDayOfMonth(1).toString(),"to",now.withDayOfMonth(now.lengthOfMonth()).toString());
            default -> throw ApiException.badRequest("该库未配置学期，请手动选择日期");
        };
    }
    private byte[] report(HttpExchange x,byte[] body,boolean file) {
        var request=json.readValue(body,ReportController.Request.class);
        var c=request.config();
        boolean admin=allowed(OPERATION_LOGS);
        validate(c,admin);
        if(c.source().equals("logs")) access.sensitive(x);
        var dates=range(c);
        if(c.output()!=null){
            var result=tx.execute(st->ReportBooks.query(c,admin,dates,this::rows,db,true));
            result.check(request.revision());
            return file ? excel(c,result) : json.writeValueAsBytes(result.preview());
        }
        var values=tx.execute(status->c.source().equals("stats")
                ? summary(rows("members",Map.of()),rows("attendance",dates),rows("training",dates))
                : rows(c.source(),dates));
        var result=run(c,admin,values);
        result.check(request.revision());
        return file ? excel(c,result) : json.writeValueAsBytes(result.preview());
    }
    private byte[] ledger(byte[] body,boolean file) {
        var request=json.readValue(body,AttendanceLedgerService.Request.class);
        var prepared=tx.execute(st -> new AttendanceLedgerService(db,weekdays,null,json).prepare(request));
        var doc=prepared.document();
        if(!file) return json.writeValueAsBytes(new AttendanceLedgerService.Preview(doc,prepared.revision(),
                doc.rows().stream().limit(50).toList()));
        if(!prepared.revision().equals(request.revision())) throw ApiException.conflict("数据已变化，请重新预览");
        return AttendanceLedgerWorkbook.write(doc);
    }
    private byte[] route(HttpExchange x,String path,byte[] body) {
        var op=x.getRequestMethod()+" "+path;
        if(op.equals("POST /api/auth/login")) return access.login(x,body);
        boolean session=op.equals("GET /api/auth/session");
        byte[] identity=access.authorize(x,session);
        if(session)return identity;
        if(op.equals("POST /api/auth/logout")) {access.logout(x);return new byte[0];}
        if(op.equals("POST /api/auth/verify")) {access.confirm(x,body);return new byte[0];}
        if(op.equals("GET /api/local/workspace"))return json.writeValueAsBytes(tx.execute(st->workspace.snapshot()));
        if(!allowed(DATA_CENTER)) throw ApiException.forbidden("没有数据中心权限");
        return switch(op) {
            case "GET /api/exports/reports/options" -> json.writeValueAsBytes(Map.of(
                    "grades",rows("members",Map.of()).stream().map(r->Objects.toString(r.get("grade"),"")).filter(g->!g.isBlank()).distinct().sorted().toList(),"layouts",layouts(allowed(OPERATION_LOGS)),"sessions",workspace.sessions(false),"terms",List.of()));
            case "POST /api/exports/reports/preview","POST /api/exports/reports/excel" -> report(x,body,path.endsWith("/excel"));
            case "POST /api/exports/attendance/templates/preview","POST /api/exports/attendance/templates/excel" -> ledger(body,path.endsWith("/excel"));
            default -> throw ApiException.forbidden("本机只读入口不允许此操作");
        };
    }
    public void handle(HttpExchange x) throws IOException {
        try(x) {
            var h=x.getRequestHeaders();
            var response=x.getResponseHeaders();
            String path=x.getRequestURI().getPath();
            int status=200;
            byte[] bytes;
            response.set("Cache-Control","no-store");
            response.set("X-Content-Type-Options","nosniff");
            try {
                String origin=h.getFirst("Origin");
                if(!"127.0.0.1:8080".equals(h.getFirst("Host")) || !x.getRemoteAddress().getAddress().isLoopbackAddress()
                      || ((!"GET".equals(x.getRequestMethod()) || origin!=null) && !"http://127.0.0.1:8080".equals(origin))
                      || ("POST".equals(x.getRequestMethod()) && !"application/json".equalsIgnoreCase(h.getFirst("Content-Type"))))
                    throw ApiException.forbidden("请求来源无效");
                byte[] body=x.getRequestBody().readNBytes(131073);
                if(body.length>131072) throw ApiException.badRequest("请求过大");
                bytes=route(x,path,body);
            } catch(ApiException ex) {status=ex.status().value();bytes=new byte[0];}
              catch(RuntimeException ex) {status=400;bytes=new byte[0];}
            finally {AuthContext.clear();}
            response.set("Content-Type",path.endsWith("/excel")?"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":"application/json");
            x.sendResponseHeaders(status,bytes.length==0?-1:bytes.length);
            if(bytes.length>0)x.getResponseBody().write(bytes);
        }
    }
}
