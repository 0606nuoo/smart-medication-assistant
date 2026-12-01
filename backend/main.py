from fastapi import FastAPI, HTTPException, Request
from pydantic import BaseModel, Field, ValidationError, model_validator
from starlette.concurrency import run_in_threadpool
from starlette.datastructures import UploadFile
from starlette.exceptions import HTTPException as StarletteHTTPException
from starlette.formparsers import MultiPartException
from dataclasses import dataclass
from typing import List, Literal, Optional, Tuple
from backend.database import get_connection, init_db
from datetime import date, datetime, timedelta
from ai.compare import compare
from ai.errors import AiRequestError, AiResponseError, AiUnavailableError
from ai.recognizer import get_recognizer
from ai.schemas import PlanMedicine, PlanSnapshot
import logging
import os
import sqlite3
import time


# 日志级别从环境变量读，默认 INFO。设成 WARNING 可以只留告警。
# **日志里只许出现"发生了什么"，不许出现"计划里有什么"**——
# 计划内容、识别结果、图片字节都是健康数据，见 backend/README.md 的「绝不做的事」。
_LOG_LEVEL_NAME = os.environ.get("SMA_LOG_LEVEL", "INFO").upper()
logging.basicConfig(
    level=getattr(logging, _LOG_LEVEL_NAME, logging.INFO),
    format="%(asctime)s %(levelname)s %(name)s %(message)s",
)
logger = logging.getLogger("sma.api")


app = FastAPI(title="Smart Medication Assistant API")
init_db()


@app.middleware("http")
async def log_request(request: Request, call_next):
    """每个请求记一行：方法、路由模板、状态码、耗时。

    记的是**路由模板**（`/plans/{plan_id}`）而不是实际路径——
    计划编号算不得什么，但模板里根本没有编号，少一个泄漏点少一个。

    **不记请求体**。请求体里有计划名、药名、AI 的快照。
    """
    started = time.perf_counter()
    try:
        response = await call_next(request)
    except Exception as exc:
        elapsed_ms = (time.perf_counter() - started) * 1000
        # 只记异常**类型**，不记消息——异常消息里可能带着模型返回的内容。
        logger.warning(
            "%s %s -> 异常 %s (%.0fms)",
            request.method,
            _route_template(request),
            type(exc).__name__,
            elapsed_ms,
        )
        raise
    elapsed_ms = (time.perf_counter() - started) * 1000
    logger.info(
        "%s %s -> %s (%.0fms)",
        request.method,
        _route_template(request),
        response.status_code,
        elapsed_ms,
    )
    return response


def _route_template(request: Request) -> str:
    """取匹配到的路由模板；没匹配上（404）就退回原始路径。"""
    route = request.scope.get("route")
    return getattr(route, "path", None) or request.url.path


# multipart 解析的上限。Starlette 的 request.form() 默认只有 1MB，手机照片必超，
# 而 FastAPI 的 File()/Form() 参数走的就是这个默认值，改不动——所以这里自己定上限。
MAX_REQUEST_BYTES = 2_000_000
# 照片本身的上限：超过这个大小直接回业务失败「图片太大，请重新拍照」。
MAX_IMAGE_BYTES = 1_572_864
# 一次核对最多带几张参考照片（当前照片之外）。
MAX_REFERENCE_IMAGES = 10
# 核对请求的总大小上限：多张照片一起来，比单图请求大得多。
MAX_VERIFY_REQUEST_BYTES = 32_000_000

# 业务失败的机器可读类别。
# ⚠️ **药名对不上要给客户端一个信号**：那次的出路是「重新拍照」，
# 而网络错误的出路是「重试」（拿同一张照片重传）。
# 只给一句中文的话，客户端分不出两者，就会给错按钮 ——
# 对着同一张错照片重传一万次，永远过不了。
ERROR_CODE_NAME_MISMATCH = "drug_name_mismatch"


class MedicineCreate(BaseModel):
    name: str
    count: int
    note: str = ""
    # 外观描述（可选，可为空字符串）。散装药片读不出药名，只能靠它人工标注的外观对上。
    appearance: str = ""


