# 智能服药助手——API 接口设计说明

## 1. 说明

本文件用于约定 Flutter App 前端与后端之间的数据交互格式。

第一版项目重点实现：

- 服药计划管理
- 今日服药计划展示
- 已服用确认
- 稍后提醒
- 历史服药记录
- AI 拍照核对接口预留

第一版后端计划采用：

- Python
- FastAPI
- SQLite

前端可以在后端尚未完成时，根据本文件中的示例数据先进行页面开发。

---

## 2. 基础约定

后端本地开发地址暂定：

```text
http://127.0.0.1:8000
```

所有接口统一返回 JSON 数据。

成功请求示例：

```json
{
  "success": true,
  "message": "操作成功",
  "data": {}
}
```

失败请求示例：

```json
{
  "success": false,
  "message": "请求失败",
  "data": null
}
```

---

## 3. 核心数据结构

### 3.1 药物 Medicine

```json
{
  "medicine_id": 1,
  "name": "A类药物",
  "count": 1,
  "note": "饭后服用"
}
```

字段说明：

| 字段 | 含义 |
|---|---|
| medicine_id | 药物编号 |
| name | 药物名称 |
| count | 本次需要服用数量 |
| note | 备注 |

---

### 3.2 服药计划 MedicationPlan

```json
{
  "plan_id": 1,
  "title": "晚间服药",
  "time": "20:00",
  "medicines": [
    {
      "medicine_id": 1,
      "name": "A类药物",
      "count": 1,
      "note": ""
    },
    {
      "medicine_id": 2,
      "name": "B类药物",
      "count": 2,
      "note": "饭后"
    }
  ],
  "status": "pending"
}
```

`status` 第一版暂定：

```text
pending      待完成
completed    已完成
delayed      延迟完成
unconfirmed  未确认
```

---

### 3.3 服药记录 MedicationRecord

```json
{
  "record_id": 1,
  "plan_id": 1,
  "scheduled_time": "2026-09-28 20:00:00",
  "confirm_time": "2026-09-28 20:08:00",
  "status": "delayed"
}
```

---

## 4. 今日首页接口

### 4.1 获取今日服药计划

#### 请求

```http
GET /plans/today
```

#### 用途

用于首页显示：

- 今天有哪些服药计划
- 下一次服药时间
- 下一次需要服用什么药
- 今日完成情况

#### 返回示例

```json
{
  "success": true,
  "message": "获取成功",
  "data": {
    "date": "2026-09-28",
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
```

---

## 5. 服药计划管理接口

### 5.1 创建服药计划

#### 请求

```http
POST /plans
```

#### 请求数据

```json
{
  "title": "晚间服药",
  "time": "20:00",
  "medicines": [
    {
      "name": "A类药物",
      "count": 1,
      "note": ""
    },
    {
      "name": "B类药物",
      "count": 2,
      "note": "饭后"
    }
  ]
}
```

#### 返回示例

```json
{
  "success": true,
  "message": "服药计划创建成功",
  "data": {
    "plan_id": 3
  }
}
```

---

### 5.2 获取全部服药计划

#### 请求

```http
GET /plans
```

#### 返回示例

```json
{
  "success": true,
  "message": "获取成功",
  "data": [
    {
      "plan_id": 1,
      "title": "早间服药",
      "time": "08:00"
    },
    {
      "plan_id": 2,
      "title": "晚间服药",
      "time": "20:00"
    }
  ]
}
```

---

### 5.3 修改服药计划

#### 请求

```http
PUT /plans/{plan_id}
```

`plan_id` 为要修改的计划编号。请求体沿用创建计划的字段，完整提交 `title`、`time` 和 `medicines`。

#### 请求数据

```json
{
  "title": "晚间服药",
  "time": "21:00",
  "medicines": [
    {
      "name": "A类药物",
      "count": 1,
      "note": "饭后"
    }
  ]
}
```

#### 后端操作

1. 更新计划的 `title` 和 `time`，保留 `plan_id`。
2. 删除该计划原有药物列表，再写入请求中的药物；`medicine_id` 会重新分配。`medicines` 可以为空列表，表示清空药物。
3. 两步在同一事务中完成，失败时全部回滚。
4. 不修改 `records`：原计划时间、确认时间、状态及已经保存的稍后提醒时间均保留。当天已经确认的计划修改后仍视为已完成。

#### 返回示例

```json
{
  "success": true,
  "message": "服药计划修改成功",
  "data": {
    "plan_id": 3
  }
}
```

计划不存在时返回：

```json
{
  "success": false,
  "message": "服药计划不存在",
  "data": null
}
```

数据库操作失败时返回 `success: false`、`message: "服药计划修改失败"`、`data: null`。以上业务响应使用 HTTP 200，与现有接口保持一致。

---

### 5.4 删除服药计划

#### 请求

