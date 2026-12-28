package com.ca.attendance.log;

import com.ca.attendance.access.RolePermissionPolicy;
import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.ExportRowLimit;
import com.ca.attendance.common.PaginationPolicy;
import com.ca.attendance.common.SqlLike;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.ca.attendance.common.JdbcTime.localDateTime;

@Service
public class OperationLogQueryService {
    private final JdbcTemplate jdbc;
    private final OperationLogService logs;
    private final String source;
    private final boolean web;

    private final RowMapper<LogItem> mapper = (rs, rowNum) -> new LogItem(
            rs.getLong("id"),
            nullableLong(rs, "operator_user_id"),
            rs.getString("operator_student_no"),
            rs.getString("operator_name"),
            rs.getString("action_type"),
            rs.getString("target_type"),
            nullableLong(rs, "target_id"),
            rs.getString("before_data_text"),
            rs.getString("after_data_text"),
            rs.getString("reason"),
            localDateTime(rs, "created_at")
    );

    public OperationLogQueryService(JdbcTemplate jdbc, OperationLogService logs) {
        this(jdbc, logs, null);
    }

    @Autowired
    public OperationLogQueryService(JdbcTemplate jdbc, OperationLogService logs, Environment env) {
        this.jdbc = jdbc;
        this.logs = logs;
        this.web = env != null && env.matchesProfiles("web");
        this.source = web ? AuditKinds.WEB_LOGS : "operation_logs";
    }

    @Transactional(readOnly = true)
    public LogPage search(String keyword, String actionType, String from, String to, int page, int pageSize) {
        requireOperationLogs("只有管理员可以查看操作日志");

        PaginationPolicy.PageRequest paging = PaginationPolicy.normalize(page, pageSize);
        QueryParts query = buildWhere(keyword, actionType, from, to);

        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM " + source + " " + query.where(),
                Long.class,
                query.args().toArray());

        long totalRows = total == null ? 0 : total;
        int resolvedPage = PaginationPolicy.resolvePage(paging.page(), totalRows, paging.pageSize());
        List<Object> dataArgs = new ArrayList<>(query.args());
        dataArgs.add(paging.pageSize());
        dataArgs.add((resolvedPage - 1) * paging.pageSize());
        List<LogItem> items = jdbc.query("""
                SELECT id, operator_user_id, operator_student_no, operator_name,
                       action_type, target_type, target_id,
                       CAST(before_data AS TEXT) AS before_data_text,
                       CAST(after_data AS TEXT) AS after_data_text,
                       reason, created_at
                FROM %s
                """.formatted(source) + query.where() + """

                ORDER BY created_at DESC, id DESC
                LIMIT ? OFFSET ?
                """, mapper, dataArgs.toArray());

