# 智能服药助手——API 接口设计说明

## 1. 说明

本文件用于约定客户端与后端之间的数据交互格式。

第一版项目重点实现：

- 服药计划管理
- 服药计划的重复规则（每天 / 每周指定几天 / 每隔 N 天）
- 今日服药计划展示
- 已服用确认
- 稍后提醒
- 历史服药记录
- AI 识别药物与拍照核对接口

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

### 2.1 参数校验失败：唯一不走信封的一类

业务失败（包括「计划不存在」）一律回 **HTTP 200** + 上面的信封。
**只有一个例外**：FastAPI / Pydantic 的参数校验失败。

```json
HTTP 422
{"detail": [{"type": "greater_than", "loc": ["body", "delay_minutes"], ...}]}
```

比如 `POST /records/snooze` 的 `delay_minutes` 必须 > 0，`POST /plans` 的 `time`
必须匹配 `HH:MM`（见 2.3）——传错就是 422 + `detail`。

客户端的失败判定顺序因此是**先判状态码 → 再解信封**：先解信封会把 422
误当成一个「success 字段缺失」的普通业务失败。

### 2.2 数据库失败：也走信封

数据库出问题时回 **HTTP 200** + 失败信封（如「获取失败」「服药计划创建失败」），
不是 500。客户端因此永远只需要处理一种失败形状。

### 2.3 服药时间必须补零

`time` 一律是**补零**的 `HH:MM`（`09:00`，不是 `9:00`）。

后端挑「下一顿」用的是**字符串比较**（`row["time"] >= current_time`），
所以 `"9:00"` 会排在 `"10:00"` 后面——挑错。客户端写路径一律过 `TimeFormat`
补零；后端也用 `PlanCreate.time` 的正则兜一道，非法格式直接 422，不让它进库。

> 已经进库的旧数据可能仍是不带零的（那是在加校验之前建的）。
> 客户端遇到非法时间要显示「时间未设置」，而不是空白。

### 2.4 部署与鉴权

**后端不做鉴权。** 按**局域网 / 单机部署**设计：

- 所有计划与记录在**一个全局池子**里，没有用户、没有账号、没有隔离。
- 客户端的同步冲突策略是 `LOCAL_WINS`（后同步的设备赢），
  所以**多台设备共用同一个后端会互相覆盖**。同一台设备的多副本没问题，
  两台设备各改各的就看谁后同步。
- **不要把后端暴露到公网**。任何能访问到它的人都能读写全部服药数据。
- 换设备、换方案、给家属看——都靠**后端是远端镜像**这件事本身，
  靠「服务器上有个能查的计划列表」这件事，不靠账号体系。

> 家属端、多用户、鉴权都还没做。文档里不要写任何暗示它们存在的说法。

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
| appearance | 外观描述（可选，可为空字符串）。**由 AI 识别药物时自动回填**的颜色、形状、刻字等描述。**当前客户端界面不展示它**，但字段保留并参与同步对账 |

`appearance` **不参与身份认定**。它只是「这味药长什么样」的说明文字，
真正的身份认定靠**图对图**（见第 9 章）：把建计划时拍的参考照片与本次照片
一起交给 AI，由 AI 直接回答「这两张图里的是不是同一种药」。

> **为什么保留这个字段**：为了**同步与兼容** —— 后端表里有这列，
> 客户端的对账要比它，删了会让本地与远端镜像漂移
> （每 60 秒推一次 PUT，永远推不完）。
> 它**不是**给人看的：药名已经改成**用户手输 + AI 验证**（见第 9 章），
> 药盒照片才是证据。
>
> ⚠️ **药名现在参与身份认定**（作为核对的前提），
> 但**不是**靠 `appearance` 这段文字比的——是拿**照片上印着的药名**比。

---

### 3.2 服药计划 MedicationPlan

```json
{
  "plan_id": 1,
  "title": "晚间服药",
  "time": "20:00",
  "repeat": {
    "type": "weekly",
    "days_of_week": [1, 3, 5],
    "interval_days": 1,
    "start_date": "2026-11-28",
    "end_date": null
  },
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
  "status": "pending",
  "version": 3,
  "updated_at": "2026-11-28T09:12:33"
}
```

`medicines` 里的 `appearance` 可空，为空字符串表示该味药没有填外观描述。

#### 版本 `version`（多设备护栏）

| 字段 | 类型 | 说明 |
|---|---|---|
| `version` | int | 每次修改 +1（新建是 1） |
| `updated_at` | string | 最后修改时刻（UTC ISO-8601） |

⚠️ **只是护栏，不是覆盖语义**：服务端**不会**拿版本号去覆盖内容。
客户端拿它判断「远端是不是比我上次看到的更新」——
远端更新而本机没改过时，客户端应当**导入远端镜像**，
而不是拿本机那份去覆盖（那是多设备「乒乓」的根源）。

⚠️ **老客户端不受影响**：它们不认识这两个字段，行为一个字都不变。

#### 重复规则 `repeat`

一条计划带**一个**重复规则。三种类型：

| `type` | 含义 | 必需字段 |
|---|---|---|
| `daily` | 每天都吃 | — |
| `weekly` | 每周指定的那几天（多选） | `days_of_week` 非空，每个 ∈ 1..7 |
| `interval` | 每 N 天吃一次 | `interval_days >= 2`，且 `start_date` 必填（锚点） |

字段含义：