```http
DELETE /plans/{plan_id}
```

`plan_id` 为要删除的计划编号，无需请求体。

#### 后端操作与历史保留

1. 在事务内取消该计划已保存的稍后提醒，并删除 `plans` 中对应计划。
2. `medicines` 使用现有外键 `ON DELETE CASCADE` 自动删除该计划对应药物。
3. `records` 保留。其 `plan_id` 改为可空外键，使用 `ON DELETE SET NULL`；删除计划后关联编号置空，记录编号、原计划日期与时间、确认时间和状态均不变。
4. 删除后的计划不再出现在 `GET /plans` 和 `GET /plans/today` 中，也不能再调用 confirm 或 snooze；历史仍可通过 `GET /records` 查看，返回格式不变。

旧数据库启动时会检测外键和字段结构，必要时在事务内复制并替换 `records` 表，保留全部记录及自增序号。无需删除或重新创建 `medication.db`，重复启动不会重复迁移。

#### 返回示例

```json
{
  "success": true,
  "message": "服药计划删除成功",
  "data": {
    "plan_id": 3
  }
}
```

计划不存在（包括已经删除）时返回：

```json
{
  "success": false,
  "message": "服药计划不存在",
  "data": null
}
```

数据库操作失败时返回 `success: false`、`message: "服药计划删除失败"`、`data: null`，计划、药物和提醒修改全部回滚。以上业务响应使用 HTTP 200，与现有接口保持一致。

---

### 5.5 获取指定服药计划详情

#### 请求

```http
GET /plans/{plan_id}
```

用于计划详情页或编辑页。`plan_id` 为计划编号，无需请求体。

查询 `plans` 中指定计划，并返回 `medicines` 中属于该计划的全部药物，按 `medicine_id` 正序排列。无药物时返回 `medicines: []`。此接口只读取当前计划，不读写服药记录或今日完成状态。

#### 返回示例

```json
{
  "success": true,
  "message": "获取成功",
  "data": {
    "plan_id": 1,
    "title": "晚间服药",
    "time": "20:00",
    "medicines": [
      {
        "medicine_id": 1,
        "name": "A类药物",
        "count": 1,
        "note": "饭后"
      }
    ]
  }
}
```

计划不存在（包括已经删除）时返回：

```json
{
  "success": false,
  "message": "服药计划不存在",
  "data": null
}
```

以上业务响应使用 HTTP 200，与现有接口保持一致。`GET /plans/today` 仍用于今日计划，不受此接口影响。

---

## 6. 服药确认接口

### 6.1 确认已经服用

#### 请求

```http
POST /records/confirm
```

#### 请求数据

```json
{
  "plan_id": 3
}
```

#### 后端操作

后端需要：

1. 找到对应服药计划
2. 保存实际确认时间
3. 判断是否延迟
4. 写入服药记录

#### 返回示例

```json
{
  "success": true,
  "message": "已记录本次服药",
  "data": {
    "plan_id": 3,
    "status": "completed",
    "confirm_time": "2026-09-28 20:03:12"
  }
}
```

如果超过一定时间才确认，后续可以记录为：

```text
delayed
```

第一版具体延迟判定时间可以后续再确定。

---

## 7. 稍后提醒接口

### 7.1 设置稍后提醒

#### 请求

```http
POST /records/snooze
```

#### 请求数据

```json
{
  "plan_id": 3,
  "delay_minutes": 10
}
```

第一版默认：

```text
10分钟后再次提醒
```

#### 返回示例

```json
{
  "success": true,
  "message": "将在10分钟后再次提醒",
  "data": {
    "plan_id": 3,
    "next_reminder_time": "2026-09-28 20:10:00"
  }
}
```

---

## 8. 历史记录接口

### 8.1 获取近期服药记录

#### 请求

```http
GET /records
```

每条记录增加 `title`，对应数据库的 `records.plan_title`，表示生成记录时的计划名称快照。

- confirm 新建完成记录、snooze 首次新建待完成记录时保存当时的名称；snooze 后再 confirm 新建的完成记录也保存确认时的名称。
- 修改计划、重复确认、重复 snooze 或删除计划均不覆盖已有快照。查询直接读取快照，不动态关联当前计划名称。
- 旧数据库启动时检测 `plan_title` 是否存在，缺失才添加可空字段；只对名称为空且仍关联计划的记录，用迁移时的 `plans.title` 回填，已有快照保持不变。
- 迁移前已改名的计划无法还原未保存的旧名称；已删除且 `plan_id` 为 NULL、名称又未保存的历史记录返回 `title: null`，不猜测名称。

#### 返回示例

