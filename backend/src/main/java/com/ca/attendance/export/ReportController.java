package com.ca.attendance.export;

import com.ca.attendance.auth.WebSecurityPolicy;
import com.ca.attendance.common.DownloadFilename;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.settings.AcademicCalendar;
import com.ca.attendance.settings.WebSettingsStore.Versioned;
import org.springframework.context.annotation.Profile;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import static com.ca.attendance.export.ReportEngine.*;
import static com.ca.attendance.export.ReportTemplates.*;

@Profile("web")
@RestController
@RequestMapping("/api/exports/reports")
public class ReportController {
    private final CustomExportService source;
    private final ReportTemplates templates;
    private final AcademicCalendar calendar;
    private final WebSecurityPolicy security;
    private final Clock clock;
    private final TransactionOperations tx;
    private final OperationLogService audit;
    private final JdbcTemplate jdbc;

    public ReportController(CustomExportService source, ReportTemplates templates, AcademicCalendar calendar,
                            WebSecurityPolicy security, Clock clock, TransactionOperations tx,
                            OperationLogService audit, JdbcTemplate jdbc) {
        this.source=source;
        this.templates=templates;
        this.calendar=calendar;
        this.security=security;
        this.clock=clock;
        this.tx=tx;
        this.audit=audit;
        this.jdbc=jdbc;
    }
    public record Request(Config config,String revision) {}
    @GetMapping("/options")
    public Map<String,Object> options() {
        boolean admin=authorize();
        return Map.of("grades",jdbc.queryForList("SELECT DISTINCT grade FROM users WHERE grade IS NOT NULL AND grade<>''"+(admin?"":" AND role<>'ADMIN'")+" ORDER BY grade DESC",String.class),"layouts",layouts(admin),"terms",calendar.read().value().terms(),
                "sessions",jdbc.queryForList("""
                    SELECT id,title,training_date AS trainingDate,status FROM training_sessions
                    WHERE status <> 'ARCHIVED' ORDER BY training_date DESC,id DESC
                    """));
    }
    @GetMapping("/templates")
    public Versioned<Library> library(@RequestParam boolean shared) { return templates.read(shared); }
    @PostMapping("/templates")
    public Versioned<Library> edit(@RequestParam boolean shared,@RequestBody Change change) {
        return templates.change(shared,change);
    }
    private Map<String,String> dates(Config config) {
        LocalDate now=LocalDate.now(clock);
        LocalDate monday=now.minusDays(now.getDayOfWeek().getValue()-1);
        return switch (config.range()) {
            case "ALL" -> Map.of();
            case "CUSTOM" -> Map.of("from",config.from(),"to",config.to());
            case "WEEK" -> Map.of("from",monday.toString(),"to",monday.plusDays(6).toString());
            case "MONTH" -> Map.of("from",now.withDayOfMonth(1).toString(),"to",now.withDayOfMonth(now.lengthOfMonth()).toString());
            default -> {
                var range=calendar.resolve(config.range());
                yield Map.of("from",range.from().toString(),"to",range.to().toString());
            }
        };
    }
    private Result prepare(Request request) {
        boolean admin=authorize();
        Config c=request.config();
        validate(c,admin);
        if (c.source().equals("logs")) security.requireRecentVerification();
        if(c.output()!=null) {
            Result result=tx.execute(status->ReportBooks.query(c,admin,dates(c),source::reportRows,jdbc,true));
            result.check(request.revision());
            return result;
        }
        var rows=tx.execute(status -> {
            var range=dates(c);
            if (c.source().equals("stats"))
                return summary(source.reportRows("members",Map.of()),source.reportRows("attendance",range),
                        source.reportRows("training",range));
            return source.reportRows(c.source(),range);
        });
        Result data=run(c,admin,rows);
        data.check(request.revision());
        return data;
    }
    @PostMapping("/preview")
    public Result preview(@RequestBody Request request) { return prepare(request).preview(); }

    @PostMapping("/excel")
    public ResponseEntity<byte[]> file(@RequestBody Request request) {
        Result result=prepare(request);
        var config=request.config();
        byte[] content=excel(config,result);
        String filename=DownloadFilename.xlsx(config.filename(),"数据报表");
        audit.logExport("REPORT_"+config.source().toUpperCase(Locale.ROOT),"数据中心",
                Map.of("range",config.range(),"group",config.group()),result.totalRows(),filename,
                Map.of("fields",config.fields(),"template",config.output()==null?"custom":config.output().kind(),
                        "worksheets",Math.max(1,result.sheets().size())));
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION,ContentDisposition.attachment()
                        .filename(filename,StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(content);
    }
}