class RepeatIn(BaseModel):
    """一条计划的重复规则。

    三种类型：
    - `daily`：每天都吃。
    - `weekly`：每周指定的那几天（`days_of_week` 多选，ISO 编号 1=周一 … 7=周日）。
    - `interval`：每 N 天吃一次（`interval_days >= 2`，`start_date` 是锚点，必填）。

    校验放在这一层，不让非法值进库：`interval_days = 0` 会在取模时抛
    `ZeroDivisionError` → 500，星期越界会让「今天要不要吃」永远判错。
    """

    type: Literal["daily", "weekly", "interval"] = "daily"
    # 星期几，ISO 编号 1=周一 … 7=周日。**顺序无关**——读回来按升序去重。
    days_of_week: List[int] = Field(default_factory=list)
    # 每 N 天一次。1 表示「每天」，对 daily/weekly 没有意义，只作占位。
    interval_days: int = Field(default=1, ge=1)
    # 生效区间，YYYY-MM-DD。None = 没有上下限。
    start_date: Optional[str] = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}$")
    end_date: Optional[str] = Field(default=None, pattern=r"^\d{4}-\d{2}-\d{2}$")

    @model_validator(mode="after")
    def _check_repeat(self):
        # 星期越界（0 或 8）会让「今天要不要吃」永远判错，直接拒掉。
        for day in self.days_of_week:
            if not 1 <= day <= 7:
                raise ValueError("days_of_week 只能是 1..7（1=周一，7=周日）")

        if self.type == "weekly" and not self.days_of_week:
            raise ValueError("weekly 必须至少选择一个星期")

        if self.type == "interval":
            if self.interval_days < 2:
                raise ValueError("interval 的 interval_days 必须 >= 2")
            # 没有锚点就不知道相位，只能「宁可多提醒也不要漏」——但那等于退化成每天，
            # 与调用方的意图不符，所以这里拒掉，让调用方明确给出锚点。
            if not self.start_date:
                raise ValueError("interval 必须给出 start_date 作为锚点")

        # 日期不仅要格式对，还得是真实存在的日期（2026-02-30 不是日期）。
        for value in (self.start_date, self.end_date):
            if value is not None:
                try:
                    date.fromisoformat(value)
                except ValueError:
                    raise ValueError("start_date / end_date 必须是真实的日期")

        if self.start_date and self.end_date and self.end_date < self.start_date:
            raise ValueError("end_date 不能早于 start_date")

        # 星期去重并按升序——「周一三五」和「三五周一」是同一条规则，
        # 存成两种写法会让对账永远判成「远端漂移」。
        self.days_of_week = sorted(set(self.days_of_week))

        # 归一化：规则落库前就是**唯一形态**——与客户端 `RepeatRule.normalized()`
        # 同一套（daily/weekly 的 interval_days 恒为 1、daily/interval 的
        # days_of_week 恒空）。
        # 不归一化的话，「唯一形态」只由客户端保证：第三个客户端（或哪天客户端
        # 漏了归一化）就能把 `daily + interval_days=5` 存进库里，
        # 与契约文档「其它类型恒为 1」矛盾。
        if self.type in ("daily", "weekly"):
            self.interval_days = 1
        if self.type in ("daily", "interval"):
            self.days_of_week = []
        return self


class PlanCreate(BaseModel):
    title: str
    # 服药时刻，**必须补零**的 `HH:MM`。
    #
    # 后端挑「下一顿」用的是字符串比较（`row["time"] >= current_time`），
    # 所以 `"9:00"` 会排在 `"10:00"` 后面——挑错。客户端一律过 TimeFormat 补零，
    # 这里再兜一道：非法格式直接 422，不让它进库。
    time: str = Field(pattern=r"^([01]\d|2[0-3]):[0-5]\d$")
    medicines: List[MedicineCreate]
    # 重复规则。不传就是「每天都吃」——老客户端没有这个字段，语义不变。
    # PUT 复用本模型，所以修改计划也能整体改重复规则。
    repeat: RepeatIn = Field(default_factory=RepeatIn)


class PlanUpdate(PlanCreate):
    """`PUT /plans/{id}` 的请求体。

    ⚠️ **多设备护栏**：`base_version` 是客户端**看到**的那个版本号。
    给了它而服务端已经不是那个版本 → 业务失败
    （`error_code = "version_conflict"`），**不覆盖**。

    不给 → 与老客户端完全一样（最后写入者赢）。老客户端不懂这个字段，
    它们的行为一个字都不变。
    """

    base_version: Optional[int] = None


class ConfirmRecord(BaseModel):
    plan_id: int
    # 本次服药是否经过拍照核对。**默认 False**——
    # 老客户端不传就是没核对过，诚实记录，不猜。
    verified: bool = False


class SnoozeRecord(BaseModel):
    plan_id: int
    delay_minutes: int = Field(default=10, gt=0)


class PlanMedicineIn(BaseModel):
    """客户端传来的计划快照里的一味药。"""

    name: str
    count: int = 1
    appearance: str = ""


class PlanJsonIn(BaseModel):
    """客户端随照片一起发来的服药计划快照（plan_json 字段）。"""

    title: str = ""
    time: str = ""
    medicines: List[PlanMedicineIn]


@dataclass(frozen=True)
class RepeatRule:
    """一条计划的重复规则（日期已经是 `date` 对象）。

    判定「某天要不要吃」只有 `doses_on` 这一个入口——
    客户端照同一套语义实现，两边必须逐条一致。
    """

    type: str = "daily"
    days_of_week: Tuple[int, ...] = ()
    interval_days: int = 1
    # None = 没有上下限。
    start_date: Optional[date] = None
    end_date: Optional[date] = None

    @classmethod
    def from_row(cls, row) -> "RepeatRule":
        return cls(
            type=row["repeat_type"] or "daily",
            days_of_week=tuple(parse_days(row["repeat_days"])),
            interval_days=row["repeat_interval_days"] or 1,
            start_date=parse_iso_date(row["repeat_start_date"]),
            end_date=parse_iso_date(row["repeat_end_date"]),
        )


def parse_iso_date(value):
    """把 `YYYY-MM-DD` 解析成 date；空串或非法值返回 None（当作没有边界）。

    库里的值都是写路径校验过的，解析失败只可能是外部改库——
    那就当作没有边界：**宁可多提醒也不要漏**。
    """
    if not value:
        return None
    try:
        return date.fromisoformat(value)
    except ValueError:
        return None


def parse_days(value):
    """把逗号分隔的星期串解成整数列表；空串返回空列表。"""
    days = []
    for part in (value or "").split(","):
        part = part.strip()
        if not part:
            continue
        try:
            days.append(int(part))
        except ValueError:
            continue
    return days