```json
{
  "success": true,
  "message": "获取成功",
  "data": [
    {
      "date": "2026-09-28",
      "records": [
        {
          "time": "08:00",
          "title": "早间服药",
          "status": "completed"
        },
        {
          "time": "13:00",
          "title": "午间服药",
          "status": "completed"
        },
        {
          "time": "20:00",
          "title": "晚间服药",
          "status": "pending"
        }
      ]
    },
    {
      "date": "2026-09-27",
      "records": [
        {
          "time": "08:00",
          "title": "早间服药",
          "status": "completed"
        },
        {
          "time": "13:00",
          "title": "午间服药",
          "status": "delayed"
        },
        {
          "time": "20:00",
          "title": "晚间服药",
          "status": "completed"
        }
      ]
    }
  ]
}
```

---

## 9. AI 药片核对接口

该接口第一阶段先确定输入和输出格式。

初期可以返回模拟数据，等 AI 模型完成后再替换为真实识别结果。

### 9.1 上传照片并核对药片

#### 请求

```http
POST /verify-image
```

请求内容：

```text
图片文件
+
plan_id
```

例如：

```text
plan_id = 3
image = 用户拍摄的药片照片
```

#### 后端流程

```text
收到图片
    ↓
调用 AI 模块
    ↓
识别药片类别
    ↓
统计每类数量
    ↓
获取当前服药计划
    ↓
自动进行比较
    ↓
返回核对结果
```

#### 核对成功示例

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": true,
    "detected": [
      {
        "name": "A类药物",
        "count": 1,
        "confidence": 0.96
      },
      {
        "name": "B类药物",
        "count": 2,
        "confidence": 0.93
      }
    ],
    "result_message": "检测结果与当前服药计划一致"
  }
}
```

#### 核对失败示例

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": false,
    "detected": [
      {
        "name": "A类药物",
        "count": 1,
        "confidence": 0.96
      },
      {
        "name": "B类药物",
        "count": 1,
        "confidence": 0.91
      }
    ],
    "differences": [
      {
        "name": "B类药物",
        "expected": 2,
        "detected": 1
      }
    ],
    "result_message": "B类药物数量与计划不一致，请重新核对"
  }
}
```

---

## 10. AI 低置信度处理

如果 AI 无法可靠识别某颗药片，不直接判定为某一种药物。

例如：

```json
{
  "name": "unknown",
  "confidence": 0.52
}
```

后端应返回类似：

```text
存在无法可靠识别的药片，请人工确认。
```

AI 模块定位为辅助核对，不用于：

- 自动决定用户应该服用什么药
- 自动修改剂量
- 医疗诊断
- 替代医生或家属确认

---

## 11. 前端第一阶段可以使用的模拟数据

在后端尚未完成时，Flutter App 前端可以暂时使用以下模拟数据：

```dart
final Map<String, dynamic> todayPlan = {
  "next_time": "20:00",
  "medicines": [
    {"name": "A类药物", "count": 1},
    {"name": "B类药物", "count": 2}
  ],
  "today_status": [
    {"time": "08:00", "status": "completed"},
    {"time": "13:00", "status": "completed"},
    {"time": "20:00", "status": "pending"}
  ]
};
```

这样前端不需要等待后端完成，就可以先开发首页和提醒页面。

---

## 12. 第一版接口清单

| 方法 | 接口 | 功能 |
|---|---|---|
| GET | `/plans/today` | 获取今日服药计划 |
| GET | `/plans` | 获取全部服药计划 |
| GET | `/plans/{plan_id}` | 获取指定服药计划详情及药物 |
| POST | `/plans` | 创建服药计划 |
| PUT | `/plans/{plan_id}` | 修改服药计划 |
| DELETE | `/plans/{plan_id}` | 删除服药计划并保留历史记录 |
| POST | `/records/confirm` | 确认已服药 |
| POST | `/records/snooze` | 设置稍后提醒 |
| GET | `/records` | 获取历史服药记录 |
| POST | `/verify-image` | AI 拍照核对 |

---

## 13. 当前开发顺序

### 后端

```text
1. FastAPI 基础服务
        ↓
2. SQLite 数据库
        ↓
3. 创建服药计划
        ↓
4. 获取今日计划
        ↓
5. 确认已服药
        ↓
6. 历史记录
        ↓
7. 稍后提醒
        ↓
8. AI 假接口
        ↓
9. 接入真实 AI 模型
```

### Flutter App 前端

前端可以根据本文件约定的 JSON 数据格式先使用模拟数据进行开发。

主要优先完成：

1. 首页
2. 服药提醒页
3. 历史记录页
4. 服药计划设置页
5. 拍照核对入口

---

## 14. 第一版目标

第一版前后端联调完成后，应能够实现：

```text
用户录入服药计划
        ↓
首页显示今日计划
        ↓
到时间进入提醒流程
        ↓
用户选择已服用或稍后提醒
        ↓
系统保存记录
        ↓
历史页面查看记录
        ↓
拍照核对接口可以返回结果
```

AI 视觉识别在基础系统稳定后再逐步完善。