| 字段 | 类型 | 说明 |
|---|---|---|
| `type` | string | `daily` / `weekly` / `interval` |
| `days_of_week` | int[] | ISO 星期编号，**1=周一 … 7=周日**（不是 0=周日那套） |
| `interval_days` | int | `interval` 的间隔天数 N；其它类型恒为 1 |
| `start_date` | string \| null | 生效起始日 `YYYY-MM-DD`；`null` = 没有下限 |
| `end_date` | string \| null | 生效结束日 `YYYY-MM-DD`；`null` = 没有上限 |

`days_of_week` **顺序无关**：「周一三五」与「三五周一」是同一条规则。
服务端去重并按**升序**返回，客户端比较时也要按集合比，别按顺序比。

写路径还会**归一化**：规则落库前就是**唯一形态**——`daily` / `weekly` 的
`interval_days` 恒为 `1`，`daily` / `interval` 的 `days_of_week` 恒为空。
所以「其它类型恒为 1」由**服务端**保证，不靠调用方自觉；
客户端另有一份同样的归一化（`RepeatRule.normalized()`），两边对得上。

#### 判定「某天要不要吃」

客户端与后端**必须用同一套规则**（这是硬要求，规则函数一致比「今天是哪天」更要紧）：

```text
1. start_date 有值且 day < start_date  → 不吃
2. end_date   有值且 day > end_date    → 不吃（计划已过期）
3. type == daily                       → 吃
4. type == weekly                      → day 的 ISO 星期编号 ∈ days_of_week 才吃
5. type == interval:
     没有 start_date（锚点）           → 吃（宁可多提醒也不要漏）
     否则 (day - start_date).days % interval_days == 0 才吃
```

> **`repeat` 永远存在**：连 `daily` 的计划也带这个对象，客户端不用判空。
> 老客户端不带 `repeat` 建计划时，服务端按 `daily` 存。

> **`GET /plans/today` 的 `plans[]` 里没有 `repeat`**：那里面列的全是今天该吃的，
> 重复规则对它们没有意义。`repeat` 只出现在 `GET /plans`、`GET /plans/{plan_id}`
> 与 `GET /plans/today` 的 `next_plan` 上。

`status` 第一版暂定：

```text
pending      待完成
completed    已完成
delayed      延迟完成
unconfirmed  未确认
```

> **哪些端点带 `status`**：`GET /plans/today` 的 `plans[]` 与 `next_plan` 带；
> `GET /plans` 与 `GET /plans/{plan_id}` **不带**（那两条只是计划清单，
> 状态要去 `/plans/today` 看）。客户端按实现建模。

> **`delayed` 与 `unconfirmed` 目前不会被系统产生**：第一版没有延迟判定，
> `POST /records/confirm` 恒写 `completed`。这两个值只是先把契约占住，
> 见 6.1。

---

### 3.3 服药记录 MedicationRecord

`GET /records` 返回的是**按日期分组的记录**，不是记录数组：

```json
[
  {
    "date": "2026-11-27",
    "records": [
      { "time": "08:00", "title": "早间服药", "status": "completed", "verified": true },
      { "time": "20:00", "title": "晚间服药", "status": "pending", "verified": false }
    ]
  }
]
```

| 字段 | 含义 |
|---|---|
| date | `yyyy-MM-dd`。分组按日期**倒序**（新的在前） |
| time | `HH:mm`，是**计划的时刻**，不是实际确认的时刻 |
| title | 计划名称快照；计划被删后可能取不回，为 `null` |
| status | 见 3.2 的四个取值 |
| verified | 本次服药**是否经过拍照核对**。`true` = 拍照核对通过；`false` = 走了「无法核对，直接标记已服用」的例外入口，或来自旧版本客户端（默认 false） |

**没有 `record_id`、没有 `plan_id`、没有完整时间戳**——`/records` 不带 `plan_id`，
客户端只能靠**名称快照**反查本地计划。

`verified` 的默认是 `false`——**没核对过就是没核对过**，不猜、不美化。
它让「核对通过」和「跳过核对」在事后复盘时区分得开。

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

**只返回今天该吃的计划。** 带重复规则的计划要按 `repeat` 过滤掉
（判定规则见 3.2）：不是今天该吃的那几天、还没到 `start_date`、
或者已经过了 `end_date` 的计划，都不进这个列表。

`plans[]`、`next_plan` 用的是**同一份过滤后的列表**——
不会出现「列表里没有它，但下一顿却是它」。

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
      "status": "pending",
      "repeat": {
        "type": "daily",
        "days_of_week": [],
        "interval_days": 1,
        "start_date": null,
        "end_date": null
      }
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

> ⚠️ **已知限制**：`data.date` 是**服务器**的本地日期。客户端以自己的时钟为准，
> 跨时区部署时两者可能差一天。客户端是**本地优先**的，本来就不用这个端点
> ——真正要一致的是**规则函数**（见 3.2），不是「今天是哪天」。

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
  "repeat": {
    "type": "weekly",
    "days_of_week": [1, 3, 5],
    "interval_days": 1,
    "start_date": "2026-11-28",
    "end_date": null
  },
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

它由 **AI 识别药物时自动回填**（见第 9 章 `POST /ai/identify`），供人阅读与展示。
它**不参与身份认定**——身份靠图对图判定。

`time` 必须是补零的 `HH:MM`（见 2.3），否则 422。

`repeat` 是**可选字段**，省略时按 `daily`（每天都吃）存——老客户端没有这个字段，
语义不变。字段含义与三种类型的语义见 3.2。

⚠️ **省略 ≠ 传 null**：显式传 `"repeat": null` 会 **422**（`null` 不是合法的规则对象）。
要「每天都吃」就省略这个字段，或传 `{"type": "daily"}`。