def doses_on(rule: RepeatRule, day: date) -> bool:
    """这一天这条计划要不要吃。

    - 过了 `end_date` 就恒为 False（计划自动过期）。
    - `weekly` 用 ISO 星期编号（1=周一 … 7=周日），跟 `date.isoweekday()` 一致。
    - `interval` 按锚点算相位：`(day - start_date).days % interval_days == 0`。
    - `interval` 没有锚点时兜底为 True——宁可多提醒也不要漏。
    """
    if rule.start_date is not None and day < rule.start_date:
        return False
    if rule.end_date is not None and day > rule.end_date:
        return False
    if rule.type == "weekly":
        return day.isoweekday() in rule.days_of_week
    if rule.type == "interval":
        if rule.start_date is None:
            return True
        # 取模的除数兜底为 1：0 会在库里撞上坏数据，不能让它变成 500。
        interval = rule.interval_days if rule.interval_days >= 1 else 1
        return (day - rule.start_date).days % interval == 0
    return True


def repeat_columns(repeat: RepeatIn):
    """把重复规则摊成 plans 表的 5 列。空串 = 没有上下限。"""
    return (
        repeat.type,
        ",".join(str(day) for day in repeat.days_of_week),
        repeat.interval_days,
        repeat.start_date or "",
        repeat.end_date or "",
    )


def repeat_payload(row) -> dict:
    """计划行里的重复规则，转成响应里的 `repeat` 对象（永远存在）。"""
    rule = RepeatRule.from_row(row)
    return {
        "type": rule.type,
        "days_of_week": list(rule.days_of_week),
        "interval_days": rule.interval_days,
        "start_date": rule.start_date.isoformat() if rule.start_date else None,
        "end_date": rule.end_date.isoformat() if rule.end_date else None,
    }


def plan_version_fields(row):
    """计划响应里的版本信息。

    - `version`：每次修改 +1，客户端拿它做**乐观并发**（多设备护栏）。
    - `updated_at`：最后修改时刻（UTC ISO-8601），给人和排查用。

    ⚠️ **只是护栏，不是覆盖语义**：后端**不会**用版本号去覆盖内容
    （那是服务端 LWW，会静默丢掉老人的编辑）。
    """
    return {
        "version": row["version"] if "version" in row.keys() else 1,
        "updated_at": row["updated_at"] if "updated_at" in row.keys() else "",
    }


def now_iso():
    """当前时刻（UTC ISO-8601）。"""
    return datetime.now().isoformat()


def business_failure(message, error_code=None, data=None):
    """业务失败的统一响应体。HTTP 仍是 200，与现有接口保持一致。

    [error_code] 可选：给客户端一个**机器可读**的失败类别。
    页面要按失败原因给不同的出路时用 —— 比如「药名对不上」要给
    「重新拍照」，而网络错误要给「重试」（同一张照片重传）。
    只给一句中文的话，客户端分不出这两者，
    就会给错按钮（对着同一张错照片重传一万次）。

    ⚠️ **没给就不出现这个字段**（不是给 null）：
    契约里多一个恒为 null 的字段没意义，还会让客户端到处判空。
    """
    body = {
        "success": False,
        "message": message,
        "data": data,
    }
    if error_code is not None:
        body["error_code"] = error_code
    return body


def load_plan_snapshot(plan_id):
    """从库里读一个计划作为比对基准；查不到返回 None（不算错误）。"""
    conn = get_connection()

    try:
        plan = conn.execute(
            "SELECT title, time FROM plans WHERE plan_id = ?",
            (plan_id,),
        ).fetchone()
        if plan is None:
            return None
        rows = conn.execute(
            """
            SELECT name, count, appearance
            FROM medicines
            WHERE plan_id = ?
            ORDER BY medicine_id
            """,
            (plan_id,),
        ).fetchall()
    finally:
        conn.close()

    return PlanSnapshot(
        title=plan["title"],
        time=plan["time"],
        medicines=tuple(
            PlanMedicine(
                name=row["name"],
                count=row["count"],
                appearance=row["appearance"] or "",
            )
            for row in rows
        ),
    )


def get_confirmed_record(conn, plan_id, scheduled_date):
    # completed 和 delayed 都表示已服药，不能再次确认或设置稍后提醒。
    return conn.execute(
        """
        SELECT status, confirm_time
        FROM records
        WHERE plan_id = ? AND scheduled_date = ?
          AND status IN ('completed', 'delayed')
        ORDER BY record_id DESC
        LIMIT 1
        """,
        (plan_id, scheduled_date),
    ).fetchone()


