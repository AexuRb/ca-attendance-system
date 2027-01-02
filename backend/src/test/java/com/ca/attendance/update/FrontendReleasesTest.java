package com.ca.attendance.update;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.auth.AuthUser;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.config.StoragePaths;
import com.ca.attendance.log.OperationLogService;
import com.ca.attendance.maintenance.BackupService;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class FrontendReleasesTest {
    @TempDir Path dir;
    private final ObjectMapper json = new ObjectMapper();
    private final StoragePaths paths = mock(StoragePaths.class);
    private final BackupService backup = mock(BackupService.class);
    private final OperationLogService logs = mock(OperationLogService.class);
    private KeyPair key;
    private FrontendReleases releases;
    private FrontendUpdateController controller;
    private static final FrontendReleases.Commit SUCCESS = (from, to, publish) -> publish.run();

    @BeforeEach void prepare() throws Exception {
        when(paths.root()).thenReturn(dir);
        key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        Files.writeString(dir.resolve("public.pem"), Base64.getEncoder().encodeToString(key.getPublic().getEncoded()));
        releases = reopen();
        controller = new FrontendUpdateController(releases, mock(GitHubFrontend.class), backup, logs, mock(TransactionTemplate.class));
    }

    @AfterEach void clear() { AuthContext.clear(); }

    private FrontendReleases reopen() {
        return new FrontendReleases(paths, json, dir.resolve("public.pem").toString());
    }

    private byte[] build(String version, String defect) throws Exception {
        var files = new LinkedHashMap<String, byte[]>();
        files.put("index.html", ("<head><link href=\"/assets/x.css\"></head><div id=\"app\"></div>"
                + "<script src=\"/assets/x.js\"></script>").getBytes(UTF_8));
        files.put("assets/x.js", version.getBytes(UTF_8));
        files.put("assets/x.css", "body{}".getBytes(UTF_8));
        if (defect.equals("missing")) files.remove("assets/x.js");
        if (defect.equals("path")) files.put("../x.js", new byte[]{1});
        var hashes = new LinkedHashMap<String, String>();
        files.forEach((name, bytes) -> hashes.put(name, FrontendBundle.digest(bytes)));
        var manifest = json.writeValueAsBytes(Map.of("contract", defect.equals("contract") ? "other" : FrontendBundle.CONTRACT,
                "version", version, "notes", "本地校验", "files", hashes));
        var signer = Signature.getInstance("Ed25519");
        signer.initSign(key.getPrivate());
        signer.update(manifest);
        var signature = signer.sign();
        if (defect.equals("signature")) signature[0] ^= 1;
        if (defect.equals("tampered")) files.put("assets/x.js", "changed".getBytes(UTF_8));
        files.put("manifest.sig", signature);
        files.put("manifest.json", manifest);
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var item : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(item.getKey()));
                zip.write(item.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    private void install(String version) throws Exception {
        byte[] zip = build(version, "");
        releases.change(releases.status().revision(), zip, releases.preview(zip).id(), SUCCESS);
    }

    @Test void installReloadRejectDowngradeAndRollback() throws Exception {
        assertThat(releases.status().version()).isEqualTo("4.0.0");
        assertThatThrownBy(() -> releases.preview(build("4.0.0", ""))).isInstanceOf(ApiException.class);
        install("4.0.1");
        assertThat(reopen().status().version()).isEqualTo("4.0.1");
        assertThat(releases.asset("assets/x.js")).isEqualTo("4.0.1".getBytes(UTF_8));
        assertThat(releases.home("")).contains(releases.id());
        install("4.0.2");
        assertThatThrownBy(() -> releases.preview(build("4.0.1", ""))).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> releases.change("builtin", null, null, SUCCESS)).isInstanceOf(ApiException.class);
        releases.change(releases.status().revision(), null, null, SUCCESS);
        assertThat(reopen().status().version()).isEqualTo("4.0.1");
        assertThat(releases.status().history()).hasSize(3);
    }

    @Test void invalidPackageNeverReplacesCurrent() throws Exception {
        install("4.0.1");
        for (String defect : new String[]{"path", "contract", "tampered", "signature", "missing"}) {
            assertThatThrownBy(() -> releases.preview(build("4.0.2", defect))).isInstanceOf(ApiException.class);
        }
        assertThatThrownBy(() -> releases.change(releases.status().revision(), build("4.0.2", ""), "wrong", SUCCESS))
                .isInstanceOf(ApiException.class);
        assertThat(releases.status().version()).isEqualTo("4.0.1");
        assertThat(new FrontendReleases(paths, json, "").status().configured()).isFalse();
    }

    @Test void keepsOnlyActiveAndRollbackPackages() throws Exception {
        install("4.0.1");
        var first = dir.resolve("web-updates").resolve(releases.id() + ".zip");
        install("4.0.2");
        assertThat(first).exists();
        install("4.0.3");
        assertThat(first).doesNotExist();
        releases = reopen();
        assertThat(releases.status().previousVersion()).isEqualTo("4.0.2");
        releases.change(releases.status().revision(), null, null, SUCCESS);
        assertThat(reopen().status().version()).isEqualTo("4.0.2");
        assertThat(reopen().status().previousVersion()).isEqualTo("4.0.3");
    }

    @Test void commitFailureAndDiskDamageKeepLastWorkingVersion() throws Exception {
        install("4.0.1");
        var before = releases.status();
        assertThatThrownBy(() -> releases.change(before.revision(), null, null, (from,to,publish) -> {
            publish.run();
            throw new IllegalStateException("commit");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(reopen().status()).isEqualTo(before);
        install("4.0.2");
        Files.writeString(dir.resolve("web-updates").resolve(releases.id() + ".zip"), "broken");
        assertThat(reopen().status().version()).isEqualTo("4.0.1");
        assertThat(reopen().status().recovered()).isTrue();
    }

    @Test void nonAdminDeniedAndFailedBackupBlocksInstall() throws Exception {
        var zip = build("4.0.1", "");
        var file = new MockMultipartFile("file", zip);
        for (Role role : new Role[]{Role.MEMBER, Role.MINISTER, Role.PRESIDENT}) {
            AuthContext.set(new AuthUser(1,"","",role,Instant.MAX));
            assertThatThrownBy(controller::overview).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> controller.preview(file)).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> controller.install("builtin","",file)).isInstanceOf(ApiException.class);
            assertThatThrownBy(() -> controller.rollback("builtin")).isInstanceOf(ApiException.class);
        }
        AuthContext.set(new AuthUser(1,"","",Role.ADMIN,Instant.MAX));
        var preview = controller.preview(file);
        when(backup.createSystemBackup(anyString())).thenThrow(new IllegalStateException("backup"));
        assertThatThrownBy(() -> controller.install("builtin",preview.id(),file)).isInstanceOf(IllegalStateException.class);
        assertThat(reopen().id()).isEqualTo("builtin");
        assertThat(dir.resolve("web-updates").resolve(preview.id() + ".zip")).doesNotExist();
        verifyNoInteractions(logs);
    }

    @Test void multipartInstallAndRollbackRequireBackupAndAudit() throws Exception {
        var manager = mock(PlatformTransactionManager.class);
        when(manager.getTransaction(any())).thenAnswer(call -> new SimpleTransactionStatus());
        when(backup.createSystemBackup(anyString())).thenReturn(new BackupService.BackupItem("backup.zip", 1, Instant.EPOCH));
        var api = new FrontendUpdateController(releases, new GitHubFrontend(json, releases, false),
                backup, logs, new TransactionTemplate(manager));
        var mvc = MockMvcBuilders.standaloneSetup(api).build();
        AuthContext.set(new AuthUser(1,"","",Role.ADMIN,Instant.MAX));
        String url = "/api/maintenance/updates/";
        var file = new MockMultipartFile("file", build("4.0.2", ""));
        var preview = mvc.perform(multipart(url + "preview").file(file)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        verifyNoInteractions(backup, logs);
        mvc.perform(multipart(url + "install").file(file).param("revision", "builtin")
                .param("id", json.readTree(preview).path("id").asString())).andExpect(status().isOk());
        assertThat(reopen().status().version()).isEqualTo("4.0.2");
        mvc.perform(multipart(url + "rollback").param("revision", releases.status().revision())).andExpect(status().isOk());
        assertThat(reopen().id()).isEqualTo("builtin");
        var order = inOrder(backup, logs, manager);
        for (String action : new String[]{"INSTALL_FRONTEND", "ROLLBACK_FRONTEND"}) {
            order.verify(backup).createSystemBackup(anyString());
            order.verify(logs).log(eq(action), eq("web_updates"), isNull(), any(), any(), anyString());
            order.verify(manager).commit(any());
        }
    }

    @Test void selectsHighestStableMatchingFrontendAssetOnly() throws Exception {
        var github = new GitHubFrontend(json, releases, false);
        var result = github.select("""
            [{"tag_name":"v4.0.3","draft":false,"prerelease":false,"assets":[{"name":"ca-web-4.0.3.zip","id":3}]},
             {"tag_name":"v4.0.12","draft":false,"prerelease":false,"assets":[{"name":"ca-web-4.0.12.zip","id":12}]},
             {"tag_name":"v4.0.14","draft":false,"prerelease":true,"assets":[{"name":"ca-web-4.0.14.zip","id":14}]},
             {"tag_name":"v4.0.15","draft":false,"prerelease":false,"assets":[{"name":"other.jar","id":15}]}]
            """.getBytes(UTF_8));
        assertThat(result.id()).isEqualTo(12);
    }
}
