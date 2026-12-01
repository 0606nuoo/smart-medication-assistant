import asyncio
import importlib.util
import json
import logging
import os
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
from starlette.requests import Request as StarletteRequest

from ai.config import AiConfig
from ai.errors import AiRequestError, AiResponseError
from ai.vlm_recognizer import VlmRecognizer
from backend import database


# multipart 解析要靠 python-multipart；没装时依赖它的用例跳过而不是失败。
HAVE_MULTIPART = importlib.util.find_spec("multipart") is not None

# 1x1 的最小合法 PNG，当作「照片」占位用。
PNG_1X1 = bytes.fromhex(
    "89504e470d0a1a0a0000000d494844520000000100000001080600000"
    "01f15c4890000000a49444154789c6360000100000500010d0a2db4"
    "0000000049454e44ae426082"
)


def encode_multipart(fields: dict[str, str], files: dict[str, tuple[bytes, str]]):
    """把字段与文件编码成 multipart/form-data 请求体。

    CRLF 必须严格；Content-Type 必须带 boundary=；不要手动设 Content-Length
    （urllib 会自己算）。boundary 里不要有中文。
    """
    boundary = "----SmaBoundary7MA4YWxkTrZu0gW"
    buf = bytearray()
    for name, value in fields.items():
        buf += f"--{boundary}\r\n".encode()
        buf += f'Content-Disposition: form-data; name="{name}"\r\n\r\n'.encode()
        buf += value.encode("utf-8") + b"\r\n"
    for name, (content, filename) in files.items():
        buf += f"--{boundary}\r\n".encode()
        buf += (f'Content-Disposition: form-data; name="{name}"; '
                f'filename="{filename}"\r\n').encode()
        buf += b"Content-Type: application/octet-stream\r\n\r\n"
        buf += content + b"\r\n"
    buf += f"--{boundary}--\r\n".encode()
    return bytes(buf), f"multipart/form-data; boundary={boundary}"


class FixedDatetime(datetime):
    @classmethod
    def now(cls):
        return cls(2026, 10, 7, 12, 0, 0)


# 不带 repeat 建的计划，读回来就是「每天都吃」。
DAILY_REPEAT = {
    "type": "daily",
    "days_of_week": [],
    "interval_days": 1,
    "start_date": None,
    "end_date": None,
}


def weekly_repeat(*days):
    """weekly 的 repeat 期望值（星期按升序去重，顺序无关）。"""
    return {
        "type": "weekly",
        "days_of_week": sorted(set(days)),
        "interval_days": 1,
        "start_date": None,
        "end_date": None,
    }


class _Any:
    """「这个值我不管」——版本号与时间戳不该被契约测试钉死。"""

    def __eq__(self, other):
        return True

    def __repr__(self):
        return "<ANY>"


