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

药物明细里的 `appearance`（外观描述）是**可选字段**，为空字符串表示没填。

注意：`GET /plans/today` 返回的 `next_plan.medicines` 既不带 `note` 也不带 `appearance`
（`GET /plans/{plan_id}` 的药物明细才带），这是本文档与实现之间的既有差异，客户端按实现建模。

### 3.1 药物 Medicine

```json
{
  "medicine_id": 1,
  "name": "A类药物",
  "count": 1,
  "note": "饭后服用",
  "appearance": "白色圆形片，一面刻有字母"
}
```

字段说明：

| 字段 | 含义 |
|---|---|
| medicine_id | 药物编号 |
| name | 药物名称 |
| count | 本次需要服用数量 |
| note | 备注 |
| appearance | 外观描述（可选，可为空字符串）。散装药片无法读出药名，只能读出颜色、形状、刻字。这段人工标注一次的外观描述，供拍照核对时把散装药片与计划对上 |

`appearance` **只能用来比数量，不能用来认定身份**——外观再像也不能证明
它就是这味药（白片长得都差不多）。散装药片路线永远不判「一致」。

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

`medicines` 里的 `appearance` 可空，为空字符串表示该味药没有填外观描述。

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
      "note": "",
      "appearance": "白色圆形片，一面刻有字母"
    },
    {
      "name": "B类药物",
      "count": 2,
      "note": "饭后",
      "appearance": ""
    }
  ]
}
```

`appearance` 是可选字段，为空时表示没填外观描述。

它只用来**配对与比数量**，不用于认定身份：外观描述一致也不代表
「照片里这些就是这味药」——那句话只有拍药盒、读到药名且完全一致时才能说。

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

药物明细里的 `appearance` 是可选字段，为空时表示没填外观描述。

它只用来**配对与比数量**，不用于认定身份：外观描述一致也不代表
「照片里这些就是这味药」——那句话只有拍药盒、读到药名且完全一致时才能说。

#### 请求数据

```json
{
  "title": "晚间服药",
  "time": "21:00",
  "medicines": [
    {
      "name": "A类药物",
      "count": 1,
      "note": "饭后",
      "appearance": "白色圆形片，一面刻有字母"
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

药物明细里的 `appearance` 是可选字段，为空时表示没填外观描述。

它只用来**配对与比数量**，不用于认定身份：外观描述一致也不代表
「照片里这些就是这味药」——那句话只有拍药盒、读到药名且完全一致时才能说。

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
        "note": "饭后",
        "appearance": "白色圆形片，一面刻有字母"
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

AI 功能定位为**辅助核对**：拍照后与当前服药计划比对，不自动决定用户该吃什么药、
不改剂量、不做诊断，也不替代医生或家属确认。

### 9.1 上传照片并核对药片

#### 请求

```http
POST /verify-image
Content-Type: multipart/form-data
```

#### 请求数据

请求采用 `multipart/form-data` 格式：

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `image` | 文件 | 是 | 药片照片。客户端会压缩到长边不超过 1280 像素且小于 900KB |
| `plan_json` | 文本(JSON) | 否 | 本次要比对的服药计划快照（见下） |
| `plan_id` | 文本(数字) | 否 | 后端的服药计划编号，客户端知道就带上 |

`plan_json` 的内容是文本形式的 JSON：

```json
{
  "plan_local_id": 12,
  "title": "晚间服药",
  "time": "20:00",
  "medicines": [
    {"name": "阿司匹林肠溶片", "count": 1, "appearance": "白色圆形片，一面刻有字母"},
    {"name": "维生素C片", "count": 2, "appearance": "黄色圆形片"}
  ]
}
```

比对基准（拿哪份服药计划来比）按以下优先级确定：

- **`plan_json` 优先于 `plan_id`**。客户端是本地优先架构，服药计划以本机为准，
  所以客户端把计划快照随图片一起发，**不依赖同步是否完成**，也不受后端数据滞后影响。
- 只带了 `plan_id` 时，后端用 `plan_id` 查自己的库作为比对基准。
- `plan_id` 查不到**不报错**——有 `plan_json` 就用 `plan_json`，忽略查不到这件事。
- 两者都没有 → 业务失败，message 为「没有可比对的服药计划」。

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
确定比对基准（plan_json 优先，其次 plan_id 查库）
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

#### 示例三：药盒拍照（读到了药名——**只有这种才能判一致**）

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": true,
    "detected": [
      {
        "name": "阿司匹林肠溶片",
        "count": 1,
        "confidence": 0.96,
        "source": "package",
        "appearance": null,
        "matched_name": "阿司匹林肠溶片"
      }
    ],
    "differences": [],
    "result_message": "检测结果与当前服药计划一致",
    "needs_manual_confirmation": false,
    "plan_source": "plan_json"
  }
}
```

#### 示例四：散装药片拍照（只能读出外观，**永远不能判一致**）

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": false,
    "detected": [
      {
        "name": "白色圆形片",
        "count": 1,
        "confidence": 0.88,
        "source": "appearance",
        "appearance": "白色圆形片",
        "matched_name": "阿司匹林肠溶片"
      }
    ],
    "differences": [],
    "result_message": "散装药片只能看出外观与数量对得上，认不出药名，请人工确认是不是这味药。",
    "needs_manual_confirmation": true,
    "plan_source": "plan_json"
  }
}
```

散装药片压根读不出药名，模型只能读出外观（"白色圆形片"）。
外观与计划里填的「外观描述」完全一致、数量也对得上，
**仍然不能判一致**——老人读到「一致」会以为「这堆白片就是阿司匹林肠溶片，没问题」，
而白片长得都差不多，这就是**假保证**。
所以这里 `matched` 是 false，改为提示人工确认。

#### 示例五：低置信度

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": false,
    "detected": [
      {
        "name": "unknown",
        "count": 1,
        "confidence": 0.52,
        "source": null,
        "appearance": null,
        "matched_name": null
      }
    ],
    "differences": [],
    "result_message": "存在无法可靠识别的药片，请人工确认。",
    "needs_manual_confirmation": true,
    "plan_source": "plan_json"
  }
}
```

#### 响应字段说明

基础字段：

| 字段 | 类型 | 说明 |
|---|---|---|
| matched | 布尔 | **身份已认定**（读到药名且与计划里的药名完全一致）**且数量都与计划一致**才是 true。只要有需要人工确认的情况（见下），就是 false |
| detected | 数组 | 识别到的药片，每一项包含 `name` / `count` / `confidence` |
| differences | 数组 | 与服药计划的差异，每一项包含 `name` / `expected` / `detected` |
| result_message | 字符串 | 面向用户的结果说明 |

扩展字段（均为**可选**字段，老客户端按未知字段忽略处理）：

| 字段 | 位置 | 类型 | 说明 |
|---|---|---|---|
| source | `detected[]` | 字符串 | `"package"` 表示从药盒/药板上读到了中文药名；`"appearance"` 表示是散装药片、只读到了外观描述；为空表示来源未知 |
| appearance | `detected[]` | 字符串 | 识别到的外观描述原文（颜色、形状、刻字） |
| matched_name | `detected[]` | 字符串 | 这一项匹配上了计划里的哪味药（填计划里的药名），没匹配上则为空 |
| reason | `differences[]` | 字符串 | `"missing"` 计划里有但没拍到；`"extra"` 拍到了但计划里没有；`"count_mismatch"` 数量对不上 |
| needs_manual_confirmation | 顶层 | 布尔 | 存在**需要人工确认**的情况，**必须由人工确认**。默认 false。涵盖三种：①有无法可靠识别的药片；②认得出外观但认不出药名（散装药片路线）；③药名疑似同一种药但剂型或规格可能不同 |
| plan_source | 顶层 | 字符串 | 比对基准来自哪儿：`"plan_json"` 或 `"plan_id"` |

#### 什么情况下才能判一致

```text
数量核对：自动（照片里有几片 vs 计划要几片）
身份认定：只有「读到药名 + 药名完全一致」才算
```

- **药盒/药板路线**：识别到的药名与计划里的药名**完全一致**（归一化后：去空白、
  全角转半角、统一小写），数量也对得上 → `matched: true`。
- **散装药片路线**：**永远不能**判一致。模型只读出了颜色、形状、刻字，
  没读出药名；外观再像也不能证明它就是这味药。最多只能核数量，
  身份一律交给人工确认（`needs_manual_confirmation: true`）。
- **药名只是互相包含**（前缀相同）：**不能**当同一味药。
  「阿司匹林」与「阿司匹林肠溶片」、「阿莫西林」与「阿莫西林克拉维酸钾」
  都是**不同的产品**（剂型、规格都可能不同）。
  这种关系只用来**配对**（好去比数量），提示
  「『{计划里的药名}』与『{识别到的药名}』可能是同一种药，但剂型或规格可能不同，请人工确认。」

一句话：**宁可要人工确认，也不能给一个错误的「一致」结论**——
假保证（让老人以为这堆药就是对的）比多一句确认危险得多。

#### 低置信度判定规则

- 置信度**低于 0.60** 的识别项，或 `name` 为 `"unknown"` 的识别项，都算「无法可靠识别」。
- 只要存在这样一项：`matched` **必须为 false**、`needs_manual_confirmation` **必须为 true**、
  `result_message` **必须包含原句**「存在无法可靠识别的药片，请人工确认。」
- 这样一项**不进入 `differences`**（保持第 10 章的形状）。
- **绝不允许把「认不出」当成「认出了」**——宁可要人工确认，也不能给一个错误的「一致」结论。

#### 业务失败

业务失败同样使用 HTTP 200，响应体为 `{"success": false, "message": "...", "data": null}`：

| 情况 | message |
|---|---|
| 没收到图片 | 请重新拍照 |
| 图片太大 | 图片太大，请重新拍照 |
| 计划信息格式不正确 | 计划信息格式不正确 |
| 没有可比对的计划 | 没有可比对的服药计划 |
| AI 服务未配置 | AI 识别服务未配置 |

需要人工确认时**仍然返回 HTTP 200 + `success: true`**——
那是"核对做完了，但身份没确认"，不是业务失败。
用 `needs_manual_confirmation` 表达，不要塞进业务失败里。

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

### 10.1 阈值与判定

低置信度项的判定规则（第 9 章同步适用）：

- 置信度**低于 0.60** 的识别项，或 `name` 为 `"unknown"` 的识别项，都算「无法可靠识别」。
- 只要存在这样一项：`matched` **必须为 false**、`needs_manual_confirmation` **必须为 true**、
  `result_message` **必须包含原句**「存在无法可靠识别的药片，请人工确认。」
- 低置信度项**不进入 `differences`**（保持本节的形状）。
- **绝不允许把「认不出」当成「认出了」**——宁可要人工确认，也不能给一个错误的「一致」结论。

散装药片路线下，若计划里的药品**没有填外观描述**，则无法自动比对，
此时应返回需要人工确认的提示，而不是硬判成一致或不一致。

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
| POST | `/verify-image` | AI 拍照核对（multipart 上传图片 + 计划快照） |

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
