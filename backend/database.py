import os
import sqlite3
from pathlib import Path


# 库文件位置。默认就在 backend/ 下面；用 SMA_DB_PATH 可以指到别处
# （NAS、容器挂载点、外部盘）。**测试不要用环境变量**——
# 测试用 unittest.mock.patch.object(database, "DB_PATH", ...) 指向临时文件，
# 那是按文件生效的，不受这里影响。
_DEFAULT_DB_PATH = Path(__file__).resolve().parent / "medication.db"
DB_PATH = Path(os.environ.get("SMA_DB_PATH") or _DEFAULT_DB_PATH)


def get_connection():
    conn = sqlite3.connect(DB_PATH)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def migrate_records_for_plan_deletion(conn):
    # SQLite 不能直接 ALTER 外键；在 init_db 的事务内复制数据并替换表。
    sequence = conn.execute(
        "SELECT seq FROM sqlite_sequence WHERE name = 'records'"
    ).fetchone()
    conn.execute(
        """
        CREATE TABLE records_new (
            record_id INTEGER PRIMARY KEY AUTOINCREMENT,
            plan_id INTEGER,
            scheduled_date TEXT NOT NULL,
            scheduled_time TEXT NOT NULL,
            confirm_time TEXT,
            status TEXT NOT NULL DEFAULT 'pending',
            next_reminder_time TEXT,
            plan_title TEXT,
            verified INTEGER NOT NULL DEFAULT 0,
            FOREIGN KEY (plan_id)
                REFERENCES plans(plan_id)
                ON DELETE SET NULL
        )
        """
    )
    conn.execute(
        """
        INSERT INTO records_new (
            record_id, plan_id, scheduled_date, scheduled_time,
            confirm_time, status, next_reminder_time, plan_title, verified
        )
        SELECT record_id, plan_id, scheduled_date, scheduled_time,
               confirm_time, status, next_reminder_time, plan_title, verified
        FROM records
        """
    )
    conn.execute("DROP TABLE records")
    conn.execute("ALTER TABLE records_new RENAME TO records")

    # 保留自增序号，避免迁移后复用之前已经分配过的 record_id。
    if sequence is not None:
        cursor = conn.execute(
            "UPDATE sqlite_sequence SET seq = MAX(seq, ?) WHERE name = 'records'",
            (sequence["seq"],),
        )
        if cursor.rowcount == 0:
            conn.execute(
                "INSERT INTO sqlite_sequence (name, seq) VALUES ('records', ?)",
                (sequence["seq"],),
            )


def init_db():
    conn = get_connection()

    try:
        # 串行执行建表和字段检测，避免同时启动时重复迁移。
        conn.execute("BEGIN IMMEDIATE")
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS plans (
                plan_id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                time TEXT NOT NULL,
                repeat_type TEXT NOT NULL DEFAULT 'daily',
                repeat_days TEXT NOT NULL DEFAULT '',
                repeat_interval_days INTEGER NOT NULL DEFAULT 1,
                repeat_start_date TEXT NOT NULL DEFAULT '',
                repeat_end_date TEXT NOT NULL DEFAULT ''
            )
            """
        )

        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS medicines (
                medicine_id INTEGER PRIMARY KEY AUTOINCREMENT,
                plan_id INTEGER NOT NULL,
                name TEXT NOT NULL,
                count INTEGER NOT NULL,
                note TEXT DEFAULT '',
                appearance TEXT DEFAULT '',
                FOREIGN KEY (plan_id)
                    REFERENCES plans(plan_id)
                    ON DELETE CASCADE
            )
            """
        )

        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS records (
                record_id INTEGER PRIMARY KEY AUTOINCREMENT,
                plan_id INTEGER,
                scheduled_date TEXT NOT NULL,
                scheduled_time TEXT NOT NULL,
                confirm_time TEXT,
                status TEXT NOT NULL DEFAULT 'pending',
                FOREIGN KEY (plan_id)
                    REFERENCES plans(plan_id)
                    ON DELETE SET NULL
            )
            """
        )

        # 兼容已有数据库：仅在字段缺失时添加，旧记录的值默认为 NULL。
        columns = conn.execute("PRAGMA table_info(records)").fetchall()
        if "next_reminder_time" not in {column["name"] for column in columns}:
            conn.execute("ALTER TABLE records ADD COLUMN next_reminder_time TEXT")
        if "plan_title" not in {column["name"] for column in columns}:
            conn.execute("ALTER TABLE records ADD COLUMN plan_title TEXT")
        # 本次服药是否经过拍照核对。没核对过就是没核对过——默认 0，不猜。
        if "verified" not in {column["name"] for column in columns}:
            conn.execute(
                "ALTER TABLE records ADD COLUMN verified INTEGER NOT NULL DEFAULT 0"
            )

        # 兼容已有数据库：medicines 缺 appearance 列时补上，老行的外观描述为空串。
        medicine_columns = conn.execute("PRAGMA table_info(medicines)").fetchall()
        if "appearance" not in {column["name"] for column in medicine_columns}:
            conn.execute("ALTER TABLE medicines ADD COLUMN appearance TEXT DEFAULT ''")

        # 兼容已有数据库：plans 缺重复规则列时补上。
        # CREATE TABLE IF NOT EXISTS 不会改已存在的表结构，所以老库必须在这里迁移，
        # 否则老库 SELECT repeat_type 会直接 sqlite3.OperationalError → 500。
        # 老行一律补成「每天」——以前没有重复规则，语义就是每天。
        plan_columns = conn.execute("PRAGMA table_info(plans)").fetchall()
        plan_column_names = {column["name"] for column in plan_columns}
        if "repeat_type" not in plan_column_names:
            conn.execute(
                "ALTER TABLE plans ADD COLUMN repeat_type TEXT NOT NULL DEFAULT 'daily'"
            )
        if "repeat_days" not in plan_column_names:
            conn.execute(
                "ALTER TABLE plans ADD COLUMN repeat_days TEXT NOT NULL DEFAULT ''"
            )
        if "repeat_interval_days" not in plan_column_names:
            conn.execute(
                "ALTER TABLE plans "
                "ADD COLUMN repeat_interval_days INTEGER NOT NULL DEFAULT 1"
            )
        if "repeat_start_date" not in plan_column_names:
            conn.execute(
                "ALTER TABLE plans ADD COLUMN repeat_start_date TEXT NOT NULL DEFAULT ''"
            )
        if "repeat_end_date" not in plan_column_names:
            conn.execute(
                "ALTER TABLE plans ADD COLUMN repeat_end_date TEXT NOT NULL DEFAULT ''"
            )

        plan_column = next(column for column in columns if column["name"] == "plan_id")
        foreign_keys = conn.execute("PRAGMA foreign_key_list(records)").fetchall()
        keeps_history = any(
            key["from"] == "plan_id" and key["table"] == "plans"
            and key["on_delete"] == "SET NULL"
            for key in foreign_keys
        )
        if plan_column["notnull"] or not keeps_history:
            migrate_records_for_plan_deletion(conn)

        # 只补齐缺失的名称，不覆盖已有快照。无法关联计划的旧记录保持 NULL。
        conn.execute(
            """
            UPDATE records
            SET plan_title = (SELECT title FROM plans WHERE plans.plan_id = records.plan_id)
            WHERE plan_title IS NULL
              AND plan_id IN (SELECT plan_id FROM plans)
            """
        )

        conn.commit()
    except sqlite3.Error:
        conn.rollback()
        raise
    finally:
        conn.close()
