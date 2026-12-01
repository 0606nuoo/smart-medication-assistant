"""数据库索引与查询计划的护栏。

**为什么要有这个文件**：三张表原先**一个业务索引都没有**——
`medicines.plan_id`、`records.plan_id`、`records.scheduled_date`、`plans.time`
全是全表扫描。数据量小的时候看不出来，记录攒到几千条以后：

- `GET /records` 每轮同步都拉全表 → 响应体无限增长；
- `GET /plans/{id}` 查药物明细要扫整张 `medicines`；
- `/plans/today` 找今天的记录要扫整张 `records`。

同步是**每设备每轮**都跑的事，扫描代价会被乘上设备数。
所以索引不是「优化」，是**多设备场景下的必需品**。

这些用例断言的是**查询计划**（`EXPLAIN QUERY PLAN`）而不是「跑得快」——
快慢受机器影响，查询计划是确定的。钉住「不该全表扫描」这条，
将来谁加了查询、忘了加索引，测试会红。

⚠️ **纯函数 / 不启服务器**：只碰临时库里的一个 SQLite 文件。
"""

import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from backend import database


class IndexTests(unittest.TestCase):
    """索引存在 + 关键查询用上了索引。"""

    @classmethod
    def setUpClass(cls):
        # 用独立临时库，不碰项目里的 medication.db。
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        database_patch = patch.object(
            database, "DB_PATH", Path(temporary.name) / "test.db"
        )
        database_patch.start()
        cls.addClassCleanup(database_patch.stop)
        database.init_db()

    def indexes_of(self, table: str) -> set[str]:
        conn = database.get_connection()
        try:
            rows = conn.execute(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = ?",
                (table,),
            ).fetchall()
            return {row["name"] for row in rows}
        finally:
            conn.close()

    def query_plan(self, sql: str, params: tuple = ()) -> str:
        """返回这条 SQL 的查询计划文本（拼成一行，便于断言）。"""
        conn = database.get_connection()
        try:
            rows = conn.execute(
                "EXPLAIN QUERY PLAN " + sql, params
            ).fetchall()
            return " | ".join(row["detail"] for row in rows)
        finally:
            conn.close()

    # ---------- 索引存在 ----------

    def test_medicines_plan_id_有索引(self):
        self.assertIn("idx_medicines_plan_id", self.indexes_of("medicines"))

    def test_records_plan_date_有索引(self):
        self.assertIn("idx_records_plan_date", self.indexes_of("records"))

    def test_records_scheduled_date_有索引(self):
        self.assertIn("idx_records_scheduled_date", self.indexes_of("records"))

    def test_plans_time_有索引(self):
        self.assertIn("idx_plans_time", self.indexes_of("plans"))

    # ---------- 查询用上了索引（不是全表扫描）----------

    def test_按plan_id查药物不扫全表(self):
        """`GET /plans/{id}` 的药物明细查询——同步里每条计划都要跑一次。"""
        plan = self.query_plan(
            "SELECT name FROM medicines WHERE plan_id = ?", (1,)
        )
        self.assertNotIn("SCAN medicines", plan)
        self.assertIn("idx_medicines_plan_id", plan)

    def test_按日期查记录不扫全表(self):
        """`/plans/today` 找当天的记录——记录攒久了，全表扫描最要命。"""
        plan = self.query_plan(
            "SELECT * FROM records WHERE scheduled_date = ?", ("2026-10-07",)
        )
        self.assertNotIn("SCAN records", plan)
        self.assertIn("idx_records_scheduled_date", plan)

    def test_按plan_id和日期查记录不扫全表(self):
        plan = self.query_plan(
            "SELECT * FROM records WHERE plan_id = ? AND scheduled_date = ?",
            (1, "2026-10-07"),
        )
        self.assertNotIn("SCAN records", plan)
        self.assertIn("idx_records_plan_date", plan)

    def test_按时间排计划不扫全表(self):
        """`GET /plans` 按 time 排序。

        ⚠️ **断言的是「有没有临时 B 树排序」，不是「文本里有没有 SCAN」**：
        SQLite 把索引扫描也写成 `SCAN plans USING INDEX idx_plans_time`——
        那个 SCAN 是顺着索引走的，不是全表。
        真正的全表扫描长这样：`SCAN plans` + `USE TEMP B-TREE FOR ORDER BY`
        （扫一遍再临时排序）。
        """
        plan = self.query_plan("SELECT * FROM plans ORDER BY time")
        self.assertNotIn("USE TEMP B-TREE FOR ORDER BY", plan)
        self.assertIn("idx_plans_time", plan)

    # ---------- 幂等 ----------

    def test_重复init_db不会报错也不会重复建索引(self):
        """init_db 在模块顶层跑，reload 与多 worker 都会重复调它。"""
        before = self.indexes_of("medicines")
        database.init_db()
        database.init_db()
        after = self.indexes_of("medicines")
        self.assertEqual(before, after)

    def test_索引建在老库上也成立(self):
        """老库（没有这些索引）跑一次 init_db 就该补上——不能只对新库有效。"""
        conn = database.get_connection()
        try:
            conn.execute("DROP INDEX IF EXISTS idx_medicines_plan_id")
            conn.commit()
        finally:
            conn.close()
        database.init_db()
        self.assertIn("idx_medicines_plan_id", self.indexes_of("medicines"))


class PragmasTests(unittest.TestCase):
    """连接级 PRAGMA：并发写入时的行为。"""

    @classmethod
    def setUpClass(cls):
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        database_patch = patch.object(
            database, "DB_PATH", Path(temporary.name) / "test.db"
        )
        database_patch.start()
        cls.addClassCleanup(database_patch.stop)
        database.init_db()

    def test_外键约束是开着的(self):
        """`records.plan_id` 的 ON DELETE SET NULL 依赖它——关了约束就是静默脏数据。"""
        conn = database.get_connection()
        try:
            value = conn.execute("PRAGMA foreign_keys").fetchone()[0]
        finally:
            conn.close()
        self.assertEqual(value, 1)

    def test_忙等超时不是零(self):
        """busy_timeout=0 意味着「锁着就立刻报错」。

        多设备同时写时这是必然发生的（SQLite 单写者），
        立刻报错 = 那一轮同步直接失败。必须给它时间排队。
        """
        conn = database.get_connection()
        try:
            value = conn.execute("PRAGMA busy_timeout").fetchone()[0]
        finally:
            conn.close()
        self.assertGreater(value, 0)


if __name__ == "__main__":
    unittest.main()
