# 仓库结构与文档整理 —— 设计说明

> 编写日期：2026-11-26
>
> 范围：结构重组 + 文档增删改 + 轻量代码整理（补包约定、gitignore 修正）。
> **不改业务行为**——后端契约、客户端逻辑、UI 一律不动。

---

## 1. 意图与 why

这个仓库已经历了两代前端（Flutter → 原生 Kotlin），一代 AI 方案（OpenCV/YOLO 设想 →
`ai/` 包的 VLM 实现）。每次换代都留下了**过时但仍在仓库里**的东西：文档说 Flutter、
文档说 OpenCV、skill 让你跑一个已不存在的 `app/` 目录、空的 README 占位。

这些不是"洁癖问题"，是**会误导人的陷阱**：

| 现状 | 后果 |
|---|---|
| `docs/api_design.md:5` 说"约定 Flutter App 前端" | 读者以为契约是给 Flutter 定的，照着 Dart 写 |
| `docs/requirements.md:15` 说"AI 用 OpenCV、YOLO" | 与实际实现（`ai/` 包 + VLM）完全对不上 |
| `.claude/skills/run-app/SKILL.md` 让你 `cd app && fvm flutter run` | `app/` 目录**根本不存在**，skill 必失败 |
| `README.md` 快速开始漏装 `python-multipart` | 照做装完，AI 两个端点直接 500（`python-multipart` 是硬依赖） |
| `README.md` 说散装药片"靠计划里人工填的「外观描述」来对" | 与最新路线冲突（核对时**身份认定只看图对图**判定，`ai/prompt.py` 的比对提示词里根本没有 `appearance` 字段） |
| `AGENTS.md` 说 backend"一行未改" | 实际已加了两个 AI 端点 + 两轮迁移，agent 会据此做错判断 |
| `AGENTS.md` 的 `SMA_AI_MOCK` 漏了 `extra` 模式 | 测试时选了不存在的模式，行为静默回退到 `echo` |

目标是：**让每份文档说的都是现在的事实**，且新增的文档符合社区通用规范
（README 索引、CONTRIBUTING、CHANGELOG、.editorconfig、.gitattributes）。

### 非目标

- 不重划 Android 的包边界（`data/` `domain/` `ui/` 现状合理）
- 不动后端契约、不动客户端 UI、不动算法
- 不引入 CI / lint / pre-commit（仓库明确没有，AGENTS.md 也说了"不要假设存在"）
- 不加 LICENSE（私有项目）

---

## 2. 现状盘点（证据）

以下都是**已核实**的事实，不是推测。

### 2.1 目录与文件

```
仓库根/
├── AGENTS.md              487 行，仓库最有价值的资产
├── README.md              58 行，文档表格已过时
├── ai/                    Python 包（有 __init__.py）
│   └── README.md          ← 0 字节空文件
├── android/               Gradle 工程
├── backend/               FastAPI（**无 __init__.py**）
│   ├── README.md          ← 0 字节空文件
│   └── tests/             （**无 __init__.py**）
├── docs/
│   ├── api_design.md      1168 行，契约主文档
│   ├── page_design.md     557 行，现状良好
│   ├── requirements.md    295 行，含过时技术选型
│   ├── android_client_design.md  413 行
│   └── superpowers/       4 个文件，**全是 Flutter 时代的**
├── legacy/flutter-app/    归档的 Flutter 工程
└── .claude/skills/run-app/SKILL.md   ← 整篇 Flutter 时代，引用了不存在的目录
```

### 2.2 待删文件的引用者

删除 `docs/superpowers/` 下 4 个文件会打断三处引用，必须同步修：

- `docs/android_client_design.md:4` → 指向 `2026-10-11-flutter-base-scaffold-design.md`
- `legacy/flutter-app/README.md:5-6` → 指向该 spec 与对应 plan
- `legacy/flutter-app/README.md:47-48` → 指向 `2026-10-14-flutter-backend-wiring-design.md` 与 plan

删除 `.claude/skills/run-app/SKILL.md` 会打断：

