package com.ca.attendance.announcement;

import com.ca.attendance.auth.AuthContext;
import com.ca.attendance.common.ApiException;
import com.ca.attendance.common.Role;
import com.ca.attendance.log.OperationLogService;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.util.List;

@Service
@Profile("web")
public class AnnouncementService {
    private final JdbcTemplate jdbc;
    private final OperationLogService logs;
    private final Clock clock;

    public AnnouncementService(JdbcTemplate jdbc, OperationLogService logs, Clock clock) {
        this.jdbc = jdbc;
        this.logs = logs;
        this.clock = clock;
    }

    public List<Notice> visible(boolean anonymous, int page, int size) {
        if (!anonymous) AuthContext.current();
        long now = clock.millis();
        return jdbc.query("""
                SELECT id,title,content,pinned,starts_at,ends_at FROM web_announcements
                WHERE state='PUBLISHED' AND starts_at<=? AND (ends_at IS NULL OR ends_at>?)
                    AND (?=0 OR public_visible=1)
                ORDER BY pinned DESC,starts_at DESC,id DESC LIMIT ? OFFSET ?
                """, (rs, index) -> notice(rs), now, now, anonymous ? 1 : 0, size, offset(page, size));
    }

    public List<Managed> list(int page, int size) {
        manager();
        long now = clock.millis();
        return jdbc.query("SELECT * FROM web_announcements ORDER BY updated_at DESC,id DESC LIMIT ? OFFSET ?",
                (rs, index) -> managed(rs, now), size, offset(page, size));
    }

    @Transactional
    public Managed save(Long id, Edit edit) {
        manager();
        long now = clock.millis();
        Managed before = id == null ? null : find(id);
        String title = text(edit.title, 120);
        String content = text(edit.content, 10000);
        long starts = edit.startsAt == null ? now : edit.startsAt;
        if (edit.endsAt != null && edit.endsAt <= starts) throw ApiException.badRequest("结束时间须晚于发布时间");
        State state = edit.state == null ? State.DRAFT : edit.state;
        boolean visible = Boolean.TRUE.equals(edit.publicVisible);
        boolean pinned = Boolean.TRUE.equals(edit.pinned);
        if (id == null) {
            id = jdbc.queryForObject("""
                    INSERT INTO web_announcements(title,content,state,public_visible,pinned,starts_at,ends_at,updated_at)
                    VALUES(?,?,?,?,?,?,?,?) RETURNING id
                    """, Long.class, title, content, state.name(), visible, pinned, starts, edit.endsAt, now);
        } else {
            changed(jdbc.update("""
                    UPDATE web_announcements SET title=?,content=?,state=?,public_visible=?,pinned=?,
                        starts_at=?,ends_at=?,updated_at=?,revision=revision+1 WHERE id=? AND revision=?
                    """, title, content, state.name(), visible, pinned, starts, edit.endsAt, now, id, edit.revision));
        }
        Managed after = find(id);
        logs.log(before == null ? "CREATE_ANNOUNCEMENT" : "UPDATE_ANNOUNCEMENT",
                "web_announcements", id, before, after, "保存协会公告");
        return after;
    }

    @Transactional
    public Managed withdraw(long id, long revision) {
        manager();
        Managed before = find(id);
        changed(jdbc.update("""
                UPDATE web_announcements SET state='WITHDRAWN',updated_at=?,revision=revision+1
                WHERE id=? AND revision=? AND state='PUBLISHED'
                """, clock.millis(), id, revision));
        Managed after = find(id);
        logs.log("WITHDRAW_ANNOUNCEMENT", "web_announcements", id, before, after, "撤回协会公告");
        return after;
    }

    @Transactional
    public void delete(long id, long revision) {
        if (AuthContext.current().role() != Role.ADMIN) throw ApiException.forbidden("仅管理员可删除公告");
        Managed before = find(id);
        changed(jdbc.update("DELETE FROM web_announcements WHERE id=? AND revision=?", id, revision));
        logs.log("DELETE_ANNOUNCEMENT", "web_announcements", id, before, null, "删除协会公告");
    }

    private Managed find(long id) {
        return jdbc.query("SELECT * FROM web_announcements WHERE id=?", (rs,n) -> managed(rs,clock.millis()), id)
                .stream().findFirst().orElseThrow(() -> ApiException.notFound("公告不存在"));
    }

    private Managed managed(ResultSet rs, long now) throws SQLException {
        Notice notice = notice(rs);
        State state = State.valueOf(rs.getString("state"));
        String display = state.name();
        if (state == State.PUBLISHED) {
            if (notice.startsAt > now) display = "SCHEDULED";
            else if (notice.endsAt != null && notice.endsAt <= now) display = "EXPIRED";
        }
        return new Managed(notice, state, display, rs.getBoolean("public_visible"),
                rs.getLong("updated_at"), rs.getLong("revision"));
    }

    private Notice notice(ResultSet rs) throws SQLException {
        long end = rs.getLong("ends_at");
        Long endsAt = rs.wasNull() ? null : end;
        return new Notice(rs.getLong("id"), rs.getString("title"), rs.getString("content"),
                rs.getBoolean("pinned"), rs.getLong("starts_at"), endsAt);
    }

    private long offset(int page, int size) {
        if (page < 1 || size < 1 || size > 100) throw ApiException.badRequest("页码或每页数量不正确");
        return (page - 1L) * size;
    }

    private void manager() {
        Role role = AuthContext.current().role();
        if (role != Role.ADMIN && role != Role.PRESIDENT) throw ApiException.forbidden("仅会长或管理员可管理公告");
    }

    private void changed(int rows) {
        if (rows != 1) throw ApiException.conflict("公告已变化，请刷新后确认");
    }

    private String text(String value,int max) {
        if (value == null || value.isBlank() || value.length() > max) throw ApiException.badRequest("公告标题或正文为空或过长");
        return value.strip();
    }

    public enum State { DRAFT, PUBLISHED, WITHDRAWN }
    public record Edit(String title, String content, State state, Boolean publicVisible, Boolean pinned,
                       Long startsAt, Long endsAt, Long revision) {}
    public record Notice(long id, String title, String content, boolean pinned, long startsAt, Long endsAt) {}
    public record Managed(Notice notice, State state, String displayState, boolean publicVisible, long updatedAt, long revision) {}
}