`repeat` 不合法时 **422**（与 `time` 同一类，走参数校验失败那条路）：

| 情况 | 说明 |
|---|---|
| `type` 不在 `daily` / `weekly` / `interval` 里 | 422 |
| `weekly` 但 `days_of_week` 为空 | 422 |
| `days_of_week` 里有不在 1..7 的值 | 422 |
| `interval` 但 `interval_days < 2` | 422 |
| `interval` 但没有 `start_date`（缺锚点） | 422 |
| `interval_days < 1` | 422（0 会在取模时炸掉，绝不能进库） |
| `start_date` / `end_date` 不是 `YYYY-MM-DD` 或不是真实日期 | 422 |
| `end_date` 早于 `start_date` | 422 |

#### 返回示例

```json
{
  "success": true,
  "message": "服药计划创建成功",
  "data": {
    "plan_id": 3,
    "version": 1
  }
}
```

数据库操作失败时返回 `success: false`、`message: "服药计划创建失败"`、`data: null`，
以上业务响应使用 HTTP 200，与现有接口保持一致。

---

### 5.2 获取全部服药计划

#### 请求

```http
GET /plans
```

可选查询参数：

| 参数 | 取值 | 作用 |
|---|---|---|
| `include` | `medicines` | 每一项**额外**带 `medicines` 数组（字段与 `GET /plans/{id}` 完全一致） |

> **不带参数 = 与老契约逐字段一致**（连 `medicines` 键都没有）：
> 老客户端不传这个参数，它不该收到不认识的东西。
>
> `include=medicines` 是为了杀掉客户端的 N+1（以前是「列表 + 每条计划一次详情」，
> 5 台设备 × 10 条计划 = 65 次请求/轮）。**老后端会忽略这个参数**：
> 客户端看到响应里没有 `medicines` 就降级回逐条拉详情。

#### 返回示例

```json
{
  "success": true,
  "message": "获取成功",
  "data": [
    {
      "plan_id": 1,
      "title": "早间服药",
      "time": "08:00",
      "repeat": {
        "type": "daily",
        "days_of_week": [],
        "interval_days": 1,
        "start_date": null,
        "end_date": null
      },
      "version": 1,
      "updated_at": "2026-11-28T09:12:33"
    },
    {
      "plan_id": 2,
      "title": "晚间服药",
      "time": "20:00",
      "repeat": {
        "type": "interval",
        "days_of_week": [],
        "interval_days": 2,
        "start_date": "2026-11-28",
        "end_date": null
      },
      "version": 2,
      "updated_at": "2026-11-28T10:02:11"
    }
  ]
}
```

> **`GET /plans` 的每一项都带 `repeat`**：客户端的远端快照是「列表 + 详情」合并出来的，
> 而详情可能取不到（404）。只有详情上有 `repeat` 的话，客户端拿到的就是空的。

带 `?include=medicines` 时，每一项**额外**带 `medicines`：

```json
{
  "plan_id": 1,
  "title": "早间服药",
  "time": "08:00",
  "repeat": { "type": "daily", "days_of_week": [], "interval_days": 1,
              "start_date": null, "end_date": null },
  "medicines": [
    { "medicine_id": 1, "name": "阿司匹林肠溶片", "count": 1,
      "note": "饭后", "appearance": "白色" }
  ]
}
```

> 没有药物的计划，`medicines` 是**空数组**（不是缺键）。
> 客户端要区分「没有这个字段」（老后端 → 降级拉详情）与「空数组」
> （后端说没有药物）—— 塌成空数组会把老后端的药物全丢掉。

---

### 5.3 修改服药计划

#### 请求

```http
PUT /plans/{plan_id}
```

`plan_id` 为要修改的计划编号。请求体沿用创建计划的字段，完整提交 `title`、`time`、
`repeat` 和 `medicines`。

**可选**字段 `base_version`：客户端**看到**的那个版本号（多设备护栏）。

- 不传 → 行为与老客户端完全一致（最后写入者赢）。
- 传了而服务端已经不是那个版本 → **业务失败**（HTTP 200 + `success: false`）：
  `error_code: "version_conflict"`，`data` 里带回服务端当前的 `version` 与 `updated_at`。
  **不覆盖**——对方设备刚改的内容不能被这一份落后的副本静默盖掉。

`repeat` 与 `medicines` 一样是**全量覆盖**语义：不传 `repeat` 等于把它改回
`daily`，传了就整个换掉。校验规则与创建时完全一样（见 5.1）。

药物明细里的 `appearance` 是可选字段，为空时表示没填外观描述。

它由 **AI 识别药物时自动回填**（见第 9 章 `POST /ai/identify`），供人阅读与展示。
它**不参与身份认定**——身份靠图对图判定。

#### 请求数据