@app.get("/plans/today")
def get_today_plans():
    now = datetime.now()
    today = now.strftime("%Y-%m-%d")
    current_time = now.strftime("%H:%M")
    # 重复规则按「哪一天」判定，用 date 对象比字符串可靠。
    today_date = now.date()
    conn = get_connection()

    try:
        # ⚠️ **三次查询必须在同一个读事务里**。
        # 计划、当天的记录、下一顿的药物明细——三样东西来自三个不同时刻的话，
        # 并发写入可能插在中间：计划刚被改成「已完成」，状态却还是旧的 pending。
        # 那个漂移会让客户端对账判成「远端变了」→ 多推一次 PUT。
        #
        # `BEGIN DEFERRED` 不立刻拿写锁，只是开一个读快照；
        # 读事务在 commit/rollback 时结束。
        conn.execute("BEGIN DEFERRED")

        # 带上重复规则列，今天不该吃的计划在这里就被滤掉。
        plan_rows = conn.execute(
            """
            SELECT plan_id, title, time, repeat_type, repeat_days,
                   repeat_interval_days, repeat_start_date, repeat_end_date
            FROM plans
            ORDER BY time, plan_id
            """
        ).fetchall()

        record_rows = conn.execute(
            """
            SELECT plan_id, status
            FROM records
            WHERE scheduled_date = ?
            ORDER BY record_id
            """,
            (today,),
        ).fetchall()

        # 同一计划当天有多条记录时，后写入的记录覆盖之前的状态。
        statuses = {row["plan_id"]: row["status"] for row in record_rows}
        plans = []
        unfinished_plans = []

        for row in plan_rows:
            # 今天不该吃的计划（周几没选上 / 还没到起始日 / 已经过期）整条不算。
            # `plans[]`、`unfinished_plans`、`next_plan` 必须用同一份过滤后的列表——
            # 否则 next_plan 会挑到一个非服药日的计划（「今天不用吃药，但界面说下一顿是它」）。
            if not doses_on(RepeatRule.from_row(row), today_date):
                continue
            status = statuses.get(row["plan_id"], "pending")
            plans.append({
                "plan_id": row["plan_id"],
                "time": row["time"],
                "status": status,
            })
            # delayed 在接口文档中表示已延迟完成，不再列入待完成计划。
            if status not in ("completed", "delayed"):
                unfinished_plans.append(row)

        next_row = None
        for row in unfinished_plans:
            if row["time"] >= current_time:
                next_row = row
                break

        # 如果今天已没有即将到点的计划，回选最早尚未完成的计划。
        if next_row is None and unfinished_plans:
            next_row = unfinished_plans[0]

        next_plan = None
        if next_row is not None:
            medicine_rows = conn.execute(
                """
                SELECT medicine_id, name, count
                FROM medicines
                WHERE plan_id = ?
                ORDER BY medicine_id
                """,
                (next_row["plan_id"],),
            ).fetchall()

            next_plan = {
                "plan_id": next_row["plan_id"],
                "title": next_row["title"],
                "time": next_row["time"],
                "medicines": [dict(row) for row in medicine_rows],
                "status": statuses.get(next_row["plan_id"], "pending"),
                "repeat": repeat_payload(next_row),
            }
    except sqlite3.Error:
        return business_failure("获取失败")
    finally:
        # 读事务在这里结束。`conn.close()` 对未提交的事务会回滚——
        # 读事务回滚没有副作用，但显式 commit 更清楚（也避免 SQLite 版本差异）。
        try:
            conn.commit()
        except sqlite3.Error:
            pass
        conn.close()

    return {
        "success": True,
        "message": "获取成功",
        "data": {
            "date": today,
            "next_plan": next_plan,
            "plans": plans,
        }
    }


@app.get("/plans")
def get_plans(include: str | None = None):
    """`GET /plans` —— 计划列表。

    `include=medicines` 时**顺带把药物明细带回来**（杀掉客户端的 N+1：
    以前是「列表 + 每条计划一次详情」，5 台设备 × 10 条计划 = 65 次请求/轮）。

    ⚠️ **不带参数 = 与老契约逐字段一致**（连 `medicines` 键都没有）：
    老客户端不传这个参数，它不该收到不认识的东西。
    """
    conn = get_connection()

    try:
        if include == "medicines":
            # 一条 LEFT JOIN 取全部计划的药物——**不是**每条计划查一次：
            # 那样只是把 N+1 从客户端搬到服务端。
            rows = conn.execute(
                """
                SELECT p.plan_id, p.title, p.time, p.repeat_type, p.repeat_days,
                       p.repeat_interval_days, p.repeat_start_date,
                       p.repeat_end_date, p.version, p.updated_at,
                       m.medicine_id AS medicine_id,
                       m.name AS medicine_name,
                       m.count AS medicine_count,
                       m.note AS medicine_note,
                       m.appearance AS medicine_appearance
                FROM plans p
                LEFT JOIN medicines m ON m.plan_id = p.plan_id
                ORDER BY p.time, p.plan_id, m.medicine_id
                """
            ).fetchall()

            plans = []
            for row in rows:
                # 同一条计划的多行（每味药一行）合成一项。
                if not plans or plans[-1]["plan_id"] != row["plan_id"]:
                    plans.append({
                        "plan_id": row["plan_id"],
                        "title": row["title"],
                        "time": row["time"],
                        # 重复规则必须出现在列表里：客户端的远端快照是列表 + 详情
                        # 合并出来的，详情可能取不到（404）。只有详情上有的话，
                        # 客户端拿到的就是空的。
                        "repeat": repeat_payload(row),
                        **plan_version_fields(row),
                        "medicines": [],
                    })
                if row["medicine_id"] is not None:
                    plans[-1]["medicines"].append({
                        "medicine_id": row["medicine_id"],
                        "name": row["medicine_name"],
                        "count": row["medicine_count"],
                        "note": row["medicine_note"],
                        "appearance": row["medicine_appearance"],
                    })
        else:
            rows = conn.execute(
                """
                SELECT plan_id, title, time, repeat_type, repeat_days,
                       repeat_interval_days, repeat_start_date, repeat_end_date,
                       version, updated_at
                FROM plans
                ORDER BY time
                """
            ).fetchall()

            plans = [
                {
                    "plan_id": row["plan_id"],
                    "title": row["title"],
                    "time": row["time"],
                    "repeat": repeat_payload(row),
                    # 版本号：客户端用它做乐观并发（多设备护栏）。
                    **plan_version_fields(row),
                }
                for row in rows
            ]
    except sqlite3.Error:
        return business_failure("获取失败")
    finally:
        conn.close()

    return {
        "success": True,
        "message": "获取成功",
        "data": plans
    }