- `legacy/flutter-app/README.md:35` → "流程见仓库根的 `.claude/skills/run-app/SKILL.md`"

### 2.3 gitignore 的隐患（实测）

根 `.gitignore` 是 GitHub Python 模板，其中 `lib/` `lib64/` `share/` `var/` `build/`
是**无锚点通配**——匹配任意层级同名目录。实测：

```
$ git check-ignore -v legacy/flutter-app/lib/app.dart
.gitignore:1:lib/    legacy/flutter-app/lib/app.dart
```

后果：Flutter 归档的 `lib/` 被根规则误伤，他们只好在 `legacy/flutter-app/.gitignore`
里补一条 `!lib/` 反向规则救回来。能工作，但**脆**——该文件里那段注释本身就写着
"Root repo .gitignore has a generic `lib/` rule for Python site-packages"，
说明这是一个已知的、靠补丁维持的隐患。

### 2.4 包约定不一致

`ai/` 有 `__init__.py`，`backend/` 与 `backend/tests/` 没有。`backend/` 现在靠
PEP 420 隐式命名空间包工作（`from backend.database import ...` 确实能跑），
但同仓两种约定，且 `backend/tests/` 没有 `__init__.py` 时 `unittest` 的发现行为依赖
隐式命名空间。

**已实测**：补上 `backend/__init__.py` 与 `backend/tests/__init__.py` 后，
`backend.tests.test_api`（88 用例）与 `backend.tests.test_ai`（42 用例）**全绿**。

### 2.5 其它

- `android/.kotlin/`（Kotlin 编译守护进程的会话目录）**未被任何规则忽略**——
  `.gradle/` 与 `build/` 都忽略了，就漏了它。
- `android/gradlew.bat` 是 **CRLF** 行尾。`.gitattributes` 若无脑设 `* text=auto eol=lf`
  会把它归一化成 LF，**Windows 上 `gradlew.bat` 会坏**。
- `docs/requirements.md` 与 `docs/api_design.md` 存在**行尾双空格**（Markdown 硬换行），
  `.editorconfig` 若对 `*.md` 设 `trim_trailing_whitespace=true` 会破坏硬换行。
- `docs/api_design.md:1071` 起的整段是 **Dart 写的 mock 数据**，后端早已完成，
  客户端也不再是 Dart。更糟的是**它的字段名和真实契约对不上**：
  mock 用 `next_time` / `today_status`，真实 `GET /plans/today` 返回的是
  `date` / `next_plan` / `plans`（`backend/main.py:134`）。这是一份从来就没对上契约的
  假数据，谁照着它写客户端就会写错字段。
- `README.md` 快速开始：`pip install fastapi uvicorn pydantic` —— **漏了
  `python-multipart`**。它不只是 `UploadFile` 的依赖，`starlette.request.form()`
  本身也要它，缺了 AI 两个端点直接 500。

---

## 3. 决策（已与用户确认）

| 决策点 | 结论 |
|---|---|
| 改动范围 | 结构 + 轻量代码整理（不碰业务逻辑） |
| LICENSE | 不加，保持私有 |
| Flutter 历史文档（`docs/superpowers/` 4 个文件） | **直接删除** |
| `ai/README.md` / `backend/README.md` 空文件 | **填成真正的模块文档** |
| `run-app` skill | **删除** |
| 根目录新增 | `CONTRIBUTING.md`、`.editorconfig`、`.gitattributes`、`CHANGELOG.md` |
| `docs/requirements.md` | **移到 `docs/archive/`** |
| `docs/` 布局 | **保持扁平，只加索引**（`docs/README.md`） |

### 关于 `docs/superpowers/` 目录的去向

4 个历史文件被删后目录不空——**本次的设计稿与实施计划本身就写在这里**
（`docs/superpowers/specs/` 与 `docs/superpowers/plans/` 是 superpowers 工具的约定位置）。
目录继续存在，但语义从"Flutter 时代归档"变成"当前工作区"，`AGENTS.md` 与
`README.md` 里的描述都要跟着改。

