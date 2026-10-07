from fastapi import FastAPI
from pydantic import BaseModel, Field
from typing import List
from backend.database import get_connection, init_db
from datetime import datetime, timedelta
import sqlite3


app = FastAPI(title="Smart Medication Assistant API")
init_db()


class MedicineCreate(BaseModel):
    name: str
    count: int
    note: str = ""


class PlanCreate(BaseModel):
    title: str
    time: str
    medicines: List[MedicineCreate]


class ConfirmRecord(BaseModel):
    plan_id: int


class SnoozeRecord(BaseModel):
    plan_id: int
    delay_minutes: int = Field(default=10, gt=0)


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
    conn = get_connection()

    try:
        # 当前计划没有日期或星期字段，第一版把所有计划视为每天重复。
        plan_rows = conn.execute(
            """
            SELECT plan_id, title, time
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
            }
    finally:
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
def get_plans():
    conn = get_connection()

    rows = conn.execute(
        """
        SELECT plan_id, title, time
        FROM plans
        ORDER BY time
        """
    ).fetchall()

    plans = [
        {
            "plan_id": row["plan_id"],
            "title": row["title"],
            "time": row["time"],
        }
        for row in rows
    ]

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
            "SELECT plan_id, title, time FROM plans WHERE plan_id = ?",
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
            SELECT medicine_id, name, count, note
            FROM medicines
            WHERE plan_id = ?
            ORDER BY medicine_id
            """,
            (plan_id,),
        ).fetchall()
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
        },
    }


@app.post("/plans")
def create_plan(plan: PlanCreate):
    conn = get_connection()

    cursor = conn.execute(
        """
        INSERT INTO plans (title, time)
        VALUES (?, ?)
        """,
        (plan.title, plan.time),
    )

    plan_id = cursor.lastrowid

    for medicine in plan.medicines:
        conn.execute(
            """
            INSERT INTO medicines (
                plan_id,
                name,
                count,
                note
            )
            VALUES (?, ?, ?, ?)
            """,
            (
                plan_id,
                medicine.name,
                medicine.count,
                medicine.note,
            ),
        )

    conn.commit()
    conn.close()

    return {
        "success": True,
        "message": "服药计划创建成功",
        "data": {
            "plan_id": plan_id
        }
    }

@app.put("/plans/{plan_id}")
def update_plan(plan_id: int, plan: PlanCreate):
    conn = get_connection()

    try:
        # 计划字段和药物列表一起提交，任何一步失败都回滚。
        conn.execute("BEGIN IMMEDIATE")
        cursor = conn.execute(
            "UPDATE plans SET title = ?, time = ? WHERE plan_id = ?",
            (plan.title, plan.time, plan_id),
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
                INSERT INTO medicines (plan_id, name, count, note)
                VALUES (?, ?, ?, ?)
                """,
                (plan_id, medicine.name, medicine.count, medicine.note),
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

    return {
        "success": True,
        "message": "服药计划修改成功",
        "data": {"plan_id": plan_id},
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
                plan_id, scheduled_date, scheduled_time, confirm_time, status, plan_title
            )
            VALUES (?, ?, ?, ?, ?, ?)
            """,
            (record.plan_id, scheduled_date, plan["time"], confirm_time,
             "completed", plan["title"]),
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
def get_records():
    conn = get_connection()

    try:
        rows = conn.execute(
            """
            SELECT scheduled_date, scheduled_time, plan_title, status
            FROM records
            ORDER BY scheduled_date DESC, scheduled_time, record_id
            """
        ).fetchall()
    finally:
        conn.close()

    # 日期倒序，每天的记录按计划时间正序，保持接口文档的分组格式。
    records = []
    for row in rows:
        if not records or records[-1]["date"] != row["scheduled_date"]:
            records.append({"date": row["scheduled_date"], "records": []})
        records[-1]["records"].append({
            "time": row["scheduled_time"],
            "title": row["plan_title"],
            "status": row["status"],
        })

    return {
        "success": True,
        "message": "获取成功",
        "data": records
    }
