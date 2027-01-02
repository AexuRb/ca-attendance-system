package com.ca.attendance.config;

import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

public class DatabaseMigrator {
    private static final int DESKTOP_VERSION = 12;
    public static final int WEB_VERSION = 14;
    private final boolean web;
    private final DataSource dataSource;

    public DatabaseMigrator(DataSource dataSource) {
        this(dataSource, false);
    }

    public DatabaseMigrator(DataSource dataSource, boolean web) {
        this.web = web;
        this.dataSource = dataSource;
    }

    public void run(String... args) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            int version = userVersion(connection);
            if (version > DESKTOP_VERSION && !(web && version == WEB_VERSION)) {
                throw new IllegalStateException("数据库版本高于当前程序支持版本，请使用更新版本的应用");
            }
            if (version < 1) {
                migrateToVersionOne(connection);
                version = 1;
            }
            if (version < 2) {
                migrateToVersionTwo(connection);
                version = 2;
            }
            if (version < 3) {
                migrateToVersionThree(connection);
                version = 3;
            }
            if (version < 4) {
                migrateToVersionFour(connection);
                version = 4;
            }
            if (version < 5) {
                migrateToVersionFive(connection);
                version = 5;
            }
            if (version < 6) {
                migrateToVersionSix(connection);
                version = 6;
            }
            if (version < 7) {
                migrateToVersionSeven(connection);
                version = 7;
            }
            if (version < 8) {
                migrateToVersionEight(connection);
                version = 8;
            }
            if (version < 9) {
                migrateToVersionNine(connection);
                version = 9;
            }
            if (version < 10) {
                migrateToVersionTen(connection);
                version = 10;
            }
            if (version < 11) {
                migrateToVersionEleven(connection);
            }
            if (version < 12) {
                migrate(connection, "db/sqlite/V12__member_assessments.sql", 12, ";;");
            }
            if (web && version < WEB_VERSION) {
                migrate(connection, "db/sqlite/V14__web.sql", WEB_VERSION, ";;");
            }
            verifyIntegrity(connection);
        }
    }

    private void migrateToVersionOne(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V1__initial_schema.sql", 1);
    }

    private void migrateToVersionTwo(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V2__repair_recycle_bin.sql", 2);
    }

    private void migrateToVersionThree(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V3__attendance_duty_period.sql", 3);
    }

    private void migrateToVersionFour(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V4__public_submission_idempotency.sql", 4);
    }

    private void migrateToVersionFive(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V5__minister_attendance_auto_approval.sql", 5);
    }

    private void migrateToVersionSix(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V6__reserved.sql", 6);
    }

    private void migrateToVersionSeven(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V7__remove_schedule_adjustments.sql", 7);
    }

    private void migrateToVersionEight(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V8__repair_case_sequences.sql", 8);
    }

    private void migrateToVersionNine(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V9__attendance_eligibility_policy.sql", 9);
    }

    private void migrateToVersionTen(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V10__normalize_training_participants.sql", 10);
    }

    private void migrateToVersionEleven(Connection connection) throws SQLException {
        migrate(connection, "db/sqlite/V11__global_ui_appearance.sql", 11);
    }

    private void migrate(Connection connection, String resource, int version) throws SQLException {
        migrate(connection, resource, version, ScriptUtils.DEFAULT_STATEMENT_SEPARATOR);
    }

    private void migrate(Connection connection, String resource, int version, String separator) throws SQLException {
        boolean originalAutoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try {
            ScriptUtils.executeSqlScript(connection, new EncodedResource(new ClassPathResource(resource)),
                    false, false, ScriptUtils.DEFAULT_COMMENT_PREFIX, separator,
                    ScriptUtils.DEFAULT_BLOCK_COMMENT_START_DELIMITER, ScriptUtils.DEFAULT_BLOCK_COMMENT_END_DELIMITER);
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA user_version = " + version);
            }
            if (version == WEB_VERSION) verifyIntegrity(connection);
            connection.commit();
        } catch (RuntimeException | SQLException ex) {
            connection.rollback();
            throw ex;
        } finally {
            connection.setAutoCommit(originalAutoCommit);
        }
    }

    private int userVersion(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA user_version")) {
            return result.next() ? result.getInt(1) : 0;
        }
    }

    private void verifyIntegrity(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA quick_check")) {
            while (result.next()) {
                String status = result.getString(1);
                if (!"ok".equalsIgnoreCase(status)) {
                    throw new IllegalStateException("SQLite 数据库完整性检查失败：" + status);
                }
            }
        }

        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("PRAGMA foreign_key_check")) {
            if (result.next()) {
                throw new IllegalStateException("SQLite 数据库存在无效的外键引用，请先从备份恢复");
            }
        }
    }
}
