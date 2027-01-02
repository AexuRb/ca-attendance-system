package com.ca.attendance.attendance;

import com.ca.attendance.settings.ReportingPeriod;
import com.ca.attendance.settings.AcademicCalendar;
import org.springframework.beans.factory.annotation.Autowired;
import com.ca.attendance.common.PaginationPolicy;
import com.ca.attendance.user.UserRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/attendance")
public class AttendanceController {
    @Autowired(required = false)
    private AcademicCalendar calendar;

    private final AttendanceService attendance;

    public AttendanceController(AttendanceService attendance) {
        this.attendance = attendance;
    }

    @GetMapping
    public List<AttendanceRecord> search(
            @ModelAttribute ReportingPeriod period,
            @RequestParam(required = false) String studentNo,
            @RequestParam(required = false) String status
    ) {
        var dates = period.resolve(calendar, true);
        return attendance.search(dates.from(), dates.to(), studentNo, status);
    }

    @GetMapping("/page")
    public AttendanceRepository.AttendancePage searchPage(
            @ModelAttribute ReportingPeriod period,
            @RequestParam(required = false) String studentNo,
            @RequestParam(required = false) String status,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = PaginationPolicy.DEFAULT_PAGE_SIZE_TEXT) int pageSize,
            @RequestParam(required = false) Long userId
    ) {
        var dates = period.resolve(calendar, true);
        return attendance.searchPage(dates.from(), dates.to(), studentNo, status, page, pageSize, userId);
    }

    @GetMapping("/manual-candidates")
    public List<UserRepository.UserCandidate> manualCandidates(
            @RequestParam(required = false) String keyword
    ) {
        return attendance.manualCandidates(keyword);
    }

    @GetMapping("/me")
    public List<AttendanceRecord> mine(
            @ModelAttribute ReportingPeriod period
    ) {
        var dates = period.resolve(calendar, true);
        return attendance.myRecords(dates.from(), dates.to());
    }

    @GetMapping("/reviews/pending")
    public AttendanceService.PendingReviewQueue pending() {
        return attendance.pendingQueue();
    }

    @PostMapping("/{id}/review")
    public void review(@PathVariable long id, @Valid @RequestBody ReviewRequest request) {
        attendance.review(id, request.part(), request.action(), request.reason());
    }

    @PostMapping("/reviews/bulk")
    public AttendanceService.BulkReviewResult bulkReview(@Valid @RequestBody AttendanceService.BulkReviewRequest request) {
        return attendance.bulkReview(request);
    }

    @PostMapping("/manual")
    public AttendanceRecord manualCreate(@Valid @RequestBody AttendanceService.ManualCreateRequest request) {
        return attendance.manualCreate(request);
    }

    @PutMapping("/{id}/manual")
    public AttendanceRecord manualUpdate(@PathVariable long id, @Valid @RequestBody AttendanceService.ManualUpdateRequest request) {
        return attendance.manualUpdate(id, request);
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable long id, @RequestParam String reason) {
        attendance.delete(id, reason);
    }

    public record ReviewRequest(@NotBlank String part, @NotBlank String action, String reason) {
    }
}