@app.get("/plans/{plan_id}")
def get_plan(plan_id: int):
    conn = get_connection()

    try:
        plan = conn.execute(
            """
            SELECT plan_id, title, time, repeat_type, repeat_days,
                   repeat_interval_days, repeat_start_date, repeat_end_date,
                   version, updated_at
            FROM plans WHERE plan_id = ?
            """,
            (plan_id,),
        ).fetchone()
        if plan is None:
            return {
                "success": False,
                "message": "服药计划不存在",
                "data": None,
            }

        medicines = conn.execute(
            """
            SELECT medicine_id, name, count, note, appearance
            FROM medicines
            WHERE plan_id = ?
            ORDER BY medicine_id
            """,
            (plan_id,),
        ).fetchall()
    except sqlite3.Error:
        return business_failure("获取失败")
    finally:
        conn.close()

    return {
        "success": True,
        "message": "获取成功",
        "data": {
            "plan_id": plan["plan_id"],
            "title": plan["title"],
            "time": plan["time"],
            "medicines": [dict(row) for row in medicines],
            "repeat": repeat_payload(plan),
            **plan_version_fields(plan),
        },
    }


@app.post("/plans")
def create_plan(plan: PlanCreate):
    conn = get_connection()

    try:
        cursor = conn.execute(
            """
            INSERT INTO plans (
                title, time, repeat_type, repeat_days, repeat_interval_days,
                repeat_start_date, repeat_end_date, version, updated_at
            )
            VALUES (?, ?, ?, ?, ?, ?, ?, 1, ?)
            """,
            (plan.title, plan.time) + repeat_columns(plan.repeat) + (now_iso(),),
        )

        plan_id = cursor.lastrowid

        for medicine in plan.medicines:
            conn.execute(
                """
                INSERT INTO medicines (
                    plan_id,
                    name,
                    count,
                    note,
                    appearance
                )
                VALUES (?, ?, ?, ?, ?)
                """,
                (
                    plan_id,
                    medicine.name,
                    medicine.count,
                    medicine.note,
                    medicine.appearance,
                ),
            )

        conn.commit()
    except sqlite3.Error:
        conn.rollback()
        return business_failure("服药计划创建失败")
    finally:
        conn.close()

    return {
        "success": True,
        "message": "服药计划创建成功",
        "data": {
            "plan_id": plan_id,
            "version": 1,
        }
    }


@app.put("/plans/{plan_id}")
def update_plan(plan_id: int, plan: PlanUpdate):
    conn = get_connection()

    try:
        # 计划字段和药物列表一起提交，任何一步失败都回滚。
        conn.execute("BEGIN IMMEDIATE")

        # ⚠️ **乐观并发护栏**：客户端说它看到的是第 N 版，
        # 而库里已经是第 M 版（M > N）→ 别的设备在这中间改过。
        # 这时**不覆盖**：把当前的版本号告诉客户端，让它自己决定。
        # 不给 base_version → 与老客户端完全一样（最后写入者赢）。
        if plan.base_version is not None:
            current = conn.execute(
                "SELECT version, updated_at FROM plans WHERE plan_id = ?",
                (plan_id,),
            ).fetchone()
            if current is None:
                return {
                    "success": False,
                    "message": "服药计划不存在",
                    "data": None,
                }
            if current["version"] != plan.base_version:
                conn.rollback()
                return business_failure(
                    "计划已在其他设备上修改",
                    error_code="version_conflict",
                    data={
                        "version": current["version"],
                        "updated_at": current["updated_at"],
                    },
                )

        cursor = conn.execute(
            """
            UPDATE plans
            SET title = ?, time = ?, repeat_type = ?, repeat_days = ?,
                repeat_interval_days = ?, repeat_start_date = ?, repeat_end_date = ?,
                version = version + 1, updated_at = ?
            WHERE plan_id = ?
            """,
            (plan.title, plan.time) + repeat_columns(plan.repeat)
            + (now_iso(), plan_id),
        )
        if cursor.rowcount == 0:
            return {
                "success": False,
                "message": "服药计划不存在",
                "data": None,
            }

        conn.execute("DELETE FROM medicines WHERE plan_id = ?", (plan_id,))
        for medicine in plan.medicines:
            conn.execute(
                """
                INSERT INTO medicines (plan_id, name, count, note, appearance)
                VALUES (?, ?, ?, ?, ?)
                """,
                (plan_id, medicine.name, medicine.count, medicine.note,
                 medicine.appearance),
            )
        # records 不参与修改，保留原计划时间和实际确认时间。
        conn.commit()
    except sqlite3.Error:
        conn.rollback()
        return {
            "success": False,
            "message": "服药计划修改失败",
            "data": None,
        }
    finally:
        conn.close()

    # 改完的版本号 = 原来的 +1。
    conn = get_connection()
    try:
        row = conn.execute(
            "SELECT version, updated_at FROM plans WHERE plan_id = ?",
            (plan_id,),
        ).fetchone()
    except sqlite3.Error:
        row = None
    finally:
        conn.close()

    return {
        "success": True,
        "message": "服药计划修改成功",
        "data": {
            "plan_id": plan_id,
            "version": row["version"] if row is not None else None,
            "updated_at": row["updated_at"] if row is not None else None,
        },
    }


@app.delete("/plans/{plan_id}")
def delete_plan(plan_id: int):
    conn = get_connection()

    try:
        conn.execute("BEGIN IMMEDIATE")
        # 删除计划时取消该计划的提醒，但保留记录的时间和服药状态。
        conn.execute(
            "UPDATE records SET next_reminder_time = NULL WHERE plan_id = ?",
            (plan_id,),
        )
        cursor = conn.execute("DELETE FROM plans WHERE plan_id = ?", (plan_id,))
        if cursor.rowcount == 0:
            return {
                "success": False,
                "message": "服药计划不存在",
                "data": None,
            }
        # 外键自动删除 medicines，并把 records.plan_id 置空以保留历史。
        conn.commit()
    except sqlite3.Error:
        conn.rollback()
        return {
            "success": False,
            "message": "服药计划删除失败",
            "data": None,
        }
    finally:
        conn.close()

    return {
        "success": True,
        "message": "服药计划删除成功",
        "data": {"plan_id": plan_id},
    }


