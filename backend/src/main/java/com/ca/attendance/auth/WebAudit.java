package com.ca.attendance.auth;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.ExportRowLimit;
import com.ca.attendance.common.PaginationPolicy;
import com.ca.attendance.common.SqlLike;
import com.ca.attendance.log.AuditKinds;
import com.ca.attendance.log.AuditLabels;
import com.ca.attendance.log.OperationLogController;
import com.ca.attendance.log.OperationLogQueryService;
import com.ca.attendance.settings.WebSettingsStore;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

@RestController
@Profile("web")
public class WebAudit {
    private final JdbcTemplate jdbc;
    private final TokenService tokens;
    private final OperationLogQueryService exports;

    public WebAudit(JdbcTemplate jdbc, TokenService tokens, OperationLogQueryService exports) {
        this.jdbc = jdbc;
        this.tokens = tokens;
        this.exports = exports;
    }

    private static final String BASE = """
        WITH audit AS (
          SELECT *, CASE WHEN login_event THEN 'LOGIN' WHEN %s THEN 'SESSION'
                    WHEN %s THEN 'SECURITY' ELSE 'BUSINESS' END category,
            CASE WHEN json_valid(after_data) AND target_type IN ('authentication','verification')
                 THEN json_extract(after_data,'$.role') END login_role,
            CASE WHEN user_agent LIKE '%%Android%%' THEN 'Android'
                 WHEN user_agent LIKE '%%iPhone%%' OR user_agent LIKE '%%iPad%%' THEN 'iOS'
                 WHEN user_agent LIKE '%%Windows%%' THEN 'Windows'
                 WHEN user_agent LIKE '%%Macintosh%%' THEN 'macOS'
                 WHEN user_agent LIKE '%%Linux%%' THEN 'Linux' ELSE '未知设备' END platform,
            CASE WHEN action_type GLOB '*_LOCKED' THEN 'LIMITED'
                 WHEN action_type GLOB '*_FAILURE' THEN 'FAILURE'
                 WHEN action_type GLOB '*_SUCCESS' OR action_type='LOGIN' THEN 'SUCCESS'
                 ELSE '' END outcome
          FROM %s
        )
        """.formatted(AuditKinds.SESSION, AuditKinds.SECURITY, AuditKinds.WEB_LOGS);

    private static final String FIELDS = """
        SELECT a.id, a.created_at, a.tracks_session, a.action_type, a.category, a.outcome, a.login_role, a.platform,
          a.operator_name, a.operator_student_no, a.target_type, a.target_id, a.ip_address, a.user_agent,
          a.reason, a.before_data, a.after_data, e.created_at ended, e.reason end_reason
        FROM audit a LEFT JOIN operation_logs e ON a.tracks_session
          AND e.target_type='login_session' AND e.target_id=a.id AND e.action_type='WEB_LOGOUT'
        """;

    private static final Pattern BROWSER = Pattern.compile(
            "(EdgA?|EdgiOS|OPR|Firefox|FxiOS|CriOS|Chrome|Version)/([0-9.]+)");
    static String browser(String agent) {
        if (agent == null) return "";
        String fallback = "";
        var matcher = BROWSER.matcher(agent);
        while (matcher.find()) {
            String version = " " + matcher.group(2);
            switch (matcher.group(1)) {
                case "Edg","EdgA","EdgiOS" -> { return "Edge" + version; }
                case "OPR" -> { return "Opera" + version; }
                case "Firefox","FxiOS" -> { return "Firefox" + version; }
                case "Version" -> { if (agent.contains("Safari/")) fallback = "Safari" + version; }
                default -> fallback = "Chrome" + version;
            }
        }
        return fallback;
    }

    static String deviceLabel(String agent) {
        String name = browser(agent);
        String value = agent == null ? "" : agent.toLowerCase(Locale.ROOT);
        String platform = value.contains("android") ? "Android" :
                value.contains("iphone") || value.contains("ipad") ? "iOS" :
                value.contains("windows") ? "Windows" : value.contains("macintosh") ? "macOS" :
                value.contains("linux") ? "Linux" : "未知设备";
        return platform + (name.isEmpty() ? "" : " · " + name);
    }

    static String masked(String address) {
        if (address == null || address.isBlank()) return "";
        if (address.matches("[0-9]{1,3}([.][0-9]{1,3}){3}"))
            return address.substring(0, address.lastIndexOf('.') + 1) + "*";
        if (address.matches("[a-fA-F0-9]{1,4}:[a-fA-F0-9]{1,4}:[a-fA-F0-9:]+")) {
            return address.substring(0, address.indexOf(':',address.indexOf(':')+1)) + ":*";
        }
        return "***";
    }

