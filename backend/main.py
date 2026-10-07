from fastapi import FastAPI
from pydantic import BaseModel
from typing import List
from backend.database import get_connection, init_db
from datetime import datetime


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

@app.post("/records/confirm")
def confirm_record(record: ConfirmRecord):
    conn = get_connection()

    plan = conn.execute(
        """
        SELECT plan_id, time
        FROM plans
        WHERE plan_id = ?
        """,
        (record.plan_id,),
    ).fetchone()

    if plan is None:
        conn.close()
        return {
            "success": False,
            "message": "服药计划不存在",
            "data": None
        }

    now = datetime.now()

    scheduled_date = now.strftime("%Y-%m-%d")
    confirm_time = now.strftime("%Y-%m-%d %H:%M:%S")

    conn.execute(
        """
        INSERT INTO records (
            plan_id,
            scheduled_date,
            scheduled_time,
            confirm_time,
            status
        )
        VALUES (?, ?, ?, ?, ?)
        """,
        (
            record.plan_id,
            scheduled_date,
            plan["time"],
            confirm_time,
            "completed",
        ),
    )

    conn.commit()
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


@app.get("/records")
def get_records():
    conn = get_connection()

    try:
        rows = conn.execute(
            """
            SELECT scheduled_date, scheduled_time, status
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
            "status": row["status"],
        })

    return {
        "success": True,
        "message": "获取成功",
        "data": records
    }
