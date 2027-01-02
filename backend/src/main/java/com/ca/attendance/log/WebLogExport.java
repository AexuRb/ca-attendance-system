package com.ca.attendance.log;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@Profile("web")
public class WebLogExport {
    private final OperationLogQueryService logs;

    public WebLogExport(OperationLogQueryService logs) {
        this.logs = logs;
    }

    @PostMapping("/api/logs/export")
    public ResponseEntity<byte[]> export(@RequestBody List<Long> ids) {
        return OperationLogController.attachment(logs.exportSelected(ids));
    }
}
