package com.ca.attendance.kiosk;

import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.TransactionCommitActions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.Clock;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** 私钥只存在于现场浏览器。服务端短时状态重启即失效，持久授权独立存储。 */
@Component
@Profile("web")
public class DeviceProofs {
    private final Map<String, Pairing> pairs = new HashMap<>();
    private final Map<String, Challenge> challenges = new HashMap<>();
    private final Map<String, Lease> leases = new HashMap<>();
    private final Map<String, Counter> limits = new HashMap<>();
    private final SecureRandom random = new SecureRandom();
    private final Clock clock;
    private final String origin;

    public DeviceProofs(Clock clock, @Value("${app.web.origin}") String origin) {
        this.clock = clock;
        this.origin = origin;
    }

    synchronized PairTicket request(String key, String description) {
        clean();
        guard("pair", 30);
        if (description == null || description.isBlank() || description.length() > 80) {
            throw ApiException.badRequest("请填写设备用途，最多 80 字");
        }
        String canonical = Base64.getUrlEncoder().withoutPadding().encodeToString(decodeKey(key).getEncoded());
        String code;
        do {
            code = Integer.toString(100000 + random.nextInt(900000));
        } while (pairs.containsKey(code));
        String deviceId = id();
        var ticket = new PairTicket(deviceId, code, "ca-pair:1:" + code + ":" + deviceId,
                description.trim(), clock.millis(), clock.millis() + 300_000);
        pairs.put(code, new Pairing(ticket, canonical));
        return ticket;
    }

    synchronized Pairing find(String code, long actor) {
        clean();
        guard("review:" + actor, 30);
        String[] parts = code == null ? new String[0] : code.split(":", -1);
        boolean qr = parts.length == 4 && parts[0].equals("ca-pair") && parts[1].equals("1");
        Pairing pair = pairs.get(qr ? parts[2] : code);
        if (qr && pair != null && !pair.ticket.deviceId.equals(parts[3])) pair = null;
        if (pair == null) throw ApiException.badRequest("配对码无效或已过期");
        return pair;
    }

    synchronized void consume(Pairing pair) {
        pairs.remove(pair.ticket.code, pair);
    }

    synchronized Challenge challenge(DeviceRegistry.Device device) {
        clean();
        guard("prove:" + device.id(), 180);
        Lease lease = leases.get(device.id());
        Challenge result = new Challenge(device.id(), id(), clock.millis() + 30_000, device.revision(),
                lease == null ? null : lease.generation);
        challenges.put(result.nonce, result);
        return result;
    }

    synchronized void verify(DeviceRegistry.Device device, String publicKey, Signed signed) {
        clean();
        Challenge issued = challenges.remove(signed.nonce);
        Lease active = leases.get(device.id());
        if (issued == null || !issued.deviceId.equals(device.id()) || issued.revision != device.revision()
                || !Objects.equals(issued.generation, active == null ? null : active.generation)
                || signed.payload == null || signed.payload.length() > 4096
                || signed.signature == null || signed.signature.length() > 128) throw invalidProof();
        String material = String.join("\n", origin, device.id(), issued.nonce,
                Long.toString(issued.expiresAt), signed.payload);
        try {
            Signature verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
            verifier.initVerify(decodeKey(publicKey));
            verifier.update(material.getBytes(StandardCharsets.UTF_8));
            if (!verifier.verify(Base64.getUrlDecoder().decode(signed.signature))) throw invalidProof();
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw invalidProof();
        }
    }

    synchronized String acquire(String deviceId, boolean takeover) {
        clean();
        if (leases.containsKey(deviceId) && !takeover) {
            throw ApiException.conflict("其他标签页正在使用此签到台，请先确认接管");
        }
        Lease lease = new Lease(id(), id(), clock.millis() + 90_000);
        TransactionCommitActions.runAfterCommit(() -> install(deviceId, lease));
        return lease.secret;
    }

    synchronized void renew(String deviceId, String secret, boolean release) {
        clean();
        Lease current = leases.get(deviceId);
        if (current == null || !current.secret.equals(secret)) throw ApiException.forbidden("签到台已被接管或使用权过期");
        Lease next = release ? null : new Lease(secret, current.generation, clock.millis() + 90_000);
        TransactionCommitActions.runAfterCommit(() -> install(deviceId, next));
    }

    private synchronized void install(String deviceId, Lease lease) {
        if (lease == null) leases.remove(deviceId);
        else leases.put(deviceId, lease);
    }

    synchronized void invalidate(String deviceId) {
        leases.remove(deviceId);
        challenges.values().removeIf(c -> c.deviceId.equals(deviceId));
    }

    public synchronized void reset() {
        pairs.clear();
        challenges.clear();
        leases.clear();
    }

    private void clean() {
        long now = clock.millis();
        pairs.values().removeIf(p -> p.ticket.expiresAt <= now);
        challenges.values().removeIf(c -> c.expiresAt <= now);
        leases.values().removeIf(l -> l.expiresAt <= now);
        limits.values().removeIf(c -> c.until <= now);
    }

    private void guard(String key, int max) {
        Counter counter = limits.computeIfAbsent(key, ignored -> new Counter(clock.millis() + 60_000));
        if (++counter.count > max) throw ApiException.tooManyRequests("操作过于频繁，请稍后重试");
    }

    private ECPublicKey decodeKey(String key) {
        try {
            if (key != null && key.length() < 256) {
                var spec = new X509EncodedKeySpec(Base64.getUrlDecoder().decode(key));
                var ec = (ECPublicKey) KeyFactory.getInstance("EC").generatePublic(spec);
                var params = AlgorithmParameters.getInstance("EC");
                params.init(new ECGenParameterSpec("secp256r1"));
                var expected = params.getParameterSpec(ECParameterSpec.class);
                if (expected.getCurve().equals(ec.getParams().getCurve())
                        && expected.getGenerator().equals(ec.getParams().getGenerator())
                        && expected.getOrder().equals(ec.getParams().getOrder())) return ec;
            }
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            // 统一处理不兼容的 SPKI 数据。
        }
        throw ApiException.badRequest("需要 P-256 浏览器公钥");
    }

    static String id() { return UUID.randomUUID().toString(); }

    private ApiException invalidProof() {
        return ApiException.forbidden("设备验证失败，请重新申请挑战");
    }

    private static final class Counter {
        private final long until;
        private int count;
        Counter(long until) { this.until = until; }
    }

    public record PairTicket(String deviceId, String code, String qrPayload, String description, long createdAt, long expiresAt) {}
    record Pairing(PairTicket ticket, String publicKey) {}
    public record Challenge(String deviceId, String nonce, long expiresAt, long revision, String generation) {}
    public record Signed(String deviceId, String nonce, String payload, String signature) {}
    private record Lease(String secret, String generation, long expiresAt) {}
}
