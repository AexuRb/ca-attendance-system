-- V13 属于未合并的并发草稿。仅从正式 V12 迁移。
CREATE TABLE web_devices (
    id TEXT PRIMARY KEY NOT NULL,
    name TEXT NOT NULL,
    public_key TEXT NOT NULL,
    state TEXT NOT NULL CHECK(state IN ('ACTIVE','SUSPENDED','REVOKED')),
    expires_at INTEGER,
    created_at INTEGER NOT NULL,
    last_seen INTEGER,
    task_mode TEXT NOT NULL DEFAULT 'UNASSIGNED' CHECK(task_mode IN ('UNASSIGNED','DUTY','TRAINING')),
    training_id INTEGER REFERENCES training_sessions(id),
    paused INTEGER NOT NULL DEFAULT 0 CHECK(paused IN (0,1)),
    revision INTEGER NOT NULL DEFAULT 1,
    CHECK((task_mode='TRAINING')=(training_id IS NOT NULL))
);;
CREATE UNIQUE INDEX web_device_key ON web_devices(public_key) WHERE state <> 'REVOKED';;

CREATE TABLE web_announcements (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    title TEXT NOT NULL CHECK(length(title) BETWEEN 1 AND 120),
    content TEXT NOT NULL CHECK(length(content) BETWEEN 1 AND 10000),
    state TEXT NOT NULL CHECK(state IN ('DRAFT','PUBLISHED','WITHDRAWN')),
    public_visible INTEGER NOT NULL DEFAULT 0 CHECK(public_visible IN (0,1)),
    pinned INTEGER NOT NULL DEFAULT 0 CHECK(pinned IN (0,1)),
    starts_at INTEGER NOT NULL,
    ends_at INTEGER CHECK(ends_at IS NULL OR ends_at > starts_at),
    updated_at INTEGER NOT NULL,
    revision INTEGER NOT NULL DEFAULT 1 CHECK(revision > 0)
);;
CREATE INDEX web_announcement_visible ON web_announcements(state, public_visible, starts_at);;

CREATE TABLE web_preferences (
    user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    theme TEXT CHECK(theme IS NULL OR theme IN ('CLASSIC','EDITORIAL','SPATIAL','PINE','VIOLET','GRAPHITE','ROSE')),
    animations INTEGER CHECK(animations IN (0,1))
);;

CREATE TABLE web_training_rules (
    session_id INTEGER PRIMARY KEY REFERENCES training_sessions(id) ON DELETE CASCADE,
    duration_hours NUMERIC CHECK(duration_hours IS NULL OR (typeof(duration_hours) IN ('integer','real') AND duration_hours >= 0)),
    revision INTEGER NOT NULL DEFAULT 1 CHECK(revision > 0)
);;

-- 去重记录仅在当前业务库生效，不能从历史备份中恢复现场请求资格。
CREATE TABLE web_receipts (
    scope TEXT NOT NULL,
    request_id TEXT NOT NULL,
    fingerprint TEXT NOT NULL,
    result TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    PRIMARY KEY(scope,request_id)
);;
CREATE INDEX web_receipt_time ON web_receipts(created_at);;

-- 保留既有外部记录和原有唯一约束，新增现场来源。
ALTER TABLE training_participants RENAME TO legacy_training_participants;;
CREATE TABLE training_participants (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    session_id INTEGER NOT NULL REFERENCES training_sessions(id) ON DELETE CASCADE DEFERRABLE INITIALLY DEFERRED,
    user_id INTEGER REFERENCES users(id) ON DELETE SET NULL DEFERRABLE INITIALLY DEFERRED,
    student_no_snapshot TEXT NOT NULL,
    name_snapshot TEXT NOT NULL,
    attendance_status TEXT NOT NULL DEFAULT 'PRESENT' CHECK(attendance_status IN ('PRESENT','ABSENT','LEAVE')),
    duration_hours NUMERIC NOT NULL DEFAULT 0 CHECK(duration_hours >= 0),
    remark TEXT,
    source TEXT NOT NULL DEFAULT 'MANUAL' CHECK(source IN ('MANUAL','IMPORT','KIOSK')),
    created_by INTEGER REFERENCES users(id) ON DELETE SET NULL DEFERRABLE INITIALLY DEFERRED,
    updated_by INTEGER REFERENCES users(id) ON DELETE SET NULL DEFERRABLE INITIALLY DEFERRED,
    created_at DATETIME NOT NULL DEFAULT (datetime('now','localtime')),
    updated_at DATETIME NOT NULL DEFAULT (datetime('now','localtime')),
    UNIQUE(session_id, student_no_snapshot)
);;
INSERT INTO training_participants SELECT * FROM legacy_training_participants;;
UPDATE sqlite_sequence SET seq = MAX(seq, COALESCE(
    (SELECT seq FROM sqlite_sequence WHERE name='legacy_training_participants'),0))
    WHERE name='training_participants';;
DROP TABLE legacy_training_participants;;
CREATE INDEX idx_training_participants_user ON training_participants(user_id);;
CREATE INDEX idx_training_participants_created_by ON training_participants(created_by);;
CREATE INDEX idx_training_participants_updated_by ON training_participants(updated_by);;

CREATE TRIGGER web_training_added AFTER INSERT ON training_participants BEGIN
    INSERT INTO web_training_rules(session_id) VALUES(NEW.session_id)
    ON CONFLICT(session_id) DO UPDATE SET revision=revision+1;
END;;
CREATE TRIGGER web_training_changed AFTER UPDATE ON training_participants BEGIN
    INSERT INTO web_training_rules(session_id) VALUES(NEW.session_id)
    ON CONFLICT(session_id) DO UPDATE SET revision=revision+1;
END;;
CREATE TRIGGER web_training_removed AFTER DELETE ON training_participants BEGIN
    UPDATE web_training_rules SET revision=revision+1 WHERE session_id=OLD.session_id;
END;;
CREATE TRIGGER web_session_changed AFTER UPDATE ON training_sessions BEGIN
    INSERT INTO web_training_rules(session_id) VALUES(NEW.id)
    ON CONFLICT(session_id) DO UPDATE SET revision=revision+1;
    UPDATE web_devices SET revision=revision+1, paused=CASE WHEN NEW.status IN ('CANCELED','ARCHIVED') THEN 1 ELSE paused END
        WHERE training_id=NEW.id;
END;;
