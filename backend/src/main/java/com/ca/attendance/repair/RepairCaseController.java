package com.ca.attendance.repair;

import com.ca.attendance.common.PaginationPolicy;
import com.ca.attendance.user.UserRepository;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/repairs")
public class RepairCaseController {
    private final RepairCaseService repairs;

    public RepairCaseController(RepairCaseService repairs) {
        this.repairs = repairs;
    }

    @GetMapping
    public RepairCaseService.RepairPage list(
            @RequestParam(required = false) String keyword,
            @RequestParam(defaultValue = "REPAIRING") String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = PaginationPolicy.DEFAULT_PAGE_SIZE_TEXT) int pageSize
    ) {
        return repairs.page(keyword, status, from, to, page, pageSize);
    }

    @GetMapping("/handler-candidates")
    public List<UserRepository.UserCandidate> handlerCandidates(
            @RequestParam(required = false) String keyword
    ) {
        return repairs.handlerCandidates(keyword);
    }

    @PostMapping
    public RepairCaseItem create(@RequestBody RepairCaseService.RepairCaseRequest request,
                                 @RequestHeader(value = "Idempotency-Key", required = false) String requestId) {
        return repairs.create(request, requestId);
    }

    @PutMapping("/{id}")
    public RepairCaseItem update(@PathVariable long id, @RequestBody RepairCaseService.RepairCaseRequest request) {
        return repairs.update(id, request);
    }

    @DeleteMapping("/{id}")
    public RepairCaseItem delete(@PathVariable long id) {
        return repairs.moveToRecycleBin(id);
    }

    @GetMapping("/recycle-bin")
    public List<RepairCaseItem> recycleBin() {
        return repairs.recycleBin();
    }

    @PostMapping("/{id}/restore")
    public RepairCaseItem restore(@PathVariable long id) {
        return repairs.restore(id);
    }

    @PostMapping("/{id}/purge")
    public RepairCaseService.PurgeResult purge(@PathVariable long id, @RequestBody PurgeRequest request) {
        return repairs.purge(id, request.caseNo());
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(@RequestParam(required = false) String keyword,
                                         @RequestParam(required = false) String status,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                         @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        RepairCaseService.ExportFile file = repairs.exportCases(keyword, status, from, to);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.filename(), StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .contentType(MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .body(file.bytes());
    }

    @GetMapping("/{id}/agreement")
    public ResponseEntity<byte[]> agreement(@PathVariable long id) {
        RepairCaseService.AgreementFile file = repairs.agreement(id);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(file.filename(), StandardCharsets.UTF_8)
                        .build()
                        .toString())
                .contentType(MediaType.parseMediaType("text/html;charset=UTF-8"))
                .body(file.bytes());
    }

    public record PurgeRequest(String caseNo) {
    }
}
