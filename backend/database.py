import sqlite3
from pathlib import Path


DB_PATH = Path(__file__).resolve().parent / "medication.db"


def get_connection():
    conn = sqlite3.connect(DB_PATH)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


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
                time TEXT NOT NULL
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
                plan_id INTEGER NOT NULL,
                scheduled_date TEXT NOT NULL,
                scheduled_time TEXT NOT NULL,
                confirm_time TEXT,
                status TEXT NOT NULL DEFAULT 'pending',
                FOREIGN KEY (plan_id)
                    REFERENCES plans(plan_id)
                    ON DELETE CASCADE
            )
            """
        )

        # 兼容已有数据库：仅在字段缺失时添加，旧记录的值默认为 NULL。
        columns = conn.execute("PRAGMA table_info(records)").fetchall()
        if "next_reminder_time" not in {column["name"] for column in columns}:
            conn.execute("ALTER TABLE records ADD COLUMN next_reminder_time TEXT")

        conn.commit()
    finally:
        conn.close()
