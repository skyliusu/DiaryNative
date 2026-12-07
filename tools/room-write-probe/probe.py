#!/usr/bin/env python3
"""P2 写权小实验：Room 形态库上的 CRUD / 事务 / WAL 并发 / 跨连接失效探测。

目的：在**没有真机**的前提下，用与 Rust 侧完全相同的 SQL 与 PRAGMA，
先把「Rust 能不能安全地当写者」这件事在 SQLite 语义层面量出来。

限制（必须写进结论）：
  - DDL 依据 app/src/main/java/com/mt/pronto/data/db/Entities.kt 推导，
    不是 Room 生成器产物；真机步骤要用 Room 自己建的 shiguang.db 复测。
  - room_master_table.identity_hash 用占位值，仅验证「写行不会改它」。
  - 进程内多连接近似进程间并发；真机需再验一次跨进程。

用法： python probe.py [--keep]
输出： 结果 JSON（stdout）+ 人类可读结论（stderr）
"""

import json
import os
import shutil
import sqlite3
import sys
import tempfile
import time

# memories 表：与 Entities.kt:23-69 一一对应（List<String> 经 Converters 存 JSON 文本）
MEMORIES_DDL = """
CREATE TABLE IF NOT EXISTS `memories` (
  `id` INTEGER PRIMARY KEY NOT NULL,
  `title` TEXT NOT NULL,
  `content` TEXT NOT NULL,
  `createdAt` INTEGER NOT NULL,
  `updatedAt` INTEGER NOT NULL,
  `images` TEXT NOT NULL,
  `source` TEXT NOT NULL,
  `thumbnailPath` TEXT,
  `imageHashes` TEXT NOT NULL,
  `links` TEXT NOT NULL,
  `category` TEXT NOT NULL DEFAULT 'note',
  `groupId` INTEGER NOT NULL DEFAULT 0,
  `reminderAt` INTEGER NOT NULL DEFAULT 0,
  `reminderLeadMin` INTEGER NOT NULL DEFAULT 0,
  `reminderRepeat` INTEGER NOT NULL DEFAULT 0,
  `realtime` INTEGER NOT NULL DEFAULT 0,
  `privacy` INTEGER NOT NULL DEFAULT 0,
  `archived` INTEGER NOT NULL DEFAULT 0,
  `deletedAt` INTEGER,
  `tags` TEXT NOT NULL DEFAULT '[]',
  `imageLabels` TEXT NOT NULL DEFAULT '[]',
  `birthday` TEXT NOT NULL DEFAULT ''
)
"""
# Room 生成的索引名就是 index_<表>_<列>
INDEXES_DDL = [
    "CREATE INDEX IF NOT EXISTS `index_memories_updatedAt` ON `memories` (`updatedAt`)",
    "CREATE INDEX IF NOT EXISTS `index_memories_source` ON `memories` (`source`)",
]
ROOM_HASH = "PLACEHOLDER_ROOM_IDENTITY_HASH"
NOW = 1_760_000_000_000  # 固定时间戳，便于比对

COLS = [
    "id", "title", "content", "createdAt", "updatedAt", "images", "source",
    "thumbnailPath", "imageHashes", "links", "category", "groupId", "reminderAt",
    "reminderLeadMin", "reminderRepeat", "realtime", "privacy", "archived",
    "deletedAt", "tags", "imageLabels", "birthday",
]
INSERT_SQL = (
    "INSERT INTO memories (" + ",".join(COLS) + ") VALUES ("
    + ",".join("?" * len(COLS)) + ")"
)

results = {}


def make_db(path: str) -> sqlite3.Connection:
    """建一个「Room 已经建好并打开过」的库：user_version=7 + room_master_table 有 hash。"""
    con = sqlite3.connect(path)
    con.execute("CREATE TABLE IF NOT EXISTS room_master_table (id INTEGER PRIMARY KEY,identity_hash TEXT)")
    con.execute("INSERT OR REPLACE INTO room_master_table (id,identity_hash) VALUES(42,?)", (ROOM_HASH,))
    con.execute(MEMORIES_DDL)
    for ddl in INDEXES_DDL:
        con.execute(ddl)
    con.execute("PRAGMA user_version = 7")
    con.commit()
    con.close()
    con = sqlite3.connect(path)
    con.execute("PRAGMA journal_mode = WAL")   # Room 在 API16+ 默认走 WAL
    return con