        return new LogPage(items, totalRows, resolvedPage, paging.pageSize());
    }

    public ExportFile export(String keyword, String actionType, String from, String to) {
        requireOperationLogs("只有管理员可以导出操作日志");
        Map<String, Object> filters = new LinkedHashMap<>();
        putFilter(filters, "keyword", keyword);
        putFilter(filters, "actionType", actionType);
        putFilter(filters, "from", from);
        putFilter(filters, "to", to);
        return exportRows(buildWhere(keyword, actionType, from, to), filters, null);
    }

    @org.springframework.transaction.annotation.Transactional
    public ExportFile exportSelected(List<Long> ids) {
        requireOperationLogs("只有管理员可以导出操作日志");
        ExportRowLimit.requireWithinLimit(ids.size());
        if (ids.isEmpty() || ids.stream().anyMatch(id -> id == null || id <= 0))
            throw ApiException.badRequest("请选择有效的日志记录");
        var query = new QueryParts(" WHERE id IN (SELECT value FROM json_each(?))", List.of(ids.toString()));
        return exportRows(query, Map.of("selected", ids.size()), ids.size());
    }

    private ExportFile exportRows(QueryParts query, Map<String,Object> filters, Integer expected) {
        List<Object> exportArgs = new ArrayList<>(query.args());
        exportArgs.add(ExportRowLimit.FETCH_LIMIT);
        List<LogItem> items = jdbc.query("""
                SELECT id, operator_user_id, operator_student_no, operator_name,
                       action_type, target_type, target_id,
                       CAST(before_data AS TEXT) AS before_data_text,
                       CAST(after_data AS TEXT) AS after_data_text,
                       reason, created_at
                FROM %s
                """.formatted(source) + query.where() + """

                ORDER BY created_at DESC, id DESC
                LIMIT ?
                """, mapper, exportArgs.toArray());

        ExportRowLimit.requireWithinLimit(items.size());
        if (expected != null && expected != items.size()) throw ApiException.conflict("日志已变化，请刷新后重新导出");

        return workbook("操作日志", filters, items,
                new String[]{"时间", "操作人", "操作", "对象", "原因", "修改前", "修改后"},
                new int[]{22, 24, 24, 24, 36, 50, 50},
                item -> new String[]{item.createdAt().toString().replace('T', ' '), operatorText(item),
                        web ? AuditLabels.WEB.action(item.actionType(),item.reason()) : item.actionType(),
                        targetText(item), item.reason(), item.beforeData(), item.afterData()});
    }

    public ExportFile exportLogins(List<String[]> rows, long snapshot) {
        requireOperationLogs("只有管理员可以导出操作日志");
        ExportRowLimit.requireWithinLimit(rows.size());
        if (rows.isEmpty()) throw ApiException.badRequest("没有可导出的登录记录");
        return workbook("登录日志", Map.of("tab","LOGIN","selected",rows.size(),"snapshot",snapshot), rows,
                new String[]{"登录时间","学号","姓名","身份","登录结果","失败原因","操作系统","浏览器",
                        "IP 地址","会话状态","结束时间","持续时长","结束原因"},
                new int[]{22,18,16,12,14,36,16,26,42,14,22,20,26}, Function.identity());
    }

    private <T> ExportFile workbook(String title, Map<String,Object> filters, List<T> items,
                                    String[] headers, int[] widths, Function<T,String[]> columns) {
        byte[] bytes;
        SXSSFWorkbook wb = new SXSSFWorkbook(200);
        wb.setCompressTempFiles(true);
        try (wb; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet(title);
            CellStyle headerStyle = headerStyle(wb);
            CellStyle textStyle = textStyle(wb);
            Row header = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                Cell cell = header.createCell(i);
                cell.setCellValue(headers[i]);
                cell.setCellStyle(headerStyle);
            }

            for (int i = 0; i < items.size(); i++) {
                String[] values = columns.apply(items.get(i));
                Row row = sheet.createRow(i + 1);
                for (int col = 0; col < headers.length; col++) writeCell(row, col, values[col], textStyle);
            }

            sheet.createFreezePane(0, 1);
            for (int i = 0; i < headers.length; i++) {
                sheet.setColumnWidth(i, widths[i] * 256);
            }
            wb.write(out);
            bytes = out.toByteArray();
        } catch (Exception ex) {
            throw ApiException.badRequest("导出操作日志失败");
        } finally {
            wb.dispose();
        }
        String filename = title + ".xlsx";
        logs.logExport("OPERATION_LOGS", title, filters, items.size(), filename);
        return new ExportFile(filename, bytes, items.size());
    }

    private void putFilter(Map<String, Object> filters, String key, String value) {
        if (value != null && !value.isBlank()) {
            filters.put(key, value.trim());
        }
    }

    private QueryParts buildWhere(String keyword, String actionType, String from, String to) {
        StringBuilder where = new StringBuilder("WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        String normalizedActionType = OperationActionTypes.normalizeFilter(actionType);

        if (keyword != null && !keyword.isBlank()) {
            String like = SqlLike.contains(keyword);
            where.append("""

                    AND (
                      operator_name LIKE ? ESCAPE '\\' OR operator_student_no LIKE ? ESCAPE '\\'
                      OR action_type LIKE ? ESCAPE '\\' OR target_type LIKE ? ESCAPE '\\'
                      OR reason LIKE ? ESCAPE '\\'
                    )
                    """);
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
            args.add(like);
        }

        if (normalizedActionType != null) {
            where.append("\nAND action_type = ?");
            args.add(normalizedActionType);
        }

        LocalDate fromDate = parseDate(from, "开始日期格式不正确");
        if (fromDate != null) {
            where.append("\nAND created_at >= ?");
            args.add(Timestamp.valueOf(fromDate.atStartOfDay()));
        }

        LocalDate toDate = parseDate(to, "结束日期格式不正确");
        if (toDate != null) {
            where.append("\nAND created_at < ?");
            args.add(Timestamp.valueOf(toDate.plusDays(1).atStartOfDay()));
        }

        return new QueryParts(where.toString(), args);
    }

    private LocalDate parseDate(String value, String message) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException ex) {
            throw ApiException.badRequest(message);
        }
    }

    private Long nullableLong(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private String operatorText(LogItem item) {
        if (item.operatorName() == null && item.operatorStudentNo() == null) {
            return "-";
        }
        return item.operatorStudentNo() == null
                ? item.operatorName()
                : (item.operatorName() == null ? "-" : item.operatorName()) + "（" + item.operatorStudentNo() + "）";
    }

    private String targetText(LogItem item) {
        String area = web ? AuditLabels.WEB.areas().getOrDefault(item.targetType(),item.targetType()) : item.targetType();
        return item.targetId() == null ? area : area + "#" + item.targetId();
    }

    private void writeCell(Row row, int index, String value, CellStyle style) {
        Cell cell = row.createCell(index);
        cell.setCellValue(value == null ? "" : value);
        cell.setCellStyle(style);
    }

    private CellStyle headerStyle(Workbook wb) {
        CellStyle style = borderedStyle(wb);
        style.setAlignment(HorizontalAlignment.CENTER);
        style.setVerticalAlignment(VerticalAlignment.CENTER);
        Font font = wb.createFont();
        font.setFontName("Microsoft YaHei");
        font.setBold(true);
        style.setFont(font);
        return style;
    }

    private CellStyle textStyle(Workbook wb) {
        CellStyle style = borderedStyle(wb);
        style.setVerticalAlignment(VerticalAlignment.TOP);
        Font font = wb.createFont();
        font.setFontName("Microsoft YaHei");
        style.setFont(font);
        style.setWrapText(true);
        return style;
    }

    private CellStyle borderedStyle(Workbook wb) {
        CellStyle style = wb.createCellStyle();
        style.setBorderTop(BorderStyle.THIN);
        style.setBorderRight(BorderStyle.THIN);
        style.setBorderBottom(BorderStyle.THIN);
        style.setBorderLeft(BorderStyle.THIN);
        return style;
    }

    private record QueryParts(String where, List<Object> args) {
    }

    public record LogPage(List<LogItem> items, long total, int page, int pageSize) {
    }

    private void requireOperationLogs(String message) {
        RolePermissionPolicy.require(AuthContext.current().role(),
                RolePermissionPolicy.Permission.OPERATION_LOGS,
                message);
    }

    public record ExportFile(String filename, byte[] bytes, int rowCount) {
    }

    public record LogItem(
            long id,
            Long operatorUserId,
            String operatorStudentNo,
            String operatorName,
            String actionType,
            String targetType,
            Long targetId,
            String beforeData,
            String afterData,
            String reason,
            LocalDateTime createdAt
    ) {
    }
}