    private record Filter(String where, List<Object> args) {}
    private Filter filter(String tab, Map<String,String> filters, boolean mine) {
        StringBuilder sql = new StringBuilder(" WHERE 1=1 ");
        List<Object> args = new ArrayList<>();
        if (!tab.equals("ALL")) {
            if (!Set.of("LOGIN","SECURITY","BUSINESS").contains(tab)) throw ApiException.badRequest("日志分类无效");
            sql.append(" AND a.category=?");
            args.add(tab);
        }
        if (mine) {
            var me = AuthContext.current();
            sql.append(" AND a.target_type='authentication' AND a.target_id=? AND a.operator_student_no=?");
            args.add(me.id());
            args.add(me.studentNo());
        }
        for (String key : List.of("from","to")) {
            String date = filters.getOrDefault(key,"");
            if (date.isEmpty()) continue;
            try {
                LocalDate parsed = LocalDate.parse(date);
                sql.append(" AND a.created_at ").append(key.equals("from") ? ">= ?" : "< ?");
                args.add((key.equals("from") ? parsed : parsed.plusDays(1)).toString());
            } catch (java.time.DateTimeException ex) {
                throw ApiException.badRequest("请检查日志日期");
            }
        }
        if (!mine) {
            Map.of("role","login_role","device","platform","result","outcome","action","action_type")
                    .forEach((key,column) -> {
                        String value = filters.getOrDefault(key,"");
                        if (value.isBlank()) return;
                        sql.append(" AND a.").append(column).append("=?");
                        args.add(value);
                    });
            String keyword = filters.getOrDefault("keyword","").trim();
            if (!keyword.isEmpty()) {
                sql.append(" AND (");
                var parts = new StringJoiner(" OR ");
                for (String col : List.of("operator_student_no","operator_name","reason","action_type","target_type","ip_address")) {
                    parts.add("a." + col + " LIKE ? ESCAPE char(92)");
                    args.add(SqlLike.contains(keyword));
                }
                AuditLabels.WEB.match(keyword, parts, args);
                sql.append(parts).append(")");
            }
        }
        return new Filter(sql.toString(),args);
    }

    public record Row(long id, String time, String action, String category, String result, String role,
                      String actor, String account, String area, Long targetId, String ip, String device,
                      String detail, String before, String after, String state, String ended, String endReason,
                      boolean current) {}
    public record Page(List<Row> items, long total, int page, List<String> actions, long snapshot) {}

    @GetMapping("/api/logs/page")
    @Transactional(readOnly = true)
    public Page list(@RequestParam Map<String,String> filters, @RequestParam(defaultValue="1") int page,
                     HttpServletRequest request) {
        WebSettingsStore.requireAdmin();
        return query(filters, page, false, request);
    }

    @GetMapping("/api/auth/login-history")
    @Transactional(readOnly = true)
    public Page history(@RequestParam Map<String,String> filters, @RequestParam(defaultValue="1") int page,
                        HttpServletRequest request) {
        return query(filters, page, true, request);
    }

    private Page query(Map<String,String> filters, int page, boolean mine, HttpServletRequest request) {
        String tab = mine ? "LOGIN" : filters.getOrDefault("tab","ALL");
        Filter f = filter(tab,filters,mine);
        long total = jdbc.queryForObject(BASE + "SELECT count(*) FROM audit a" + f.where, Long.class, f.args.toArray());
        int number = PaginationPolicy.resolvePage(page,total,10);
        var active = tokens.activeLogins();
        long current = tokens.session(WebCookies.token(request)).loginId();
        var args = new ArrayList<>(f.args);
        args.add((number-1)*10);
        List<Row> rows = jdbc.query(BASE + FIELDS + f.where + " ORDER BY a.created_at DESC,a.id DESC LIMIT 10 OFFSET ?",
                (rs,n) -> {
                    long id = rs.getLong("id");
                    String category = rs.getString("category");
                    String action = rs.getString("action_type");
                    String end = rs.getString("ended");
                    String ip = rs.getString("ip_address");
                    String state = sessionState(rs,active);
                    boolean identity = category.equals("LOGIN") || category.equals("SESSION");
                    return new Row(id,rs.getString("created_at"),action,category,rs.getString("outcome"),
                            rs.getString("login_role"),mine ? null : rs.getString("operator_name"),
                            mine ? null : rs.getString("operator_student_no"),rs.getString("target_type"),
                            mine || rs.getObject("target_id") == null ? null : rs.getLong("target_id"), mine ? masked(ip) : ip,
                            deviceLabel(rs.getString("user_agent")),
                            mine ? null : rs.getString("reason"),
                            mine || identity ? null : rs.getString("before_data"),
                            mine || identity ? null : rs.getString("after_data"),state,end,rs.getString("end_reason"),current==id);
                },args.toArray());
        var types = mine || tab.equals("LOGIN") ? List.<String>of() :
                jdbc.queryForList(BASE+"SELECT DISTINCT action_type FROM audit WHERE (?='ALL' OR category=?) ORDER BY action_type",
                        String.class,tab,tab);
        long snapshot = mine ? 0 : jdbc.queryForObject("SELECT coalesce(max(id),0) FROM operation_logs",Long.class);
        return new Page(rows,total,number,types,snapshot);
    }

