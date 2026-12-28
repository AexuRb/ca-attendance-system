package com.ca.attendance.update;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.maintenance.BackupService;
import com.ca.attendance.settings.WebSettingsStore;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Map;

@RestController
@Profile("web")
@ConditionalOnProperty(name = "app.web.ui", havingValue = "true")
@RequestMapping("/api/maintenance/updates")
public class FrontendUpdateController {
    private final FrontendReleases releases;
    private final GitHubFrontend github;
    private final BackupService backups;
    private final OperationLogService logs;
    private final TransactionTemplate transactions;

    public FrontendUpdateController(FrontendReleases releases, GitHubFrontend github, BackupService backups,
                                    OperationLogService logs, TransactionTemplate transactions) {
        this.releases = releases;
        this.github = github;
        this.backups = backups;
        this.logs = logs;
        this.transactions = transactions;
    }

    public record Overview(FrontendReleases.Status current, GitHubFrontend.Check github, boolean daily) {}

    @GetMapping
    public Overview overview() {
        WebSettingsStore.requireAdmin();
        return new Overview(releases.status(), github.status(), github.daily());
    }

    @PostMapping("/check")
    public Overview check() {
        WebSettingsStore.requireAdmin();
        github.check();
        return overview();
    }

    @PostMapping("/preview")
    public FrontendReleases.Preview preview(@RequestParam MultipartFile file) {
        WebSettingsStore.requireAdmin();
        return releases.preview(read(file));
    }

    @PostMapping("/install")
    public Overview install(@RequestParam String revision, @RequestParam String id,
                            @RequestParam(required = false) MultipartFile file) {
        WebSettingsStore.requireAdmin();
        byte[] bytes = file == null ? github.download(id) : read(file);
        releases.change(revision, bytes, id, (from, to, publish) ->
                commit(false, from, to, file == null ? "GitHub" : "手动上传", publish));
        return overview();
    }

    @PostMapping("/rollback")
    public Overview rollback(@RequestParam String revision) {
        WebSettingsStore.requireAdmin();
        releases.change(revision, null, null, (from, to, publish) -> commit(true, from, to, "本机保留版本", publish));
        return overview();
    }

    private void commit(boolean rollback, String from, String to, String source, Runnable publish) {
        // 备份成功后即保留，后续发布失败也可独立取用。
        var backup = backups.createSystemBackup(rollback ? "前端回退前备份" : "前端更新前备份");
        transactions.executeWithoutResult(status -> {
            logs.log(rollback ? "ROLLBACK_FRONTEND" : "INSTALL_FRONTEND", "web_updates", null,
                    Map.of("version", from), Map.of("version", to, "backup", backup.filename()), source);
            publish.run();
        });
    }

    private static byte[] read(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > FrontendBundle.MAX_ZIP) throw ApiException.badRequest("请选择 8 MB 以内的前端包");
        try (var input = file.getInputStream()) {
            return input.readNBytes(FrontendBundle.MAX_ZIP + 1);
        } catch (IOException ex) {
            throw ApiException.badRequest("读取前端更新包失败");
        }
    }
}