def room_invariants(con: sqlite3.Connection) -> dict:
    """模拟 Room 打开时的完整性检查所依赖的三件事。"""
    uv = con.execute("PRAGMA user_version").fetchone()[0]
    rows = con.execute("SELECT id,identity_hash FROM room_master_table").fetchall()
    schema = [r[0] for r in con.execute(
        "SELECT sql FROM sqlite_master WHERE type IN ('table','index') ORDER BY name").fetchall()]
    return {"user_version": uv, "room_master_table": rows, "schema_objects": schema}


def room_would_open(before: dict, after: dict) -> tuple[bool, str]:
    """Room 的 checkIdentity(): 比 hash；hash 对不上就抛 IllegalStateException。"""
    if before["room_master_table"] != after["room_master_table"]:
        return False, "identity_hash 被改动 -> Room 抛 IllegalStateException(数据完整性校验失败)"
    if before["user_version"] != after["user_version"]:
        return False, "user_version 被改动 -> Room 认为需要迁移，找不到迁移即崩溃"
    if before["schema_objects"] != after["schema_objects"]:
        return False, "schema 对象变化 -> Room 校验失败"
    return True, "Room 校验通过"


def exp_crud(con: sqlite3.Connection) -> None:
    """E1：按 Rust 侧将来的写法批量插入 / 更新 / 软删，检查 Room 不变量。"""
    before = room_invariants(con)
    t0 = time.perf_counter()
    con.execute("BEGIN IMMEDIATE")
    for i in range(1, 21):
        con.execute(INSERT_SQL, (
            i, f"标题{i}", f"正文{i}", NOW, NOW + i * 1000,
            json.dumps([], ensure_ascii=False),          # images
            "manual", None,
            json.dumps([], ensure_ascii=False),          # imageHashes
            json.dumps([], ensure_ascii=False),          # links
            "note", 0, 0, 0, 0, 0, 0, 0, None,
            json.dumps(["人物:张三"] if i % 2 == 0 else [], ensure_ascii=False),  # tags
            json.dumps([], ensure_ascii=False),          # imageLabels
            "",
        ))
    # 更新一条、软删一条
    con.execute("UPDATE memories SET title=?, updatedAt=? WHERE id=?", ("改过的标题", NOW + 999_999, 3))
    con.execute("UPDATE memories SET deletedAt=? WHERE id=?", (NOW + 5, 7))
    con.commit()
    write_ms = (time.perf_counter() - t0) * 1000

    after = room_invariants(con)
    ok, why = room_would_open(before, after)

    live = con.execute("SELECT COUNT(*) FROM memories WHERE deletedAt IS NULL").fetchone()[0]
    order = con.execute(
        "SELECT id FROM memories WHERE deletedAt IS NULL ORDER BY updatedAt DESC LIMIT 3").fetchall()
    tags = con.execute("SELECT tags FROM memories WHERE id=2").fetchone()[0]
    integrity = con.execute("PRAGMA integrity_check").fetchone()[0]
    results["E1_crud"] = {
        "rows": 20, "live_after_soft_delete": live,
        "top3_by_updatedAt": [r[0] for r in order],
        "tags_roundtrip_utf8_json": tags,
        "integrity_check": integrity,
        "write_20_rows_ms": round(write_ms, 2),
        "room_would_open": ok, "reason": why,
        "user_version_before_after": [before["user_version"], after["user_version"]],
        "identity_hash_unchanged": before["room_master_table"] == after["room_master_table"],
    }


def exp_rollback(con: sqlite3.Connection) -> None:
    """E2：事务中途失败/杀进程时不能半提交（Rust 写路径必须整段 BEGIN IMMEDIATE…COMMIT）。"""
    before = con.execute("SELECT COUNT(*) FROM memories").fetchone()[0]
    con.execute("BEGIN IMMEDIATE")
    for i in range(100, 110):
        con.execute(INSERT_SQL, (
            i, "半途", "", NOW, NOW + i, "[]", "manual", None, "[]", "[]",
            "note", 0, 0, 0, 0, 0, 0, 0, None, "[]", "[]", "",
        ))
    con.rollback()
    after = con.execute("SELECT COUNT(*) FROM memories").fetchone()[0]
    results["E2_rollback"] = {"before": before, "after": after, "atomic": before == after}


