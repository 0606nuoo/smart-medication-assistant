import json
import socket
import sqlite3
import tempfile
import threading
import time
import unittest
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError
from urllib.request import Request, urlopen

import uvicorn

from backend import database


class FixedDatetime(datetime):
    @classmethod
    def now(cls):
        return cls(2026, 10, 7, 12, 0, 0)


class ApiTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        # 使用独立临时数据库，不修改项目中的 medication.db。
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        database_patch = patch.object(
            database, "DB_PATH", Path(temporary.name) / "test.db"
        )
        database_patch.start()
        cls.addClassCleanup(database_patch.stop)

        from backend import main

        cls.main = main
        database.init_db()
        clock_patch = patch.object(main, "datetime", FixedDatetime)
        clock_patch.start()
        cls.addClassCleanup(clock_patch.stop)

        # 启动真实 HTTP 服务；端口由系统分配，无需安装额外测试依赖。
        server_socket = socket.socket()
        server_socket.bind(("127.0.0.1", 0))
        cls.addClassCleanup(server_socket.close)
        cls.base_url = f"http://127.0.0.1:{server_socket.getsockname()[1]}"
        cls.server = uvicorn.Server(uvicorn.Config(
            main.app, log_level="critical", lifespan="off"
        ))
        cls.thread = threading.Thread(
            target=cls.server.run,
            kwargs={"sockets": [server_socket]},
            daemon=True,
        )
        cls.addClassCleanup(cls.stop_server)
        cls.thread.start()
        deadline = time.monotonic() + 5
        while not cls.server.started:
            if not cls.thread.is_alive() or time.monotonic() > deadline:
                raise RuntimeError("Test HTTP server failed to start")
            time.sleep(0.01)

    @classmethod
    def stop_server(cls):
        cls.server.should_exit = True
        cls.thread.join(timeout=5)

    def setUp(self):
        conn = database.get_connection()
        try:
            conn.execute("DELETE FROM records")
            conn.execute("DELETE FROM medicines")
            conn.execute("DELETE FROM plans")
            conn.execute("DELETE FROM sqlite_sequence")
            conn.commit()
        finally:
            conn.close()

    def request(self, method, path, body=None, expected_status=200):
        data = None if body is None else json.dumps(body).encode("utf-8")
        request = Request(
            self.base_url + path,
            data=data,
            headers={"Content-Type": "application/json"},
            method=method,
        )
        try:
            response = urlopen(request, timeout=5)
        except HTTPError as error:
            response = error
        with response:
            self.assertEqual(response.status, expected_status)
            result = json.load(response)
        if expected_status == 200:
            self.assertEqual(set(result), {"success", "message", "data"})
        return result

    def create_plan(self, scheduled_time, medicines=None):
        result = self.request("POST", "/plans", {
            "title": f"Plan {scheduled_time}",
            "time": scheduled_time,
            "medicines": medicines or [],
        })
        self.assertTrue(result["success"])
        return result["data"]["plan_id"]

    def add_record(self, plan_id, status, date="2026-10-07"):
        conn = database.get_connection()
        try:
            conn.execute(
                """
                INSERT INTO records (
                    plan_id, scheduled_date, scheduled_time, status
                )
                SELECT plan_id, ?, time, ? FROM plans WHERE plan_id = ?
                """,
                (date, status, plan_id),
            )
            conn.commit()
        finally:
            conn.close()

    def today(self):
        result = self.request("GET", "/plans/today")
        self.assertTrue(result["success"])
        self.assertEqual(result["message"], "获取成功")
        self.assertEqual(set(result["data"]), {"date", "next_plan", "plans"})
        self.assertEqual(result["data"]["date"], "2026-10-07")
        return result["data"]

    def test_empty_database(self):
        for path in ("/plans", "/records"):
            self.assertEqual(self.request("GET", path), {
                "success": True, "message": "获取成功", "data": [],
            })
        self.assertEqual(self.today(), {
            "date": "2026-10-07", "next_plan": None, "plans": [],
        })

    def test_get_plans_sorted_and_contract(self):
        evening = self.create_plan("20:00")
        morning = self.create_plan("08:00")
        self.assertEqual(self.request("GET", "/plans")["data"], [
            {"plan_id": morning, "title": "Plan 08:00", "time": "08:00"},
            {"plan_id": evening, "title": "Plan 20:00", "time": "20:00"},
        ])

    def test_records_grouped_by_date_and_sorted_by_time(self):
        evening = self.create_plan("20:00")
        morning = self.create_plan("08:00")
        self.add_record(evening, "pending")
        self.add_record(morning, "completed")
        self.add_record(evening, "delayed", "2026-10-06")
        self.assertEqual(self.request("GET", "/records"), {
            "success": True,
            "message": "获取成功",
            "data": [
                {"date": "2026-10-07", "records": [
                    {"time": "08:00", "status": "completed"},
                    {"time": "20:00", "status": "pending"},
                ]},
                {"date": "2026-10-06", "records": [
                    {"time": "20:00", "status": "delayed"},
                ]},
            ],
        })

    def test_today_upcoming_plan_includes_its_medicines(self):
        evening = self.create_plan("20:00", [{"name": "Other", "count": 3}])
        morning = self.create_plan("08:00")
        lunch = self.create_plan("13:00", [
            {"name": "A", "count": 1, "note": "after meal"},
            {"name": "B", "count": 2},
        ])
        self.assertEqual(self.today(), {
            "date": "2026-10-07",
            "next_plan": {
                "plan_id": lunch, "title": "Plan 13:00", "time": "13:00",
                "medicines": [
                    {"medicine_id": 2, "name": "A", "count": 1},
                    {"medicine_id": 3, "name": "B", "count": 2},
                ],
                "status": "pending",
            },
            "plans": [
                {"plan_id": morning, "time": "08:00", "status": "pending"},
                {"plan_id": lunch, "time": "13:00", "status": "pending"},
                {"plan_id": evening, "time": "20:00", "status": "pending"},
            ],
        })

    def test_today_uses_latest_record_only_for_current_date(self):
        plan = self.create_plan("13:00")
        self.add_record(plan, "completed", "2026-10-06")
        self.add_record(plan, "completed", "2026-10-08")
        self.assertEqual(self.today()["plans"][0]["status"], "pending")
        self.add_record(plan, "pending")
        self.add_record(plan, "completed")
        self.assertEqual(self.today()["plans"][0]["status"], "completed")
        self.assertIsNone(self.today()["next_plan"])

    def test_today_preserves_all_statuses_and_skips_finished(self):
        morning = self.create_plan("08:00")
        lunch = self.create_plan("13:00")
        afternoon = self.create_plan("15:00")
        evening = self.create_plan("20:00")
        self.add_record(morning, "pending")
        self.add_record(lunch, "completed")
        self.add_record(afternoon, "delayed")
        self.add_record(evening, "unconfirmed")
        result = self.today()
        self.assertEqual([plan["status"] for plan in result["plans"]], [
            "pending", "completed", "delayed", "unconfirmed",
        ])
        self.assertEqual(result["next_plan"]["plan_id"], evening)
        self.assertEqual(result["next_plan"]["status"], "unconfirmed")

    def test_today_returns_null_when_all_finished(self):
        morning = self.create_plan("08:00")
        evening = self.create_plan("20:00")
        self.add_record(morning, "completed")
        self.add_record(evening, "delayed")
        result = self.today()
        self.assertEqual(len(result["plans"]), 2)
        self.assertIsNone(result["next_plan"])

    def test_today_falls_back_to_earliest_overdue_plan(self):
        self.create_plan("10:00")
        morning = self.create_plan("08:00")
        result = self.today()
        self.assertEqual(result["next_plan"]["plan_id"], morning)
        self.assertEqual(result["next_plan"]["medicines"], [])

    def test_today_before_first_plan(self):
        self.create_plan("20:00")
        lunch = self.create_plan("13:00")
        self.assertEqual(self.today()["next_plan"]["plan_id"], lunch)

    def test_today_includes_current_minute(self):
        noon = self.create_plan("12:00")
        self.create_plan("13:00")
        with patch.object(FixedDatetime, "now", return_value=datetime(
            2026, 10, 7, 12, 0, 30
        )):
            self.assertEqual(self.today()["next_plan"]["plan_id"], noon)

    def test_confirm_persists_and_updates_today_and_history(self):
        plan = self.create_plan("13:00")
        self.add_record(plan, "pending")
        result = self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertEqual(result, {
            "success": True,
            "message": "已记录本次服药",
            "data": {
                "plan_id": plan, "status": "completed",
                "confirm_time": "2026-10-07 12:00:00",
            },
        })
        conn = database.get_connection()
        try:
            row = conn.execute(
                "SELECT * FROM records ORDER BY record_id DESC LIMIT 1"
            ).fetchone()
            self.assertEqual(row["scheduled_date"], "2026-10-07")
            self.assertEqual(row["scheduled_time"], "13:00")
            self.assertEqual(row["confirm_time"], "2026-10-07 12:00:00")
            self.assertEqual(row["status"], "completed")
        finally:
            conn.close()
        self.assertEqual(self.today()["plans"][0]["status"], "completed")
        self.assertIsNone(self.today()["next_plan"])
        history = self.request("GET", "/records")["data"]
        self.assertEqual(history[0]["records"], [
            {"time": "13:00", "status": "pending"},
            {"time": "13:00", "status": "completed"},
        ])

    def test_confirm_unknown_plan_does_not_create_record(self):
        self.assertEqual(self.request("POST", "/records/confirm", {
            "plan_id": 999,
        }), {"success": False, "message": "服药计划不存在", "data": None})
        self.assertEqual(self.request("GET", "/records")["data"], [])


    def saved_records(self, plan_id):
        conn = database.get_connection()
        try:
            return [dict(row) for row in conn.execute(
                "SELECT * FROM records WHERE plan_id = ? ORDER BY record_id",
                (plan_id,),
            ).fetchall()]
        finally:
            conn.close()

    def test_first_confirm_creates_one_completed_record(self):
        plan = self.create_plan("13:00")
        result = self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertTrue(result["success"])
        self.assertEqual(result["message"], "已记录本次服药")
        rows = self.saved_records(plan)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["status"], "completed")
        self.assertEqual(rows[0]["confirm_time"], result["data"]["confirm_time"])

    def test_repeated_confirm_preserves_record_and_original_time(self):
        plan = self.create_plan("13:00")
        first = self.request("POST", "/records/confirm", {"plan_id": plan})
        original_rows = self.saved_records(plan)
        with patch.object(FixedDatetime, "now", return_value=datetime(
            2026, 10, 7, 12, 5, 0
        )):
            again = self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertTrue(again["success"])
        self.assertEqual(again["message"], "今天已经确认过服药")
        self.assertEqual(again["data"], first["data"])
        self.assertEqual(self.saved_records(plan), original_rows)

    def test_concurrent_confirm_creates_only_one_completed_record(self):
        plan = self.create_plan("13:00")
        barrier = threading.Barrier(4)

        def confirm():
            barrier.wait(timeout=5)
            return self.request("POST", "/records/confirm", {"plan_id": plan})

        with ThreadPoolExecutor(max_workers=4) as executor:
            results = list(executor.map(lambda _: confirm(), range(4)))
        self.assertTrue(all(result["success"] for result in results))
        self.assertEqual(sum(
            result["message"] == "已记录本次服药" for result in results
        ), 1)
        self.assertEqual(len(self.saved_records(plan)), 1)

    def test_confirm_on_next_day_creates_new_record(self):
        plan = self.create_plan("13:00")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        with patch.object(FixedDatetime, "now", return_value=datetime(
            2026, 10, 8, 12, 0, 0
        )):
            result = self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertEqual(result["message"], "已记录本次服药")
        self.assertEqual([row["scheduled_date"] for row in self.saved_records(plan)],
                         ["2026-10-07", "2026-10-08"])

    def test_confirm_keeps_existing_delayed_completion(self):
        plan = self.create_plan("13:00")
        self.add_record(plan, "delayed")
        before = self.saved_records(plan)
        result = self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertTrue(result["success"])
        self.assertEqual(result["data"]["status"], "delayed")
        self.assertEqual(self.saved_records(plan), before)
        self.assertIsNone(self.today()["next_plan"])

    def test_snooze_success_persists_reminder_and_keeps_pending(self):
        plan = self.create_plan("13:00")
        result = self.request("POST", "/records/snooze", {
            "plan_id": plan, "delay_minutes": 10,
        })
        self.assertEqual(result, {
            "success": True,
            "message": "将在10分钟后再次提醒",
            "data": {
                "plan_id": plan, "next_reminder_time": "2026-10-07 12:10:00",
            },
        })
        rows = self.saved_records(plan)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["next_reminder_time"], "2026-10-07 12:10:00")
        self.assertEqual(rows[0]["scheduled_time"], "13:00")
        self.assertEqual(rows[0]["status"], "pending")
        self.assertIsNone(rows[0]["confirm_time"])
        today = self.today()
        self.assertEqual(today["plans"][0]["status"], "pending")
        self.assertEqual(today["next_plan"]["plan_id"], plan)

    def test_snooze_default_and_repeated_custom_delay_update_same_record(self):
        plan = self.create_plan("13:00")
        first = self.request("POST", "/records/snooze", {"plan_id": plan})
        self.assertEqual(first["data"]["next_reminder_time"], "2026-10-07 12:10:00")
        with patch.object(FixedDatetime, "now", return_value=datetime(
            2026, 10, 7, 12, 5, 0
        )):
            again = self.request("POST", "/records/snooze", {
                "plan_id": plan, "delay_minutes": 20,
            })
        self.assertEqual(again["data"]["next_reminder_time"], "2026-10-07 12:25:00")
        rows = self.saved_records(plan)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["next_reminder_time"], "2026-10-07 12:25:00")
        self.assertEqual(rows[0]["status"], "pending")

    def test_snooze_preserves_unconfirmed_status(self):
        plan = self.create_plan("13:00")
        self.add_record(plan, "unconfirmed")
        self.request("POST", "/records/snooze", {"plan_id": plan})
        rows = self.saved_records(plan)
        self.assertEqual(len(rows), 1)
        self.assertEqual(rows[0]["status"], "unconfirmed")
        self.assertEqual(self.today()["next_plan"]["status"], "unconfirmed")

    def test_snooze_then_confirm_completes_and_cancels_reminder(self):
        plan = self.create_plan("13:00")
        self.request("POST", "/records/snooze", {"plan_id": plan})
        confirmed = self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertEqual(confirmed["data"]["status"], "completed")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        rows = self.saved_records(plan)
        self.assertEqual([row["status"] for row in rows], ["pending", "completed"])
        self.assertTrue(all(row["next_reminder_time"] is None for row in rows))
        self.assertEqual(self.today()["plans"][0]["status"], "completed")
        self.assertIsNone(self.today()["next_plan"])

    def test_snooze_does_not_reopen_completed_or_delayed_plan(self):
        for status in ("completed", "delayed"):
            with self.subTest(status=status):
                plan = self.create_plan("13:00")
                self.add_record(plan, status)
                before = self.saved_records(plan)
                result = self.request("POST", "/records/snooze", {"plan_id": plan})
                self.assertEqual(result, {
                    "success": False,
                    "message": "今天已经确认过服药，无需再次提醒",
                    "data": None,
                })
                self.assertEqual(self.saved_records(plan), before)

    def test_snooze_unknown_plan_does_not_create_record(self):
        self.assertEqual(self.request("POST", "/records/snooze", {
            "plan_id": 999,
        }), {"success": False, "message": "服药计划不存在", "data": None})
        self.assertEqual(self.request("GET", "/records")["data"], [])

    def test_snooze_rejects_nonpositive_and_overflowing_delay(self):
        plan = self.create_plan("13:00")
        for delay in (0, -1):
            with self.subTest(delay=delay):
                self.request("POST", "/records/snooze", {
                    "plan_id": plan, "delay_minutes": delay,
                }, expected_status=422)
        result = self.request("POST", "/records/snooze", {
            "plan_id": plan, "delay_minutes": 10 ** 20,
        })
        self.assertFalse(result["success"])
        self.assertIsNone(result["data"])
        self.assertEqual(self.saved_records(plan), [])

    def test_snooze_across_midnight_is_still_today_record(self):
        plan = self.create_plan("20:00")
        with patch.object(FixedDatetime, "now", return_value=datetime(
            2026, 10, 7, 23, 55, 0
        )):
            result = self.request("POST", "/records/snooze", {"plan_id": plan})
        self.assertEqual(result["data"]["next_reminder_time"], "2026-10-08 00:05:00")
        self.assertEqual(self.saved_records(plan)[0]["scheduled_date"], "2026-10-07")

    def test_concurrent_snooze_and_confirm_never_reopens_plan(self):
        plan = self.create_plan("13:00")
        barrier = threading.Barrier(2)

        def post(path):
            barrier.wait(timeout=5)
            return self.request("POST", path, {"plan_id": plan})

        with ThreadPoolExecutor(max_workers=2) as executor:
            snooze = executor.submit(post, "/records/snooze")
            confirm = executor.submit(post, "/records/confirm")
            snooze.result()
            self.assertTrue(confirm.result()["success"])
        rows = self.saved_records(plan)
        self.assertEqual(sum(row["status"] == "completed" for row in rows), 1)
        self.assertTrue(all(row["next_reminder_time"] is None for row in rows))
        self.assertEqual(self.today()["plans"][0]["status"], "completed")
        self.assertIsNone(self.today()["next_plan"])


class DatabaseMigrationTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        database_patch = patch.object(
            database, "DB_PATH", Path(temporary.name) / "legacy.db"
        )
        database_patch.start()
        self.addCleanup(database_patch.stop)

        # 模拟升级前的真实表结构和已有数据，验证迁移不会清空数据库。
        conn = sqlite3.connect(database.DB_PATH)
        try:
            conn.executescript("""
                CREATE TABLE plans (
                    plan_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    title TEXT NOT NULL, time TEXT NOT NULL
                );
                CREATE TABLE medicines (
                    medicine_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    plan_id INTEGER NOT NULL, name TEXT NOT NULL,
                    count INTEGER NOT NULL, note TEXT DEFAULT '',
                    FOREIGN KEY (plan_id) REFERENCES plans(plan_id) ON DELETE CASCADE
                );
                CREATE TABLE records (
                    record_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    plan_id INTEGER NOT NULL, scheduled_date TEXT NOT NULL,
                    scheduled_time TEXT NOT NULL, confirm_time TEXT,
                    status TEXT NOT NULL DEFAULT 'pending',
                    FOREIGN KEY (plan_id) REFERENCES plans(plan_id) ON DELETE CASCADE
                );
                INSERT INTO plans VALUES (7, 'Existing plan', '08:00');
                INSERT INTO medicines VALUES (9, 7, 'Existing medicine', 2, 'note');
                INSERT INTO records VALUES (
                    11, 7, '2026-10-06', '08:00', '2026-10-06 08:01:00', 'completed'
                );
            """)
        finally:
            conn.close()

    def test_migration_preserves_data_and_can_run_twice(self):
        conn = database.get_connection()
        try:
            before = {
                table: [dict(row) for row in conn.execute(f"SELECT * FROM {table}")]
                for table in ("plans", "medicines", "records", "sqlite_sequence")
            }
        finally:
            conn.close()
        database.init_db()
        database.init_db()
        conn = database.get_connection()
        try:
            for table, original_rows in before.items():
                rows = [dict(row) for row in conn.execute(f"SELECT * FROM {table}")]
                if table == "records":
                    for row in rows:
                        self.assertIsNone(row.pop("next_reminder_time"))
                self.assertEqual(rows, original_rows)
            columns = conn.execute("PRAGMA table_info(records)").fetchall()
            self.assertEqual(sum(row["name"] == "next_reminder_time" for row in columns), 1)
            self.assertEqual(conn.execute("PRAGMA foreign_key_check").fetchall(), [])
        finally:
            conn.close()

    def test_concurrent_migration_adds_column_once(self):
        with ThreadPoolExecutor(max_workers=2) as executor:
            futures = [executor.submit(database.init_db) for _ in range(2)]
            for future in futures:
                future.result()
        conn = database.get_connection()
        try:
            columns = conn.execute("PRAGMA table_info(records)").fetchall()
            self.assertEqual(sum(row["name"] == "next_reminder_time" for row in columns), 1)
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM records").fetchone()[0], 1)
        finally:
            conn.close()


if __name__ == "__main__":
    unittest.main()
