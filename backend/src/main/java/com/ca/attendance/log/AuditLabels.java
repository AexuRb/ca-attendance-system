package com.ca.attendance.log;

import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/** 与 4.0 前端共用操作、模块和设置名称。 */
public record AuditLabels(Map<String,String> actions, Map<String,String> areas, Map<String,String> settings) {
    public static final AuditLabels WEB = load();

    private static AuditLabels load() {
        try (var in = AuditLabels.class.getResourceAsStream("/web-audit-labels.json")) {
            if (in == null) throw new IllegalStateException("缺少日志名称表");
            return new ObjectMapper().readValue(in, AuditLabels.class);
        } catch (IOException ex) {
            throw new IllegalStateException("无法读取日志名称表", ex);
        }
    }

    String action(String code, String reason) {
        if ("UPDATE_WEB_SETTING".equals(code) && reason != null) {
            for (var entry : settings.entrySet()) {
                String key = entry.getKey();
                if (key.endsWith(".") ? reason.startsWith(key) : reason.equals(key))
                    return "修改" + entry.getValue();
            }
        }
        return actions.getOrDefault(code, code);
    }

    public void match(String keyword, StringJoiner parts, List<Object> args) {
        matchCodes(actions, "a.action_type", keyword, parts, args);
        matchCodes(areas, "a.target_type", keyword, parts, args);
        for (var entry : settings.entrySet()) {
            if (!("修改" + entry.getValue()).contains(keyword)) continue;
            String key = entry.getKey();
            boolean prefix = key.endsWith(".");
            parts.add("(a.action_type='UPDATE_WEB_SETTING' AND a.reason " + (prefix ? "LIKE ?" : "=?") + ")");
            args.add(prefix ? key + "%" : key);
        }
    }

    private static void matchCodes(Map<String,String> labels, String column, String keyword,
                                   StringJoiner parts, List<Object> args) {
        var codes = labels.entrySet().stream().filter(e -> e.getValue().contains(keyword))
                .map(Map.Entry::getKey).toList();
        if (codes.isEmpty()) return;
        parts.add(column + " IN (" + String.join(",", java.util.Collections.nCopies(codes.size(), "?")) + ")");
        args.addAll(codes);
    }
}
