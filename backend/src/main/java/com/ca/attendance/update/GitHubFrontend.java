package com.ca.attendance.update;

import com.ca.attendance.common.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import javax.net.ssl.HttpsURLConnection;
import java.io.IOException;
import java.net.URI;
import java.util.Set;
import java.util.regex.Pattern;

/** 只从指定仓库读取正式 Release。网络等待不占用业务请求锁，后台检查绝不执行安装。 */
@Component
@Profile("web")
@ConditionalOnProperty(name = "app.web.ui", havingValue = "true")
public class GitHubFrontend {
    private static final String REPO = "https://api.github.com/repos/AexuRb/ca-attendance-system/releases";
    private static final Set<String> HOSTS = Set.of("api.github.com", "github.com",
            "release-assets.githubusercontent.com", "objects.githubusercontent.com");
    private static final Pattern TAG = Pattern.compile("v?(4[.]0[.](0|[1-9][0-9]{0,5}))");
    private final ObjectMapper json;
    private final FrontendReleases releases;
    private final boolean daily;
    private volatile Result last = new Result(new Check(false, 0, null, null), null);
    record Asset(long id, String version, int patch) {}
    public record Check(boolean checking, long time, FrontendReleases.Preview available, String error) {}
    private record Result(Check check, byte[] bytes) {}
    private static final class RateLimited extends IOException {}

    public GitHubFrontend(ObjectMapper json, FrontendReleases releases,
                          @Value("${app.web.update-daily:true}") boolean daily) {
        this.json = json;
        this.releases = releases;
        this.daily = daily;
    }

    boolean daily() { return daily && releases.status().configured(); }

    @Scheduled(initialDelay = 120000, fixedDelay = 86400000)
    public void scheduled() {
        if (daily()) check();
    }

    synchronized Check check() {
        if (last.check.checking) return last.check;
        last = new Result(new Check(true, last.check.time, null, null), null);
        Thread.startVirtualThread(this::fetch);
        return last.check;
    }

    Check status() {
        Check result = last.check;
        if (result.available != null && !releases.newer(result.available.version())) {
            return new Check(false, result.time, null, null);
        }
        return result;
    }

    byte[] download(String id) {
        var result = last;
        if (result.check.available == null || !result.check.available.id().equals(id) || result.bytes == null) {
            throw ApiException.conflict("请重新检查更新");
        }
        return result.bytes;
    }

    private void fetch() {
        try {
            Asset asset = select(get(URI.create(REPO + "?per_page=30"), false));
            byte[] bytes = null;
            FrontendReleases.Preview available = null;
            if (asset != null && releases.newer(asset.version)) {
                bytes = get(URI.create(REPO + "/assets/" + asset.id), true);
                available = releases.preview(bytes);
                if (!available.version().equals(asset.version)) throw ApiException.badRequest("发布版本与包版本不一致");
            }
            last = new Result(new Check(false, System.currentTimeMillis(), available, null), bytes);
        } catch (Exception ex) {
            String error = ex instanceof RateLimited ? "GitHub 请求已达频率限制，请稍后重试或手动上传。"
                    : ex instanceof ApiException ? "更新包未通过签名或兼容性校验，请核对公钥与版本。"
                    : "暂时无法读取 GitHub 正式版本，请稍后重试或手动上传。";
            last = new Result(new Check(false, System.currentTimeMillis(), null, error), null);
        }
    }

    Asset select(byte[] body) throws IOException {
        var rows = json.readTree(body);
        if (rows == null || !rows.isArray()) throw new IOException();
        Asset best = null;
        for (var row : rows) {
            if (row.path("draft").asBoolean(true) || row.path("prerelease").asBoolean(true)) continue;
            var tag = TAG.matcher(row.path("tag_name").asString(""));
            if (!tag.matches()) continue;
            int patch = Integer.parseInt(tag.group(2));
            for (var asset : row.path("assets")) {
                if (!asset.path("name").asString("").equals("ca-web-" + tag.group(1) + ".zip")) continue;
                long id = asset.path("id").asLong(0);
                if (id > 0 && (best == null || best.patch < patch)) best = new Asset(id, tag.group(1), patch);
            }
        }
        return best;
    }

    private static byte[] get(URI uri, boolean archive) throws IOException {
        int limit = archive ? FrontendBundle.MAX_ZIP : 2 * 1024 * 1024;
        for (int redirects = 0; redirects <= 3; redirects++) {
            if (!"https".equals(uri.getScheme()) || uri.getUserInfo() != null || uri.getPort() != -1
                    || !HOSTS.contains(uri.getHost())) throw new IOException();
            var connection = (HttpsURLConnection) uri.toURL().openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(5000);
                connection.setReadTimeout(10000);
                connection.setRequestProperty("User-Agent", "CA-Web-Updater");
                connection.setRequestProperty("Accept", archive ? "application/octet-stream" : "application/vnd.github+json");
                int status = connection.getResponseCode();
                if (status == 429 || (status == 403 && "0".equals(connection.getHeaderField("X-RateLimit-Remaining")))) {
                    throw new RateLimited();
                }
                if (status == 301 || status == 302 || status == 307 || status == 308) {
                    uri = uri.resolve(connection.getHeaderField("Location"));
                    continue;
                }
                if (status != 200 || connection.getContentLengthLong() > limit) throw new IOException();
                try (var stream = connection.getInputStream()) {
                    byte[] bytes = stream.readNBytes(limit + 1);
                    if (bytes.length > limit) throw new IOException();
                    return bytes;
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException();
    }
}