---

## 4. 变更清单

### 4.1 新增文件

| 文件 | 内容 |
|---|---|
| `docs/README.md` | 文档索引：每份文档一行说明 + 何时该看它；含"归档区"一节指向 `docs/archive/` |
| `docs/archive/README.md` | 归档区说明：这里放什么、为什么不删、标准是什么 |
| `CONTRIBUTING.md` | 环境准备、两条测试命令、提交规范、分支策略、文档同步规则 |
| `CHANGELOG.md` | Keep a Changelog 格式；`[Unreleased]` 段留给本次整理；历史按日期 + Conventional Commits 分组 |
| `.editorconfig` | 缩进/行尾/末行换行/UTF-8；Kotlin 与 Python 4 空格，YAML/JSON 2 空格；**`*.md` 不 trim 行尾空格** |
| `.gitattributes` | `* text=auto`；`*.bat text eol=crlf`（保住 `gradlew.bat`）；jar/apk/db/png 等 binary |
| `backend/__init__.py` | 包声明 + 一行 docstring（与 `ai/__init__.py` 对称） |
| `backend/tests/__init__.py` | 包声明（让 unittest 的发现行为不依赖隐式命名空间） |

### 4.2 移动

| 从 | 到 | 附加动作 |
|---|---|---|
| `docs/requirements.md` | `docs/archive/requirements.md` | 顶部加归档 banner：说明这是历史基线、当前技术选型已变（原生 Kotlin + `ai/` 包），并指向 `docs/android_client_design.md`。**正文原貌保留**——归档文档的价值在于记录"当初为什么这么设计"，改正文会篡改历史 |

### 4.3 删除

| 删除 | 理由 |
|---|---|
| `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` | Flutter 时代，已被 `legacy/flutter-app/` 的代码本身承载 |
| `docs/superpowers/specs/2026-10-14-flutter-backend-wiring-design.md` | 同上 |
| `docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md` | 同上 |
| `docs/superpowers/plans/2026-10-14-flutter-backend-wiring.md` | 同上 |
| `.claude/skills/run-app/SKILL.md` | 整篇 Flutter 时代，引用不存在的 `app/` 目录；内容已被 `AGENTS.md`「本机环境注意事项」覆盖 |

删除后 `.claude/` 目录在 Git 层面随之消失（Git 不跟踪空目录）。

### 4.4 修改

**`README.md`**
- 快速开始：改为 `.venv/bin/python -m pip install -r backend/requirements.txt`
  （补上 `python-multipart` 这个硬依赖）
- AI 模块描述：把"认的是**药盒上的中文药名**或**散装药片的外观描述**（后者靠计划里
  人工填的「外观描述」来对）"改为与最新路线一致——
  **识别**（建计划时）读药盒上的中文药名或散装药片的外观描述；
  **核对**（服用前）判定身份**只看「图对图」**（参考照片 vs 本次照片），
  散装药片靠颜色/形状/刻字/大小是否一致来判断，不读药名文字，
  计划里的「外观描述」也不参与判定
- 文档表格：更新为新的 `docs/` 布局，加入 `docs/README.md`、`CONTRIBUTING.md`、
  `CHANGELOG.md`；`requirements.md` 指向 `docs/archive/`
- 文档表格后补一行指向 `AGENTS.md`（仓库的"给 agent 的说明书"，含全部踩坑记录）

**`AGENTS.md`**（只改事实性陈述，**不删任何一条"关键陷阱"**）
- 仓库结构 · `backend/`：删掉"**一行未改**"（实际已加两个 AI 端点 + 两轮迁移），
  补上 `tests/test_ai.py`（现在有**两个**测试模块，不是"唯一测试模块"）
- 仓库结构 · `android/`：补 `data/media/`（拍照压缩、参考照片仓库）、
  `data/prefs/`（`SettingsStore`）、`config/`（`ApiConfig`）、
  `domain/model/`（领域模型）、`ui/verify/`（拍照核对页）、`ui/reminder/`（提醒页）