```json
{
  "title": "晚间服药",
  "time": "21:00",
  "repeat": {
    "type": "daily",
    "days_of_week": [],
    "interval_days": 1,
    "start_date": null,
    "end_date": null
  },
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

1. 更新计划的 `title`、`time` 和重复规则，保留 `plan_id`。
2. 删除该计划原有药物列表，再写入请求中的药物；`medicine_id` 会重新分配。`medicines` 可以为空列表，表示清空药物。
3. 上面几步在同一事务中完成，失败时全部回滚。
4. 不修改 `records`：原计划时间、确认时间、状态及已经保存的稍后提醒时间均保留。当天已经确认的计划修改后仍视为已完成。

#### 返回示例

```json
{
  "success": true,
  "message": "服药计划修改成功",
  "data": {
    "plan_id": 3,
    "version": 4,
    "updated_at": "2026-11-28T09:12:33"
  }
}
```

版本对不上时返回（**HTTP 仍是 200**）：

```json
{
  "success": false,
  "message": "计划已在其他设备上修改",
  "error_code": "version_conflict",
  "data": {
    "version": 4,
    "updated_at": "2026-11-28T09:12:33"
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

同时返回这条计划的重复规则 `repeat`（字段含义见 3.2）。它**永远存在**——
连 `daily` 的计划也带这个对象。

药物明细里的 `appearance` 是可选字段，为空时表示没填外观描述。

它由 **AI 识别药物时自动回填**（见第 9 章 `POST /ai/identify`），供人阅读与展示。
它**不参与身份认定**——身份靠图对图判定。

#### 返回示例

```json
{
  "success": true,
  "message": "获取成功",
  "data": {
    "plan_id": 1,
    "title": "晚间服药",
    "time": "20:00",
    "repeat": {
      "type": "weekly",
      "days_of_week": [1, 3, 5],
      "interval_days": 1,
      "start_date": null,
      "end_date": null
    },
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
  "plan_id": 3,
  "verified": true
}
```

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `plan_id` | 数字 | 是 | 服药计划编号 |
| `verified` | 布尔 | 否 | 本次服药是否经过拍照核对。**默认 `false`**——老客户端不传就是没核对过，诚实记录，不猜 |

> **`verified` 是客户端自报的**，后端把它原样存下来。
> 后端**不把它当成凭证**——它不解锁任何能力，也不替代核对本身。
> 它的作用只有一个：让「核对通过」与「跳过核对」在事后复盘时区分得开。
>
> 所以后端对 `verified` 的信任程度，和对 `status`、`confirm_time`、
> `plan_id` 这些字段**是一样的**——这个接口是**镜像**接口，
> 记录的一切都由客户端提供。
> 真正的把关在客户端：**只有走过核对成功路径**才允许写 `verified=true`
> （客户端单测钉住这一点）。

#### 后端操作

后端需要：

1. 找到对应服药计划
2. 保存实际确认时间
3. 判断是否延迟
4. 写入服药记录（含 `verified`）

重复 confirm 的幂等语义不变：已存在的完成记录**不覆盖**其 `verified`
（第一次确认时是什么就是什么）。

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

如果超过一定时间才确认，**可以**记录为：

```text
delayed
```

> ⚠️ **第一版没有实现延迟判定**：`POST /records/confirm` 恒写 `completed`，
> 不管隔了多久确认。`delayed` 与 `unconfirmed` 这两个状态**目前没有任何产生路径**
> ——契约先把它们占住，等「延迟判定阈值」这个产品决策定下来再实现。
>
> 客户端按实现建模：状态里认这两个值（它们可能来自别的客户端或旧数据），
> 但不指望后端会写它们。**别把「没实现」写成「已实现」**——
> 下一个人照着这句话去写测试会直接红。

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

### 8.1 获取服药记录

#### 请求

```http
GET /records
```

可选查询参数：

| 参数 | 类型 | 作用 |
|---|---|---|
| `since_record_id` | int | 只返回 `record_id` 比它大的记录（增量拉取） |
| `limit` | int | 本次最多返回多少条记录 |

**不带参数 = 返回全部记录**，按日期倒序分组，组内按计划时刻正序。
没有「近期」时间窗——标题里的「近期」是历史叫法，**别照着它去实现一个时间窗**。

⚠️ **`limit` 必须按 `record_id` 取，不能按日期取**：按日期排序再 LIMIT 会
**跳过**中间的记录——客户端的游标一前进，那些记录就永远漏了
（老人再也看不到那几天的记录）。

每条记录都带 `record_id`（服务端自增主键，单调、不复用）：
客户端拿它当增量游标，每轮只拉新记录。
⚠️ **老客户端不传参数 → 行为与之前完全一致**（只是每条多一个被忽略的字段）。

每条记录增加 `title`，对应数据库的 `records.plan_title`，表示生成记录时的计划名称快照。
每条记录还带 `verified`，对应数据库的 `records.verified`，表示本次服药是否经过拍照核对。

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
          "record_id": 42,
          "time": "08:00",
          "title": "早间服药",
          "status": "completed",
          "verified": true
        },
        {
          "time": "13:00",
          "title": "午间服药",
          "status": "completed",
          "verified": true
        },
        {
          "time": "20:00",
          "title": "晚间服药",
          "status": "pending",
          "verified": false
        }
      ]
    },
    {
      "date": "2026-09-27",
      "records": [
        {
          "time": "08:00",
          "title": "早间服药",
          "status": "completed",
          "verified": false
        },
        {
          "time": "13:00",
          "title": "午间服药",
          "status": "delayed",
          "verified": true
        },
        {
          "time": "20:00",
          "title": "晚间服药",
          "status": "completed",
          "verified": false
        }
      ]
    }
  ]
}
```

`pending`（snooze 产生的待完成记录）永远是 `verified: false`——
还没确认服用了，谈不上核对过。

---

## 9. AI 识别药物与拍照核对接口

这一章有两个接口，是**两件事**，不要混成一个：

| 接口 | 什么时候用 | 干什么 |
|---|---|---|
| `POST /ai/identify` | **建计划时** | 一张照片 → **照片上印着的药名** + 外观描述 + 片数 + 置信度。**不替用户填药名**，是给用户手输的值「作验证」 |
| `POST /verify-image` | **服用确认时** | 本次照片 + 各味药的参考照片 → **本次照片上的药名对不对** + 是不是同一种药 + 数量对不对 |

**核心思路**：计划里的每一味药在建计划时就**拍一张参考照片**，
这张照片就是核对时的基准。核对时把参考图与本次照片**一起**给模型，
由模型直接回答「这两张图里的是不是同一种药」。

这样**药片的样子**与**数量**就不用靠文字比对来认定了。

⚠️ 但**药名照样要比**（见 9.0）：药名是**核对的前提**，
读出的药名与计划不一致就直接失败。
药盒/药板上印着的药名是「这盒东西就是这味药」的直接证据，
比从片剂外观反推可靠得多。

> ⚠️ **散装药片的老路在严格模式下被堵死了**：
> 盒上没有药名 → 读不出来 → 建计划时**不予通过**。
> 这跟「散装药片第一次有了判「一致」的可靠依据」是两回事：
> 那是**图对图**认「这些片子长得一样」，
> 而**药名前提**要求照片上**有字可读**。

AI 功能定位为**辅助核对**：不改服药计划、不改剂量、不做诊断、
不自动决定用户该吃什么药，也不替代医生或家属确认。

**必填的是「照片」，不是「AI 识别成功」**——AI 挂了、拍糊了，
用户自己手打药名照样能建计划。

### 9.0 药名是「用户说了算，AI 负责验」

> **2026-12-01 起的规则**。

**药名一律由用户手输**，AI 不再回填药名。AI 的活变成两件事：

1. **建计划时**：从参考照片上**读出包装上印着的药名**，
   客户端拿它跟**用户手输的药名**比 ——
   **不一致、或根本没读出来，就不予通过**（不许加入计划）。
2. **核对时**：从**本次照片**上读出药名，
   **必须与计划里的药名一致**，否则**直接返回错误**；
   一致才继续比**药片样子 + 数量**。

> **为什么改**：以前 AI 认错药名，回填一个错名字，用户不留意就存下了，
> 而后面核对只比图，**药名对不对根本没人管** ——
> 药名错了，闹钟照响，提醒页上写的是「维生素C片」，老人吃的是别的药。
> 改成「手输 + AI 验」之后，药名是**用户确认过的**，
> 而核对时**每一次都拿照片上的字去对一遍**。

⚠️ **严格模式的后果**：盒上没有药名（散装药片）→
建计划时读不出来 → **不予通过**。这条散装药片的老路被堵死了
（核对页的例外入口「无法核对，直接标记已服用」仍在，不是死路）。

### 9.1 识别药物（建计划时）

#### 请求

```http
POST /ai/identify
Content-Type: multipart/form-data
```

#### 请求数据

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `image` | 文件 | 是 | 药片或药盒照片。客户端会压缩到长边不超过 1280 像素且小于 900KB |

**服务端的实际上限**（与上面的 900KB 不是一回事）：

| 项 | 上限 | 超了会怎样 |
|---|---|---|
| 单张照片 | 1.5MB | 业务失败「图片太大，请重新拍照」 |
| 整个请求 | 2MB | 业务失败「图片太大，请重新拍照」 |

900KB 是**客户端的压缩目标**，不是服务端的限制。服务端之所以卡得比它紧，
是因为 Starlette 的 `max_part_size` 默认只有 1MB，手机照片必超——
详见 `backend/main.py` 里那几个上限常量。

#### 返回示例

```json
{
  "success": true,
  "message": "识别完成",
  "data": {
    "name": "阿司匹林肠溶片",
    "appearance": "白色圆形片，一面刻有字母",
    "description": "铝塑板包装，白色圆形片，板上印有「阿司匹林肠溶片」",
    "count": 1,
    "confidence": 0.96
  }
}
```

#### 字段说明

| 字段 | 含义 |
|---|---|
| `name` | **照片上印着的药名**（原样照抄）。⚠️ **空字符串 = 没认出药名**（照片上没有药名，或标签看不清）——这时**不许**用「白色圆形片」这类描述短语冒充，那会被客户端误当成「读到了一个叫白色圆形片的药」。**客户端不把它回填到药名框**：药名由用户手输，这个值只用来**跟手输值比对**（见 9.0） |
| `appearance` | 外观描述（颜色、形状、刻字），回填到计划的 `appearance` 字段。**界面不展示**，只参与同步对账 |
| `description` | 一句话的整体描述（包装形态等），仅供显示 |
| `count` | 照片里数出的片数 |
| `confidence` | 识别置信度，0–1。**客户端界面不显示** |

#### 业务失败

业务失败同样使用 HTTP 200，响应体为 `{"success": false, "message": "...", "data": null}`：

| 情况 | message |
|---|---|
| 没收到图片 | 请重新拍照 |
| 图片太大 | 图片太大，请重新拍照 |
| 图片解析失败 | 图片解析失败，请重新拍照 |
| AI 服务未配置 | AI 识别服务未配置 |
| 识别服务暂时不可用 | 识别服务暂时不可用，请稍后重试 |
| 识别结果无法解析 | 识别结果无法解析，请重新拍照 |

⚠️ **认不出药名不是业务失败**：识别不出来会照常返回 `success: true`，
只是 `name` 不准、`confidence` 很低。用户自己打药名就行。

### 9.2 上传照片并核对药片

#### 请求

```http
POST /verify-image
Content-Type: multipart/form-data
```

#### 请求数据

| 字段 | 类型 | 必填 | 说明 |
|---|---|---|---|
| `image` | 文件 | 是 | 本次要吃的药的照片。客户端会压缩到长边不超过 1280 像素且小于 900KB |
| `reference_<i>` | 文件 | 否 | 第 `i` 味药的**参考照片**（建计划时拍的那张） |
| `plan_json` | 文本(JSON) | 是 | 本次要比对的服药计划快照（见下） |
| `plan_id` | 文本(数字) | 否 | 后端的服药计划编号，兜底用（客户端永远发 `plan_json`） |

**服务端的实际上限**（与上面的 900KB 不是一回事）：

| 项 | 上限 | 超了会怎样 |
|---|---|---|
| 单张照片（含每张参考照片） | 1.5MB | 业务失败「图片太大，请重新拍照」 |
| 整个请求 | 32MB | 业务失败「图片太大，请重新拍照」 |

一个核对请求最多带 1 张当前照片 + 10 张参考照片，比识别请求大得多，
所以总上限也大得多。**每张**参考照片都要过 1.5MB 那道关——
某味药没有参考照片时不发那个 part，但发了的就得限大小。

**`reference_<i>` 的下标与 `plan_json.medicines[i]` 一一对应**：

- **靠 part 名带下标对应，不靠 multipart 的先后顺序**——客户端与后端一旦错位就比对错药；
- 某味药**没有参考照片** → 就**没有那个 part**，后端据此认定该味药**无法核对**；
- 多传了（下标超出 `medicines` 范围）→ **忽略**，不算错误。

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
收到本次照片 + 各味药的参考照片
    ↓
确定比对基准（plan_json 优先，其次 plan_id 查库）
    ↓
**一次**模型调用（当前照片 + 全部参考照片一起给模型）
    ↓
模型逐味药回答「本次照片上印着的药名是什么」+「参考照片与本次照片是不是同一种药」
    ↓
**药名前提**：读出的药名必须与计划一致，否则整次核对直接失败
    ↓
自动比较（数量核对 + 身份认定）
    ↓
返回核对结果
```

