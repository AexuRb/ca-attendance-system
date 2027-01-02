package com.ca.attendance.repair;

import com.ca.attendance.common.ApiException;
import java.util.List;

/** V14 stores the extra agreement fields with the versioned settings included in full backups. */
public record RepairIntake(String purchase, String warranty, List<String> purposes, String other,
                           String history, String liquid, String boot, String shell, String screws,
                           String anomaly, boolean water, boolean special) {
    public static final String PREFIX = "web.repair.intake.";

    public RepairIntake {
        if (purposes == null || purposes.size() > 32 || purposes.stream().anyMatch(v -> v == null || v.length() > 128))
            throw ApiException.badRequest("请核对维修项目");
        for (String field : new String[]{purchase, warranty, other, history, liquid, boot, shell, screws, anomaly})
            if (field == null || field.length() > 1000) throw ApiException.badRequest("请核对接机检查内容");
        purposes = List.copyOf(purposes);
    }
}
