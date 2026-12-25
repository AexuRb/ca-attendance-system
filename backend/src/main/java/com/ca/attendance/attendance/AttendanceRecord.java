package com.ca.attendance.attendance;

import com.ca.attendance.common.Role;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public record AttendanceRecord(
        long id,
        long userId,
        Role userRole,
        String studentNo,
        String name,
        LocalDate dutyDate,
        int dutyWeekday,
        boolean dutyDay,
        boolean withinDutyPeriod,
        boolean requireDutyDay,
        boolean requireDutyPeriod,
        LocalDateTime checkInTime,
        LocalDateTime checkOutTime,
        String checkInStatus,
        String checkOutStatus,
        Long checkInReviewedBy,
        Long checkOutReviewedBy,
        LocalDateTime checkInReviewedAt,
        LocalDateTime checkOutReviewedAt,
        String checkInRejectReason,
        String checkOutRejectReason,
        int durationMinutes,
        int validHours,
        String effectiveStatus,
        String source,
        String manualReason
) {
    @JsonProperty("revision")
    public String revision() {
        String state = Stream.of(id, userId, userRole, dutyDate, dutyDay, withinDutyPeriod,
                        requireDutyDay, requireDutyPeriod, checkInTime, checkOutTime,
                        checkInStatus, checkOutStatus, checkInReviewedBy, checkOutReviewedBy,
                        checkInReviewedAt, checkOutReviewedAt, checkInRejectReason, checkOutRejectReason,
                        source, manualReason)
                .map(value -> value == null ? "-" : value.toString().length() + ":" + value)
                .collect(Collectors.joining());
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(state.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