⚠️ **只调一次模型**，不要每味药调一次——N+1 次调用会让核对页等上一分钟。

#### 药名是核对的前提（硬错误）

模型要为**每味药**读出「**本次照片（第一张）**上属于这味药那部分的
包装/药板上印着的药名」。这个读数有**三态**：

| `read_name` | 含义 | 后果 |
|---|---|---|
| `None` | 模型**没说**（说不准） | 转**人工确认**（既有语义） |
| `""` | 读了，但照片上**没有药名** | **直接失败** |
| `"X"` | 读到了 | 与计划药名比 |

**药名与计划不一致 → 整次核对直接失败**（业务失败，信封里 `success:false`）：

```json
{
  "success": false,
  "message": "照片上的药名是「布洛芬缓释胶囊」，与计划的「阿司匹林肠溶片」不一致，请确认是否拿错了药",
  "data": null
}
```

⚠️ **这跟「说不准」是两件事**，不能混：

- **药名对不上** = 确定不是这味药 → **硬失败**，直接返回错误；
- **模型没说**（`None`）= 说不准 → 转人工确认。

把药名对不上滑进「说不准」那一档，就绕开了「要求严格」的要求。

⚠️ **药名失败时不产出 `differences` 条目** —— 那不是「数量不符」，
是「这不是那味药」。