@app.post("/records/confirm")
def confirm_record(record: ConfirmRecord):
    conn = get_connection()

    try:
        # 先取得写锁，再检查并写入，防止两个并发请求都插入完成记录。
        conn.execute("BEGIN IMMEDIATE")
        plan = conn.execute(
            "SELECT plan_id, title, time FROM plans WHERE plan_id = ?",
            (record.plan_id,),
        ).fetchone()

        if plan is None:
            return {
                "success": False,
                "message": "服药计划不存在",
                "data": None,
            }

        now = datetime.now()
        scheduled_date = now.strftime("%Y-%m-%d")
        confirmed = get_confirmed_record(conn, record.plan_id, scheduled_date)
        if confirmed is not None:
            return {
                "success": True,
                "message": "今天已经确认过服药",
                "data": {
                    "plan_id": record.plan_id,
                    "status": confirmed["status"],
                    "confirm_time": confirmed["confirm_time"],
                },
            }

        confirm_time = now.strftime("%Y-%m-%d %H:%M:%S")
        conn.execute(
            """
            INSERT INTO records (
                plan_id, scheduled_date, scheduled_time, confirm_time, status,
                plan_title, verified
            )
            VALUES (?, ?, ?, ?, ?, ?, ?)
            """,
            (record.plan_id, scheduled_date, plan["time"], confirm_time,
             "completed", plan["title"], 1 if record.verified else 0),
        )
        # 已经服药后取消当天保存的稍后提醒，不改动原有历史状态。
        conn.execute(
            """
            UPDATE records SET next_reminder_time = NULL
            WHERE plan_id = ? AND scheduled_date = ?
              AND next_reminder_time IS NOT NULL
            """,
            (record.plan_id, scheduled_date),
        )
        conn.commit()
    except sqlite3.Error:
        conn.rollback()
        return business_failure("记录服药失败")
    finally:
        conn.close()

    return {
        "success": True,
        "message": "已记录本次服药",
        "data": {
            "plan_id": record.plan_id,
            "status": "completed",
            "confirm_time": confirm_time
        }
    }


@app.post("/records/snooze")
def snooze_record(record: SnoozeRecord):
    conn = get_connection()

    try:
        # 和 confirm 使用相同的事务方式，避免提醒与确认并发时互相覆盖。
        conn.execute("BEGIN IMMEDIATE")
        plan = conn.execute(
            "SELECT plan_id, title, time FROM plans WHERE plan_id = ?",
            (record.plan_id,),
        ).fetchone()
        if plan is None:
            return {
                "success": False,
                "message": "服药计划不存在",
                "data": None,
            }

        now = datetime.now()
        scheduled_date = now.strftime("%Y-%m-%d")
        if get_confirmed_record(conn, record.plan_id, scheduled_date) is not None:
            return {
                "success": False,
                "message": "今天已经确认过服药，无需再次提醒",
                "data": None,
            }

        try:
            reminder = now + timedelta(minutes=record.delay_minutes)
        except OverflowError:
            return {
                "success": False,
                "message": "提醒延迟时间超出可支持范围",
                "data": None,
            }
        next_reminder_time = reminder.strftime("%Y-%m-%d %H:%M:%S")
        latest_record = conn.execute(
            """
            SELECT record_id FROM records
            WHERE plan_id = ? AND scheduled_date = ?
            ORDER BY record_id DESC
            LIMIT 1
            """,
            (record.plan_id, scheduled_date),
        ).fetchone()

        if latest_record is None:
            conn.execute(
                """
                INSERT INTO records (
                    plan_id, scheduled_date, scheduled_time,
                    status, next_reminder_time, plan_title
                )
                VALUES (?, ?, ?, 'pending', ?, ?)
                """,
                (record.plan_id, scheduled_date, plan["time"],
                 next_reminder_time, plan["title"]),
            )
        else:
            # 只更新提醒时间，保留 pending / unconfirmed 等未完成状态。
            conn.execute(
                "UPDATE records SET next_reminder_time = ? WHERE record_id = ?",
                (next_reminder_time, latest_record["record_id"]),
            )
        conn.commit()
    except sqlite3.Error:
        conn.rollback()
        return business_failure("设置稍后提醒失败")
    finally:
        conn.close()

    return {
        "success": True,
        "message": f"将在{record.delay_minutes}分钟后再次提醒",
        "data": {
            "plan_id": record.plan_id,
            "next_reminder_time": next_reminder_time,
        },
    }


