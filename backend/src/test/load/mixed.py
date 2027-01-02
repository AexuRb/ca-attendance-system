"""W13 隔离验证。先在 backend 运行 Maven 测试，再用 Python 3.10+ 启动此文件。"""
import datetime
import json
import os
import secrets
import socket
import sqlite3
import subprocess
import tempfile
import threading
import time
import urllib.request
import xml.etree.ElementTree as ET
import zipfile
from contextlib import closing
from pathlib import Path

HERE = Path(__file__).resolve().parent
REPORTS = HERE.parents[2] / "target/surefire-reports"
ORIGIN = "https://ca.example"


def check_ports():
    for port in [8080, 8081]:
        with socket.socket() as sock:
            if sock.connect_ex(("127.0.0.1", port)) == 0:
                raise RuntimeError(f"端口 {port} 已被占用，未启动测试")


def wait_ready(app, db):
    http = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    for _ in range(120):
        if app.poll() is not None:
            raise RuntimeError("Web 测试服务已退出")
        if db.exists():
            try:
                with http.open("http://127.0.0.1:8080/api/access/context", timeout=1) as r:
                    if json.load(r)["mode"] == "WEB":
                        return
            except OSError:
                pass
        time.sleep(0.25)
    raise RuntimeError("Web 测试服务启动超时")


def seed(db):
    today = datetime.date.today()
    with closing(sqlite3.connect(db.as_uri() + "?mode=rw", uri=True)) as conn, conn:
        assert conn.execute("PRAGMA user_version").fetchone() == (14,)
        assert conn.execute("SELECT COUNT(*) FROM users").fetchone() == (1,)
        for i in range(525):
            role = "MEMBER" if i < 500 else "MINISTER" if i < 520 else "PRESIDENT"
            conn.execute("""
                INSERT INTO users(student_no,name,role,status,password_hash,must_change_password)
                SELECT ?,?,?,'ACTIVE',password_hash,0 FROM users WHERE role='ADMIN'
                """, (str(81000000 + i), "Synthetic" + str(i), role))
        for day in range(1, 61):
            date = today - datetime.timedelta(days=day)
            conn.execute("""
                INSERT INTO attendance_records(user_id,student_no_snapshot,name_snapshot,duty_date,
                    duty_weekday,is_duty_day,within_duty_period,check_in_time,check_out_time,
                    check_in_status,check_out_status,effective_status,source,duration_minutes,valid_hours)
                SELECT id,student_no,name,?,?,1,1,?,?,'APPROVED','APPROVED','VALID','PUBLIC',120,2
                FROM users WHERE role='MEMBER'
                """, (str(date), date.isoweekday(), f"{date} 12:00:00", f"{date} 14:00:00"))
    return f"?from={today - datetime.timedelta(days=60)}&to={today}"


def sample(app, root, stop, samples):
    while not stop.wait(0.05):
        rss = subprocess.check_output(["ps", "-o", "rss=", "-p", str(app.pid)])
        try:
            size = sum(f.stat().st_size for f in root.rglob("*") if f.is_file())
        except FileNotFoundError:
            continue  # Excel 临时文件或备份正在发布
        samples.append((int(rss) * 1024, size))


def verify(root, db):
    with closing(sqlite3.connect(db.as_uri() + "?mode=ro", uri=True)) as conn:
        assert not conn.execute("PRAGMA foreign_key_check").fetchall()
        assert conn.execute("PRAGMA integrity_check").fetchone() == ("ok",)
        assert conn.execute("""
            SELECT COUNT(*), COUNT(DISTINCT user_id) FROM attendance_records WHERE check_out_time IS NULL
            """).fetchone() == (12, 12)
        assert conn.execute("SELECT COUNT(*) FROM operation_logs WHERE action_type='KIOSK_CHECK_IN'").fetchone() == (12,)
        assert conn.execute("SELECT COUNT(*) FROM web_receipts").fetchone() == (12,)

    books = sorted(root.glob("*.xlsx"))
    assert len(books) == 4
    for book in books:
        with zipfile.ZipFile(book) as z:
            assert z.testzip() is None
            sheet = z.read("xl/worksheets/sheet1.xml")
            if book.name == "detail.xlsx":
                ns = "{http://schemas.openxmlformats.org/spreadsheetml/2006/main}"
                rows = ET.fromstring(sheet).find(ns + "sheetData")
                details = [row for row in rows if int(row.attrib["r"]) >= 5]
                assert len(details) == 30000
                assert sum(float("".join(row[5].itertext())) for row in details) == 60000
            else:
                assert sheet.count(b"<row ") == 502
            print(book.name, "rows incl headings", sheet.count(b"<row "), "bytes", book.stat().st_size)
    backups = list((root / "backups/app").glob("*.zip"))
    assert len(backups) == 2
    for backup in backups:
        with zipfile.ZipFile(backup) as z:
            assert z.testzip() is None
            rows = json.loads(z.read("attendance_records.json"))
            logs = json.loads(z.read("operation_logs.json"))
            assert sum(r["valid_hours"] for r in rows) == 60000
            assert len(rows) - 30000 == sum(r["action_type"] == "KIOSK_CHECK_IN" for r in logs)
            print("backup rows", len(rows), "consistent")


def run(root):
    report = next(REPORTS.glob("TEST-*KioskIntegrationTest.xml"))
    cp = ET.parse(report).find(".//property[@name='java.class.path']").attrib["value"]
    env = {k: v for k, v in os.environ.items() if k in ("HOME", "PATH", "LANG", "JAVA_HOME")}
    env.update(APP_ROOT=str(root), APP_WEB_ORIGIN=ORIGIN, APP_PORT="8080", TMPDIR=str(root),
               INITIAL_ADMIN_ACCOUNT="99000000", INITIAL_ADMIN_PASSWORD=secrets.token_hex(15))
    command = ["java", "-Xmx512m", "-Djava.io.tmpdir=" + str(root), "-Dspring.profiles.active=web",
               "-cp", cp, "com.ca.attendance.AttendanceApplication"]
    with (root / "service.log").open("wb") as log:
        app = subprocess.Popen(command, env=env, cwd=root, stdout=log, stderr=log)
        try:
            db = root / "data/attendance.db"
            wait_ready(app, db)
            assert db.resolve().is_relative_to(root)
            with socket.socket() as sock:
                assert sock.connect_ex(("127.0.0.1", 8081)) != 0
            env["RANGE"] = seed(db)
            samples = []
            stop = threading.Event()
            watcher = threading.Thread(target=sample, args=(app, root, stop, samples), daemon=True)
            watcher.start()
            try:
                subprocess.run(["node", HERE / "clients.mjs"], env=env, cwd=root, timeout=125, check=True)
            finally:
                stop.set()
                watcher.join()
            print("samples / peak RSS bytes / peak file bytes", len(samples),
                  max(x for x, _ in samples), max(y for _, y in samples))
            verify(root, db)
        finally:
            app.terminate()
            try:
                app.wait(timeout=10)
            except subprocess.TimeoutExpired:
                app.kill()
                app.wait()


if __name__ == "__main__":
    if not __debug__:
        raise RuntimeError("请保留 Python 断言")
    check_ports()
    with tempfile.TemporaryDirectory(prefix="ca-web-w13-") as tmp:
        run(Path(tmp).resolve())
    print("W13 OK, isolated storage removed")