ANY = _Any()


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
        # 测试输出只留警告：请求日志一行行刷出来会把断言结果淹掉。
        logging.getLogger("sma.api").setLevel(logging.WARNING)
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
            # 业务失败可能带 `error_code`（机器可读的失败类别）。
            self.assertTrue(
                set(result) <= {"success", "message", "data", "error_code"},
                f"响应里出现了不认识的键：{sorted(result)}",
            )
            self.assertLessEqual({"success", "message", "data"}, set(result))
        return result

    def create_plan(self, scheduled_time, medicines=None):
        result = self.request("POST", "/plans", {
            "title": f"Plan {scheduled_time}",
            "time": scheduled_time,
            "medicines": medicines or [],
        })
        self.assertTrue(result["success"])
        return result["data"]["plan_id"]

    def create_plan_with_repeat(self, scheduled_time, repeat, medicines=None):
        """建一条带重复规则的计划。"""
        result = self.request("POST", "/plans", {
            "title": f"Plan {scheduled_time}",
            "time": scheduled_time,
            "medicines": medicines or [],
            "repeat": repeat,
        })
        self.assertTrue(result["success"])
        return result["data"]["plan_id"]

    def add_record(self, plan_id, status, date="2026-10-07"):
        conn = database.get_connection()
        try:
            conn.execute(
                """
                INSERT INTO records (
                    plan_id, scheduled_date, scheduled_time, status, plan_title
                )
                SELECT plan_id, ?, time, ?, title FROM plans WHERE plan_id = ?
                """,
                (date, status, plan_id),
            )
            conn.commit()
        finally:
            conn.close()

    def today(self, expected_date="2026-10-07"):
        result = self.request("GET", "/plans/today")
        self.assertTrue(result["success"])
        self.assertEqual(result["message"], "获取成功")
        self.assertEqual(set(result["data"]), {"date", "next_plan", "plans"})
        self.assertEqual(result["data"]["date"], expected_date)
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
            {"plan_id": morning, "title": "Plan 08:00", "time": "08:00",
             "repeat": DAILY_REPEAT, "version": 1, "updated_at": ANY},
            {"plan_id": evening, "title": "Plan 20:00", "time": "20:00",
             "repeat": DAILY_REPEAT, "version": 1, "updated_at": ANY},
        ])

    def test_get_plans_include_medicines_returns_full_detail(self):
        """`GET /plans?include=medicines` 要把药物明细**带在列表里**。

        这是为了杀掉客户端的 N+1：以前是「列表 + 每条计划一次详情」，
        5 台设备 × 10 条计划 = 65 次请求/轮。
        """
        plan = self.create_plan("20:00", [
            {"name": "A", "count": 1, "note": "饭后", "appearance": "白色"},
        ])
        data = self.request("GET", "/plans?include=medicines")["data"]
        self.assertEqual(len(data), 1)
        item = data[0]
        self.assertEqual(item["plan_id"], plan)
        self.assertEqual(
            item["medicines"],
            [{"medicine_id": 1, "name": "A", "count": 1, "note": "饭后",
              "appearance": "白色"}],
        )
        # 药物明细必须与详情**逐字段一致**（客户端按同一套映射处理）。
        detail = self.request("GET", f"/plans/{plan}")["data"]
        self.assertEqual(item["medicines"], detail["medicines"])

    def test_get_plans_without_include_keeps_legacy_shape(self):
        """不带参数 = 与今天**逐字段一致**：不许多出 medicines 键。

        老客户端不传这个参数，它不该收到不认识的东西。
        """
        self.create_plan("20:00", [{"name": "A", "count": 1}])
        data = self.request("GET", "/plans")["data"]
        self.assertEqual(len(data), 1)
        self.assertNotIn(
            "medicines",
            data[0],
            "不带参数时响应必须与老契约逐字段一致",
        )

    def test_get_plans_include_medicines_plan_without_medicines(self):
        """没有药物的计划也要出现在列表里（medicines 是空数组，不是缺键）。"""
        plan = self.create_plan("09:00")
        data = self.request("GET", "/plans?include=medicines")["data"]
        item = next(row for row in data if row["plan_id"] == plan)
        self.assertEqual(item["medicines"], [])

    def test_get_plan_detail_contains_all_medicines_and_notes(self):
        other = self.create_plan("08:00", [{"name": "Other", "count": 3}])
        plan = self.create_plan("20:00", [
            {"name": "A", "count": 1, "note": "饭后"},
            {"name": "B", "count": 2},
        ])
        before_records = self.request("GET", "/records")
        self.assertEqual(self.request("GET", f"/plans/{plan}"), {
            "success": True,
            "message": "获取成功",
            "data": {
                "plan_id": plan, "title": "Plan 20:00", "time": "20:00",
                "medicines": [
                    {"medicine_id": 2, "name": "A", "count": 1, "note": "饭后",
                     "appearance": ""},
                    {"medicine_id": 3, "name": "B", "count": 2, "note": "",
                     "appearance": ""},
                ],
                "repeat": DAILY_REPEAT,
                "version": 1,
                "updated_at": ANY,
            },
        })
        self.assertEqual(self.saved_medicines(other)[0]["name"], "Other")
        self.assertEqual(self.request("GET", "/records"), before_records)

    def test_get_plan_detail_without_medicines(self):
        plan = self.create_plan("20:00")
        self.assertEqual(self.request("GET", f"/plans/{plan}"), {
            "success": True,
            "message": "获取成功",
            "data": {
                "plan_id": plan, "title": "Plan 20:00", "time": "20:00",
                "medicines": [],
                "repeat": DAILY_REPEAT,
                "version": 1,
                "updated_at": ANY,
            },
        })

    def test_get_plan_detail_unknown_plan(self):
        self.assertEqual(self.request("GET", "/plans/999"), {
            "success": False, "message": "服药计划不存在", "data": None,
        })

    def test_get_plan_detail_reflects_updated_plan_and_medicines(self):
        plan = self.create_plan("20:00", [{"name": "Old", "count": 1}])
        self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "21:00",
            "medicines": [{"name": "New", "count": 2, "note": "New note"}],
        })
        self.assertEqual(self.request("GET", f"/plans/{plan}")["data"], {
            "plan_id": plan, "title": "Updated", "time": "21:00",
            "medicines": [{"medicine_id": 2, "name": "New", "count": 2,
                            "note": "New note", "appearance": ""}],
            "repeat": DAILY_REPEAT,
            "version": 2,
            "updated_at": ANY,
        })

    # ---------- 记录增量拉取（多设备负载） ----------

    def test_records_carry_record_id(self):
        """每条记录都要带 `record_id` —— 客户端拿它当增量游标。"""
        plan = self.create_plan("20:00")
        self.add_record(plan, "completed")

        data = self.request("GET", "/records")["data"]

        self.assertEqual(len(data), 1)
        record = data[0]["records"][0]
        self.assertIn("record_id", record)
        self.assertIsInstance(record["record_id"], int)

    def test_records_since_record_id_returns_only_newer(self):
        """`since_record_id` 只返回比它新的记录。"""
        plan = self.create_plan("20:00")
        self.add_record(plan, "completed", "2026-10-06")
        self.add_record(plan, "completed", "2026-10-07")
        all_records = self.request("GET", "/records")["data"]
        first_id = min(
            record["record_id"]
            for group in all_records
            for record in group["records"]
        )

        newer = self.request("GET", f"/records?since_record_id={first_id}")["data"]

        ids = [
            record["record_id"]
            for group in newer
            for record in group["records"]
        ]
        self.assertTrue(ids)
        self.assertTrue(all(record_id > first_id for record_id in ids))

    def test_records_limit_caps_the_count(self):
        plan = self.create_plan("20:00")
        for day in ("2026-10-05", "2026-10-06", "2026-10-07"):
            self.add_record(plan, "completed", day)

        data = self.request("GET", "/records?limit=2")["data"]

        self.assertEqual(
            2,
            sum(len(group["records"]) for group in data),
        )

    def test_records_limit_keeps_the_earliest_ids(self):
        """LIMIT 必须按 **record_id** 取，不能按日期取。

        按日期取再 LIMIT 会**跳过**中间的记录：游标一前进，那些记录就永远漏了。
        """
        plan = self.create_plan("20:00")
        for day in ("2026-10-05", "2026-10-06", "2026-10-07"):
            self.add_record(plan, "completed", day)
        everything = self.request("GET", "/records")["data"]
        ids = sorted(
            record["record_id"]
            for group in everything
            for record in group["records"]
        )

        limited = self.request("GET", "/records?limit=2")["data"]
        limited_ids = sorted(
            record["record_id"]
            for group in limited
            for record in group["records"]
        )

        self.assertEqual(ids[:2], limited_ids)

    def test_records_without_parameters_keeps_legacy_shape(self):
        """不带参数 = 与老契约一致（记录里多一个 record_id，别的没变）。"""
        plan = self.create_plan("20:00")
        self.add_record(plan, "completed")

        result = self.request("GET", "/records")

        self.assertTrue(result["success"])
        group = result["data"][0]
        self.assertEqual(set(group), {"date", "records"})
        record = group["records"][0]
        self.assertEqual(
            set(record),
            {"time", "title", "status", "verified", "record_id"},
        )

    def test_get_plan_detail_deleted_plan_with_history(self):
        plan = self.create_plan("20:00")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        history = self.request("GET", "/records")
        self.request("DELETE", f"/plans/{plan}")
        self.assertEqual(self.request("GET", f"/plans/{plan}"), {
            "success": False, "message": "服药计划不存在", "data": None,
        })
        self.assertEqual(self.request("GET", "/records"), history)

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
                    {"record_id": ANY, "time": "08:00", "title": "Plan 08:00",
                     "status": "completed", "verified": False},
                    {"record_id": ANY, "time": "20:00", "title": "Plan 20:00",
                     "status": "pending", "verified": False},
                ]},
                {"date": "2026-10-06", "records": [
                    {"record_id": ANY, "time": "20:00", "title": "Plan 20:00",
                     "status": "delayed", "verified": False},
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
                "repeat": DAILY_REPEAT,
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

    def test_today_的多次查询在同一个读事务里(self):
        """计划、状态、药物明细必须来自**同一个快照**。

        `/plans/today` 要查三样东西（计划、当天的记录、下一顿的药物）。
        三次查询不在同一个事务里时，并发写入可能插在中间：
        第一次查到的计划、第二次查到的状态、第三次查到的药物
        来自**三个不同时刻**——比如计划刚被改成"已完成"，
        状态却还是旧的 pending。

        ⚠️ 这个漂移会让客户端对账判成"远端变了"→ 多推一次 PUT。
        """
        statements = []
        real_get_connection = database.get_connection

        def traced_connection():
            conn = real_get_connection()
            conn.set_trace_callback(statements.append)
            return conn

        with patch.object(self.main, "get_connection", traced_connection):
            self.create_plan("08:00")
            statements.clear()
            self.today()

        self.assertTrue(
            any(s.strip().upper().startswith("BEGIN") for s in statements),
            "多查询端点必须显式开一个读事务，否则三次查询可能来自不同快照",
        )

    # ---- 重复规则：/plans/today 只返回今天该吃的计划 ----
    # 测试里的时钟固定在 2026-10-07（周三，ISO 星期 3）。

    def test_today_includes_weekly_plan_on_selected_weekday(self):
        """周一三五 → 2026-10-07 是周三，该出现。"""
        plan = self.create_plan_with_repeat("08:00", {
            "type": "weekly", "days_of_week": [1, 3, 5],
        })
        self.assertEqual([row["plan_id"] for row in self.today()["plans"]], [plan])

    def test_today_skips_weekly_plan_on_unselected_weekday(self):
        """只选周一 → 周三不吃，不该出现在列表里。"""
        self.create_plan_with_repeat("08:00", {
            "type": "weekly", "days_of_week": [1],
        })
        self.assertEqual(self.today()["plans"], [])
        self.assertIsNone(self.today()["next_plan"])

    def test_today_includes_weekly_plan_on_another_selected_weekday(self):
        """只选周四 → 换到 2026-10-08（周四）就该出现。"""
        plan = self.create_plan_with_repeat("08:00", {
            "type": "weekly", "days_of_week": [4],
        })
        with patch.object(FixedDatetime, "now", return_value=datetime(
            2026, 10, 8, 9, 0
        )):
            self.assertEqual(
                [row["plan_id"] for row in self.today("2026-10-08")["plans"]],
                [plan],
            )

    def test_today_interval_doses_on_anchor_phase(self):
        """每 2 天一次、锚点 2026-10-05 → 10-05 / 10-07 / 10-09 是服药日。"""
        plan = self.create_plan_with_repeat("08:00", {
            "type": "interval", "interval_days": 2, "start_date": "2026-10-05",
        })
        dose_days = [
            datetime(2026, 10, 5, 9, 0),
            datetime(2026, 10, 7, 9, 0),
            datetime(2026, 10, 9, 9, 0),
        ]
        for moment in dose_days:
            with patch.object(FixedDatetime, "now", return_value=moment):
                day = moment.strftime("%Y-%m-%d")
                self.assertEqual(
                    [row["plan_id"] for row in self.today(day)["plans"]],
                    [plan], f"{moment:%Y-%m-%d} 应该是服药日",
                )

    def test_today_interval_skips_off_phase_days(self):
        """锚点 2026-10-05、每 2 天 → 10-06 / 10-08 不吃。"""
        self.create_plan_with_repeat("08:00", {
            "type": "interval", "interval_days": 2, "start_date": "2026-10-05",
        })
        for moment in (datetime(2026, 10, 6, 9, 0), datetime(2026, 10, 8, 9, 0)):
            with patch.object(FixedDatetime, "now", return_value=moment):
                day = moment.strftime("%Y-%m-%d")
                self.assertEqual(
                    self.today(day)["plans"], [],
                    f"{moment:%Y-%m-%d} 不该是服药日",
                )

    def test_today_skips_plan_before_start_date(self):
        """还没到起始日 → 今天不吃。"""
        self.create_plan_with_repeat("08:00", {
            "type": "daily", "start_date": "2026-10-08",
        })
        self.assertEqual(self.today()["plans"], [])
        self.assertIsNone(self.today()["next_plan"])

    def test_today_includes_plan_on_last_day_of_range(self):
        """end_date 就是今天 → 今天还吃（不是过期）。"""
        plan = self.create_plan_with_repeat("08:00", {
            "type": "daily", "start_date": "2026-10-01", "end_date": "2026-10-07",
        })
        self.assertEqual([row["plan_id"] for row in self.today()["plans"]], [plan])

    def test_today_skips_expired_plan(self):
        """end_date 已过 → 计划自动过期，不进今天的列表。"""
        self.create_plan_with_repeat("08:00", {
            "type": "daily", "end_date": "2026-10-06",
        })
        self.assertEqual(self.today()["plans"], [])
        self.assertIsNone(self.today()["next_plan"])

    def test_today_next_plan_uses_the_same_filtered_list(self):
        """今天不该吃、时间最早的计划既不进 plans[]，也不该被 next_plan 挑中。

        否则会出现「今天不用吃药，但界面说下一顿是它」。
        """
        skipped = self.create_plan_with_repeat("13:00", {
            "type": "weekly", "days_of_week": [1],
        })
        daily = self.create_plan("20:00")
        result = self.today()
        self.assertEqual([row["plan_id"] for row in result["plans"]], [daily])
        self.assertNotIn(skipped, [row["plan_id"] for row in result["plans"]])
        self.assertEqual(result["next_plan"]["plan_id"], daily)

    def test_today_next_plan_carries_the_repeat_rule(self):
        """next_plan 带 repeat，客户端不用再查一次详情。"""
        self.create_plan_with_repeat("13:00", {
            "type": "weekly", "days_of_week": [1, 3, 5],
        })
        self.assertEqual(self.today()["next_plan"]["repeat"], weekly_repeat(1, 3, 5))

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
            {"record_id": ANY, "time": "13:00", "title": "Plan 13:00",
             "status": "pending", "verified": False},
            {"record_id": ANY, "time": "13:00", "title": "Plan 13:00",
             "status": "completed", "verified": False},
        ])

    def test_confirm_with_verified_true_is_visible_in_records(self):
        plan = self.create_plan("13:00")
        self.request("POST", "/records/confirm",
                     {"plan_id": plan, "verified": True})
        history = self.request("GET", "/records")["data"]
        self.assertTrue(history[0]["records"][0]["verified"])

    def test_confirm_without_verified_defaults_to_false(self):
        plan = self.create_plan("13:00")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        history = self.request("GET", "/records")["data"]
        self.assertFalse(history[0]["records"][0]["verified"])

    def test_repeated_confirm_does_not_overwrite_verified(self):
        # 幂等语义：已存在的完成记录**不覆盖**它的 verified。
        plan = self.create_plan("13:00")
        self.request("POST", "/records/confirm",
                     {"plan_id": plan, "verified": True})
        self.request("POST", "/records/confirm",
                     {"plan_id": plan, "verified": False})
        history = self.request("GET", "/records")["data"]
        self.assertEqual(len(history[0]["records"]), 1)
        self.assertTrue(history[0]["records"][0]["verified"])

    def test_snooze_record_is_not_verified(self):
        # 还没确认服用，谈不上核对过。
        plan = self.create_plan("13:00")
        self.request("POST", "/records/snooze",
                     {"plan_id": plan, "delay_minutes": 10})
        history = self.request("GET", "/records")["data"]
        self.assertFalse(history[0]["records"][0]["verified"])

    def test_confirm_unknown_plan_does_not_create_record(self):
        self.assertEqual(self.request("POST", "/records/confirm", {
            "plan_id": 999,
        }), {"success": False, "message": "服药计划不存在", "data": None})
        self.assertEqual(self.request("GET", "/records")["data"], [])


    def saved_records(self, plan_id):
        conn = database.get_connection()
        try:
            return [dict(row) for row in conn.execute(
                "SELECT * FROM records WHERE plan_id IS ? ORDER BY record_id",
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


    def saved_medicines(self, plan_id):
        conn = database.get_connection()
        try:
            return [dict(row) for row in conn.execute(
                "SELECT * FROM medicines WHERE plan_id = ? ORDER BY medicine_id",
                (plan_id,),
            ).fetchall()]
        finally:
            conn.close()

    def execute_sql(self, sql):
        conn = database.get_connection()
        try:
            conn.execute(sql)
            conn.commit()
        finally:
            conn.close()

    def test_update_plan_title(self):
        plan = self.create_plan("13:00")
        result = self.request("PUT", f"/plans/{plan}", {
            "title": "Updated title", "time": "13:00", "medicines": [],
        })
        self.assertEqual(result, {
            "success": True, "message": "服药计划修改成功",
            "data": {"plan_id": plan, "version": 2, "updated_at": ANY},
        })
        self.assertEqual(self.request("GET", "/plans")["data"], [{
            "plan_id": plan, "title": "Updated title", "time": "13:00",
            "repeat": DAILY_REPEAT, "version": 2, "updated_at": ANY,
        }])
        self.assertEqual(self.today()["next_plan"]["title"], "Updated title")

    # ---------- 版本号与乐观并发（多设备护栏） ----------

    def test_plan_version_increases_on_update(self):
        plan = self.create_plan("13:00")
        self.assertEqual(self.request("GET", f"/plans/{plan}")["data"]["version"], 1)

        self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "13:00", "medicines": [],
        })

        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["version"],
            2,
            "改一次版本号 +1",
        )

    def test_put_with_matching_base_version_succeeds(self):
        plan = self.create_plan("13:00")
        result = self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "13:00", "medicines": [],
            "base_version": 1,
        })
        self.assertTrue(result["success"])
        self.assertEqual(result["data"]["version"], 2)

    def test_put_with_stale_base_version_is_a_business_failure(self):
        """陈旧的 base_version → 业务失败，**不覆盖**。

        这是多设备护栏：设备 A 改了（版本 2），设备 B 还拿着版本 1
        → B 的写入不能把 A 的改动盖掉。
        """
        plan = self.create_plan("13:00")
        self.request("PUT", f"/plans/{plan}", {
            "title": "A 改的", "time": "13:00", "medicines": [],
        })

        result = self.request("PUT", f"/plans/{plan}", {
            "title": "B 改的", "time": "13:00", "medicines": [],
            "base_version": 1,
        })

        self.assertFalse(result["success"])
        self.assertEqual(result["error_code"], "version_conflict")
        self.assertEqual(result["data"]["version"], 2)
        # 远端**没被覆盖**。
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["title"],
            "A 改的",
        )

    def test_put_without_base_version_keeps_old_behavior(self):
        """老客户端不带 base_version → 行为与今天完全一致（最后写入者赢）。"""
        plan = self.create_plan("13:00")
        self.request("PUT", f"/plans/{plan}", {
            "title": "A 改的", "time": "13:00", "medicines": [],
        })

        result = self.request("PUT", f"/plans/{plan}", {
            "title": "B 改的", "time": "13:00", "medicines": [],
        })

        self.assertTrue(result["success"])
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["title"],
            "B 改的",
        )

    def test_update_plan_time(self):
        plan = self.create_plan("13:00")
        self.request("PUT", f"/plans/{plan}", {
            "title": "Plan 21:00", "time": "21:00", "medicines": [],
        })
        self.assertEqual(self.request("GET", "/plans")["data"][0]["time"], "21:00")
        self.assertEqual(self.today()["plans"][0]["time"], "21:00")
        self.assertEqual(self.today()["next_plan"]["time"], "21:00")

    def test_update_plan_replaces_medicines_and_keeps_other_plan(self):
        plan = self.create_plan("13:00", [{"name": "Old", "count": 2}])
        other = self.create_plan("20:00", [{"name": "Other", "count": 3}])
        old_id = self.saved_medicines(plan)[0]["medicine_id"]
        other_medicines = self.saved_medicines(other)
        new_medicines = [
            {"name": "A", "count": 1, "note": "after meal"},
            {"name": "B", "count": 4},
        ]
        self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "13:00", "medicines": new_medicines,
        })
        rows = self.saved_medicines(plan)
        self.assertEqual([{key: row[key] for key in ("name", "count", "note")}
                          for row in rows], [
            {"name": "A", "count": 1, "note": "after meal"},
            {"name": "B", "count": 4, "note": ""},
        ])
        self.assertNotIn(old_id, [row["medicine_id"] for row in rows])
        self.assertEqual(self.saved_medicines(other), other_medicines)
        self.assertEqual(self.today()["next_plan"]["medicines"], [
            {key: row[key] for key in ("medicine_id", "name", "count")}
            for row in rows
        ])

    def test_update_plan_can_clear_medicines(self):
        plan = self.create_plan("13:00", [{"name": "Old", "count": 1}])
        self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "13:00", "medicines": [],
        })
        self.assertEqual(self.saved_medicines(plan), [])
        self.assertEqual(self.today()["next_plan"]["medicines"], [])

    # ---- 重复规则：存取往返 ----

    def test_repeat_daily_round_trip(self):
        plan = self.create_plan_with_repeat("08:00", {
            "type": "daily", "days_of_week": [], "interval_days": 1,
            "start_date": None, "end_date": None,
        })
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["repeat"], DAILY_REPEAT,
        )
        self.assertEqual(
            self.request("GET", "/plans")["data"][0]["repeat"], DAILY_REPEAT,
        )

    def test_repeat_weekly_round_trip(self):
        plan = self.create_plan_with_repeat("08:00", {
            "type": "weekly", "days_of_week": [1, 3, 5], "interval_days": 1,
            "start_date": "2026-10-01", "end_date": "2026-12-31",
        })
        expected = {
            "type": "weekly", "days_of_week": [1, 3, 5], "interval_days": 1,
            "start_date": "2026-10-01", "end_date": "2026-12-31",
        }
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["repeat"], expected,
        )
        self.assertEqual(
            self.request("GET", "/plans")["data"][0]["repeat"], expected,
        )

    def test_repeat_interval_round_trip(self):
        plan = self.create_plan_with_repeat("08:00", {
            "type": "interval", "days_of_week": [], "interval_days": 3,
            "start_date": "2026-10-05", "end_date": None,
        })
        expected = {
            "type": "interval", "days_of_week": [], "interval_days": 3,
            "start_date": "2026-10-05", "end_date": None,
        }
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["repeat"], expected,
        )
        self.assertEqual(
            self.request("GET", "/plans")["data"][0]["repeat"], expected,
        )

    def test_repeat_defaults_to_daily_when_omitted(self):
        """老客户端不带 repeat → 语义不变，还是「每天都吃」。"""
        plan = self.create_plan("08:00")
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["repeat"], DAILY_REPEAT,
        )
        self.assertEqual(
            self.request("GET", "/plans")["data"][0]["repeat"], DAILY_REPEAT,
        )
        self.assertEqual(self.today()["next_plan"]["repeat"], DAILY_REPEAT)

    def test_repeat_days_are_order_independent(self):
        """「三五周一」和「周一三五」是同一条规则，读回来按升序。"""
        plan = self.create_plan_with_repeat("08:00", {
            "type": "weekly", "days_of_week": [5, 3, 1],
        })
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["repeat"]["days_of_week"],
            [1, 3, 5],
        )

    def test_update_plan_replaces_repeat_rule(self):
        """PUT 是全量覆盖语义：重复规则也整个换掉。"""
        plan = self.create_plan_with_repeat("08:00", {
            "type": "weekly", "days_of_week": [1, 3, 5],
        })
        result = self.request("PUT", f"/plans/{plan}", {
            "title": "Plan 08:00", "time": "08:00", "medicines": [],
            "repeat": {
                "type": "interval", "interval_days": 2, "start_date": "2026-10-05",
            },
        })
        self.assertTrue(result["success"])
        expected = {
            "type": "interval", "days_of_week": [], "interval_days": 2,
            "start_date": "2026-10-05", "end_date": None,
        }
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["repeat"], expected,
        )
        self.assertEqual(
            self.request("GET", "/plans")["data"][0]["repeat"], expected,
        )

    def test_update_unknown_plan_keeps_existing_data(self):
        plan = self.create_plan("13:00", [{"name": "Old", "count": 1}])
        before = self.request("GET", "/plans")
        medicines = self.saved_medicines(plan)
        result = self.request("PUT", "/plans/999", {
            "title": "Unknown", "time": "21:00", "medicines": [],
        })
        self.assertEqual(result, {
            "success": False, "message": "服药计划不存在", "data": None,
        })
        self.assertEqual(self.request("GET", "/plans"), before)
        self.assertEqual(self.saved_medicines(plan), medicines)

    def test_update_plan_preserves_history_and_snooze_record(self):
        plan = self.create_plan("13:00")
        self.add_record(plan, "delayed", "2026-10-06")
        self.request("POST", "/records/snooze", {"plan_id": plan})
        before = self.saved_records(plan)
        history = self.request("GET", "/records")
        self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "21:00", "medicines": [],
        })
        self.assertEqual(self.saved_records(plan), before)
        self.assertEqual(self.request("GET", "/records"), history)
        self.assertEqual(self.today()["plans"][0]["status"], "pending")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertEqual(self.saved_records(plan)[-1]["scheduled_time"], "21:00")

    def test_update_completed_plan_does_not_reset_confirm(self):
        plan = self.create_plan("13:00")
        confirmed = self.request("POST", "/records/confirm", {"plan_id": plan})
        before = self.saved_records(plan)
        self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "21:00", "medicines": [],
        })
        again = self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertEqual(again["data"], confirmed["data"])
        self.assertEqual(self.saved_records(plan), before)
        self.assertEqual(self.today()["plans"][0]["status"], "completed")
        self.assertIsNone(self.today()["next_plan"])

    def test_update_rolls_back_after_medicine_insert_failure(self):
        plan = self.create_plan("13:00", [{"name": "Old", "count": 1}])
        plans = self.request("GET", "/plans")
        medicines = self.saved_medicines(plan)
        self.execute_sql("""
            CREATE TRIGGER reject_medicine BEFORE INSERT ON medicines
            WHEN NEW.name = 'Fail'
            BEGIN SELECT RAISE(ABORT, 'Simulated medicine failure'); END
        """)
        self.addCleanup(self.execute_sql, "DROP TRIGGER reject_medicine")
        result = self.request("PUT", f"/plans/{plan}", {
            "title": "Updated", "time": "21:00", "medicines": [
                {"name": "First", "count": 1}, {"name": "Fail", "count": 2},
            ],
        })
        self.assertEqual(result, {
            "success": False, "message": "服药计划修改失败", "data": None,
        })
        self.assertEqual(self.request("GET", "/plans"), plans)
        self.assertEqual(self.saved_medicines(plan), medicines)

    def test_delete_plan_cascades_medicines_and_removes_from_lists(self):
        plan = self.create_plan("13:00", [{"name": "A", "count": 1}])
        other = self.create_plan("20:00", [{"name": "Other", "count": 2}])
        other_medicines = self.saved_medicines(other)
        result = self.request("DELETE", f"/plans/{plan}")
        self.assertEqual(result, {
            "success": True, "message": "服药计划删除成功", "data": {"plan_id": plan},
        })
        self.assertEqual([row["plan_id"] for row in
                          self.request("GET", "/plans")["data"]], [other])
        self.assertEqual([row["plan_id"] for row in self.today()["plans"]], [other])
        self.assertEqual(self.today()["next_plan"]["plan_id"], other)
        self.assertEqual(self.saved_medicines(plan), [])
        self.assertEqual(self.saved_medicines(other), other_medicines)
        for path in ("/records/confirm", "/records/snooze"):
            self.assertEqual(self.request("POST", path, {"plan_id": plan}), {
                "success": False, "message": "服药计划不存在", "data": None,
            })

    def test_delete_plan_preserves_historical_records(self):
        plan = self.create_plan("13:00", [{"name": "A", "count": 1}])
        other = self.create_plan("20:00")
        self.add_record(plan, "delayed", "2026-10-06")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        self.add_record(other, "unconfirmed")
        before = self.saved_records(plan)
        other_records = self.saved_records(other)
        history = self.request("GET", "/records")
        self.request("DELETE", f"/plans/{plan}")
        self.assertEqual(self.saved_records(None), [
            dict(row, plan_id=None) for row in before
        ])
        self.assertEqual(self.saved_records(other), other_records)
        self.assertEqual(self.request("GET", "/records"), history)

    def test_delete_snoozed_plan_cancels_reminder_but_keeps_status(self):
        plan = self.create_plan("13:00")
        self.request("POST", "/records/snooze", {"plan_id": plan})
        before = self.saved_records(plan)[0]
        self.request("DELETE", f"/plans/{plan}")
        self.assertEqual(self.saved_records(None), [
            dict(before, plan_id=None, next_reminder_time=None)
        ])
        self.assertEqual(self.today()["plans"], [])
        self.assertIsNone(self.today()["next_plan"])

    def test_delete_unknown_or_already_deleted_plan(self):
        self.assertEqual(self.request("DELETE", "/plans/999"), {
            "success": False, "message": "服药计划不存在", "data": None,
        })
        plan = self.create_plan("13:00")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        self.request("DELETE", f"/plans/{plan}")
        before = self.saved_records(None)
        self.assertEqual(self.request("DELETE", f"/plans/{plan}"), {
            "success": False, "message": "服药计划不存在", "data": None,
        })
        self.assertEqual(self.saved_records(None), before)

    def test_delete_rolls_back_plan_medicines_history_and_reminder(self):
        plan = self.create_plan("13:00", [{"name": "A", "count": 1}])
        self.request("POST", "/records/snooze", {"plan_id": plan})
        plans = self.request("GET", "/plans")
        medicines = self.saved_medicines(plan)
        records = self.saved_records(plan)
        self.execute_sql("""
            CREATE TRIGGER reject_delete AFTER DELETE ON plans
            BEGIN SELECT RAISE(ABORT, 'Simulated delete failure'); END
        """)
        self.addCleanup(self.execute_sql, "DROP TRIGGER reject_delete")
        result = self.request("DELETE", f"/plans/{plan}")
        self.assertEqual(result, {
            "success": False, "message": "服药计划删除失败", "data": None,
        })
        self.assertEqual(self.request("GET", "/plans"), plans)
        self.assertEqual(self.saved_medicines(plan), medicines)
        self.assertEqual(self.saved_records(plan), records)
        self.assertEqual(self.saved_records(None), [])


    def test_confirm_history_contains_plan_title_snapshot(self):
        plan = self.create_plan("18:30")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertEqual(self.saved_records(plan)[0]["plan_title"], "Plan 18:30")
        self.assertEqual(self.request("GET", "/records")["data"], [{
            "date": "2026-10-07", "records": [{
                "record_id": ANY, "time": "18:30", "title": "Plan 18:30",
                "status": "completed", "verified": False,
            }],
        }])

    def test_snooze_history_contains_plan_title_snapshot(self):
        plan = self.create_plan("18:30")
        self.request("POST", "/records/snooze", {"plan_id": plan})
        self.assertEqual(self.saved_records(plan)[0]["plan_title"], "Plan 18:30")
        self.assertEqual(self.request("GET", "/records")["data"][0]["records"], [{
            "record_id": ANY, "time": "18:30", "title": "Plan 18:30",
            "status": "pending", "verified": False,
        }])

    def test_delete_keeps_title_snapshot_in_history(self):
        plan = self.create_plan("18:30", [{"name": "A", "count": 1}])
        self.request("POST", "/records/confirm", {"plan_id": plan})
        before = self.request("GET", "/records")
        self.request("DELETE", f"/plans/{plan}")
        self.assertEqual(self.request("GET", "/plans")["data"], [])
        self.assertEqual(self.saved_medicines(plan), [])
        self.assertEqual(self.saved_records(None)[0]["plan_title"], "Plan 18:30")
        self.assertEqual(self.request("GET", "/records"), before)

    def test_rename_keeps_old_title_and_new_day_records_use_new_title(self):
        plan = self.create_plan("18:30")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        old_record = self.saved_records(plan)[0]
        self.request("PUT", f"/plans/{plan}", {
            "title": "New title", "time": "18:30", "medicines": [],
        })
        self.request("POST", "/records/confirm", {"plan_id": plan})
        # 重复启动时的回填也不能覆盖已经保存的旧快照。
        database.init_db()
        self.assertEqual(self.saved_records(plan), [old_record])
        self.assertEqual(self.request("GET", "/records")["data"][0]["records"][0]["title"],
                         "Plan 18:30")
        with patch.object(FixedDatetime, "now", return_value=datetime(
            2026, 10, 8, 12, 0, 0
        )):
            self.request("POST", "/records/snooze", {"plan_id": plan})
            self.request("POST", "/records/confirm", {"plan_id": plan})
        rows = self.saved_records(plan)
        self.assertEqual(rows[0], old_record)
        self.assertEqual([row["plan_title"] for row in rows], [
            "Plan 18:30", "New title", "New title",
        ])
        history = self.request("GET", "/records")["data"]
        self.assertEqual([row["title"] for row in history[0]["records"]],
                         ["New title", "New title"])
        self.assertEqual(history[1]["records"][0]["title"], "Plan 18:30")

    def test_snooze_rename_repeat_snooze_then_confirm_uses_new_snapshot(self):
        plan = self.create_plan("18:30")
        self.request("POST", "/records/snooze", {"plan_id": plan})
        self.request("PUT", f"/plans/{plan}", {
            "title": "New title", "time": "18:30", "medicines": [],
        })
        self.request("POST", "/records/snooze", {"plan_id": plan})
        self.assertEqual(len(self.saved_records(plan)), 1)
        self.assertEqual(self.saved_records(plan)[0]["plan_title"], "Plan 18:30")
        self.request("POST", "/records/confirm", {"plan_id": plan})
        self.assertEqual([row["plan_title"] for row in self.saved_records(plan)],
                         ["Plan 18:30", "New title"])
        self.assertEqual(self.request("GET", "/records")["data"][0]["records"], [
            {"record_id": ANY, "time": "18:30", "title": "Plan 18:30",
             "status": "pending", "verified": False},
            {"record_id": ANY, "time": "18:30", "title": "New title",
             "status": "completed", "verified": False},
        ])

    def test_unknown_legacy_title_is_returned_as_null(self):
        self.execute_sql("""
            INSERT INTO records (plan_id, scheduled_date, scheduled_time, status)
            VALUES (NULL, '2026-10-06', '18:30', 'completed')
        """)
        database.init_db()
        self.assertEqual(self.request("GET", "/records")["data"], [{
            "date": "2026-10-06", "records": [{
                "record_id": ANY, "time": "18:30", "title": None,
                "status": "completed", "verified": False,
            }],
        }])


    def post_multipart(self, path, fields=None, files=None):
        """发一个 multipart/form-data 请求，返回解包后的 JSON。

        现有的 request() 助手写死了 application/json，这里另写一个兄弟助手，
        不去动它。
        """
        data, content_type = encode_multipart(fields or {}, files or {})
        request = Request(
            self.base_url + path,
            data=data,
            headers={"Content-Type": content_type},
            method="POST",
        )
        try:
            response = urlopen(request, timeout=30)
        except HTTPError as error:
            response = error
        with response:
            # 业务失败也是 HTTP 200；400 说明请求本身没被正确处理。
            self.assertEqual(response.status, 200)
            result = json.load(response)
        # 信封的键固定是这三个；`error_code` 是**可选**的
        # （只有需要客户端按失败类别给不同出路的失败才带）。
        self.assertTrue(
            set(result) <= {"success", "message", "data", "error_code"},
            f"信封里出现了预料之外的字段：{set(result)}",
        )
        self.assertTrue({"success", "message", "data"} <= set(result))
        return result

    def post_raw_multipart(self, path, body, boundary="B"):
        """发一个**故意坏掉**的 multipart 请求体。"""
        request = Request(
            self.base_url + path,
            data=body,
            headers={"Content-Type": f"multipart/form-data; boundary={boundary}"},
            method="POST",
        )
        try:
            response = urlopen(request, timeout=30)
        except HTTPError as error:
            response = error
        with response:
            self.assertEqual(response.status, 200)
            result = json.load(response)
        self.assertEqual(set(result), {"success", "message", "data"})
        return result

    def call_handler_with_content_length(self, handler, path, content_length):
        """直接调 handler，并伪造一个 content-length 头。

        content-length 守卫要读的是**请求头**，不是请求体。
        真发一个超大的请求体会让服务端在读完之前就回响应，
        客户端写 body 写一半就被断开——测的是服务器，坏的却是客户端。
        """
        scope = {
            "type": "http",
            "http_version": "1.1",
            "method": "POST",
            "path": path,
            "query_string": b"",
            "headers": [(b"content-length", str(content_length).encode())],
        }
        request = StarletteRequest(scope)
        return asyncio.run(handler(request))

    def ai_env(self, mock="", api_key="", base_url="", model=""):
        """局部翻转 AI 相关环境变量。

        get_recognizer() 每次请求都重新读环境变量，所以要精确设置成空值，
        不能只靠「没设过」。
        """
        return patch.dict(os.environ, {
            "SMA_AI_MOCK": mock,
            "SMA_AI_API_KEY": api_key,
            "SMA_AI_BASE_URL": base_url,
            "SMA_AI_MODEL": model,
            "SMA_AI_TIMEOUT_SECONDS": "",
        })

    def sample_plan_json(self):
        """客户端会发过来的服药计划快照。"""
        return json.dumps({
            "plan_local_id": 12,
            "title": "晚间服药",
            "time": "20:00",
            "medicines": [
                {"name": "A类药物", "count": 1, "appearance": "白色圆形片"},
                {"name": "B类药物", "count": 2, "appearance": "黄色圆形片"},
            ],
        }, ensure_ascii=False)

    def reference_files(self, *indices, current=True):
        """造核对请求的文件 part：本次照片 + 各味药的参考照片。

        参考照片的 part 名带下标（reference_0、reference_1……），
        与 plan_json.medicines[i] 一一对应。
        """
        files = {}
        if current:
            files["image"] = (PNG_1X1, "current.png")
        for index in indices:
            files[f"reference_{index}"] = (PNG_1X1, f"reference_{index}.png")
        return files

    def test_encode_multipart_builds_valid_body(self):
        body, content_type = encode_multipart(
            {"plan_id": "3"}, {"image": (PNG_1X1, "photo.png")}
        )
        self.assertTrue(content_type.startswith("multipart/form-data;"))
        self.assertIn("boundary=", content_type)
        self.assertIn(b'name="plan_id"', body)
        self.assertIn(b'name="image"', body)
        self.assertIn(b'filename="photo.png"', body)
        self.assertIn(PNG_1X1, body)
        self.assertTrue(body.endswith(b"--\r\n"))

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_matches_plan(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))
        self.assertTrue(result["success"])
        self.assertEqual(result["message"], "核对完成")
        data = result["data"]
        self.assertTrue(data["matched"])
        self.assertEqual(data["differences"], [])
        self.assertFalse(data["needs_manual_confirmation"])
        self.assertEqual(data["plan_source"], "plan_json")
        self.assertEqual(data["result_message"], "检测结果与当前服药计划一致")
        self.assertEqual([item["name"] for item in data["detected"]],
                         ["A类药物", "B类药物"])
        # 两味药都核对通过，matched_name 各自是计划里的药名。
        self.assertEqual([item["matched_name"] for item in data["detected"]],
                         ["A类药物", "B类药物"])
        # 这一轮走的是「图对图」路线。
        self.assertEqual([item["source"] for item in data["detected"]],
                         ["reference", "reference"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_fails_when_read_name_differs(self):
        with self.ai_env(mock="wrongname"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))

        self.assertFalse(result["success"])
        self.assertIsNone(result["data"])
        self.assertIn("照片上的药名是", result["message"])
        self.assertIn("与计划的「A类药物」不一致", result["message"])
        self.assertIn("请确认是否拿错了药", result["message"])
        # ⚠️ **必须带上 error_code**：客户端要靠它区分「重新拍照」与「同图重试」。
        # 药名对不上重传同一张照片永远过不了，给「重试」是让老人白折腾。
        self.assertEqual(result["error_code"], "drug_name_mismatch")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_普通业务失败不带error_code(self):
        """不是药名问题的失败**不该**带 error_code。

        客户端靠「有没有 error_code」决定给不给「重试」——
        别的失败（网络、配置）该给「重试」。
        """
        with self.ai_env(mock="unknown"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))

        # unknown 模式是「说不准」，那是 success:true + needs_manual_confirmation。
        self.assertTrue(result["success"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_reports_missing_medicine(self):
        with self.ai_env(mock="different"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertFalse(data["matched"])
        self.assertEqual(len(data["differences"]), 2)
        for difference, (name, expected) in zip(
            data["differences"], [("A类药物", 1), ("B类药物", 2)]
        ):
            self.assertEqual(difference["name"], name)
            self.assertEqual(difference["expected"], expected)
            self.assertEqual(difference["detected"], 0)
            self.assertEqual(difference["reason"], "missing")
        # 没通过就不能填 matched_name——界面靠它画 ✓ 还是 ✗。
        self.assertIsNone(data["detected"][0]["matched_name"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_reports_count_mismatch(self):
        with self.ai_env(mock="mismatch"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertFalse(data["matched"])
        self.assertEqual(len(data["differences"]), 2)
        difference = data["differences"][0]
        self.assertEqual(difference["name"], "A类药物")
        self.assertEqual(difference["expected"], 1)
        # 判定片数比计划多一片。
        self.assertEqual(difference["detected"], 2)
        self.assertEqual(difference["reason"], "count_mismatch")
        self.assertIn("数量与计划不一致", data["result_message"])
        self.assertIsNone(data["detected"][0]["matched_name"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_reports_low_confidence(self):
        with self.ai_env(mock="unknown"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertFalse(data["matched"])
        self.assertTrue(data["needs_manual_confirmation"])
        self.assertEqual(data["differences"], [])
        # name 是**计划里的**药名（界面显示「这次该吃什么」），不是模型读到的 unknown。
        self.assertEqual([item["name"] for item in data["detected"]],
                         ["A类药物", "B类药物"])
        self.assertIn("存在无法可靠识别的药片，请人工确认。", data["result_message"])
        self.assertIsNone(data["detected"][0]["matched_name"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_model_did_not_say_about_extra_medicine_needs_confirmation(self):
        """模型**没说**有没有计划外的药 → 不能凭空判「一致」。

        这条钉的是 **fail-open**：解析层把缺失字段当 False（明确没有）时，
        compare() 会得出 matched=true、文案「检测结果与当前服药计划一致」——
        而模型从来没说过这句话。那是**凭空的假保证**。

        这里用假 transport 造一个**缺 has_extra_medicine 字段**的模型响应。
        """
        def transport(url, headers, body, timeout):
            payload = {
                "items": [
                    {"index": 0, "is_same_drug": True, "count": 1,
                     "confidence": 0.96},
                    {"index": 1, "is_same_drug": True, "count": 2,
                     "confidence": 0.96},
                ],
                # **故意不给** has_extra_medicine。
            }
            return json.dumps({
                "output_text": json.dumps(payload, ensure_ascii=False),
            }).encode("utf-8")

        recognizer = VlmRecognizer(
            AiConfig(
                base_url="https://example.invalid/v1",
                api_key="test-key",
                model="Test-Model",
            ),
            transport,
        )
        with patch.object(self.main, "get_recognizer", return_value=recognizer):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))

        self.assertTrue(result["success"])
        data = result["data"]
        # 模型没说 → 转人工确认，**绝不**判「一致」。
        self.assertFalse(data["matched"])
        self.assertTrue(data["needs_manual_confirmation"])
        # 也不下「不一致」的结论：模型没说有，就不能说有。
        self.assertEqual(data["differences"], [])
        self.assertIn("请人工确认", data["result_message"])
        self.assertNotIn("检测结果与当前服药计划一致", data["result_message"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_reports_extra_medicine(self):
        """模型**明确说**有计划外的药 → differences 里有一条 extra。"""
        with self.ai_env(mock="extra"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertFalse(data["matched"])
        self.assertEqual(len(data["differences"]), 1)
        self.assertEqual(data["differences"][0]["reason"], "extra")
        self.assertEqual(data["differences"][0]["name"], "维生素C片")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_missing_reference_photo_is_not_judged(self):
        # 两味药只发 reference_0 → 第二味药没有参考照片，不参与判定。
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertFalse(data["matched"])
        self.assertTrue(data["needs_manual_confirmation"])
        self.assertIn("没有参考照片", data["result_message"])
        self.assertIn("B类药物", data["result_message"])
        # 第一味药照常核对通过。
        self.assertEqual(data["detected"][0]["matched_name"], "A类药物")
        self.assertIsNone(data["detected"][1]["matched_name"])
        self.assertEqual(data["differences"], [])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_without_any_reference_photo_needs_confirmation(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files())
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertFalse(data["matched"])
        self.assertTrue(data["needs_manual_confirmation"])
        self.assertIn("没有参考照片", data["result_message"])
        self.assertEqual(len(data["detected"]), 2)
        self.assertEqual([item["matched_name"] for item in data["detected"]],
                         [None, None])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_ignores_extra_reference_photo(self):
        # 计划只有两味药，多传的参考图必须被忽略，不能报错。
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1, 2, 5))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertTrue(data["matched"])
        self.assertEqual(len(data["detected"]), 2)
        self.assertEqual(data["differences"], [])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_reference_index_follows_medicine_order(self):
        """reference_<i> 对应的是第 i 味药——错位就会比对错药。

        这里只发 reference_1：B类药物（计划 2 片）参与判定，
        A类药物没有参考照片所以不参与。
        """
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(1))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertEqual(data["detected"][1]["name"], "B类药物")
        self.assertEqual(data["detected"][1]["count"], 2)
        self.assertEqual(data["detected"][1]["matched_name"], "B类药物")
        # 第一味药没有参考照片 → 不参与判定。
        self.assertIsNone(data["detected"][0]["matched_name"])
        self.assertIn("没有参考照片", data["result_message"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_without_ai_configuration_fails(self):
        with self.ai_env():
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, {"image": (PNG_1X1, "photo.png")})
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "AI 识别服务未配置")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_without_base_url_fails(self):
        """地址、密钥、模型名三者缺任一都算未配置。

        旧版本只把「缺密钥」当未配置——配了密钥却不配地址时，
        会静默打到仓库里的默认厂商地址。
        """
        with self.ai_env(api_key="k", model="Test-Model"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, {"image": (PNG_1X1, "photo.png")})
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "AI 识别服务未配置")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_without_model_fails(self):
        """模型名缺失同样算未配置。"""
        with self.ai_env(api_key="k", base_url="https://example.invalid/v1"):
            result = self.post_multipart("/ai/identify", {}, {
                "image": (PNG_1X1, "photo.png"),
            })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "AI 识别服务未配置")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_uses_plan_from_database(self):
        plan_id = self.create_plan("20:00", [
            {"name": "A类药物", "count": 1, "appearance": "白色圆形片"},
        ])
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_id": str(plan_id),
            }, self.reference_files(0))
        self.assertTrue(result["success"])
        data = result["data"]
        self.assertEqual(data["plan_source"], "plan_id")
        self.assertTrue(data["matched"])
        self.assertEqual(data["differences"], [])
        self.assertEqual(data["detected"][0]["matched_name"], "A类药物")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_ignores_unknown_plan_id(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_id": "999",
                "plan_json": self.sample_plan_json(),
            }, {"image": (PNG_1X1, "photo.png")})
        self.assertTrue(result["success"])
        self.assertEqual(result["data"]["plan_source"], "plan_json")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_without_plan_fails(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {}, {
                "image": (PNG_1X1, "photo.png"),
            })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "没有可比对的服药计划")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_without_image_fails(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "请重新拍照")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_rejects_oversized_image_as_business_failure(self):
        # 超过 Starlette 默认的 1MB 限制，但响应仍是 HTTP 200 的业务失败而不是 400，
        # 说明是自己调大了 multipart 上限、再自己判断图片大小。
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, {"image": (b"0" * 1_600_000, "big.jpg")})
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "图片太大，请重新拍照")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_rejects_broken_plan_json(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/verify-image", {
                "plan_json": "{这不是 JSON",
            }, {"image": (PNG_1X1, "photo.png")})
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "计划信息格式不正确")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_returns_editable_fields(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/ai/identify", {}, {
                "image": (PNG_1X1, "photo.png"),
            })
        self.assertTrue(result["success"])
        self.assertEqual(result["message"], "识别完成")
        data = result["data"]
        self.assertEqual(set(data),
                         {"name", "appearance", "description", "count", "confidence"})
        self.assertEqual(data["name"], "阿司匹林肠溶片")
        self.assertTrue(data["appearance"])
        self.assertTrue(data["description"])
        self.assertEqual(data["count"], 1)
        self.assertGreater(data["confidence"], 0.5)

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_without_image_fails(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/ai/identify", {}, {})
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "请重新拍照")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_rejects_oversized_image_as_business_failure(self):
        with self.ai_env(mock="echo"):
            result = self.post_multipart("/ai/identify", {}, {
                "image": (b"0" * 1_600_000, "big.jpg"),
            })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "图片太大，请重新拍照")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_without_ai_configuration_fails(self):
        # 没配 key 就该失败——**不许退化成 mock**。
        with self.ai_env():
            result = self.post_multipart("/ai/identify", {}, {
                "image": (PNG_1X1, "photo.png"),
            })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "AI 识别服务未配置")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_unknown_name_is_a_successful_response(self):
        # 认不出药名也是**合法的成功响应**（不是业务失败）：
        # 必填的是照片，不是「AI 识别成功」，用户可以自己手打药名。
        with self.ai_env(mock="unknown"):
            result = self.post_multipart("/ai/identify", {}, {
                "image": (PNG_1X1, "photo.png"),
            })
        self.assertTrue(result["success"])
        self.assertEqual(result["message"], "识别完成")
        self.assertEqual(result["data"]["name"], "")
        self.assertLess(result["data"]["confidence"], 0.6)

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_with_unparsable_result_fails(self):
        class BrokenRecognizer:
            def identify(self, image_bytes):
                raise AiResponseError("识别结果无法解析")

            def judge(self, image_bytes, references, plan):
                raise AiResponseError("识别结果无法解析")

        with patch.object(self.main, "get_recognizer",
                          return_value=BrokenRecognizer()):
            result = self.post_multipart("/ai/identify", {}, {
                "image": (PNG_1X1, "photo.png"),
            })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "识别结果无法解析，请重新拍照")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_reports_request_failure(self):
        """AI 服务连不上（超时、网络不通）时的文案。

        这条路径此前**一个用例都没有**——只测过「结果解析不了」。
        """
        class UnreachableRecognizer:
            def identify(self, image_bytes):
                raise AiRequestError("识别服务连接失败")

            def judge(self, image_bytes, references, plan):
                raise AiRequestError("识别服务连接失败")

        with patch.object(self.main, "get_recognizer",
                          return_value=UnreachableRecognizer()):
            result = self.post_multipart("/ai/identify", {}, {
                "image": (PNG_1X1, "photo.png"),
            })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "识别服务暂时不可用，请稍后重试")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_reports_request_failure(self):
        class UnreachableRecognizer:
            def identify(self, image_bytes):
                raise AiRequestError("识别服务连接失败")

            def judge(self, image_bytes, references, plan):
                raise AiRequestError("识别服务连接失败")

        with patch.object(self.main, "get_recognizer",
                          return_value=UnreachableRecognizer()):
            result = self.post_multipart("/verify-image", {
                "plan_json": self.sample_plan_json(),
            }, self.reference_files(0, 1))
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "识别服务暂时不可用，请稍后重试")
        self.assertIsNone(result["data"])

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_identify_rejects_malformed_multipart(self):
        """multipart 本身坏掉时的文案。

        不是业务失败，是**请求没被正确解析**——但前端只认得中文提示，
        所以回业务失败信封，而不是让 FastAPI 抛 400。
        """
        result = self.post_raw_multipart(
            "/ai/identify",
            b"--B\r\nnot-a-header\r\n\r\ndata\r\n--B--\r\n",
        )
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "图片解析失败，请重新拍照")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_rejects_malformed_multipart(self):
        result = self.post_raw_multipart(
            "/verify-image",
            b"--B\r\nnot-a-header\r\n\r\ndata\r\n--B--\r\n",
        )
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "图片解析失败，请重新拍照")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_rejects_oversized_reference_photo(self):
        """参考照片超限也要拦——不能只拦本次照片。

        某味药没有参考照片时不发那个 part，但**发了**的必须限大小，
        否则一个 part 就能把整个请求撑爆。
        """
        oversized = b"\x00" * (1_572_864 + 1)
        result = self.post_multipart("/verify-image", {
            "plan_json": self.sample_plan_json(),
        }, {
            "image": (PNG_1X1, "current.png"),
            "reference_0": (oversized, "reference_0.png"),
        })
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "图片太大，请重新拍照")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_without_any_plan_is_a_business_failure(self):
        """plan_json 存在但 medicines 是空的——没有可比对的基准。"""
        result = self.post_multipart("/verify-image", {
            "plan_json": json.dumps({"title": "晚间服药", "time": "20:00",
                                     "medicines": []}, ensure_ascii=False),
        }, self.reference_files(current=True))
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "没有可比对的服药计划")

    @unittest.skipUnless(HAVE_MULTIPART, "需要先安装 python-multipart")
    def test_verify_image_with_invalid_plan_id_is_a_business_failure(self):
        """plan_id 不是数字，当成「没给基准」——不是 500，也不是别的错。"""
        result = self.post_multipart("/verify-image", {
            "plan_id": "不是数字",
        }, self.reference_files(current=True))
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "没有可比对的服药计划")

    def test_create_plan_rejects_unpadded_time(self):
        """时间必须补零——后端挑「下一顿」用的是字符串比较。

        `"9:00"` 会排在 `"10:00"` 后面，挑错药。客户端一律补零，
        这里再兜一道：非法格式直接 422，不让它进库。
        """
        result = self.request("POST", "/plans", {
            "title": "Plan 9:00",
            "time": "9:00",
            "medicines": [],
        }, expected_status=422)
        self.assertIn("detail", result)

    def test_update_plan_rejects_unpadded_time(self):
        plan = self.create_plan("20:00")
        result = self.request("PUT", f"/plans/{plan}", {
            "title": "Plan 9:00",
            "time": "9:00",
            "medicines": [],
        }, expected_status=422)
        self.assertIn("detail", result)

    # ---- 重复规则：非法入参一律 422，不许进库 ----

    def assert_repeat_rejected(self, repeat):
        """非法重复规则 → 422，且计划没被建出来。"""
        before = len(self.request("GET", "/plans")["data"])
        result = self.request("POST", "/plans", {
            "title": "Plan 08:00", "time": "08:00", "medicines": [],
            "repeat": repeat,
        }, expected_status=422)
        self.assertIn("detail", result)
        self.assertEqual(len(self.request("GET", "/plans")["data"]), before)

    def test_repeat_weekly_without_days_is_rejected(self):
        self.assert_repeat_rejected({"type": "weekly", "days_of_week": []})

    def test_repeat_weekly_with_day_zero_is_rejected(self):
        self.assert_repeat_rejected({"type": "weekly", "days_of_week": [0]})

    def test_repeat_weekly_with_day_eight_is_rejected(self):
        self.assert_repeat_rejected({"type": "weekly", "days_of_week": [8]})

    def test_repeat_interval_with_small_interval_is_rejected(self):
        self.assert_repeat_rejected({
            "type": "interval", "interval_days": 1, "start_date": "2026-10-01",
        })

    def test_repeat_interval_without_start_date_is_rejected(self):
        self.assert_repeat_rejected({"type": "interval", "interval_days": 2})

    def test_repeat_interval_days_zero_is_rejected(self):
        """interval_days = 0 会在取模时抛 ZeroDivisionError —— 必须 422，不能 500。"""
        self.assert_repeat_rejected({
            "type": "interval", "interval_days": 0, "start_date": "2026-10-01",
        })

    def test_repeat_rejects_invalid_date_format(self):
        self.assert_repeat_rejected({"type": "daily", "start_date": "2026/10/01"})
        self.assert_repeat_rejected({"type": "daily", "end_date": "2026/10/01"})

    def test_repeat_rejects_nonexistent_date(self):
        """格式对但日期不存在（2026-13-01）也要拒掉。"""
        self.assert_repeat_rejected({"type": "daily", "start_date": "2026-13-01"})

    def test_repeat_rejects_end_date_before_start_date(self):
        self.assert_repeat_rejected({
            "type": "daily", "start_date": "2026-10-07", "end_date": "2026-10-06",
        })

    def test_repeat_rejects_unknown_type(self):
        self.assert_repeat_rejected({"type": "monthly"})

    def test_update_plan_rejects_invalid_repeat(self):
        """PUT 复用同一个模型，校验规则一样。"""
        plan = self.create_plan("20:00")
        result = self.request("PUT", f"/plans/{plan}", {
            "title": "Plan 20:00", "time": "20:00", "medicines": [],
            "repeat": {"type": "interval", "interval_days": 2},
        }, expected_status=422)
        self.assertIn("detail", result)
        # 校验没过就不能改坏老数据。
        self.assertEqual(
            self.request("GET", f"/plans/{plan}")["data"]["repeat"], DAILY_REPEAT,
        )

    def test_identify_rejects_oversized_content_length(self):
        """请求体超限时要在读 body 之前就挡住。

        直接调 handler：真发一个 2MB 的请求体，服务器会在读完之前
        就回响应，客户端那边写 body 写一半就被断开——测的是服务器的
        行为，却会变成客户端的偶发失败。
        """
        result = self.call_handler_with_content_length(
            self.main.ai_identify, "/ai/identify", 2_000_001
        )
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "图片太大，请重新拍照")

    def test_verify_image_rejects_oversized_content_length(self):
        result = self.call_handler_with_content_length(
            self.main.verify_image, "/verify-image", 32_000_001
        )
        self.assertFalse(result["success"])
        self.assertEqual(result["message"], "图片太大，请重新拍照")

    def test_medicine_appearance_round_trip(self):
        plan = self.create_plan("20:00", [
            {"name": "A类药物", "count": 1, "appearance": "白色圆形片"},
        ])
        detail = self.request("GET", f"/plans/{plan}")
        self.assertEqual(detail["data"]["medicines"][0]["appearance"], "白色圆形片")

        self.request("PUT", f"/plans/{plan}", {
            "title": "Plan 20:00", "time": "21:00",
            "medicines": [
                {"name": "A类药物", "count": 1, "appearance": "黄色片"},
                {"name": "B类药物", "count": 1},
            ],
        })
        detail = self.request("GET", f"/plans/{plan}")
        self.assertEqual(
            [medicine["appearance"] for medicine in detail["data"]["medicines"]],
            ["黄色片", ""],
        )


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
                        self.assertEqual(row.pop("plan_title"), "Existing plan")
                        # 新增的「是否核对过」列：老记录一律是 0（没核对过）。
                        self.assertEqual(row.pop("verified"), 0)
                if table == "medicines":
                    for row in rows:
                        self.assertEqual(row.pop("appearance"), "")
                if table == "plans":
                    for row in rows:
                        # 新增的重复规则列：老计划一律是「每天」（以前没有重复规则）。
                        self.assertEqual(row.pop("repeat_type"), "daily")
                        self.assertEqual(row.pop("repeat_days"), "")
                        self.assertEqual(row.pop("repeat_interval_days"), 1)
                        self.assertEqual(row.pop("repeat_start_date"), "")
                        self.assertEqual(row.pop("repeat_end_date"), "")
                        # 新增的版本列：老计划一律是 1（老数据没有版本概念）。
                        self.assertEqual(row.pop("version"), 1)
                        self.assertEqual(row.pop("updated_at"), "")
                self.assertEqual(rows, original_rows)
            columns = conn.execute("PRAGMA table_info(records)").fetchall()
            self.assertEqual(sum(row["name"] == "next_reminder_time" for row in columns), 1)
            self.assertEqual(sum(row["name"] == "plan_title" for row in columns), 1)
            self.assertEqual(conn.execute("PRAGMA foreign_key_check").fetchall(), [])
        finally:
            conn.close()

    def test_migration_adds_appearance_column_once(self):
        database.init_db()
        database.init_db()
        conn = database.get_connection()
        try:
            columns = conn.execute("PRAGMA table_info(medicines)").fetchall()
            self.assertEqual(sum(row["name"] == "appearance" for row in columns), 1)
            rows = [dict(row) for row in conn.execute(
                "SELECT * FROM medicines ORDER BY medicine_id"
            )]
            # 老数据一行不少，外观描述补成空字符串。
            self.assertEqual(len(rows), 1)
            self.assertEqual(rows[0]["name"], "Existing medicine")
            self.assertEqual(rows[0]["appearance"], "")
        finally:
            conn.close()

    def test_migration_adds_repeat_columns_once(self):
        """老库没有重复规则列 → 迁移补上，老行读出来是「每天」，再跑一次不重复加。"""
        database.init_db()
        database.init_db()
        conn = database.get_connection()
        try:
            columns = conn.execute("PRAGMA table_info(plans)").fetchall()
            names = ["repeat_type", "repeat_days", "repeat_interval_days",
                     "repeat_start_date", "repeat_end_date"]
            for name in names:
                self.assertEqual(sum(row["name"] == name for row in columns), 1)
            rows = [dict(row) for row in conn.execute(
                "SELECT * FROM plans ORDER BY plan_id"
            )]
            # 老计划一行不少，重复规则补成「每天」（以前没有重复规则）。
            self.assertEqual(len(rows), 1)
            self.assertEqual(rows[0]["title"], "Existing plan")
            self.assertEqual(rows[0]["repeat_type"], "daily")
            self.assertEqual(rows[0]["repeat_days"], "")
            self.assertEqual(rows[0]["repeat_interval_days"], 1)
            self.assertEqual(rows[0]["repeat_start_date"], "")
            self.assertEqual(rows[0]["repeat_end_date"], "")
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
            self.assertEqual(sum(row["name"] == "plan_title" for row in columns), 1)
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM records").fetchone()[0], 1)
        finally:
            conn.close()


    def test_migrated_foreign_keys_keep_history_and_cascade_medicines(self):
        database.init_db()
        conn = database.get_connection()
        try:
            columns = conn.execute("PRAGMA table_info(records)").fetchall()
            plan_column = next(row for row in columns if row["name"] == "plan_id")
            self.assertEqual(plan_column["notnull"], 0)
            foreign_key = conn.execute("PRAGMA foreign_key_list(records)").fetchone()
            self.assertEqual(foreign_key["on_delete"], "SET NULL")
            before = dict(conn.execute("SELECT * FROM records").fetchone())
            conn.execute("DELETE FROM plans WHERE plan_id = 7")
            conn.commit()
            self.assertEqual(dict(conn.execute("SELECT * FROM records").fetchone()),
                             dict(before, plan_id=None))
            self.assertEqual(conn.execute("SELECT COUNT(*) FROM medicines").fetchone()[0], 0)
            self.assertEqual(conn.execute("PRAGMA foreign_key_check").fetchall(), [])
        finally:
            conn.close()
        # 再次启动不能丢弃已与计划解除关联的历史记录。
        database.init_db()
        conn = database.get_connection()
        try:
            self.assertEqual(conn.execute("SELECT record_id FROM records").fetchone()[0], 11)
        finally:
            conn.close()

    def test_migration_preserves_existing_reminder_and_high_sequence(self):
        conn = database.get_connection()
        try:
            conn.execute("ALTER TABLE records ADD COLUMN next_reminder_time TEXT")
            conn.execute(
                "UPDATE records SET next_reminder_time = '2026-10-07 12:10:00'"
            )
            conn.execute("""
                INSERT INTO records (record_id, plan_id, scheduled_date, scheduled_time)
                VALUES (42, 7, '2026-10-07', '08:00')
            """)
            conn.execute("DELETE FROM records WHERE record_id = 42")
            conn.commit()
            before = dict(conn.execute("SELECT * FROM records").fetchone())
        finally:
            conn.close()
        database.init_db()
        conn = database.get_connection()
        try:
            self.assertEqual(dict(conn.execute("SELECT * FROM records").fetchone()),
                             dict(before, plan_title="Existing plan", verified=0))
            cursor = conn.execute("""
                INSERT INTO records (plan_id, scheduled_date, scheduled_time)
                VALUES (7, '2026-10-07', '08:00')
            """)
            self.assertEqual(cursor.lastrowid, 43)
            conn.commit()
        finally:
            conn.close()

    def test_migration_preserves_sequence_of_empty_records_table(self):
        conn = database.get_connection()
        try:
            conn.execute("DELETE FROM records")
            conn.commit()
        finally:
            conn.close()
        database.init_db()
        conn = database.get_connection()
        try:
            cursor = conn.execute("""
                INSERT INTO records (plan_id, scheduled_date, scheduled_time)
                VALUES (7, '2026-10-07', '08:00')
            """)
            self.assertEqual(cursor.lastrowid, 12)
            conn.commit()
        finally:
            conn.close()

    def test_failed_migration_restores_old_table_and_all_data(self):
        conn = database.get_connection()
        try:
            before = {
                table: [dict(row) for row in conn.execute(f"SELECT * FROM {table}")]
                for table in ("plans", "medicines", "records", "sqlite_sequence")
            }
            schema = conn.execute(
                "SELECT sql FROM sqlite_master WHERE name = 'records'"
            ).fetchone()[0]
        finally:
            conn.close()

        class FailingConnection(sqlite3.Connection):
            def execute(self, sql, parameters=()):
                if sql == "ALTER TABLE records_new RENAME TO records":
                    raise sqlite3.OperationalError("Simulated migration failure")
                return super().execute(sql, parameters)

        failing_conn = sqlite3.connect(database.DB_PATH, factory=FailingConnection)
        failing_conn.row_factory = sqlite3.Row
        failing_conn.execute("PRAGMA foreign_keys = ON")
        with patch.object(database, "get_connection", return_value=failing_conn):
            with self.assertRaises(sqlite3.OperationalError):
                database.init_db()
        conn = database.get_connection()
        try:
            for table, original_rows in before.items():
                self.assertEqual(
                    [dict(row) for row in conn.execute(f"SELECT * FROM {table}")],
                    original_rows,
                )
            self.assertEqual(conn.execute(
                "SELECT sql FROM sqlite_master WHERE name = 'records'"
            ).fetchone()[0], schema)
            self.assertIsNone(conn.execute(
                "SELECT name FROM sqlite_master WHERE name = 'records_new'"
            ).fetchone())
        finally:
            conn.close()
        # 失败回滚后仍可以正常重试升级。
        database.init_db()


    def test_title_migration_backfills_linked_records_and_keeps_unknown_null(self):
        # 模拟上一轮已使用 SET NULL、但尚未增加名称快照的数据库。
        conn = database.get_connection()
        try:
            conn.execute("BEGIN IMMEDIATE")
            conn.execute("ALTER TABLE records RENAME TO records_legacy")
            conn.execute("""
                CREATE TABLE records (
                    record_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    plan_id INTEGER, scheduled_date TEXT NOT NULL,
                    scheduled_time TEXT NOT NULL, confirm_time TEXT,
                    status TEXT NOT NULL DEFAULT 'pending', next_reminder_time TEXT,
                    FOREIGN KEY (plan_id) REFERENCES plans(plan_id) ON DELETE SET NULL
                )
            """)
            conn.execute("""
                INSERT INTO records (
                    record_id, plan_id, scheduled_date, scheduled_time, confirm_time, status
                )
                SELECT record_id, plan_id, scheduled_date, scheduled_time, confirm_time, status
                FROM records_legacy
            """)
            conn.execute("DROP TABLE records_legacy")
            conn.execute("""
                INSERT INTO records (plan_id, scheduled_date, scheduled_time, status)
                VALUES (NULL, '2026-10-06', '18:30', 'completed')
            """)
            conn.execute("CREATE INDEX legacy_status_index ON records(status)")
            conn.commit()
            before = [dict(row) for row in conn.execute("SELECT * FROM records ORDER BY record_id")]
        finally:
            conn.close()
        database.init_db()
        database.init_db()
        conn = database.get_connection()
        try:
            rows = [dict(row) for row in conn.execute("SELECT * FROM records ORDER BY record_id")]
            self.assertEqual(rows, [
                dict(before[0], plan_title="Existing plan", verified=0),
                dict(before[1], plan_title=None, verified=0),
            ])
            column = next(row for row in conn.execute("PRAGMA table_info(records)")
                          if row["name"] == "plan_title")
            self.assertEqual(column["notnull"], 0)
            self.assertIsNotNone(conn.execute(
                "SELECT name FROM sqlite_master WHERE name = 'legacy_status_index'"
            ).fetchone())
            self.assertEqual(conn.execute("PRAGMA foreign_key_check").fetchall(), [])
        finally:
            conn.close()

    def test_title_snapshot_survives_foreign_key_migration_and_is_not_overwritten(self):
        conn = database.get_connection()
        try:
            conn.execute("ALTER TABLE records ADD COLUMN plan_title TEXT")
            conn.execute("UPDATE records SET plan_title = 'Historical title'")
            conn.execute("UPDATE plans SET title = 'Current title' WHERE plan_id = 7")
            conn.execute("""
                INSERT INTO records (plan_id, scheduled_date, scheduled_time, plan_title)
                VALUES (7, '2026-10-07', '13:00', NULL),
                       (7, '2026-10-07', '20:00', '')
            """)
            conn.commit()
        finally:
            conn.close()
        database.init_db()
        database.init_db()
        conn = database.get_connection()
        try:
            self.assertEqual([row[0] for row in conn.execute(
                "SELECT plan_title FROM records ORDER BY record_id"
            )], ["Historical title", "Current title", ""])
            columns = conn.execute("PRAGMA table_info(records)").fetchall()
            self.assertEqual(sum(row["name"] == "plan_title" for row in columns), 1)
            self.assertEqual(conn.execute("PRAGMA foreign_key_check").fetchall(), [])
        finally:
            conn.close()


if __name__ == "__main__":
    unittest.main()
