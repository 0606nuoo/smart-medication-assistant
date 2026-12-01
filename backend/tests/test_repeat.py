"""重复规则的判定表——**与客户端 `RepeatRuleTest.kt` 是同一张表**。

客户端那份表在 `android/app/src/test/java/com/smartmedication/assistant/domain/RepeatRuleTest.kt`。
两边算得不一样，老人看到的界面就会和响的闹钟对不上：
界面说「今天不用吃药」，闹钟却响了；或者界面说「该吃了」，闹钟却没响。

⚠️ **改一边的判定就要改另一边**——这张表就是那边的对照物。

这里的日期固定在 **2026-10-07（周三，ISO 星期 3）**，与客户端那份表一致。

这些是 `doses_on` 的**纯函数**用例：不启服务器、不连数据库。
写路径（API 层）拒掉了那些造不出「无锚点」「间隔 < 1」「非法日期」的规则，
但库里可能撞上外部改库的坏数据——那些兜底分支走不到也得测。
"""

import tempfile
import unittest
from datetime import date
from pathlib import Path
from unittest.mock import patch

from backend import database


class DosesOnTests(unittest.TestCase):
    """`backend.main::doses_on` 的判定表。"""

    @classmethod
    def setUpClass(cls):
        # 用独立临时库，不碰项目里的 medication.db。
        # 必须在 import backend.main **之前**打补丁：
        # main.py 在模块顶层就调用 init_db()，晚一步库就建到正式路径上了。
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        database_patch = patch.object(
            database, "DB_PATH", Path(temporary.name) / "test.db"
        )
        database_patch.start()
        cls.addClassCleanup(database_patch.stop)

        from backend import main

        cls.main = main

    def day(self, text: str) -> date:
        return date.fromisoformat(text)

    def daily(self):
        return self.main.RepeatRule()

    def weekly(self, *days: int):
        return self.main.RepeatRule(type="weekly", days_of_week=tuple(days))

    def interval(self, days: int, anchor: date | None):
        return self.main.RepeatRule(
            type="interval",
            interval_days=days,
            start_date=anchor,
        )

    # ---------- 每天 ----------

    def test_每天都吃(self):
        for text in ("2026-10-05", "2026-10-07", "2026-10-09"):
            self.assertTrue(self.main.doses_on(self.daily(), self.day(text)))

    # ---------- 每周 ----------

    def test_每周一三五_周三该吃(self):
        self.assertTrue(self.main.doses_on(self.weekly(1, 3, 5), self.day("2026-10-07")))

    def test_只选周一_周三不吃(self):
        self.assertFalse(self.main.doses_on(self.weekly(1), self.day("2026-10-07")))

    def test_只选周四_换到周四就该吃(self):
        self.assertTrue(self.main.doses_on(self.weekly(4), self.day("2026-10-08")))
        self.assertFalse(self.main.doses_on(self.weekly(4), self.day("2026-10-07")))

    def test_星期用的是_ISO_编号_周日是_7_不是_0(self):
        # 2026-10-11 是周日（ISO 7）。用 0 当周日会永远判错。
        self.assertTrue(self.main.doses_on(self.weekly(7), self.day("2026-10-11")))
        self.assertFalse(self.main.doses_on(self.weekly(7), self.day("2026-10-07")))

    # ---------- 每 N 天 ----------

    def test_每_2_天一次_锚点当天就是服药日(self):
        rule = self.interval(2, self.day("2026-10-05"))
        self.assertTrue(self.main.doses_on(rule, self.day("2026-10-05")))

    def test_每_2_天一次_相位对得上的日子才吃(self):
        rule = self.interval(2, self.day("2026-10-05"))
        self.assertTrue(self.main.doses_on(rule, self.day("2026-10-07")))
        self.assertTrue(self.main.doses_on(rule, self.day("2026-10-09")))

    def test_每_2_天一次_差一天不是服药日(self):
        rule = self.interval(2, self.day("2026-10-05"))
        self.assertFalse(self.main.doses_on(rule, self.day("2026-10-06")))
        self.assertFalse(self.main.doses_on(rule, self.day("2026-10-08")))

    def test_锚点之前不是服药日(self):
        rule = self.interval(2, self.day("2026-10-05"))
        self.assertFalse(self.main.doses_on(rule, self.day("2026-10-04")))

    # ---------- 起止日期 ----------

    def test_还没到开始日就不吃(self):
        rule = self.main.RepeatRule(start_date=self.day("2026-10-08"))
        self.assertFalse(self.main.doses_on(rule, self.day("2026-10-07")))
        self.assertTrue(self.main.doses_on(rule, self.day("2026-10-08")))

    def test_结束日当天还是要吃(self):
        rule = self.main.RepeatRule(
            start_date=self.day("2026-10-01"),
            end_date=self.day("2026-10-07"),
        )
        self.assertTrue(self.main.doses_on(rule, self.day("2026-10-07")))

    def test_过了结束日就不吃_计划自动过期(self):
        rule = self.main.RepeatRule(end_date=self.day("2026-10-06"))
        self.assertFalse(self.main.doses_on(rule, self.day("2026-10-07")))

    # ---------- 兜底分支（写路径造不出，只能直接喂） ----------

    def test_间隔没有锚点时兜底为每天都吃(self):
        rule = self.interval(3, None)
        for text in ("2026-10-05", "2026-10-06", "2026-10-07"):
            self.assertTrue(self.main.doses_on(rule, self.day(text)))

    def test_间隔小于_1_不抛异常_按_1_处理(self):
        # 取模的除数是 0 会炸成 ZeroDivisionError → 500。库里撞上坏数据也不能崩。
        rule = self.interval(0, self.day("2026-10-05"))
        for text in ("2026-10-05", "2026-10-06", "2026-10-07"):
            self.assertTrue(self.main.doses_on(rule, self.day(text)))

    def test_非法日期当作没有边界_宁可多提醒也不要漏(self):
        # 与客户端 `parseIsoDate` 同一套兜底：解析不了 = 没有边界。
        self.assertIsNone(self.main.parse_iso_date("2026-13-01"))
        self.assertIsNone(self.main.parse_iso_date("2026/10/01"))

        rule = self.main.RepeatRule.from_row({
            "repeat_type": "daily",
            "repeat_days": "",
            "repeat_interval_days": 1,
            "repeat_start_date": "2026/10/01",
            "repeat_end_date": "2026-13-01",
        })
        self.assertTrue(self.main.doses_on(rule, self.day("2026-10-07")))