⚠️ 提示词里必须写明「**不要抄计划里的药名**」：
提示词本来就把计划里的药名告诉了模型，不明确禁止抄，
模型会直接回抄 —— **那样校验就成了空转，什么都验不出来**。

#### 核对成功示例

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
        "source": "reference",
        "appearance": null,
        "matched_name": "阿司匹林肠溶片"
      },
      {
        "name": "维生素C片",
        "count": 2,
        "confidence": 0.93,
        "source": "reference",
        "appearance": null,
        "matched_name": "维生素C片"
      }
    ],
    "differences": [],
    "result_message": "检测结果与当前服药计划一致",
    "needs_manual_confirmation": false,
    "plan_source": "plan_json"
  }
}
```

#### 核对失败示例（数量不符）

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": false,
    "detected": [
      {
        "name": "阿司匹林肠溶片",
        "count": 1,
        "confidence": 0.96,
        "source": "reference",
        "appearance": null,
        "matched_name": "阿司匹林肠溶片"
      },
      {
        "name": "维生素C片",
        "count": 1,
        "confidence": 0.91,
        "source": "reference",
        "appearance": null,
        "matched_name": null
      }
    ],
    "differences": [
      {
        "name": "维生素C片",
        "expected": 2,
        "detected": 1,
        "reason": "count_mismatch"
      }
    ],
    "result_message": "「维生素C片」数量与计划不一致，请重新核对。",
    "needs_manual_confirmation": false,
    "plan_source": "plan_json"
  }
}
```