- 仓库结构 · `docs/`：删掉"`superpowers/`（归档的 Flutter 时代用）"，
  改为"`superpowers/`（superpowers 工具的 spec / plan 工作区）"，
  `requirements.md` 改指 `docs/archive/requirements.md`
- `SMA_AI_MOCK` 取值列表：补上漏掉的 **`extra`**（实际有 6 个模式：
  `echo`/`different`/`mismatch`/`extra`/`short`/`unknown`）
- `ai/` 能力描述：补上第三个能力 `compare()`（纯函数比对，`ai/compare.py`），
  改为 `identify()` / `judge()` / `compare()`

**`docs/api_design.md`**（契约语义不动，只清过时措辞）
- §1："本文件用于约定 Flutter App 前端与后端之间的数据交互格式"
  → "本文件用于约定客户端与后端之间的数据交互格式"
- §11「前端第一阶段可以使用的模拟数据」：整段 Dart 代码 → 换成**真实 API 形状**的
  JSON 样例。⚠️ 注意：原 Dart mock 的字段名（`next_time` / `today_status`）
  **和真实契约对不上**——真实 `GET /plans/today` 返回的是
  `date` / `next_plan` / `plans`（`backend/main.py:134`）。所以这不是"Dart 转 JSON"
  的格式转换，而是**把一份从来就没对上契约的假数据换成真的**。
  标题改为「11. 模拟数据（JSON 样例）」
- §13："### Flutter App 前端" → "### 客户端"

**`docs/android_client_design.md`**
- 顶部引用已删 spec 的那句，改指 `legacy/flutter-app/`（Flutter 工程本身）
  与本仓库 `docs/` 下的现行文档

**`legacy/flutter-app/README.md`**
- 三处指向已删 spec/plan 的引用 → 改为"原始设计与实施记录已随主仓库整理移除；
  代码本身保留在此作为对照参考"
- 一处指向已删 skill 的引用 → 改为指向 `AGENTS.md`「本机环境注意事项」

**`android/.gitignore`**
- 补 `.kotlin/`（与 `.gradle/`、`build/` 并列）

**根 `.gitignore`**
- 把会误伤其它工程同名目录的通配**锚定到仓库根**：
  `lib/` → `/lib/`、`lib64/` → `/lib64/`、`share/` → `/share/`、`var/` → `/var/`、
  `build/` → `/build/`、`include/` → `/include/`、`dist/` → `/dist/`、
  `downloads/` → `/downloads/`、`eggs/` → `/eggs/`、`wheels/` → `/wheels/`、
  `sdist/` → `/sdist/`、`parts/` → `/parts/`、`htmlcov/` → `/htmlcov/`、
  `cover/` → `/cover/`
- **保留** `*.db`（`AGENTS.md` 明文写了这个规则，且 `backend/medication.db`
  确实该被忽略）

**`legacy/flutter-app/.gitignore`**
- 删掉 `!lib/` 反向补丁及其注释块——根规则锚定后不再需要，
  这条补丁正是"靠补丁维持的隐患"本身

### 4.5 明确不做

- 不改后端任何一行业务代码
- 不改 Android 任何一行业务代码（只加 `backend/__init__.py` 两个包声明文件）
- 不改 `AGENTS.md` 的"关键陷阱"章节——那是这个仓库最有价值的部分
- 不改 `docs/api_design.md` 的接口定义、字段、状态语义
- 不删 `docs/page_design.md`、`docs/android_client_design.md`（现状良好）

---

## 5. 影响面分析

### 5.1 引用完整性

删除与移动后，仓库内所有指向被删/被移文件的链接必须仍能解析。逐条清单：

