package com.ca.attendance.maintenance;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.config.DatabaseMigrator;
import com.ca.attendance.auth.WebSecurityPolicy;
import com.ca.attendance.settings.AcademicCalendar;
import com.ca.attendance.settings.WebSettingsController;
import com.ca.attendance.user.AssessmentStatus;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class BackupRestoreValidator {
    private static final TypeReference<Map<String, Object>> MAP_TYPE = new TypeReference<>() {
    };
    private static final TypeReference<LinkedHashMap<String, Object>> ROW_TYPE = new TypeReference<>() {
    };

    private final boolean web;
    private final ObjectMapper objectMapper;
    private final BackupRestoreValueConverter valueConverter;

    BackupRestoreValidator(ObjectMapper objectMapper) {
        this(objectMapper, false);
    }

    BackupRestoreValidator(ObjectMapper objectMapper, boolean web) {
        this.web = web;
        this.objectMapper = objectMapper;
        this.valueConverter = new BackupRestoreValueConverter(objectMapper);
    }

    BackupRestorePayload parse(ExtractedBackupArchive archive) {
        validateRequiredEntries(archive.names());
        Map<String, Object> metadata = readMetadata(archive.entry("metadata.json"));
        // Both online preflight/restore and offline restore must reject legacy archives before any write.
        if (web && (!Integer.valueOf(BackupSchema.WEB_SCHEMA_VERSION).equals(metadata.get("schemaVersion"))
                || !Integer.valueOf(DatabaseMigrator.WEB_VERSION).equals(metadata.get("databaseVersion"))
                || !"SQLite".equals(metadata.get("database")))) {
            throw ApiException.badRequest("仅支持 SQLite V" + DatabaseMigrator.WEB_VERSION
                    + " 的 Web 完整备份（格式 " + BackupSchema.WEB_SCHEMA_VERSION + "）");
        }
        int schemaVersion = web ? BackupSchema.WEB_SCHEMA_VERSION : validateDesktopSchemaVersion(metadata.get("schemaVersion"));
        Set<String> tableNames = validateMetadata(metadata, schemaVersion);
        validateDeclaredEntries(archive.names(), tableNames);

        Map<String, Path> tableFiles = new LinkedHashMap<>();
        for (String table : BackupSchema.tables(web)) {
            Path tableFile = archive.entry(table + ".json");
            if (tableFile == null) {
                continue;
            }
            validateTable(tableFile, table, schemaVersion);
            tableFiles.put(table, tableFile);
        }
        return new BackupRestorePayload(Collections.unmodifiableMap(new LinkedHashMap<>(tableFiles)));
    }

    Set<String> supportedEntries() {
        Set<String> entries = new LinkedHashSet<>();
        entries.add("metadata.json");
        entries.add("README.txt");
        BackupSchema.tables(web).forEach(table -> entries.add(table + ".json"));
        return Set.copyOf(entries);
    }

    private void validateRequiredEntries(Set<String> entries) {
        if (!entries.contains("metadata.json")) {
            throw ApiException.badRequest("备份文件缺少 metadata.json");
        }
    }

    private Map<String, Object> readMetadata(Path path) {
        try {
            return objectMapper.readValue(path.toFile(), MAP_TYPE);
        } catch (JacksonException ex) {
            throw ApiException.badRequest("备份元数据格式不正确");
        }
    }

    private Set<String> validateMetadata(Map<String, Object> metadata, int schemaVersion) {
        Object tables = metadata.get("tables");
        if (!(tables instanceof List<?> tableList)) {
            throw ApiException.badRequest("备份元数据缺少表信息");
        }
        Set<String> tableNames = new LinkedHashSet<>();
        for (Object value : tableList) {
            if (!(value instanceof String table) || table.isBlank()) {
                throw ApiException.badRequest("备份表信息不正确");
            }
            if (!BackupSchema.tables(schemaVersion == BackupSchema.WEB_SCHEMA_VERSION).contains(table)) {
                throw ApiException.badRequest("备份表信息包含不支持的表：" + table);
            }
            if (!tableNames.add(table)) {
                throw ApiException.badRequest("备份表信息包含重复表：" + table);
            }
        }
        Set<String> missingRequired = new LinkedHashSet<>(BackupSchema.requiredTables(schemaVersion));
        missingRequired.removeAll(tableNames);
        if (!missingRequired.isEmpty()) {
            throw ApiException.badRequest("备份表信息不完整：" + String.join("、", missingRequired));
        }
        return tableNames;
    }

    private void validateDeclaredEntries(Set<String> entries, Set<String> tableNames) {
        Set<String> actualTables = new LinkedHashSet<>();
        for (String entry : entries) {
            if (entry.endsWith(".json") && !"metadata.json".equals(entry)) {
                actualTables.add(entry.substring(0, entry.length() - 5));
            }
        }
        Set<String> missingEntries = new LinkedHashSet<>(tableNames);
        missingEntries.removeAll(actualTables);
        if (!missingEntries.isEmpty()) {
            String table = missingEntries.iterator().next();
            throw ApiException.badRequest("备份元数据与实际条目不一致：缺少 " + table + ".json");
        }
        Set<String> undeclaredEntries = new LinkedHashSet<>(actualTables);
        undeclaredEntries.removeAll(tableNames);
        if (!undeclaredEntries.isEmpty()) {
            String table = undeclaredEntries.iterator().next();
            throw ApiException.badRequest("备份元数据与实际条目不一致：未声明 " + table + ".json");
        }
    }

    private int validateDesktopSchemaVersion(Object value) {
        if (value == null) {
            return BackupSchema.LEGACY_SCHEMA_VERSION;
        }
        int schemaVersion;
        try {
            schemaVersion = new BigDecimal(String.valueOf(value)).intValueExact();
        } catch (ArithmeticException | NumberFormatException ex) {
            throw ApiException.badRequest("备份版本信息不正确");
        }
        if (schemaVersion < 1) {
            throw ApiException.badRequest("备份版本信息不正确");
        }
        if (schemaVersion > BackupSchema.SCHEMA_VERSION) {
            throw ApiException.badRequest("备份版本高于当前程序，请先升级程序后再恢复");
        }
        return schemaVersion;
    }

    private void validateTable(Path path, String table, int schemaVersion) {
        try (JsonParser parser = objectMapper.createParser(path)) {
            if (parser.nextToken() != JsonToken.START_ARRAY) {
                throw ApiException.badRequest(table + " 数据格式不正确");
            }
            int rowCount = 0;
            JsonToken token;
            while ((token = parser.nextToken()) != JsonToken.END_ARRAY) {
                if (token != JsonToken.START_OBJECT) {
                    throw ApiException.badRequest(table + " 数据格式不正确");
                }
                rowCount++;
                validateRow(table, rowCount, parser.readValueAs(ROW_TYPE), schemaVersion);
            }
            if (parser.nextToken() != null) {
                throw ApiException.badRequest(table + " 数据格式不正确");
            }
        } catch (ApiException ex) {
            throw ex;
        } catch (JacksonException ex) {
            throw ApiException.badRequest(table + " 数据格式不正确");
        }
    }

    private void validateRow(String table, int rowNumber, Map<String, Object> row, int schemaVersion) {
        Set<String> allowedColumns = BackupSchema.TABLE_COLUMNS.get(table);
        Set<String> requiredKeys = BackupSchema.REQUIRED_KEYS.get(table);
        if (!allowedColumns.containsAll(row.keySet())) {
            Set<String> unknownColumns = new LinkedHashSet<>(row.keySet());
            unknownColumns.removeAll(allowedColumns);
            throw ApiException.badRequest(table + " 包含未知字段：" + String.join("、", unknownColumns));
        }
        if (!row.keySet().containsAll(requiredKeys)) {
            Set<String> missingKeys = new LinkedHashSet<>(requiredKeys);
            missingKeys.removeAll(row.keySet());
            throw ApiException.badRequest(
                    table + " 第 " + rowNumber + " 行缺少字段：" + String.join("、", missingKeys)
            );
        }
        if ("users".equals(table)) {
            validateAssessments(row, rowNumber, schemaVersion);
        }
        if (web && table.equals("app_settings") && row.get("setting_key") instanceof String key
                && key.startsWith("web.")) {
            validateWebSetting(key, String.valueOf(row.get("setting_value")), schemaVersion);
        }
        row.forEach((column, value) -> valueConverter.convert(table, rowNumber, column, value));
    }

    private void validateWebSetting(String key, String raw, int version) {
        try {
            if (version != BackupSchema.WEB_SCHEMA_VERSION) throw new IllegalArgumentException();
            if (key.equals("web.device.limit")) {
                if (Integer.parseInt(raw) < 1) throw new IllegalArgumentException();
                return;
            }
            var node = objectMapper.readTree(raw);
            java.util.UUID.fromString(node.get("revision").asString());
            var value = node.get("value");
            if (value == null || !value.isObject()) throw new IllegalArgumentException();
            if (key.startsWith(com.ca.attendance.export.ReportTemplates.PREFIX)) {
                com.ca.attendance.export.ReportTemplates.validateRestore(key,
                        objectMapper.treeToValue(value, com.ca.attendance.export.ReportTemplates.Library.class));
                return;
            }
            if (key.startsWith(com.ca.attendance.repair.RepairIntake.PREFIX)) {
                String id = key.substring(com.ca.attendance.repair.RepairIntake.PREFIX.length());
                if (Long.parseLong(id) <= 0) throw new IllegalArgumentException();
                objectMapper.treeToValue(value, com.ca.attendance.repair.RepairIntake.class);
                return;
            }
            switch (key) {
                case WebSecurityPolicy.KEY -> objectMapper.treeToValue(value, WebSecurityPolicy.Rules.class);
                case WebMaintenance.KEY -> objectMapper.treeToValue(value, WebMaintenance.Policy.class);
                case "web.brand" -> WebSettingsController.validated(
                        objectMapper.treeToValue(value, WebSettingsController.Branding.class));
                case "web.calendar" -> AcademicCalendar.validated(
                        objectMapper.treeToValue(value, AcademicCalendar.Terms.class));
                default -> throw new IllegalArgumentException();
            }
        } catch (RuntimeException ex) {
            throw ApiException.badRequest("备份中的 Web 配置不符合当前版本要求");
        }
    }

    private void validateAssessments(Map<String, Object> row, int rowNumber, int schemaVersion) {
        boolean required = schemaVersion >= BackupSchema.MEMBER_ASSESSMENT_SCHEMA_VERSION;
        String passed = AssessmentStatus.PASSED.name();
        String notPassed = AssessmentStatus.NOT_PASSED.name();
        boolean officer = "MINISTER".equals(row.get("role")) || "PRESIDENT".equals(row.get("role"))
                || "ADMIN".equals(row.get("role"));
        for (String column : List.of("disassembly_assessment", "os_reinstall_assessment")) {
            if (!required && !row.containsKey(column)) continue;
            Object value = row.get(column);
            if (!passed.equals(value) && !notPassed.equals(value)) {
                throw ApiException.badRequest("备份成员第 " + rowNumber + " 行考核字段 " + column + " 缺失或格式不正确");
            }
            if (officer && !passed.equals(value)) {
                throw ApiException.badRequest("备份成员第 " + rowNumber + " 行的任职账号考核状态必须为通过");
            }
        }
    }
}
