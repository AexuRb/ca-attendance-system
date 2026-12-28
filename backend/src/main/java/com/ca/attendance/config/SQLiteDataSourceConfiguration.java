package com.ca.attendance.config;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;

@Configuration
public class SQLiteDataSourceConfiguration {
    private boolean web;
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private WebPoolMetrics metrics;

    @org.springframework.beans.factory.annotation.Autowired
    void detectProfile(org.springframework.core.env.Environment env) {
        web = env.matchesProfiles("web");
        if (web) {
            com.ca.attendance.auth.WebAccess.validateOrigin(env.getRequiredProperty("app.web.origin"));
            String root = env.getRequiredProperty("app.storage.root");
            if (root.isBlank() || !java.nio.file.Path.of(root).isAbsolute()) {
                throw new IllegalArgumentException("Web 数据目录必须显式指定绝对路径");
            }
        }
    }

    @Bean(destroyMethod = "close")
    public DataSource dataSource(StoragePaths storagePaths) {
        return open(storagePaths, web);
    }

    public HikariDataSource open(StoragePaths storagePaths, boolean webProfile) {
        HikariDataSource dataSource = createUnmigratedDataSource(storagePaths);
        try {
            new DatabaseMigrator(dataSource, webProfile).run();
            return dataSource;
        } catch (Exception ex) {
            dataSource.close();
            throw new IllegalStateException("SQLite 数据库迁移失败，服务未启动", ex);
        }
    }

    HikariDataSource createUnmigratedDataSource(StoragePaths storagePaths) {
        SQLiteConfig sqlite = new SQLiteConfig();
        sqlite.enforceForeignKeys(true);
        sqlite.setBusyTimeout(10_000);
        sqlite.setJournalMode(SQLiteConfig.JournalMode.WAL);
        sqlite.setSynchronous(SQLiteConfig.SynchronousMode.NORMAL);
        sqlite.setDateClass("TEXT");
        sqlite.setDateStringFormat("yyyy-MM-dd HH:mm:ss");
        sqlite.setWalAutocheckpoint(1_000);

        SQLiteDataSource delegate = new SQLiteDataSource(sqlite);
        String databasePath = storagePaths.databaseFile().toString().replace('\\', '/');
        delegate.setUrl("jdbc:sqlite:" + databasePath);

        HikariConfig pool = new HikariConfig();
        if (metrics != null) pool.setMetricsTrackerFactory((name, stats) -> metrics);
        pool.setPoolName("attendance-sqlite");
        pool.setDataSource(delegate);
        pool.setMaximumPoolSize(1);
        pool.setMinimumIdle(1);
        pool.setConnectionTimeout(10_000);
        pool.setValidationTimeout(3_000);
        pool.setConnectionTestQuery("SELECT 1");
        return new HikariDataSource(pool);
    }
}
