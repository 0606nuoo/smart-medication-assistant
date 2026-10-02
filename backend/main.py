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
    return {
        "success": True,
        "message": "获取成功",
        "data": {
            "date": "2026-10-02",
            "next_plan": {
                "plan_id": 3,
                "title": "晚间服药",
                "time": "20:00",
                "medicines": [
                    {
                        "medicine_id": 1,
                        "name": "A类药物",
                        "count": 1
                    },
                    {
                        "medicine_id": 2,
                        "name": "B类药物",
                        "count": 2
                    }
                ],
                "status": "pending"
            },
            "plans": [
                {
                    "plan_id": 1,
                    "time": "08:00",
                    "status": "completed"
                },
                {
                    "plan_id": 2,
                    "time": "13:00",
                    "status": "completed"
                },
                {
                    "plan_id": 3,
                    "time": "20:00",
                    "status": "pending"
                }
            ]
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

    rows = conn.execute(
        """
        SELECT
            records.record_id,
            records.plan_id,
            plans.title,
            records.scheduled_date,
            records.scheduled_time,
            records.confirm_time,
            records.status
        FROM records
        JOIN plans
            ON records.plan_id = plans.plan_id
        ORDER BY records.scheduled_date DESC,
                 records.scheduled_time DESC
        """
    ).fetchall()

    records = [
        {
            "record_id": row["record_id"],
            "plan_id": row["plan_id"],
            "title": row["title"],
            "scheduled_time": (
                row["scheduled_date"] + " " + row["scheduled_time"]
            ),
            "confirm_time": row["confirm_time"],
            "status": row["status"],
        }
        for row in rows
    ]

    conn.close()

    return {
        "success": True,
        "message": "获取成功",
        "data": records
    }