@app.get("/records")
def get_records(since_record_id: int | None = None, limit: int | None = None):
    """`GET /records` —— 服药记录。

    可选查询参数：

    - `since_record_id`：只返回 `record_id` 比它大的记录（增量拉取）。
    - `limit`：本次最多返回多少条记录。

    ⚠️ **LIMIT 必须按 `record_id` 取，不能按日期取**：
    按日期排序再 LIMIT 会**跳过**中间的记录——游标一前进，
    那些记录就永远漏了（老人再也看不到那几天的记录）。

    每条记录都带 `record_id`：客户端拿它当增量游标。
    """
    conn = get_connection()

    try:
        sql = (
            "SELECT record_id, scheduled_date, scheduled_time, plan_title, "
            "status, verified FROM records"
        )
        params = []
        if since_record_id is not None:
            sql += " WHERE record_id > ?"
            params.append(since_record_id)
        # ⚠️ **按 record_id 排序**：增量拉取要的是"接着上次那批往后取"，
        # 日期排序会把新记录打散，游标就没法用了。
        sql += " ORDER BY record_id"
        if limit is not None:
            sql += " LIMIT ?"
            params.append(limit)
        rows = conn.execute(sql, params).fetchall()
    except sqlite3.Error:
        return business_failure("获取失败")
    finally:
        conn.close()

    # 输出仍然是「日期倒序，每天的记录按计划时间正序」（老契约不变）：
    # 先按 (时刻, id) 正序排，再按日期倒序排（排序是稳定的，
    # 所以同一日期内仍保持时刻正序）。
    rows = sorted(rows, key=lambda row: (row["scheduled_time"], row["record_id"]))
    rows = sorted(rows, key=lambda row: row["scheduled_date"], reverse=True)

    records = []
    for row in rows:
        if not records or records[-1]["date"] != row["scheduled_date"]:
            records.append({"date": row["scheduled_date"], "records": []})
        records[-1]["records"].append({
            "record_id": row["record_id"],
            "time": row["scheduled_time"],
            "title": row["plan_title"],
            "status": row["status"],
            "verified": bool(row["verified"]),
        })

    return {
        "success": True,
        "message": "获取成功",
        "data": records
    }


@app.post("/ai/identify")
async def ai_identify(request: Request):
    """识别一张药片照片（建计划时用）。

    识别只是**替用户省打字**：认出来的药名可能错，客户端必须允许用户改。
    必填的是**照片**，不是"AI 识别成功"——AI 挂了，用户手打药名照样能建计划。

    三个必须做对的点（和 /verify-image 一样）：
    1. 不用 FastAPI 的 File()/Form() 参数——Starlette 默认上限 1MB，
       手机照片必超，会拿到 HTTP 400 而不是中文提示；
    2. handler 必须是 async def，而阻塞的模型调用要用 run_in_threadpool 包住，
       否则同进程其它请求全排队；
    3. 日志里不许出现计划内容、识别结果、图片字节——那些是健康数据。
    """
    raw_length = request.headers.get("content-length")
    if raw_length is not None:
        try:
            content_length = int(raw_length)
        except ValueError:
            content_length = 0
        if content_length > MAX_REQUEST_BYTES:
            return business_failure("图片太大，请重新拍照")

    try:
        form = await request.form(
            max_files=2, max_fields=4, max_part_size=MAX_REQUEST_BYTES
        )
    except (AssertionError, RuntimeError, ValueError, MultiPartException,
            HTTPException, StarletteHTTPException):
        # Starlette 自己会把 multipart 解析错误包成 HTTPException(400) 抛出来。
        # **必须显式捕获 starlette 那个**：fastapi.HTTPException 是它的**子类**，
        # 捕获子类接不住父类——漏了就变成 HTTP 400 + {"detail":...}，
        # 客户端拿到的不是中文提示，而是一句老人看不懂的英文。
        return business_failure("图片解析失败，请重新拍照")

    image = form.get("image")
    if not isinstance(image, UploadFile):
        return business_failure("请重新拍照")
    try:
        image_bytes = await image.read()
    finally:
        # 不关就是资源泄漏（starlette 会抛 ResourceWarning: Unclosed file）。
        await image.close()
    if not image_bytes:
        return business_failure("请重新拍照")
    if len(image_bytes) > MAX_IMAGE_BYTES:
        return business_failure("图片太大，请重新拍照")

    try:
        # get_recognizer() 每次请求都调用一次，才能随时跟着环境变量切换实现。
        recognizer = get_recognizer()
        started = time.perf_counter()
        identified = await run_in_threadpool(recognizer.identify, image_bytes)
        logger.info("AI 识别完成 (%.0fms)", (time.perf_counter() - started) * 1000)
    except AiUnavailableError:
        # 只记异常类型，不记消息——异常消息里可能带着模型返回的内容。
        logger.warning("AI 识别未配置 (AiUnavailableError)")
        return business_failure("AI 识别服务未配置")
    except AiRequestError:
        logger.warning("AI 识别请求失败 (AiRequestError)")
        return business_failure("识别服务暂时不可用，请稍后重试")
    except AiResponseError:
        logger.warning("AI 识别结果解析失败 (AiResponseError)")
        return business_failure("识别结果无法解析，请重新拍照")

    return {
        "success": True,
        "message": "识别完成",
        "data": {
            "name": identified.name,
            "appearance": identified.appearance,
            "description": identified.description,
            "count": identified.count,
            "confidence": identified.confidence,
        },
    }


