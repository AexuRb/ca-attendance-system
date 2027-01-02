package com.ca.attendance.stats;

import com.ca.attendance.settings.ReportingPeriod;
import com.ca.attendance.settings.AcademicCalendar;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/stats")
public class StatsController {
    @Autowired(required = false)
    private AcademicCalendar calendar;

    private final StatsService stats;

    public StatsController(StatsService stats) {
        this.stats = stats;
    }

    @GetMapping("/summary")
    public List<StatsService.SummaryItem> summary(
            @ModelAttribute ReportingPeriod period
    ) {
        var dates = period.resolve(calendar, true);
        return stats.summary(dates.from(), dates.to());
    }

    @GetMapping("/weekly-detail")
    public Map<String, Object> weeklyDetail(
            @ModelAttribute ReportingPeriod period
    ) {
        var dates = period.resolve(calendar, true);
        return stats.weeklyDetail(dates.from(), dates.to());
    }

    @GetMapping("/member-detail")
    public Map<String, Object> memberDetail(
            @RequestParam long userId,
            @ModelAttribute ReportingPeriod period
    ) {
        var dates = period.resolve(calendar, true);
        return stats.memberDetail(userId, dates.from(), dates.to());
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date
    ) {
        return stats.dashboard(date == null ? LocalDate.now() : date);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @ModelAttribute ReportingPeriod period
    ) {
        var dates = period.resolve(calendar, true);
        StatsService.ExportFile file = stats.export(dates.from(), dates.to());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.filename(), StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file.bytes());
    }
}