class RepeatInTests(unittest.TestCase):
    """写路径的归一化：规则落库前就是**唯一形态**。

    不归一化的话，「唯一形态」只由客户端保证——第三个客户端（或哪天客户端
    漏了归一化）就能把 `daily + interval_days=5` 存进库里，
    与契约文档「其它类型恒为 1」矛盾。
    """

    @classmethod
    def setUpClass(cls):
        temporary = tempfile.TemporaryDirectory()
        cls.addClassCleanup(temporary.cleanup)
        database_patch = patch.object(
            database, "DB_PATH", Path(temporary.name) / "test.db"
        )
        database_patch.start()
        cls.addClassCleanup(database_patch.stop)

        from backend import main

        cls.main = main

    def test_每天的间隔天数恒为_1(self):
        rule = self.main.RepeatIn(type="daily", interval_days=5)
        self.assertEqual(1, rule.interval_days)

    def test_每周的间隔天数恒为_1(self):
        rule = self.main.RepeatIn(type="weekly", days_of_week=[1, 3], interval_days=7)
        self.assertEqual(1, rule.interval_days)

    def test_每天与每_N_天的星期恒为空(self):
        self.assertEqual([], self.main.RepeatIn(type="daily", days_of_week=[1, 3]).days_of_week)
        self.assertEqual(
            [],
            self.main.RepeatIn(
                type="interval",
                interval_days=3,
                start_date="2026-10-05",
                days_of_week=[1, 3],
            ).days_of_week,
        )

    def test_星期去重并按升序(self):
        rule = self.main.RepeatIn(type="weekly", days_of_week=[3, 1, 3])
        self.assertEqual([1, 3], rule.days_of_week)

    def test_星期越界仍然拒掉(self):
        # 归一化不能把**非法**数据洗成合法：越界的星期会让规则永远不命中。
        with self.assertRaises(ValueError):
            self.main.RepeatIn(type="weekly", days_of_week=[8])