| 来源 | 目标 | 处置 |
|---|---|---|
| `docs/android_client_design.md:4` | 已删 spec | 改指 `legacy/flutter-app/` |
| `legacy/flutter-app/README.md:5-6` | 已删 spec + plan | 改为"已移除"说明 |
| `legacy/flutter-app/README.md:35` | 已删 skill | 改指 `AGENTS.md` |
| `legacy/flutter-app/README.md:47-48` | 已删 spec + plan | 改为"已移除"说明 |
| `README.md:54` | `docs/requirements.md` | 改指 `docs/archive/requirements.md` |
| `README.md` 文档表格 | — | 补 `docs/README.md` 等新条目 |
| `AGENTS.md:34-35` | `docs/` 结构描述 | 同步更新 |
| `AGENTS.md` §仓库 | `requirements.md` | 同步更新 |
| `VerifyImageScreen.kt:497` | `docs/api_design.md` 第 10 章 | **不受影响**（§10 不动） |

`docs/api_design.md` 的章节编号**保持不变**——删掉的 §11 内容改为 JSON 样例而非删除整节，
以免打断 `VerifyImageScreen.kt` 里"第 10 章"的引用。

### 5.2 行为影响

**零**。逐项核对：

| 变更 | 行为影响 |
|---|---|
| `backend/__init__.py` + `backend/tests/__init__.py` | 无（已实测 130 个用例全绿） |
| `.gitignore` 锚定 | 无（只影响未跟踪文件的忽略判定） |
| `.gitattributes` | 无（不改工作区现有内容，只影响将来的 checkout） |
| `.editorconfig` | 无（只影响编辑器行为） |
| 文档改写 | 无 |
| 删除 4 个 spec/plan + 1 个 skill | 无（skill 非代码路径依赖） |

### 5.3 风险与对策

| 风险 | 概率 | 对策 |
|---|---|---|
| 锚定 `build/` 后某个构建产物不再被忽略 | 中 | 逐条 `git check-ignore -v` 验证：`android/build/`、`android/app/build/`（由 `android/.gitignore` 的 `build/` 覆盖）、`legacy/flutter-app/build/`（由 legacy 的 `/build/` 覆盖）。改完用 `git status --ignored` 前后对比 |
| `.gitattributes` 的 `* text=auto` 误伤 `gradlew.bat` | 中 | 显式 `*.bat text eol=crlf`；改完跑 `git diff --stat` 确认工作区无内容变化（只有归一化才需 `git add --renormalize`，本次**不做**） |
| `.editorconfig` trim 掉 Markdown 硬换行 | 中 | `*.md` 设 `trim_trailing_whitespace = false`（`docs/requirements.md`、`docs/api_design.md` 确实有行尾双空格） |
| 删掉 `!lib/` 后 Flutter 归档的 `lib/` 被误忽略 | 低 | 锚定后根规则本就不匹配 `legacy/flutter-app/lib/`；用 `git check-ignore` 实测确认，且 `legacy/flutter-app/lib/` 下的文件**已在 Git 索引中**（已跟踪文件不受 gitignore 影响） |
| 文档表格里的链接指错 | 中 | 改完逐个 `test -e` 校验每个链接目标存在 |

---

## 6. 验证方式

整理类改动没有"新功能"，验证 = **不破坏现状** + **不遗留断链**。

### 6.1 后端

```bash
.venv/bin/python -m unittest backend.tests.test_api -v    # 88 用例
.venv/bin/python -m unittest backend.tests.test_ai -v      # 42 用例
```

**基线**：改动前已跑过，88 + 42 全绿（`backend.tests.test_ai` 是在补 `__init__.py`
的临时副本上验证的）。改动后必须同样全绿。

### 6.2 客户端

```bash
cd android && ./gradlew :app:testDebugUnitTest
```

只加了两个 Python 的 `__init__.py`，Android 侧零改动，理论上不受影响；但
`backend/__init__.py` 的存在不影响 Gradle 构建。**仍要跑一遍**确认环境正常
（`~/.gradle/caches` 可能为空，预留时间）。

### 6.3 链接完整性

写一个一次性检查脚本，遍历仓库所有 `*.md`，抽出相对链接，逐一验证目标存在
（链接相对于**所在文件**解析，不是相对仓库根——这是 shell 一行流容易搞错的地方）：

