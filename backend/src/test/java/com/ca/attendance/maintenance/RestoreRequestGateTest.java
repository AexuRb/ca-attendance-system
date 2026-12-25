package com.ca.attendance.maintenance;

import com.ca.attendance.common.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartFile;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RestoreRequestGateTest {
    @Test
    void sharesNormalRequestsAndExcludesRestoreUntilTheyComplete() throws Exception {
        var gate = new RestoreRequestGate();
        var response = new MockHttpServletResponse();
        var active = new MockHttpServletRequest();
        var controller = new BackupController(null);
        var restore = new HandlerMethod(controller,
                BackupController.class.getMethod("restore", MultipartFile.class, boolean.class, String.class));
        try (var executor = Executors.newSingleThreadExecutor()) {
            gate.preHandle(active, response, new Object());
            try {
                executor.submit(() -> {
                    var read = new MockHttpServletRequest();
                    assertTrue(gate.preHandle(read, response, new Object()));
                    gate.afterCompletion(read, response, new Object(), null);
                    assertBusy(gate, restore);
                }).get(2, TimeUnit.SECONDS);
            } finally {
                gate.afterCompletion(active, response, new Object(), null);
            }

            assertTrue(gate.preHandle(active, response, restore));
            try {
                executor.submit(() -> assertBusy(gate, new Object())).get(2, TimeUnit.SECONDS);
            } finally {
                gate.afterCompletion(active, response, restore, new IllegalStateException("restore failed"));
            }

            assertTrue(gate.preHandle(active, response, new Object()));
            gate.afterCompletion(active, response, new Object(), null);
        }
    }

    private void assertBusy(RestoreRequestGate gate, Object handler) {
        ApiException error = assertThrows(ApiException.class,
                () -> gate.preHandle(new MockHttpServletRequest(), new MockHttpServletResponse(), handler));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, error.status());
    }
}
