package com.ca.attendance.export;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.WebRevisions;
import com.sun.net.httpserver.HttpExchange;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.*;
import static com.ca.attendance.export.ReportEngine.*;

/** Loopback preview only. Input is the current page's synthetic rows. No Spring, files or SQL. */
public final class PreviewReports {
    private static final JsonMapper JSON=JsonMapper.builder().build();
    public record Fixture(boolean admin,Config config,String revision,String ledger,List<Integer> weekdays,List<String> periods,
                          Map<String,List<Map<String,Object>>> data) {}

    public static void handle(HttpExchange http) throws IOException {
        try (http) {
            var headers=http.getRequestHeaders();
            String origin=headers.getFirst("Origin");
            String path=http.getRequestURI().getPath();
            if (!"POST".equals(http.getRequestMethod()) || !"fixture".equals(headers.getFirst("X-Preview"))
                    || !("http://127.0.0.1:8080".equals(origin) || "http://localhost:8080".equals(origin))
                    || !Set.of("/__report/options","/__report/preview","/__report/excel").contains(path)) {
                http.sendResponseHeaders(403,-1);
                return;
            }
            byte[] input=http.getRequestBody().readNBytes(8*1024*1024+1);
            if (input.length>8*1024*1024) { http.sendResponseHeaders(413,-1); return; }
            byte[] bytes;
            boolean download=path.endsWith("/excel");
            int status=200;
            try {
                var f=JSON.readValue(input,Fixture.class);
                if (path.endsWith("/options")) bytes=JSON.writeValueAsBytes(layouts(f.admin));
                else if (f.config.output()!=null) {
                    var range=f.config.range().equals("ALL")?Map.<String,String>of():Map.of("from",f.config.from(),"to",f.config.to());
                    var r=ReportBooks.build(f.config,f.admin,f.data,range,f.weekdays,f.periods);
                    r.check(f.revision);
                    bytes=download?excel(f.config,r):JSON.writeValueAsBytes(r.preview());
                }
                else if (f.ledger!=null) bytes=ledger(f,download);
                else {
                    var data=f.data;
                    var rows=f.config.source().equals("stats")
                            ? summary(data.get("members"),data.get("attendance"),data.get("training"))
                            : data.get(f.config.source());
                    var report=run(f.config,f.admin,rows);
                    report.check(f.revision);
                    bytes=download ? excel(f.config,report) : JSON.writeValueAsBytes(report.preview());
                }
            } catch (RuntimeException ex) {
                status=ex instanceof ApiException e ? e.status().value() : 400;
                bytes=(ex instanceof ApiException ? ex.getMessage() : "请检查报表条件").getBytes(StandardCharsets.UTF_8);
            }
            http.getResponseHeaders().set("Content-Type",status!=200 ? "text/plain; charset=utf-8" :
                    download ? "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" : "application/json");
            http.getResponseHeaders().set("Cache-Control","no-store");
            http.sendResponseHeaders(status,bytes.length);
            http.getResponseBody().write(bytes);
        }
    }
    private static byte[] ledger(Fixture f,boolean download) {
        LocalDate start=LocalDate.parse(f.config.from()), end=LocalDate.parse(f.config.to());
        if (start.isAfter(end) || end.toEpochDay()-start.toEpochDay()>3660
                || !Set.of("weekly","monthly","semester").contains(f.ledger)) throw ApiException.badRequest("日期范围无效");
        var doc=AttendanceLedgerService.build(f.ledger,start,end,f.weekdays,f.data.get("attendance"));
        String revision=WebRevisions.fingerprint(doc);
        if (f.revision!=null && !f.revision.equals(revision)) throw ApiException.conflict("请重新预览");
        return download ? AttendanceLedgerWorkbook.write(doc) :
                JSON.writeValueAsBytes(new AttendanceLedgerService.Preview(doc,revision,doc.rows().stream().limit(50).toList()));
    }
    public static void main(String[] args) throws IOException {
        // Resolve runtime libraries locally. Do not include them in the development jar.
        var manifest=new java.util.jar.Manifest();
        var attributes=manifest.getMainAttributes();
        attributes.putValue("Manifest-Version","1.0");
        attributes.putValue("Main-Class","FrameworkPreview");
        String classPath=Arrays.stream(args[0].split(java.io.File.pathSeparator))
                .map(path->new java.io.File(path).toURI().toASCIIString()).collect(java.util.stream.Collectors.joining(" "));
        attributes.putValue("Class-Path","classes/ "+classPath);
        manifest.write(System.out);
    }
}