```python
# /tmp/checklinks.py —— 不进仓库
import os, re, sys
LINK = re.compile(r'\[[^\]]*\]\(([^)\s]+)\)')
SKIP = {'.git', 'build', '.gradle', '.venv', '.dart_tool', '.idea', '__pycache__'}
bad = []
for dirpath, dirnames, filenames in os.walk('.'):
    dirnames[:] = [d for d in dirnames if d not in SKIP]
    for fn in filenames:
        if not fn.endswith('.md'):
            continue
        path = os.path.join(dirpath, fn)
        text = open(path, encoding='utf-8').read()
        for m in LINK.finditer(text):
            target = m.group(1)
            if target.startswith(('http://', 'https://', 'mailto:', '#')):
                continue
            target = target.split('#')[0]
            if not target:
                continue
            cand = os.path.normpath(os.path.join(dirpath, target))
            if not os.path.exists(cand):
                bad.append((path, target))
for path, target in bad:
    print(f"断链: {path} -> {target}")
print(f"共 {len(bad)} 处断链")
sys.exit(1 if bad else 0)
```

**基线**：改动前跑过，**0 处断链**（现状是干净的）。改动后必须仍为 0。

### 6.4 gitignore 语义

改动前后各跑一次 `git status --porcelain --ignored`，**逐行 diff**——
必须完全一致（只允许新增 `.kotlin/` 一条忽略）。

```bash
git status --porcelain --ignored | sort > /tmp/ignored_after.txt
diff /tmp/ignored_before.txt /tmp/ignored_after.txt
```

### 6.5 行尾不变

```bash
git diff --stat    # 期望：只出现本次有意修改的文件
file android/gradlew.bat   # 期望：仍带 CRLF
```

---

## 7. 提交策略

当前工作区有**大量未提交改动**（30+ 个已修改文件 + 6 个未跟踪文件），
是"拍照核对"功能的在途工作。整理改动**不应**与它混在一个提交里。

提交顺序：

1. **先**把在途功能工作提交掉（或至少 stash 隔离），让工作区干净
2. **再**按逻辑分组提交本次整理：

| 提交 | 内容 |
|---|---|
| `docs: 删掉 Flutter 时代的历史设计文档` | 4 个 spec/plan 的删除 + 所有引用同步 + `docs/archive/` 归位 |
| `docs: 补齐通用规范文档` | `CONTRIBUTING.md`、`CHANGELOG.md`、`.editorconfig`、`.gitattributes`、`docs/README.md`、两个模块 README |
| `docs: 订正过时的事实陈述` | `api_design.md` 的 Flutter 措辞、`AGENTS.md` 的 backend/结构/mock/能力、README 的依赖与 AI 路线 |
| `chore: 修正 gitignore 的通配锚定` | 根 `.gitignore` + `android/.gitignore` + legacy 的 `!lib/` 补丁移除 |
| `chore(backend): 补上缺失的包声明` | `backend/__init__.py` + `backend/tests/__init__.py` |

第 1 项单独成一个提交，是因为它包含**删除**——一旦和其它改动混在一起，
review 时看不见"哪些行消失了"。

---

## 8. 完成标准

- [ ] `backend.tests.test_api` 88 用例、`backend.tests.test_ai` 42 用例全绿
- [ ] `cd android && ./gradlew :app:testDebugUnitTest` 通过
- [ ] 所有 `*.md` 的相对链接无断链（6.3 的脚本无输出）
- [ ] `git status --porcelain --ignored` 前后 diff 只多 `.kotlin/`
- [ ] `android/gradlew.bat` 仍是 CRLF
- [ ] `docs/` 下无任何文件把现状描述为 Flutter / OpenCV / YOLO
- [ ] `AGENTS.md` 中 backend、mock 取值、ai 能力、目录结构四处陈述与实现一致
- [ ] 仓库内无 0 字节的占位文件
- [ ] `AGENTS.md` 的"关键陷阱"章节**一字未删**
