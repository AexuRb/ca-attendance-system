package com.ca.attendance.settings;

import com.ca.attendance.common.ApiException;
import org.springframework.format.annotation.DateTimeFormat;

import java.time.LocalDate;

/** 保留 from/to 契约。Web 可改传 range，查询与标准导出共用同一解析器。 */
public record ReportingPeriod(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                              @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, String range) {
    public AcademicCalendar.Range resolve(AcademicCalendar calendar, boolean required) {
        if (range != null && !range.isBlank()) {
            if (calendar == null || from != null || to != null) throw ApiException.badRequest("请单独指定学期范围或起止日期");
            return calendar.resolve(range);
        }
        if (required && (from == null || to == null)) throw ApiException.badRequest("缺少起止日期");
        if (from != null && to != null && from.isAfter(to)) throw ApiException.badRequest("开始日期不能晚于结束日期");
        return new AcademicCalendar.Range(from, to);
    }
}
