package com.ca.attendance.maintenance;

import com.ca.attendance.config.DatabaseMigrator;
import com.ca.attendance.config.SQLiteDataSourceConfiguration;
import com.ca.attendance.config.StoragePaths;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Comparator;
import java.util.List;

/** 首次迁移专用。无 HTTP 入口，不打开或覆盖已有目标库。 */
public final class OfflineRestore {
    private OfflineRestore() {}

    public static void run(String[] args) {
        if (args.length != 3) {
            throw new IllegalArgumentException("用法：restore-new <备份文件> <应用根目录>");
        }
        try {
            restoreNew(Path.of(args[1]), Path.of(args[2]), args[0].equals("restore-new-web"));
            System.out.println("新库恢复完成，已校验完整性与外键");
        } catch (FileAlreadyExistsException ex) {
            throw new IllegalStateException("目标数据库或附属文件已存在，拒绝覆盖");
        } catch (Exception ex) {
            // SQL 错误可能包含成员资料，禁止在命令行打印原始异常。
            throw new IllegalStateException("恢复失败，请检查备份格式、数据约束、启用管理员及目录权限");
        }
    }

    static void restoreNew(Path backup, Path root) throws Exception {
        restoreNew(backup, root, false);
    }

    static void restoreNew(Path backup, Path root, boolean web) throws Exception {
        Path data = root.toRealPath().resolve("data");
        if (Files.isSymbolicLink(data)) throw new IOException("数据目录不能是符号链接");
        Files.createDirectories(data);
        Path target = data.resolve("attendance.db");
        requireAbsent(target);
        Path stage = Files.createTempDirectory(data, ".restore-");
        try {
            var paths = new StoragePaths(stage.toString());
            var mapper = new ObjectMapper();
            var validator = new BackupRestoreValidator(mapper, web);
            try (var archive = new BackupArchiveReader(stage, BackupRestoreLimits.forProfile(web))
                    .extract(backup, validator.supportedEntries())) {
                var payload = validator.parse(archive);
                load(paths, payload, mapper, web);
            }
            Path source = paths.databaseFile();
            Path wal = source.resolveSibling("attendance.db-wal");
            if (Files.exists(wal) && Files.size(wal) > 0) throw new IOException("日志尚未合并");
            if (Files.getFileStore(source).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(source, PosixFilePermissions.fromString("rw-------"));
            }
            // 同一文件系统内发布已关闭的完整库。若有其他进程先建库，创建硬链接原子失败。
            requireAbsent(target);
            Files.createLink(target, source);
        } finally {
            try (var tree = Files.walk(stage)) {
                for (Path entry : tree.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(entry);
            }
        }
    }

    private static void requireAbsent(Path target) throws IOException {
        for (String suffix : List.of("", "-shm", "-wal", "-journal")) {
            if (Files.exists(target.resolveSibling(target.getFileName() + suffix), LinkOption.NOFOLLOW_LINKS)) {
                throw new FileAlreadyExistsException(target.toString());
            }
        }
    }

    private static void load(StoragePaths paths, BackupRestorePayload payload, ObjectMapper mapper, boolean web) throws Exception {
        try (var ds = new SQLiteDataSourceConfiguration().open(paths, web)) {
            var jdbc = new JdbcTemplate(ds);
            new TransactionTemplate(new DataSourceTransactionManager(ds)).executeWithoutResult(status -> {
                new DatabaseRestoreExecutor(jdbc, mapper, web).restore(payload);
                if (jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE role='ADMIN' AND status='ACTIVE'",
                        Integer.class) == 0) {
                    throw new IllegalArgumentException("缺少启用管理员");
                }
                jdbc.update("""
                        INSERT INTO operation_logs(operator_name,action_type,target_type,reason)
                        VALUES ('LOCAL_SYSTEM','RESTORE_BACKUP','maintenance_backups','离线首次迁移')
                        """);
            });
            new DatabaseMigrator(ds, web).run();
        }
    }
}
