package com.ca.attendance.settings;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.update.FrontendReleases;
import com.ca.attendance.settings.WebSettingsStore.Versioned;
import org.springframework.context.annotation.Profile;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.List;

@Profile("web")
@RestController
public class WebSettingsController {
    private static final String BRAND = "web.brand";
    private static final Branding DEFAULT = new Branding("计算机协会值班管理系统","计算机协会",null);
    private final WebSettingsStore store;
    private final AcademicCalendar calendar;

    private final FrontendReleases releases;

    public WebSettingsController(WebSettingsStore store, AcademicCalendar calendar, FrontendReleases releases) {
        this.releases = releases;
        this.store = store;
        this.calendar = calendar;
    }

    @GetMapping("/api/public/brand")
    public Branding publicBrand() { return brand().value(); }

    @GetMapping("/api/settings/brand")
    public Versioned<Branding> brand() { return store.read(BRAND, Branding.class, DEFAULT); }

    @PutMapping("/api/settings/brand")
    @Transactional
    public Versioned<Branding> update(@RequestBody Versioned<Branding> input) {
        WebSettingsStore.requireAdmin();
        return store.update(BRAND,input.revision(),validated(input.value()),Branding.class,DEFAULT);
    }

    public static Branding validated(Branding value) {
        if (value == null || !valid(value.systemName) || !valid(value.associationName)) {
            throw ApiException.badRequest("请填写系统和协会名称，各不超过 80 字");
        }
        return new Branding(value.systemName.strip(),value.associationName.strip(),normalizeLogo(value.logoPng));
    }

    @GetMapping("/api/settings/calendar")
    public Versioned<AcademicCalendar.Terms> calendar() { return calendar.read(); }

    @PutMapping("/api/settings/calendar")
    public Versioned<AcademicCalendar.Terms> change(@RequestBody Versioned<AcademicCalendar.Terms> input) {
        return calendar.change(input);
    }

    @GetMapping("/api/settings/date-ranges")
    public AcademicCalendar.Ranges ranges() { return calendar.ranges(); }

    @GetMapping("/api/settings/about")
    public About about() {
        var current = releases.status();
        var changes = current.notes().isBlank() ? List.of("浏览器设备授权与值班、培训登记", "个人中心与协会公告")
                : current.notes().lines().filter(line -> !line.isBlank()).toList();
        return new About(current.version(), "计算机协会", changes,
                "首次登录后修改密码。现场登记请使用指定设备，个人中心可查询本人记录。",
                "如有疑问，请联系协会管理员。");
    }

    private static boolean valid(String name) { return name != null && !name.isBlank() && name.length() <= 80; }

    private static String normalizeLogo(String value) {
        if (value == null || value.isBlank()) return null;
        if (value.length() <= 700_000) {
            try (var stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(Base64.getDecoder().decode(value)))) {
                var reader = ImageIO.getImageReadersByFormatName("PNG").next();
                try {
                    reader.setInput(stream,true,true);
                    if (reader.getWidth(0) <= 1024 && reader.getHeight(0) <= 1024) {
                        var out = new ByteArrayOutputStream();
                        ImageIO.write(reader.read(0),"PNG",out);
                        if (out.size() <= 512*1024) return Base64.getEncoder().encodeToString(out.toByteArray());
                    }
                } finally {
                    reader.dispose();
                }
            } catch (IOException | IllegalArgumentException invalid) {
                // 对外不暴露图片解析器的异常细节。
            }
        }
        throw ApiException.badRequest("徽标须为 1024 像素以内且不超过 512 KiB 的 PNG 图片");
    }

    public record Branding(String systemName, String associationName, String logoPng) {}
    public record About(String version, String developer, List<String> changes, String help, String feedback) {}
}
