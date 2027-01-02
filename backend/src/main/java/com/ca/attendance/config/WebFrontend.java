package com.ca.attendance.config;

import com.ca.attendance.update.FrontendReleases;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@RestController
@Profile("web")
@ConditionalOnProperty(name = "app.web.ui", havingValue = "true")
public class WebFrontend {
    private final FrontendReleases releases;

    public WebFrontend(FrontendReleases releases) {
        this.releases = releases;
    }

    @GetMapping(value = {"/", "/index.html"}, produces = MediaType.TEXT_HTML_VALUE)
    public ResponseEntity<String> home() throws IOException {
        var embedded = new ClassPathResource("ca-web/index.html").getContentAsString(StandardCharsets.UTF_8);
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .contentType(new MediaType(MediaType.TEXT_HTML, StandardCharsets.UTF_8))
                .body(releases.home(embedded));
    }

    @GetMapping("/web-version.json")
    public ResponseEntity<Map<String, String>> version() {
        return ResponseEntity.ok().header("Cache-Control", "no-store").body(Map.of("id", releases.id()));
    }

    @GetMapping("/{folder:assets|brand}/{file}")
    public ResponseEntity<Resource> asset(@PathVariable String folder, @PathVariable String file) {
        if (!file.matches("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,160}") || file.contains("..")) {
            return ResponseEntity.notFound().build();
        }
        return serve(folder + "/" + file, MediaTypeFactory.getMediaType(file).orElse(MediaType.APPLICATION_OCTET_STREAM));
    }

    private ResponseEntity<Resource> serve(String path, MediaType type) {
        byte[] data = releases.asset(path);
        Resource resource = data == null ? new ClassPathResource("ca-web/" + path) : new ByteArrayResource(data);
        if (!resource.exists()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().header("Cache-Control", path.startsWith("assets/") ? "no-cache" : "no-store")
                .header("X-Content-Type-Options", "nosniff").contentType(type).body(resource);
    }
}
