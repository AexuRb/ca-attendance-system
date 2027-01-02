package com.ca.attendance.update;

import com.ca.attendance.common.ApiException;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.ZipInputStream;

/** 仅加载通过签名验证的静态文件，不按压缩包内路径写入磁盘。 */
record FrontendBundle(String id, String version, String notes, Map<String, byte[]> files) {
    static final int MAX_ZIP = 8 * 1024 * 1024;
    static final String CONTRACT = "ca-web-4.0-1";
    private static final int MAX_CONTENT = 16 * 1024 * 1024;
    private static final Pattern FILE = Pattern.compile(
            "index[.]html|(?:assets|brand)/[a-zA-Z0-9_-][a-zA-Z0-9_.-]{0,150}[.](?:js|css|svg|png|webp|woff2)");
    private static final Pattern ENTRY = Pattern.compile("(?:src|href)=\"/((?:assets|brand)/[^\"]+)\"");
    private record Manifest(String contract, String version, String notes, Map<String, String> files) {}

    static PublicKey publicKey(Path file) throws IOException, GeneralSecurityException {
        String der = Files.readString(file).replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "").replaceAll("\\s", "");
        return KeyFactory.getInstance("Ed25519").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(der)));
    }

    static String digest(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException(ex);
        }
    }

    static FrontendBundle read(byte[] archive, PublicKey key, ObjectMapper json) {
        if (key == null) throw ApiException.conflict("尚未配置前端更新公钥");
        if (archive.length > MAX_ZIP) throw invalid();
        try (var zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
            var files = new LinkedHashMap<String, byte[]>();
            int remaining = MAX_CONTENT;
            for (var item = zip.getNextEntry(); item != null; item = zip.getNextEntry()) {
                String path = item.getName();
                if (files.size() >= 256 || files.containsKey(path) || path.contains("..")
                        || !(FILE.matcher(path).matches() || path.equals("manifest.json") || path.equals("manifest.sig"))) {
                    throw invalid();
                }
                byte[] data = zip.readNBytes(remaining + 1);
                if (data.length == 0 || data.length > remaining) throw invalid();
                remaining -= data.length;
                files.put(path, data);
            }
            byte[] manifest = files.remove("manifest.json"), signature = files.remove("manifest.sig");
            if (manifest == null || manifest.length > 65536 || signature == null || signature.length != 64) throw invalid();
            var verifier = Signature.getInstance("Ed25519");
            verifier.initVerify(key);
            verifier.update(manifest);
            if (!verifier.verify(signature)) throw invalid();
            var info = json.readValue(manifest, Manifest.class);
            if (!CONTRACT.equals(info.contract) || !validVersion(info.version) || info.notes == null
                    || info.notes.isBlank() || info.notes.length() > 2000 || info.files == null
                    || !files.keySet().equals(info.files.keySet()) || !files.containsKey("index.html")) throw invalid();
            for (var file : files.entrySet()) {
                if (!digest(file.getValue()).equals(info.files.get(file.getKey()))) throw invalid();
            }
            String html = new String(files.get("index.html"), StandardCharsets.UTF_8);
            var references = ENTRY.matcher(html);
            boolean script = false, style = false;
            while (references.find()) {
                String path = references.group(1);
                if (!files.containsKey(path)) throw invalid();
                script |= path.endsWith(".js");
                style |= path.endsWith(".css");
            }
            if (!script || !style || !html.contains("id=\"app\"") || !html.contains("</head>")) throw invalid();
            return new FrontendBundle(digest(manifest), info.version, info.notes, Map.copyOf(files));
        } catch (IOException | GeneralSecurityException | IllegalArgumentException ex) {
            throw invalid();
        }
    }

    static boolean validVersion(String value) {
        return value != null && value.matches("4[.]0[.](0|[1-9][0-9]{0,5})");
    }

    private static ApiException invalid() {
        return ApiException.badRequest("前端包签名、版本或文件校验失败");
    }
}