    private static String sessionState(ResultSet rs, Set<Long> active) throws SQLException {
        if (!rs.getBoolean("tracks_session")) return "";
        if (active.contains(rs.getLong("id"))) return "在线";
        if (rs.getString("ended") == null) return "已失效";
        return switch (Objects.toString(rs.getString("end_reason"), "")) {
            case "会话到期" -> "已过期";
            case "主动退出" -> "已退出";
            case "服务停止" -> "已失效";
            default -> "已下线";
        };
    }

    static String duration(String start, String ended, String state, LocalDateTime now) {
        if (ended == null && !"在线".equals(state)) return "";
        try {
            var from = LocalDateTime.parse(start.replace(' ', 'T'));
            var to = ended == null ? now : LocalDateTime.parse(ended.replace(' ', 'T'));
            long seconds = Duration.between(from, to).getSeconds();
            if (seconds < 0) return "";
            if (seconds < 60) return seconds + " 秒";
            return (seconds >= 3600 ? seconds / 3600 + " 小时 " : "") + seconds / 60 % 60 + " 分钟";
        } catch (DateTimeParseException ex) {
            return "";
        }
    }

    private static String[] loginColumns(ResultSet rs, Set<Long> active, LocalDateTime now) throws SQLException {
        String role = switch (Objects.toString(rs.getString("login_role"), "")) {
            case "ADMIN" -> "管理员";
            case "PRESIDENT" -> "会长";
            case "MINISTER" -> "部长";
            case "MEMBER" -> "成员";
            default -> "未记录";
        };
        String result = switch (rs.getString("outcome")) {
            case "SUCCESS" -> "成功";
            case "FAILURE" -> "失败";
            case "LIMITED" -> "受限";
            default -> "未记录";
        };
        String start = rs.getString("created_at"), ended = rs.getString("ended");
        String state = sessionState(rs, active);
        return new String[]{start, rs.getString("operator_student_no"), rs.getString("operator_name"),
                role, result, "成功".equals(result) ? "" : rs.getString("reason"), rs.getString("platform"),
                browser(rs.getString("user_agent")), rs.getString("ip_address"), state, ended,
                duration(start, ended, state, now), rs.getString("end_reason")};
    }

    @PostMapping("/api/logs/export-filtered")
    @Transactional
    public ResponseEntity<byte[]> export(@RequestParam Map<String,String> filters, @RequestParam long snapshot,
                                         @RequestParam int expected) {
        WebSettingsStore.requireAdmin();
        Filter f = filter(filters.getOrDefault("tab","ALL"), filters,false);
        var args = new ArrayList<>(f.args);
        args.add(snapshot);
        args.add(ExportRowLimit.FETCH_LIMIT);
        if ("LOGIN".equals(filters.get("tab"))) {
            var active = tokens.activeLogins();
            var now = LocalDateTime.now(ZoneId.of("Asia/Shanghai"));
            var rows = jdbc.query(BASE + FIELDS + f.where +
                    " AND a.id<=? ORDER BY a.created_at DESC,a.id DESC LIMIT ?",
                    (rs,n) -> loginColumns(rs,active,now), args.toArray());
            ExportRowLimit.requireWithinLimit(rows.size());
            if (rows.size()!=expected) throw ApiException.conflict("日志已变化，请重新查询后导出");
            return OperationLogController.attachment(exports.exportLogins(rows,snapshot));
        }
        var ids = jdbc.queryForList(BASE + "SELECT a.id FROM audit a" + f.where + " AND a.id<=? LIMIT ?",
                Long.class,args.toArray());
        ExportRowLimit.requireWithinLimit(ids.size());
        if (ids.size()!=expected) throw ApiException.conflict("日志已变化，请重新查询后导出");
        return OperationLogController.attachment(exports.exportSelected(ids));
    }
}