#### 示例：需要人工确认（某味药没有参考照片）

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": false,
    "detected": [
      {
        "name": "阿司匹林肠溶片",
        "count": 1,
        "confidence": 0.96,
        "source": "reference",
        "appearance": null,
        "matched_name": "阿司匹林肠溶片"
      },
      {
        "name": "维生素C片",
        "count": 0,
        "confidence": 0.0,
        "source": "reference",
        "appearance": null,
        "matched_name": null
      }
    ],
    "differences": [],
    "result_message": "计划中的「维生素C片」没有参考照片，无法核对，请人工确认。",
    "needs_manual_confirmation": true,
    "plan_source": "plan_json"
  }
}
```

#### 示例：模型说不准（低置信度）

```json
{
  "success": true,
  "message": "核对完成",
  "data": {
    "matched": false,
    "detected": [
      {
        "name": "阿司匹林肠溶片",
        "count": 1,
        "confidence": 0.40,
        "source": "reference",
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

⚠️ 这一项**不进 `differences`**——它根本没被认出来，谈不上不一致。

> `result_message` 的**契约是「必须包含那一句固定文案」**，不是「逐字等于这一句」。
> 具体的拼接结果取决于模型怎么回答：模型说不准（`is_same_drug = null`）时，
> 后面还会再跟一句「无法确定参考照片与本次照片是不是同一种药，请人工确认。」。
> **客户端要显示的是后端返回的原文**，别自己拼一句写死的话。

#### 响应字段说明

基础字段：

| 字段 | 类型 | 说明 |
|---|---|---|
| matched | 布尔 | **身份已认定**（模型明确判定是同一种药且置信度够）**且数量都与计划一致**才是 true。只要有需要人工确认的情况，就是 false |
| detected | 数组 | 每味药的判定，每一项包含 `name` / `count` / `confidence` |
| differences | 数组 | 与服药计划的差异，每一项包含 `name` / `expected` / `detected` / `reason` |
| result_message | 字符串 | 面向用户的结果说明 |

扩展字段：

| 字段 | 位置 | 类型 | 说明 |
|---|---|---|---|
| source | `detected[]` | 字符串 | `"reference"` 表示这一轮走的是**图对图**路线（与参考照片比） |
| appearance | `detected[]` | 字符串 | 识别到的外观描述原文（颜色、形状、刻字），可以为 null |
| matched_name | `detected[]` | 字符串 | 这一项**完全通过**时填计划里的药名，否则为 null。界面靠它决定画 ✓ 还是画 ✗ |
| reason | `differences[]` | 字符串 | `"missing"` 计划里有但本次照片里没找到；`"extra"` 拍到了但计划里没有；`"count_mismatch"` 数量对不上 |
| needs_manual_confirmation | 顶层 | 布尔 | 存在**需要人工确认**的情况，**必须由人工确认**。默认 false |
| plan_source | 顶层 | 字符串 | 比对基准来自哪儿：`"plan_json"` 或 `"plan_id"` |

`detected[]` 的细节：

- `name` = **计划里的**药名（界面显示「这次该吃什么」），不是模型读到的名字；
- `count` = 本次照片里这一味药的片数；
- `matched_name` = **只有这一项完全通过时**才填计划里的药名，否则为 `null`。

#### 判定规则

| 情况 | 结果 |
|---|---|
| AI 判定是同一种药 + 片数相等 + 置信度 ≥ 0.60 | **一致**（身份已认定）→ `matched: true` |
| AI 判定是同一种药 + 片数不等 | `differences` 加 `count_mismatch` |
| AI 判定**不是**同一种药 | `differences` 加 `missing`（计划里的这味药没拍到） |
| AI **说不准**（`is_same_drug` 为 null）或置信度 < 0.60 | `needs_manual_confirmation: true`，**不硬判** |
| 当前照片里有不在任何参考图里的药（模型**明确说**有） | `differences` 加 `extra` |
| 模型**没说**有没有计划外的药 | `needs_manual_confirmation: true`，**不下「不一致」的结论** |
| 某味药**没有参考照片** | `needs_manual_confirmation: true`（「计划中的「X」没有参考照片，无法核对，请人工确认。」） |

数量核对与身份认定是**两件事**：

- **数量核对**是自动的（照片里有几片 vs 计划要几片）——它抓得住最常见的用药错误
  （该吃 3 片只摆了 2 片）；
- **身份认定**只看模型对「参考照片与本次照片是不是同一种药」的判定，
  外加足够的置信度。

一句话：**宁可要人工确认，也不能给一个错误的「一致」结论**——
假保证（让老人以为这堆药就是对的）比多一句确认危险得多。

**「模型没说」不等于「没有」。** 凡是要给出肯定结论的字段，
模型必须**明确表态**；表态缺失一律转人工确认。
典型的坑：模型漏掉「有没有计划外的药」这个字段时，把它当成「没有」就会
凭空造出一个「一致」——而模型从来没说过这句话。

#### 低置信度判定规则

- 置信度**低于 0.60** 的判定项算「无法可靠识别」。
- 只要存在这样一项：`matched` **必须为 false**、`needs_manual_confirmation` **必须为 true**、
  `result_message` **必须包含原句**「存在无法可靠识别的药片，请人工确认。」
- 这样一项**不进入 `differences`**。
- **绝不允许把「认不出」当成「认出了」**——宁可要人工确认，也不能给一个错误的「一致」结论。

#### 业务失败

业务失败同样使用 HTTP 200，响应体为 `{"success": false, "message": "...", "data": null}`：

| 情况 | message |
|---|---|
| 没收到图片 | 请重新拍照 |
| 图片太大 | 图片太大，请重新拍照 |
| 图片解析失败 | 图片解析失败，请重新拍照 |
| 计划信息格式不正确 | 计划信息格式不正确 |
| 没有可比对的计划 | 没有可比对的服药计划 |
| AI 服务未配置 | AI 识别服务未配置 |
| 识别服务暂时不可用 | 识别服务暂时不可用，请稍后重试 |
| 识别结果无法解析 | 识别结果无法解析，请重新拍照 |
| **照片上的药名与计划不一致** | 照片上的药名是「X」，与计划的「Y」不一致，请确认是否拿错了药 |
| **照片上看不清药名** | 照片上看不清药名，请拍一张能看清药名的照片 |

需要人工确认时**仍然返回 HTTP 200 + `success: true`**——
那是"核对做完了，但身份没确认"，不是业务失败。
用 `needs_manual_confirmation` 表达，不要塞进业务失败里。

⚠️ **但药名对不上是业务失败**（`success: false`）——
那是「确定不是这味药」，不是「说不准」。两者的区别见 9.2。

---

## 10. AI 低置信度处理

这一版的低置信度表现为「模型**说不准**」，而不是「认出的名字是 unknown」：
判定结果里的 `is_same_drug` 是**三态**——`true`（是同一种药）/ `false`（不是）/ 
`null`（**说不准**）。`null` 与 `false` 是两件事，混起来就是硬判。

例如模型对某味药的回答是：

```json
{"index": 0, "is_same_drug": null, "count": 1, "confidence": 0.52}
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

- 置信度**低于 0.60** 的判定项算「无法可靠识别」。
- 只要存在这样一项：`matched` **必须为 false**、`needs_manual_confirmation` **必须为 true**、
  `result_message` **必须包含原句**「存在无法可靠识别的药片，请人工确认。」
- 低置信度项**不进入 `differences`**（保持本节的形状）。
- **绝不允许把「认不出」当成「认出了」**——宁可要人工确认，也不能给一个错误的「一致」结论。

「需要人工确认」不只发生在低置信度时，还发生在：

1. **模型说不准**（`is_same_drug` 是 `null`）——只提示人工确认，**不下「不一致」的结论**；
2. **某味药没有参考照片**——压根没法核对。

统一的原则是：**宁可要人工确认，也不能给一个错误的「一致」结论。**

---
## 11. 模拟数据（JSON 样例）

一份 `GET /plans/today` 的完整返回，用于本地调试与联调：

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
        {"medicine_id": 1, "name": "A类药物", "count": 1},
        {"medicine_id": 2, "name": "B类药物", "count": 2}
      ],
      "status": "pending",
      "repeat": {
        "type": "daily",
        "days_of_week": [],
        "interval_days": 1,
        "start_date": null,
        "end_date": null
      }
    },
    "plans": [
      {"plan_id": 1, "time": "08:00", "status": "completed"},
      {"plan_id": 2, "time": "13:00", "status": "completed"},
      {"plan_id": 3, "time": "20:00", "status": "pending"}
    ]
  }
}
```

⚠️ `time` 必须是**补零**的 `HH:MM`——后端用字符串比较挑"下一顿"，
`"9:00"` 会排在 `"10:00"` 后面而挑错。

---

## 12. 第一版接口清单

| 方法 | 接口 | 功能 |
|---|---|---|
| GET | `/plans/today` | 获取今日服药计划（**只返回今天该吃的**） |
| GET | `/plans` | 获取全部服药计划（`?include=medicines` 可顺带取回药物明细） |
| GET | `/plans/{plan_id}` | 获取指定服药计划详情及药物 |
| POST | `/plans` | 创建服药计划 |
| PUT | `/plans/{plan_id}` | 修改服药计划 |
| DELETE | `/plans/{plan_id}` | 删除服药计划并保留历史记录 |
| POST | `/records/confirm` | 确认已服药 |
| POST | `/records/snooze` | 设置稍后提醒 |
| GET | `/records` | 获取历史服药记录 |
| POST | `/ai/identify` | AI 识别药物（multipart 上传图片） |
| POST | `/verify-image` | AI 拍照核对（multipart 上传当前照片 + 参考照片 + 计划快照） |

---

## 13. 实现状态

> 这一节原来写的是「当前开发顺序」——那是 2026-09/10 的**计划**，
> 现在全部做完了，写着"待办"会误导人。现状如下。

### 后端

**11 个端点全部实现**（清单见第 12 章），`backend/tests/` 里有 129 个接口用例
与 54 个 AI 模块用例。AI 走**云端 + mock 双实现**，由 `SMA_AI_*` 环境变量切换
（地址、密钥、模型名**三者齐全**才走云端；`SMA_AI_MOCK` 非空强制走假实现）。

**服药计划的重复规则已实现**（`daily` / `weekly` / `interval`，见 3.2）：
计划带一个重复规则，`GET /plans/today` 按它过滤出今天该吃的计划。
老库启动时自动补列迁移（`plans` 表加 5 列），老计划按「每天」读出来。

### 客户端

原生 Android（Kotlin + Jetpack Compose），**本地优先**：计划与记录存在手机本地，
后端是远端镜像。界面永远读本机库，联网时把本地改动同步回去。

### 第一版**没有**做的

| 项 | 现状 |
|---|---|
| 延迟判定（`delayed`） | 没实现，`confirm` 恒写 `completed`（见 6.1） |
| `unconfirmed` 的产生时机 | 没实现，没有产生路径 |
| 鉴权 / 多用户 | 不做，见 2.4 |
| 参考照片上云 | 不做。参考照片只在本机，**第二台设备同步来的计划核不了** |
| 「近期」记录时间窗 | 没做，`/records` 是全表返回（见 8.1） |

---

## 14. 第一版目标

第一版前后端联调完成后，应能够实现：

```text
用户录入服药计划（每味药拍一张参考照片）
        ↓
首页显示今日计划
        ↓
到时间进入提醒流程
        ↓
用户拍照核对（参考照片 vs 本次照片）
        ↓
核对通过后确认已服用
        ↓
系统保存记录
        ↓
历史页面查看记录
```

AI 视觉识别在基础系统稳定后再逐步完善。