def exp_wal_concurrency(path: str) -> None:
    """E3：单写者模型下，第二写者的行为（busy_timeout 0 vs 3000ms）。"""
    a = sqlite3.connect(path, timeout=0.0, isolation_level=None)
    b = sqlite3.connect(path, timeout=0.0, isolation_level=None)
    a.execute("BEGIN IMMEDIATE")
    a.execute("UPDATE memories SET title='A持有写锁' WHERE id=1")
    t0 = time.perf_counter()
    try:
        b.execute("BEGIN IMMEDIATE")
        busy_0 = {"raised": False, "waited_ms": round((time.perf_counter() - t0) * 1000, 2)}
    except sqlite3.OperationalError as e:
        busy_0 = {"raised": True, "error": str(e), "waited_ms": round((time.perf_counter() - t0) * 1000, 2)}
    finally:
        a.commit()

    # 同一个 B 打开 busy_timeout=3000：A 不释放时应当阻塞约 3s 再报 locked；
    # A 释放后再写立刻成功。这是 Rust 侧写路径要照抄的行为。
    b.execute("PRAGMA busy_timeout = 3000")
    a.execute("BEGIN IMMEDIATE")
    a.execute("UPDATE memories SET title='A又持锁' WHERE id=1")
    t0 = time.perf_counter()
    blocked = None
    try:
        b.execute("BEGIN IMMEDIATE")
        waited_blocked = {"raised": False, "waited_ms": round((time.perf_counter() - t0) * 1000, 2)}
    except sqlite3.OperationalError as e:
        blocked = str(e)
        waited_blocked = {"raised": True, "error": blocked, "waited_ms": round((time.perf_counter() - t0) * 1000, 2)}
    finally:
        a.commit()

    t0 = time.perf_counter()
    b.execute("BEGIN IMMEDIATE")
    b.execute("UPDATE memories SET title='释放后立刻成功' WHERE id=2")
    b.commit()
    retry = {"ok": True, "waited_ms": round((time.perf_counter() - t0) * 1000, 2)}

    results["E3_wal_single_writer"] = {
        "busy_timeout_0": busy_0,
        "busy_timeout_3000_while_locked": waited_blocked,
        "retry_after_release": retry,
        "note": "WAL 允许并发读，但写仍是单写者；第二写者只能按 busy_timeout 阻塞重试。",
    }
    a.close()
    b.close()


def exp_invalidation(path: str) -> None:
    """E4：Room 的失效通知是**连接级 TEMP 触发器**，别的连接写入不会触发它。"""
    reader = sqlite3.connect(path, isolation_level=None)
    writer = sqlite3.connect(path, isolation_level=None)
    # 复刻 Room InvalidationTracker 的机制：TEMP 表 + TEMP 触发器
    reader.execute("CREATE TEMP TABLE room_table_modification_log (table_id INTEGER PRIMARY KEY, invalidated INTEGER NOT NULL DEFAULT 0)")
    reader.execute("INSERT OR REPLACE INTO room_table_modification_log VALUES(0,0)")
    reader.execute(
        "CREATE TEMP TRIGGER room_table_modification_trigger_memories_UPDATE "
        "AFTER UPDATE ON memories BEGIN "
        "UPDATE room_table_modification_log SET invalidated = invalidated + 1 WHERE table_id = 0; "
        "END")
    # 1) 同一连接写 → 触发器生效
    reader.execute("UPDATE memories SET title='同连接写' WHERE id=4")
    same = reader.execute("SELECT invalidated FROM room_table_modification_log WHERE table_id=0").fetchone()[0]
    # 2) 另一个连接写 → 触发器不生效
    writer.execute("UPDATE memories SET title='Rust连接写' WHERE id=5")
    writer.commit()
    other = reader.execute("SELECT invalidated FROM room_table_modification_log WHERE table_id=0").fetchone()[0]

    results["E4_invalidation"] = {
        "same_connection_invalidated": same,
        "after_other_connection_write": other,
        "cross_connection_notified": other > same,
        "conclusion": "TEMP 触发器只对建它的连接生效：Rust 直写库时 Room 的 Flow/查询不会自动刷新。",
    }
    reader.close()
    writer.close()


