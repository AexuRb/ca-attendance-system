package com.ca.attendance.update;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.config.StoragePaths;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.PublicKey;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/** 单实例发布。读取请求只看完整的内存快照，切换期间继续服务旧版。 */
@Component
@Profile("web")
public final class FrontendReleases {
    private static final FrontendBundle BUILTIN = new FrontendBundle("builtin", "4.0.0", "", Map.of());
    private final ObjectMapper json;
    private final Path directory;
    private final PublicKey key;
    private volatile Snapshot live;

    public record Event(String version, long time, boolean rollback, String notes) {}
    public record Status(String version, String revision, String previousVersion, String notes,
                         List<Event> history, boolean configured, boolean recovered) {}
    public record Preview(String version, String notes, String id, int size) {}
    private record State(String revision, String current, String previous, List<Event> history) {}
    private record Snapshot(State state, FrontendBundle active, FrontendBundle previous, boolean recovered) {}

    public FrontendReleases(StoragePaths paths, ObjectMapper json,
                            @Value("${app.web.update-key:}") String keyPath) {
        this.directory = paths.root().resolve("web-updates");
        this.json = json;
        PublicKey trusted = null;
        if (!keyPath.isBlank()) {
            try {
                trusted = FrontendBundle.publicKey(Path.of(keyPath));
            } catch (Exception ex) {
                LoggerFactory.getLogger(getClass()).warn("前端更新公钥不可用，已禁用安装");
            }
        }
        key = trusted;
        live = load();
    }

    private Snapshot load() {
        var file = directory.resolve("state.json");
        boolean exists = Files.exists(file);
        if (exists && key != null) {
            try {
                State state = json.readValue(Files.readAllBytes(file), State.class);
                var current = read(state.current);
                var previous = read(state.previous);
                if (current != null) return new Snapshot(state, current, previous, state.previous != null && previous == null);
                if (previous != null) return new Snapshot(state, previous, null, true);
            } catch (RuntimeException | IOException ex) {
                LoggerFactory.getLogger(getClass()).warn("无法读取前端版本记录，已回到内置页面");
            }
        }
        return new Snapshot(new State("builtin", BUILTIN.id(), null, List.of()), BUILTIN, null, exists);
    }

    private FrontendBundle read(String id) {
        if (BUILTIN.id().equals(id)) return BUILTIN;
        if (id == null || !id.matches("[a-f0-9]{64}")) return null;
        try (var input = Files.newInputStream(directory.resolve(id + ".zip"))) {
            var result = FrontendBundle.read(input.readNBytes(FrontendBundle.MAX_ZIP + 1), key, json);
            if (result.id().equals(id)) return result;
        } catch (RuntimeException | IOException ex) {
            LoggerFactory.getLogger(getClass()).warn("前端版本文件不可用，已跳过该版本");
        }
        return null;
    }

    public Status status() {
        var s = live;
        return new Status(s.active.version(), s.state.revision, s.previous == null ? null : s.previous.version(),
                s.active.notes(), s.state.history, key != null, s.recovered);
    }

    public String id() { return live.active.id(); }

    public String home(String fallback) {
        var current = live.active;
        byte[] bytes = current.files().get("index.html");
        var html = bytes == null ? fallback : new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        return html.replace("</head>", "<meta name=\"ca-release\" content=\"" + current.id() + "\"></head>");
    }

    public byte[] asset(String path) {
        var s = live;
        byte[] data = s.active.files().get(path);
        // 已打开的页面可能稍后才请求带内容哈希的分块。
        if (data == null && path.startsWith("assets/") && s.previous != null) data = s.previous.files().get(path);
        return data;
    }

    boolean newer(String version) {
        return patch(version) > patch(live.active.version());
    }

    private FrontendBundle candidate(byte[] bytes) {
        var bundle = FrontendBundle.read(bytes, key, json);
        if (!newer(bundle.version())) {
            throw ApiException.conflict("请选择高于当前版本的前端更新包");
        }
        return bundle;
    }

    private static int patch(String version) {
        return Integer.parseInt(version.substring(4));
    }

    public Preview preview(byte[] bytes) {
        var bundle = candidate(bytes);
        return new Preview(bundle.version(), bundle.notes(), bundle.id(), bytes.length);
    }

    @FunctionalInterface
    interface Commit {
        void run(String from, String to, Runnable publish);
    }

    synchronized Status change(String expected, byte[] bytes, String expectedId, Commit commit) {
        Snapshot before = live;
        if (key == null || !before.state.revision.equals(expected)) throw ApiException.conflict("版本已变化，请刷新后重试");
        boolean rollback = bytes == null;
        var target = rollback && before.previous != null ? read(before.previous.id()) : null;
        if (!rollback) target = candidate(bytes);
        if (target == null || (!rollback && !target.id().equals(expectedId))) {
            throw ApiException.conflict("版本不存在或与预检不符");
        }
        var event = new Event(target.version(), System.currentTimeMillis(), rollback, target.notes());
        var history = Stream.concat(Stream.of(event), before.state.history.stream()).limit(30).toList();
        var state = new State(UUID.randomUUID().toString(), target.id(), before.active.id(), history);
        var next = new Snapshot(state, target, before.active, false);
        boolean staged = !rollback && !Files.exists(directory.resolve(target.id() + ".zip"));
        var published = new boolean[1];
        try {
            if (!rollback) {
                store(target.id() + ".zip", bytes);
                if (read(target.id()) == null) throw ApiException.conflict("更新包写入后校验失败");
            }
            commit.run(before.active.version(), target.version(), () -> {
                store("state.json", json.writeValueAsBytes(state));
                published[0] = true;
            });
            if (!published[0]) throw new IllegalStateException("更新未提交");
        } catch (RuntimeException | Error failed) {
            if (published[0]) store("state.json", json.writeValueAsBytes(before.state));
            if (staged) discardUnused(target, before);
            throw failed;
        }
        live = next;
        discardUnused(before.previous, next);
        return status();
    }

    private void discardUnused(FrontendBundle bundle, Snapshot keep) {
        if (bundle == null || bundle == BUILTIN || bundle.id().equals(keep.state.current)
                || bundle.id().equals(keep.state.previous)) return;
        try {
            Files.deleteIfExists(directory.resolve(bundle.id() + ".zip"));
        } catch (IOException ex) {
            LoggerFactory.getLogger(getClass()).warn("未能清理已停用的前端包");
        }
    }

    private void store(String name, byte[] data) {
        try {
            Files.createDirectories(directory);
            var tmp = Files.createTempFile(directory, ".pending-", ".tmp");
            try {
                Files.write(tmp, data);
                Files.move(tmp, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(tmp);
            }
        } catch (IOException ex) {
            throw ApiException.conflict("无法原子保存更新文件，请检查目录权限和磁盘空间");
        }
    }
}
