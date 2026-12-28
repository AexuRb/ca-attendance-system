package com.ca.attendance.kiosk;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.common.TransactionCommitActions;
import com.ca.attendance.log.OperationLogService;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.util.List;
import java.util.Set;

@Service
@Profile("web")
public class DeviceRegistry {
    private static final String SELECT = """
            SELECT d.id,d.name,d.state,d.expires_at,d.created_at,d.last_seen,d.task_mode,
                   d.training_id,t.title,t.status AS training_status,d.paused,d.revision
            FROM web_devices d LEFT JOIN training_sessions t ON d.training_id=t.id
            """;
    private final JdbcTemplate jdbc;
    private final DeviceProofs proofs;
    private final OperationLogService logs;
    private final Clock clock;

    public DeviceRegistry(JdbcTemplate jdbc, DeviceProofs proofs, OperationLogService logs, Clock clock) {
        this.jdbc = jdbc;
        this.proofs = proofs;
        this.logs = logs;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Inventory list() {
        requireManager();
        return new Inventory(limit(), count(), query(" ORDER BY d.created_at DESC"));
    }

    public DeviceProofs.PairTicket preview(String code) {
        requireManager();
        return proofs.find(code, AuthContext.current().id()).ticket();
    }

    @Transactional
    public Device approve(Approval request) {
        requireManager();
        var pair = proofs.find(request.code, AuthContext.current().id());
        if (!pair.ticket().deviceId().equals(request.deviceId)) throw ApiException.conflict("配对申请已变化");
        validateGrant(request.name, request.expiresAt);
        if (request.replaceId != null) {
            if (request.replaceRevision == null) throw ApiException.badRequest("缺少被替换设备的版本");
            Device previous = find(request.replaceId);
            revoke(previous, request.replaceRevision, "替换旧设备");
        }
        if (count() >= limit()) throw ApiException.conflict("授权设备已达上限");
        jdbc.update("""
                UPDATE web_devices SET state='REVOKED', revision=revision+1
                WHERE state<>'REVOKED' AND public_key=? AND expires_at<=?
                """, pair.publicKey(), clock.millis());
        int inserted = jdbc.update("""
                INSERT INTO web_devices(id,name,public_key,state,expires_at,created_at)
                VALUES(?,?,?,'ACTIVE',?,?) ON CONFLICT DO NOTHING
                """, request.deviceId, request.name.trim(), pair.publicKey(), request.expiresAt, clock.millis());
        if (inserted != 1) throw ApiException.conflict("此浏览器已获授权，请检查设备列表");
        Device result = find(request.deviceId);
        logs.log("DEVICE_APPROVED", "web_devices", null, null, result, "批准签到设备");
        TransactionCommitActions.runAfterCommit(() -> proofs.consume(pair));
        return result;
    }

    @Transactional
    public Inventory setLimit(int value) {
        if (AuthContext.current().role() != Role.ADMIN) throw ApiException.forbidden("仅管理员可设置授权数量");
        if (value < 1) throw ApiException.badRequest("设备上限至少为一台");
        if (count() > value) throw ApiException.conflict("请先撤销多余设备，暂停授权仍占用名额");
        int before = limit();
        jdbc.update("""
                INSERT INTO app_settings(setting_key,setting_value,updated_by)
                VALUES ('web.device.limit',?,?)
                ON CONFLICT(setting_key) DO UPDATE SET setting_value=excluded.setting_value,
                    updated_by=excluded.updated_by, updated_at=datetime('now','localtime')
                """, String.valueOf(value), AuthContext.current().id());
        logs.log("DEVICE_LIMIT", "app_settings", null, before, value, "调整设备上限");
        return list();
    }

    @Transactional
    public Device edit(String id, Grant change) {
        requireManager();
        Device before = find(id);
        if ("REVOKED".equals(change.state)) return revoke(before, change.revision, "撤销设备授权");
        if (!before.active() && !"SUSPENDED".equals(before.state)) {
            throw ApiException.conflict("设备授权已失效，请重新配对");
        }
        if (!"ACTIVE".equals(change.state) && !"SUSPENDED".equals(change.state)) {
            throw ApiException.badRequest("授权状态无效");
        }
        validateGrant(change.name, change.expiresAt);
        changed(jdbc.update("""
                UPDATE web_devices SET name=?,state=?,expires_at=?,revision=revision+1
                WHERE id=? AND revision=?
                """, change.name.trim(), change.state, change.expiresAt, id, change.revision));
        Device result = find(id);
        logs.log("DEVICE_GRANT", "web_devices", null, before, result, "修改设备授权");
        TransactionCommitActions.runAfterCommit(() -> proofs.invalidate(id));
        return result;
    }

    @Transactional
    public Device task(String id, Task task) {
        requireManager();
        Device before = active(id);
        if (task.mode == null || !Set.of("UNASSIGNED", "DUTY", "TRAINING").contains(task.mode)
                || "TRAINING".equals(task.mode) != (task.trainingId != null)) {
            throw ApiException.badRequest("请选择有效的签到模式及对应场次");
        }
        if (task.trainingId != null && jdbc.queryForObject("""
                SELECT COUNT(*) FROM training_sessions WHERE id=? AND status IN ('PLANNED','COMPLETED')
                """, Integer.class, task.trainingId) != 1) {
            throw ApiException.badRequest("培训场次不可用于登记");
        }
        changed(jdbc.update("""
                UPDATE web_devices SET task_mode=?,training_id=?,paused=?,revision=revision+1
                WHERE id=? AND revision=?
                """, task.mode, task.trainingId, task.paused ? 1 : 0, id, task.revision));
        var result = find(id);
        logs.log("STATION_TASK", "web_devices", null, before, result, "设置签到台任务");
        return result;
    }

    private Device revoke(Device before, long revision, String reason) {
        if ("REVOKED".equals(before.state)) throw ApiException.conflict("授权已撤销");
        changed(jdbc.update("""
                UPDATE web_devices SET state='REVOKED',revision=revision+1 WHERE id=? AND revision=?
                """, before.id, revision));
        Device result = find(before.id);
        logs.log("DEVICE_REVOKED", "web_devices", null, before, result, reason);
        TransactionCommitActions.runAfterCommit(() -> proofs.invalidate(before.id));
        return result;
    }

    Device active(String id) {
        var result = find(id);
        if (!result.active()) throw ApiException.forbidden("设备授权暂停或已失效");
        return result;
    }

    Device verify(DeviceProofs.Signed signed) {
        Device device = active(signed.deviceId());
        String key = jdbc.queryForObject("SELECT public_key FROM web_devices WHERE id=?", String.class, device.id);
        proofs.verify(device, key, signed);
        return device;
    }

    void heartbeat(Device device) {
        long now = clock.millis();
        changed(jdbc.update("""
                UPDATE web_devices SET last_seen=? WHERE id=? AND revision=? AND state='ACTIVE'
                  AND (expires_at IS NULL OR expires_at>?)
                """, now, device.id, device.revision, now));
    }

    private List<Device> query(String where, Object... args) {
        return jdbc.query(SELECT + where, (rs, index) -> {
            String state = rs.getString("state");
            Long expiry = nullableLong(rs, "expires_at");
            if (!state.equals("REVOKED") && expiry != null && expiry <= clock.millis()) state = "EXPIRED";
            return new Device(rs.getString("id"), rs.getString("name"), state, expiry,
                    rs.getLong("created_at"), nullableLong(rs, "last_seen"), rs.getString("task_mode"),
                    nullableLong(rs, "training_id"), rs.getString("title"), rs.getString("training_status"),
                    rs.getBoolean("paused"), rs.getLong("revision"));
        }, args);
    }

    private static Long nullableLong(java.sql.ResultSet rs, String column) throws java.sql.SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private Device find(String id) {
        return query(" WHERE d.id=?", id).stream().findFirst().orElseThrow(() -> ApiException.notFound("设备未授权"));
    }

    private void changed(int rows) {
        if (rows != 1) throw ApiException.conflict("设备状态已变化，请刷新后重试");
    }

    private int count() {
        return jdbc.queryForObject("""
                SELECT COUNT(*) FROM web_devices WHERE state<>'REVOKED' AND (expires_at IS NULL OR expires_at>?)
                """, Integer.class, clock.millis());
    }

    private int limit() {
        return jdbc.queryForObject("""
                SELECT COALESCE((SELECT CAST(setting_value AS INTEGER) FROM app_settings
                                 WHERE setting_key='web.device.limit'),2)
                """, Integer.class);
    }

    private void validateGrant(String name, Long expiresAt) {
        if (name == null || name.isBlank() || name.length() > 64) throw ApiException.badRequest("请填写设备名称，最多 64 字");
        if (expiresAt != null && expiresAt <= clock.millis()) throw ApiException.badRequest("临时授权期限必须在将来");
    }

    private void requireManager() {
        var role = AuthContext.current().role();
        if (role != Role.ADMIN && role != Role.PRESIDENT) throw ApiException.forbidden("仅会长和管理员可管理签到设备");
    }

    public record Device(String id, String name, String state, Long expiresAt, long createdAt, Long lastSeen,
                         String mode, Long trainingId, String trainingTitle, String trainingStatus,
                         boolean paused, long revision) {
        boolean active() { return "ACTIVE".equals(state); }
        void requireCurrent(long expected) {
            if (revision != expected || paused || "UNASSIGNED".equals(mode)
                    || ("TRAINING".equals(mode) && !("PLANNED".equals(trainingStatus) || "COMPLETED".equals(trainingStatus)))) {
                throw ApiException.conflict("签到台已暂停、未配置或任务已变化，请刷新");
            }
        }
    }
    public record Inventory(int limit, int occupied, List<Device> devices) {}
    public record Approval(String code, String deviceId, String name, Long expiresAt, String replaceId, Long replaceRevision) {}
    public record Grant(long revision, String name, String state, Long expiresAt) {}
    public record Task(long revision, String mode, Long trainingId, boolean paused) {}
}