def exp_reader_sees_new_data(path: str) -> None:
    """E5：NativeBridge 目前的只读连接（query_only=1）能否看到别的连接新提交的数据。"""
    ro = sqlite3.connect(path, isolation_level=None)
    ro.execute("PRAGMA query_only = 1")
    ro.execute("PRAGMA busy_timeout = 2000")
    before = ro.execute("SELECT COUNT(*) FROM memories").fetchone()[0]
    rw = sqlite3.connect(path, isolation_level=None)
    rw.execute(INSERT_SQL, (
        900, "只读连接可见性", "", NOW, NOW, "[]", "manual", None, "[]", "[]",
        "note", 0, 0, 0, 0, 0, 0, 0, None, "[]", "[]", ""))
    rw.commit()
    after = ro.execute("SELECT COUNT(*) FROM memories").fetchone()[0]
    title = ro.execute("SELECT title FROM memories WHERE id=900").fetchone()
    results["E5_reader_visibility"] = {
        "count_before": before, "count_after": after,
        "sees_new_row": title is not None, "title": title[0] if title else None,
        "note": "WAL 下只读连接不需要重开就能看到新提交（每条语句都是新快照）。",
    }
    ro.close()
    rw.close()


def exp_schema_tamper(path: str) -> None:
    """E6：反向验证——若 Rust 误做 DDL / 改 user_version，Room 会判定库被篡改。"""
    con = sqlite3.connect(path, isolation_level=None)
    before = room_invariants(con)
    con.execute("ALTER TABLE memories ADD COLUMN oops TEXT")
    after = room_invariants(con)
    ok, why = room_would_open(before, after)
    con.execute("ALTER TABLE memories DROP COLUMN oops")
    results["E6_schema_tamper_detected"] = {"room_would_open": ok, "reason": why}
    con.close()


def main() -> int:
    tmp = tempfile.mkdtemp(prefix="room-probe-")
    path = os.path.join(tmp, "shiguang.db")
    try:
        con = make_db(path)
        results["env"] = {
            "sqlite_version": sqlite3.sqlite_version,
            "journal_mode": con.execute("PRAGMA journal_mode").fetchone()[0],
            "python": sys.version.split()[0],
            "db": path,
        }
        exp_crud(con)
        exp_rollback(con)
        con.close()
        exp_wal_concurrency(path)
        exp_invalidation(path)
        exp_reader_sees_new_data(path)
        exp_schema_tamper(path)
    finally:
        if "--keep" not in sys.argv:
            shutil.rmtree(tmp, ignore_errors=True)

    print(json.dumps(results, ensure_ascii=False, indent=2))
    e1 = results["E1_crud"]
    print("\n=== 结论 ===", file=sys.stderr)
    print(f"E1 CRUD 20 行 {e1['write_20_rows_ms']} ms，integrity={e1['integrity_check']}，"
          f"Room 校验={e1['room_would_open']}（{e1['reason']}）", file=sys.stderr)
    print(f"E2 事务回滚原子={results['E2_rollback']['atomic']}", file=sys.stderr)
    if results["E3_wal_single_writer"]["busy_timeout_0"]["raised"]:
        print("E3 单写者：busy_timeout=0 时第二写者立即 database is locked；"
              "给 3000ms 就能排队成功", file=sys.stderr)
    print(f"E4 跨连接失效通知={results['E4_invalidation']['cross_connection_notified']} "
          f"（False = Room 的 Flow 不会因 Rust 写刷新）", file=sys.stderr)
    print(f"E5 只读连接直接可见新数据={results['E5_reader_visibility']['sees_new_row']}", file=sys.stderr)
    print(f"E6 误改 schema 会被 Room 检测到={not results['E6_schema_tamper_detected']['room_would_open']}",
          file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