@app.post("/verify-image")
async def verify_image(request: Request):
    """上传本次照片与各味药的参考照片，核对是不是同一种药。

    multipart 的字段：
    - image：本次要吃的药（必填）；
    - reference_<i>：第 i 味药的参考照片（**part 名带下标**，与 plan_json.medicines[i]
      一一对应——靠 multipart 的先后顺序对应，客户端与后端一旦错位就比对错药）；
    - plan_json：计划快照（必填）。

    三个必须做对的点：
    1. **不用 FastAPI 的 File()/Form() 参数**。Starlette 的 request.form() 默认
       max_part_size 只有 1MB，而 File() 走的就是这个默认值、改不动，稍大的照片会拿到
       HTTP 400「Part exceeded maximum size of 1024KB」——那不是业务失败，前端拿不到
       中文提示。所以自己在 handler 里把上限调大，再自己判断图片大小。
    2. **handler 必须是 async def**（multipart 需要 await），而 async def 里的阻塞
       调用会卡死整个事件循环——模型调用要十几秒，同进程其它请求会全排队。所以模型
       调用（urllib）与 sqlite 读取都用 run_in_threadpool 包住，handler 只做 await 与
       结果组装。**一次模型调用**处理全部图片，不要每味药调一次。
    3. **日志里不许出现计划内容、识别结果、图片字节**——那些是健康数据。整个路由不
       打印 plan_json / detected / base64，异常也只记类型不记消息。
    """
    raw_length = request.headers.get("content-length")
    if raw_length is not None:
        try:
            content_length = int(raw_length)
        except ValueError:
            content_length = 0
        if content_length > MAX_VERIFY_REQUEST_BYTES:
            return business_failure("图片太大，请重新拍照")

    try:
        form = await request.form(
            max_files=1 + MAX_REFERENCE_IMAGES,
            max_fields=10,
            max_part_size=MAX_REQUEST_BYTES,
        )
    except (AssertionError, RuntimeError, ValueError, MultiPartException,
            HTTPException, StarletteHTTPException):
        # python-multipart 没装时会抛 AssertionError/RuntimeError；multipart 本身
        # 格式不对时 Starlette 会抛 HTTPException(400)。**必须显式捕获 starlette
        # 那个**：fastapi.HTTPException 是它的子类，捕获子类接不住父类——
        # 漏了就变成 HTTP 400 + {"detail":...}，客户端拿不到中文提示。
        return business_failure("图片解析失败，请重新拍照")

    image = form.get("image")
    raw_plan_json = form.get("plan_json")
    raw_plan_id = form.get("plan_id")

    if not isinstance(image, UploadFile):
        return business_failure("请重新拍照")
    try:
        image_bytes = await image.read()
    finally:
        await image.close()
    if not image_bytes:
        return business_failure("请重新拍照")
    if len(image_bytes) > MAX_IMAGE_BYTES:
        return business_failure("图片太大，请重新拍照")

    # 参考照片：part 名带下标 reference_<i>。
    references = {}
    for key, value in form.multi_items():
        if not key.startswith("reference_"):
            continue
        try:
            index = int(key[len("reference_"):])
        except ValueError:
            continue
        if not isinstance(value, UploadFile):
            continue
        try:
            data = await value.read()
        finally:
            await value.close()
        if not data:
            continue
        if len(data) > MAX_IMAGE_BYTES:
            return business_failure("图片太大，请重新拍照")
        references[index] = data

    plan = None
    plan_source = None

    # 比对基准：plan_json 优先，其次 plan_id 查库；查不到不报错。
    plan_json_text = raw_plan_json.strip() if isinstance(raw_plan_json, str) else ""
    if plan_json_text:
        try:
            parsed = PlanJsonIn.model_validate_json(plan_json_text)
        except ValidationError:
            return business_failure("计划信息格式不正确")
        plan = PlanSnapshot(
            title=parsed.title,
            time=parsed.time,
            medicines=tuple(
                PlanMedicine(
                    name=medicine.name,
                    count=medicine.count,
                    appearance=medicine.appearance,
                )
                for medicine in parsed.medicines
            ),
        )
        plan_source = "plan_json"
    else:
        plan_id_text = raw_plan_id.strip() if isinstance(raw_plan_id, str) else ""
        plan_id = 0
        if plan_id_text:
            try:
                plan_id = int(plan_id_text)
            except ValueError:
                plan_id = 0
        if plan_id > 0:
            # sqlite 读取也是阻塞调用，一样要挪到线程池里。
            plan = await run_in_threadpool(load_plan_snapshot, plan_id)
            if plan is not None:
                plan_source = "plan_id"

    if plan is None or not plan.medicines:
        return business_failure("没有可比对的服药计划")

    # 计划外的参考图（多传了）直接忽略；少传的那味药由 compare() 判为"无法核对"。
    ordered_references = [
        (index, references[index])
        for index in sorted(references)
        if 0 <= index < len(plan.medicines)
    ]

    try:
        recognizer = get_recognizer()
        started = time.perf_counter()
        judgement = await run_in_threadpool(
            recognizer.judge, image_bytes, ordered_references, plan
        )
        logger.info("AI 核对完成 (%.0fms)", (time.perf_counter() - started) * 1000)
    except AiUnavailableError:
        # 只记异常类型，不记消息——异常消息里可能带着模型返回的内容。
        logger.warning("AI 核对未配置 (AiUnavailableError)")
        return business_failure("AI 识别服务未配置")
    except AiRequestError:
        logger.warning("AI 核对请求失败 (AiRequestError)")
        return business_failure("识别服务暂时不可用，请稍后重试")
    except AiResponseError:
        logger.warning("AI 核对结果解析失败 (AiResponseError)")
        return business_failure("识别结果无法解析，请重新拍照")

    outcome = compare(plan, judgement)
    if outcome.fatal_error is not None:
        # 药名前提失败是硬错误：不是「说不准」，也不是数量差异。
        # ⚠️ **带上 error_code**：客户端要靠它区分「重新拍照」与「同图重试」——
        # 药名对不上重传同一张照片，永远过不了。
        return business_failure(outcome.fatal_error, error_code=ERROR_CODE_NAME_MISMATCH)

    return {
        "success": True,
        "message": "核对完成",
        "data": {
            "matched": outcome.matched,
            "detected": [
                {
                    "name": item.name,
                    "count": item.count,
                    "confidence": item.confidence,
                    "source": item.source,
                    "appearance": item.appearance,
                    "matched_name": item.matched_name,
                }
                for item in outcome.detected
            ],
            "differences": [
                {
                    "name": difference.name,
                    "expected": difference.expected,
                    "detected": difference.detected,
                    "reason": difference.reason,
                }
                for difference in outcome.differences
            ],
            "result_message": outcome.result_message,
            "needs_manual_confirmation": outcome.needs_manual_confirmation,
            "plan_source": plan_source,
        },
    }
