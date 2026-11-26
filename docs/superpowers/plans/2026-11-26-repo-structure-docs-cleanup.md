# 仓库结构与文档整理 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让仓库里每份文档说的都是现在的事实，补齐社区通用规范文件，消除会误导人的过时内容与隐患。

**Architecture:** 纯文档 + 配置文件重组，**零业务行为变更**。分五个可独立评审的提交：删除 Flutter 历史文档 → 补通用规范文件 → 订正过时事实陈述 → 修 gitignore 通配锚定 → 补 backend 包声明。每个提交自带验证步骤。

**Tech Stack:** Markdown、Git、`.editorconfig`、`.gitattributes`、Python（`unittest`）

**Spec:** `docs/superpowers/specs/2026-11-26-repo-structure-docs-cleanup-design.md`

---

## Global Constraints

以下约束适用于**每一个**任务，不需在任务里重复：

- **零业务行为变更**：不改正后端任何一行业务代码，不改 Android 任何一行业务代码。
  唯一新增的代码文件是 `backend/__init__.py` 与 `backend/tests/__init__.py`（两个包声明）。
- **`AGENTS.md` 的「关键陷阱」章节一字不删**：只修事实性陈述（backend 改动历史、
  `SMA_AI_MOCK` 取值、ai 能力数量、目录结构）。
- **不引入 CI / lint / pre-commit / Docker / `.env` 示例**：仓库明确没有，
  `AGENTS.md` 也写明"不要假设存在这些"。
- **不加 `LICENSE`**：私有项目。
- **`docs/api_design.md` 的章节编号保持不变**：§11 的内容**替换**而非删节，
  因为 `android/app/src/main/java/com/smartmedication/assistant/ui/verify/VerifyImageScreen.kt:497`
  引用了「第 10 章」。
- **后端契约语义不动**：接口定义、字段名、状态语义（`pending`/`completed`/`delayed`/`unconfirmed`）
  一律不改。
- **提交信息用中文正文 + Conventional Commits 前缀**（仓库既有风格）。
- **所有验证命令从仓库根目录执行**（后端命令）；Gradle 命令在 `android/` 下执行。

## Review Focus

以下五类输入/情形是设计稿暗示、但没有任务的自带测试能覆盖的——它们最可能真的咬人。
每一条都已指派给拥有相关代码的任务，由该任务自己的步骤负责验证。

| # | 输入 / 情形 | 合理预期 | 归属任务 |
|---|---|---|---|
| 1 | 在 Windows 上执行 `gradlew.bat` | 脚本仍可执行（不能被 `.gitattributes` 归一化成 LF） | Task 2 |
| 2 | 用 `docs/api_design.md` §11 的样例写客户端 | 字段名对得上真实 `GET /plans/today` 的返回 | Task 3 |
| 3 | 全新 clone 后按 `README.md` 快速开始装依赖 | `POST /ai/identify` 与 `POST /verify-image` **不 500** | Task 3 |
| 4 | 照 `README.md` 建一个服药计划再拍照核对 | 散装药片（无药盒文字）也能判出一致——核对只靠图对图 | Task 3 |
| 5 | 在 `legacy/flutter-app/` 下新增一个 `lib/` 下的 Dart 文件 | 文件**被 Git 跟踪**（不被根 `lib/` 规则误伤） | Task 4 |

---

## 文件结构

| 文件 | 动作 | 职责 |
|---|---|---|
| `docs/README.md` | 新建 | 文档索引：每份文档一行说明 + 何时该看它 |
| `docs/archive/README.md` | 新建 | 归档区说明：放什么、为什么不删、标准是什么 |
| `docs/archive/requirements.md` | 由 `docs/requirements.md` 移动 | 第一版需求基线（历史），顶部加归档 banner |
| `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` | 删除 | Flutter 时代设计 |
| `docs/superpowers/specs/2026-10-14-flutter-backend-wiring-design.md` | 删除 | Flutter 时代设计 |
| `docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md` | 删除 | Flutter 时代实施计划 |
| `docs/superpowers/plans/2026-10-14-flutter-backend-wiring.md` | 删除 | Flutter 时代实施计划 |
| `.claude/skills/run-app/SKILL.md` | 删除 | Flutter 时代的 skill，引用不存在的 `app/` 目录 |
| `CONTRIBUTING.md` | 新建 | 上手指引：环境、测试、提交、分支、文档同步 |
| `CHANGELOG.md` | 新建 | Keep a Changelog 格式，按日期 + Conventional Commits 分组 |
| `.editorconfig` | 新建 | 缩进 / 行尾 / 末行换行 / UTF-8 |
| `.gitattributes` | 新建 | 行尾归一 + 二进制标记 |
| `backend/__init__.py` | 新建 | 包声明（与 `ai/__init__.py` 对称） |
| `backend/tests/__init__.py` | 新建 | 包声明 |
| `README.md` | 修改 | 快速开始依赖、AI 路线描述、文档表格 |
| `AGENTS.md` | 修改 | 仓库结构、`SMA_AI_MOCK` 取值、ai 能力数量 |
| `docs/api_design.md` | 修改 | §1 措辞、§11 换成真实形状的 JSON、§13 标题 |
| `docs/android_client_design.md` | 修改 | 顶部指向已删 spec 的那句 |
| `legacy/flutter-app/README.md` | 修改 | 四处指向已删文件/skill 的引用 |
| `.gitignore` | 修改 | 无锚点通配改为锚定到仓库根 |
| `android/.gitignore` | 修改 | 补 `.kotlin/` |
| `legacy/flutter-app/.gitignore` | 修改 | 移除 `!lib/` 反向补丁 |

---

## Task 0: 隔离在途工作（前置，非交付物）

**Files:** 无文件改动（只操作 Git 状态）

**Interfaces:**
- Consumes: 无
- Produces: 干净的工作区，供 Task 1–5 独占

> **为什么必须先做**：当前工作区有 **30+ 个已修改文件 + 6 个未跟踪文件**，
> 是"拍照核对"功能的在途工作。若不隔离，整理改动会与它混进同一个提交，
> review 时既看不见"哪些行消失了"，也无法单独验证整理的效果。

- [ ] **Step 1: 确认在途改动的范围**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git status --short
git log --oneline -1
```

**Expected**: 输出一批 ` M` 与 `??` 条目（拍照核对相关），最后一条提交是
`docs: 仓库结构与文档整理的设计说明`。

- [ ] **Step 2: 把在途工作提交为一个独立提交**

```bash
git add -A
git commit -m "$(cat <<'EOF'
feat: 拍照核对链路的在途工作

整理前先把在途改动提交掉，避免与仓库结构整理混在一个提交里。

Co-Authored-By: Claude <noreply@anthropic.com>
EOF
)"
```

**Expected**: 提交成功，工作区干净（`git status --short` 无输出）。

> **若用户不希望提交在途工作**：改用 `git stash push -u -m "wip: 拍照核对在途"`，
> 完成 Task 1–5 后再 `git stash pop`。**不要**用 `git checkout .` 丢弃——
> 那是不可逆的。

- [ ] **Step 3: 记录基线，供后续对比**

```bash
git status --porcelain --ignored | sort > /tmp/sma_ignored_before.txt
wc -l /tmp/sma_ignored_before.txt
```

**Expected**: 输出一行数字（记录被忽略项的数量，Task 4 之后要与它对比）。

---

## Task 1: 删除 Flutter 时代的历史文档，修正所有引用

**Files:**
- Delete: `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md`
- Delete: `docs/superpowers/specs/2026-10-14-flutter-backend-wiring-design.md`
- Delete: `docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md`
- Delete: `docs/superpowers/plans/2026-10-14-flutter-backend-wiring.md`
- Delete: `.claude/skills/run-app/SKILL.md`
- Create: `docs/archive/README.md`
- Move: `docs/requirements.md` → `docs/archive/requirements.md`
- Modify: `docs/archive/requirements.md`（顶部加归档 banner）
- Modify: `README.md:54`（链接指向归档后的路径——否则本任务自己的断链检查会失败）
- Modify: `docs/android_client_design.md:3-5`
- Modify: `legacy/flutter-app/README.md:5-6, 35, 47-48`

**Interfaces:**
- Consumes: Task 0 的干净工作区
- Produces: 仓库内无任何指向已删文件的引用；`docs/archive/` 就位

- [ ] **Step 1: 记录删除前的链接基线**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
cat > /tmp/checklinks.py <<'PY'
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
PY
python3 /tmp/checklinks.py
```

**Expected**: `共 0 处断链`（基线干净；脚本放 `/tmp`，不进仓库）。

- [ ] **Step 2: 用 `git mv` 归置 `requirements.md`**

```bash
mkdir -p docs/archive
git mv docs/requirements.md docs/archive/requirements.md
```

**Expected**: `git status` 显示 `R docs/requirements.md -> docs/archive/requirements.md`。

- [ ] **Step 3: 给 `docs/archive/requirements.md` 加归档 banner**

在文件第一行 `# 智能服药助手 - 第一版需求说明` **之前**插入：

```markdown
> **归档文档**：这是 2026-09/10 的**第一版需求基线**，保留原貌以记录"当初为什么
> 这么设计"。**它描述的技术选型已经全部改变**——原文写的"前端采用 Flutter + Dart"
> 现已换成原生 Kotlin + Jetpack Compose，原文写的"AI 视觉模块使用 OpenCV、YOLO"
> 现已换成 `ai/` 包里的 VLM 实现。
>
> 当前实际设计见 [`docs/android_client_design.md`](../android_client_design.md)
> （原生客户端）、[`docs/page_design.md`](../page_design.md)（页面）、
> [`docs/api_design.md`](../api_design.md)（接口契约）。
> 归档区放什么的标准见 [`docs/archive/README.md`](README.md)。

```

**Expected**: 文件第一行是 `> **归档文档**` 块，正文其余部分**一字未改**。

- [ ] **Step 4: 写 `docs/archive/README.md`**

```markdown
# 归档文档

这里放**已不再描述现状**、但值得保留的历史文档。

## 为什么归档而不删

历史设计记录了"当初为什么这么设计"。删掉它，后来人就会重新踩一遍同一个坑，
或者做出一个和当初相反却不知情的决定。归档是"保留，但别再照着做"。

## 放什么

- 已完成使命的需求基线、方案草稿

## 不放什么

- **仍然描述现状的文档**——那些属于 `docs/` 根目录
- **还能从代码本身读出来的信息**——代码就在那里，历史文档不必复述
- **临时草稿**——没有留存价值的中间产物直接删掉，不要进归档区

## 清单

| 文档 | 是什么 | 归档于 |
|---|---|---|
| [`requirements.md`](requirements.md) | 第一版需求说明（2026-09/10 的基线） | 2026-11-26 |
```

**Expected**: 文件创建，内容如上。

- [ ] **Step 5: 删除四个 Flutter 时代的 spec / plan**

```bash
git rm docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md \
       docs/superpowers/specs/2026-10-14-flutter-backend-wiring-design.md \
       docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md \
       docs/superpowers/plans/2026-10-14-flutter-backend-wiring.md
```

**Expected**: 四个文件被标记删除。

- [ ] **Step 6: 修 `docs/android_client_design.md` 的顶部引用**

把第 3–5 行：

```markdown
> 记录**已经发生**的事。客户端已从 Flutter 换成原生 Kotlin + Jetpack Compose。
> 旧版设计见 `docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 与
> `2026-10-14-flutter-backend-wiring-design.md`；Flutter 工程归档在 `legacy/flutter-app/`。
```

替换为：

```markdown
> 记录**已经发生**的事。客户端已从 Flutter 换成原生 Kotlin + Jetpack Compose。
> Flutter 时代的原始设计文档已随仓库整理移除；那套工程的代码本身仍归档在
> `legacy/flutter-app/`，可作对照参考。
```

**Expected**: 顶部不再引用任何 `docs/superpowers/` 下的文件。

- [ ] **Step 7: 修 `legacy/flutter-app/README.md` 的四处引用**

第 5–6 行：

```markdown
设计与实施计划见 `../docs/superpowers/specs/2026-10-11-flutter-base-scaffold-design.md` 与
`../docs/superpowers/plans/2026-10-11-flutter-base-scaffold.md`。
```

替换为：

```markdown
原始的设计与实施记录已随主仓库的结构整理移除（2026-11-26）；代码本身保留在此，
作为对照参考。Git 历史里仍可查到那些文档。
```

第 33–35 行：

```markdown
想在本机把 App 跑起来看看（模拟器 + 临时库后端 + `fvm flutter run`），流程见
仓库根的 `.claude/skills/run-app/SKILL.md`。
```

替换为：

```markdown
想在本机把 App 跑起来看看（模拟器 + 临时库后端 + `fvm flutter run`），流程见仓库根
[`AGENTS.md`](../../AGENTS.md) 的「本机环境注意事项」。
```

第 47–48 行：

```markdown
设计与实施记录见 `../docs/superpowers/specs/2026-10-14-flutter-backend-wiring-design.md` 与
`../docs/superpowers/plans/2026-10-14-flutter-backend-wiring.md`。
```

替换为：

```markdown
原始的设计与实施记录已随主仓库的结构整理移除（2026-11-26）。
```

**Expected**: `grep -n "docs/superpowers\|run-app" legacy/flutter-app/README.md` 无输出。

- [ ] **Step 8: 修根 `README.md` 指向被移动文件的链接**

`README.md:54` 的表格里有：

```markdown
| [`docs/requirements.md`](docs/requirements.md) | 第一版需求说明 |
```

Step 2 把它移到了 `docs/archive/requirements.md`，这行链接就断了——
**本任务自己的断链检查会因为它而失败**。把它改成：

```markdown
| [`docs/archive/requirements.md`](docs/archive/requirements.md) | 第一版需求说明（已归档） |
```

**Expected**: `grep -n "requirements.md" README.md` 显示的路径带 `archive/`。

> Task 3 会重写整个「文档」表格节（那时 `docs/README.md` 等新文件才存在），
> 本步只是先保证**每个任务结束时仓库都是自洽的**——不留断链给下一个任务。

- [ ] **Step 9: 删除 Flutter 时代的 `run-app` skill**

```bash
git rm .claude/skills/run-app/SKILL.md
```

删除后 `.claude/skills/` 与 `.claude/` 目录在 Git 层面随之消失（Git 不跟踪空目录）。
这正是期望的结果——那套 skill 的全部内容都是 Flutter 时代的（`cd app &&
fvm flutter run`，而 `app/` 目录早已不存在），它指向的环境信息现在由
`AGENTS.md` 的「本机环境注意事项」承载。

**Expected**: 文件被标记删除；`ls .claude/` 报「没有那个文件或目录」。

- [ ] **Step 10: 验证无断链、无残留引用**

```bash
python3 /tmp/checklinks.py
grep -rn "2026-10-11-flutter-base-scaffold\|2026-10-14-flutter-backend-wiring\|skills/run-app" \
  --include='*.md' . | grep -v '^./legacy/flutter-app/android/'
```

**Expected**: 第一条输出 `共 0 处断链`；第二条**无输出**。

- [ ] **Step 11: 提交**

```bash
git add -A docs/ .claude/ legacy/flutter-app/README.md README.md
git commit -m "$(cat <<'EOF'
docs: 删掉 Flutter 时代的历史设计文档

四个 Flutter 时代的 spec / plan 已随那套工程的代码归档一并移除——
legacy/flutter-app/ 的代码本身就是它们的最终形态，复述一遍没有价值。
同步修正 android_client_design.md 与 legacy README 里指向它们的四处引用。

run-app skill 一并删除：整篇是 Flutter 时代的，让你 cd app && fvm flutter run，
而 app/ 目录早就不存在了，skill 必失败。它指向的环境信息已由 AGENTS.md
的「本机环境注意事项」承载。

requirements.md 归入 docs/archive/：它是第一版的需求基线，记录了当初为什么
这么设计，但技术选型已全部改变。正文原貌保留，只加归档 banner。

Co-Authored-By: Claude <noreply@anthropic.com>
EOF
)"
```

**Expected**: 提交成功。这一提交**单独包含所有删除**，便于 review 看清新消失的行。

---

## Task 2: 补齐通用规范文件与文档索引

**Files:**
- Create: `CONTRIBUTING.md`
- Create: `CHANGELOG.md`
- Create: `.editorconfig`
- Create: `.gitattributes`
- Create: `docs/README.md`
- Modify: `ai/README.md`（0 字节 → 真模块文档）
- Modify: `backend/README.md`（0 字节 → 真模块文档）

**Interfaces:**
- Consumes: Task 1 已完成的 `docs/archive/` 结构
- Produces: 根目录规范文件齐备；`docs/README.md` 索引就位；两个模块 README 有实质内容

- [ ] **Step 1: 写 `.editorconfig`**

```ini
# https://editorconfig.org
root = true

[*]
charset = utf-8
end_of_line = lf
insert_final_newline = true
trim_trailing_whitespace = true
indent_style = space
indent_size = 4

[*.{kt,kts}]
indent_size = 4

[*.py]
indent_size = 4

[*.{yml,yaml,json}]
indent_size = 2

[*.md]
# Markdown 用行尾两个空格表示硬换行，trim 会破坏它
trim_trailing_whitespace = false

[Makefile]
indent_style = tab
```

**Expected**: 文件创建。`*.md` 的 `trim_trailing_whitespace = false` 是关键——
`docs/api_design.md` 与 `docs/archive/requirements.md` 里确实有行尾双空格。

- [ ] **Step 2: 写 `.gitattributes`**

```gitattributes
# 默认：文本文件按 LF 归一
* text=auto

# Windows 批处理必须保持 CRLF，否则 gradlew.bat 在 Windows 上跑不起来
*.bat text eol=crlf
*.cmd text eol=crlf

# 二进制：禁止行尾归一与 diff
*.jar binary
*.apk binary
*.aab binary
*.db binary
*.png binary
*.jpg binary
*.jpeg binary
*.webp binary
*.keystore binary
*.jks binary
```

**Expected**: 文件创建。

- [ ] **Step 3: 写 `docs/README.md`**

```markdown
# 文档索引

这个仓库的文档分成三类：**契约**（对外的接口形状）、**设计**（为什么这么做）、
**历史**（当初为什么那么做）。

## 契约

| 文档 | 内容 | 什么时候看它 |
|---|---|---|
| [`api_design.md`](api_design.md) | 后端接口契约：端点、字段、状态语义、AI 判定规则 | 写客户端 DTO、改后端接口、或想知道某个字段为什么长这样 |

> **契约以实现为准**。`api_design.md` 与 `backend/main.py` 有两处已知不一致
> （`/plans/today` 的 `next_plan.medicines` 不带 `note`；`/records` 的 `time`
> 是 `HH:mm` 而非完整时间戳），客户端按**实现**建模。见根目录
> [`AGENTS.md`](../AGENTS.md) 的「修改前先看」。

## 设计

| 文档 | 内容 | 什么时候看它 |
|---|---|---|
| [`android_client_design.md`](android_client_design.md) | 原生客户端设计：本地优先、数据流、闹钟状态机、权限、视觉规范 | 动客户端架构、闹钟、同步逻辑 |
| [`page_design.md`](page_design.md) | 页面设计：面向老人的设计原则、每个页面的结构与状态 | 改界面、改文案、改交互 |

## 历史

| 位置 | 内容 |
|---|---|
| [`archive/`](archive/) | 已不再描述现状、但值得保留的历史文档（第一版需求基线等） |
| [`superpowers/`](superpowers/) | superpowers 工具的 spec / plan 工作区——**设计过程本身**，不是产品文档 |

## 仓库级说明

| 文档 | 内容 | 什么时候看它 |
|---|---|---|
| [`../AGENTS.md`](../AGENTS.md) | 仓库的"给 agent 的说明书"：开发命令、**关键陷阱**、本机环境注意事项 | **动手前先读**——那里记着每个坑的成因 |
| [`../CONTRIBUTING.md`](../CONTRIBUTING.md) | 上手指引：环境准备、测试命令、提交与分支规范 | 第一次参与这个仓库 |
| [`../README.md`](../README.md) | 项目简介、架构速览、快速开始 | 想快速了解这是什么 |
```

**Expected**: 文件创建。

- [ ] **Step 4: 写 `ai/README.md`**

````markdown
# `ai/` — AI 识别与核对模块

一个独立的 Python 包，负责**看照片**，不负责任何决策。

## 两个能力

| 能力 | 在哪 | 干什么 |
|---|---|---|
| `identify(image_bytes)` | `ai/recognizer.py` | 建计划时识别照片里的药：读出药盒上的中文药名，或描述散装药片的外观 |
| `judge(image_bytes, references, plan)` | `ai/recognizer.py` | 服用前判定：参考照片与本次照片**是不是同一种药** |
| `compare(plan, judgement)` | `ai/compare.py` | **纯函数**：把判定结果与服药计划比对，得出核对结论 |

`identify()` 只是替用户省打字——**认错了要能改**，照片才是核对时的证据。

## 身份认定只看「图对图」

`judge()` 的唯一依据是模型对"参考照片与本次照片是不是同一种药"的回答
（`is_same_drug`）加上足够的置信度。

**不比对药名文字**。散装药片没有药盒文字可比，靠颜色、形状、刻字、大小是否一致
来判断。计划里的「外观描述」字段**不参与**核对判定（它只用于识别与展示）。

## 三态：`is_same_drug`

| 值 | 含义 | 后果 |
|---|---|---|
| `true` | 确实是同一种药 | 继续比对片数 |
| `false` | 确定**不是**同一种药 | 记一条差异，提示重新核对 |
| `null` | **说不准** | 转人工确认，**不下「不一致」的结论** |

把 `null` 当成 `false` 就是硬判——老人会以为药不对，而其实只是模型没把握。
`has_extra_medicine` 同样是三态。

低置信度（`confidence < 0.60`）一律转人工确认，文案固定为
「存在无法可靠识别的药片，请人工确认。」

## 两种实现

| 实现 | 文件 | 什么时候用 |
|---|---|---|
| mock | `ai/mock_recognizer.py` | 测试专用，由 `SMA_AI_MOCK` 强制启用 |
| 云端 | `ai/vlm_recognizer.py` | 真实调用模型，走环境变量配置 |

## 配置（只读环境变量，仓库里没有 `.env`）

| 变量 | 默认值 | 说明 |
|---|---|---|
| `SMA_AI_BASE_URL` | `https://api.minimax.cn/v1` | 模型服务地址 |
| `SMA_AI_API_KEY` | 空 | **空 = 未配置**，此时返回业务失败「AI 识别服务未配置」。**绝不退化成 mock** |
| `SMA_AI_MODEL` | `MiniMax-M3.1-Flash` | 模型名 |
| `SMA_AI_TIMEOUT_SECONDS` | 45 | 单次调用超时 |
| `SMA_AI_MOCK` | 空 | **测试专用**。非空时强制走假实现 |

`SMA_AI_MOCK` 的取值：`echo` / `different` / `mismatch` / `extra` / `short` / `unknown`
——分别模拟：正常、认成不同的药、片数多一片、有计划外的药、缺一味、认不出。

**API key 绝不进仓库**，异常消息里也不许带 key。

## 测试

```bash
.venv/bin/python -m unittest backend.tests.test_ai -v
````

纯函数用例，不碰网络、不碰数据库。

## 硬要求

- 只用标准库 `urllib.request` 调模型——仓库的依赖清单里没有 httpx/requests
- 输出**只吐 JSON**，不诊断、不给用药建议、不说该吃什么药
- 拿不准就给 `null` / 低分，绝不硬猜
```

**Expected**: 文件从 0 字节变为有实质内容。

- [ ] **Step 5: 写 `backend/README.md`**

````markdown
# `backend/` — FastAPI 服务

客户端的**远端镜像**（多端共享的副本），**不是**客户端的读取路径。
客户端本地优先——计划与记录存在手机本地，联网时把本地改动同步回来。

**契约一个字没改**，见 [`../docs/api_design.md`](../docs/api_design.md)。

## 跑起来

```bash
cd <仓库根>
python3 -m venv .venv
.venv/bin/python -m pip install -r backend/requirements.txt
.venv/bin/python -m uvicorn backend.main:app --reload     # http://127.0.0.1:8000
````

> `backend/requirements.txt` 里的 **`python-multipart` 是硬依赖**——
> 不只是 `UploadFile` 要它，`starlette.request.form()` 本身也要。
> 漏装它，`POST /ai/identify` 与 `POST /verify-image` 会直接 500。

## 跑测试

```bash
.venv/bin/python -m unittest backend.tests.test_api -v    # 接口契约，88 个用例
.venv/bin/python -m unittest backend.tests.test_ai -v      # AI 模块纯函数，42 个用例
```

测试用标准库 `unittest`，**不引入 pytest**。测试启动真实 uvicorn 服务器（端口 0，
系统分配），通过 `urllib.request` 发 HTTP 请求——**不是** `fastapi.testclient.TestClient`。

测试只操作**临时数据库**：`setUpClass` 里用
`unittest.mock.patch.object(database, "DB_PATH", ...)` 指向临时文件，
再导入 `backend.main`（`main.py` 在模块顶层就调用 `init_db()`，晚一步库就建到正式路径上了）。

## 文件

| 文件 | 职责 |
|---|---|
| `main.py` | API 路由、Pydantic 模型 |
| `database.py` | SQLite 连接、DDL、内联迁移 |
| `tests/test_api.py` | 接口契约测试 |
| `tests/test_ai.py` | AI 模块的纯函数测试 |

## 业务响应格式

业务响应统一 `{success, message, data}`，包括「计划不存在」这类失败——**目前均返回
HTTP 200**（见 `docs/api_design.md`）。

FastAPI / Pydantic 的参数校验失败保留 HTTP 422 与 `detail` 格式——**这是唯一
不走信封的一类失败**。客户端的失败判定顺序：状态码 → 严格 UTF-8 解码 → 解信封
→ 解析 payload。先解信封会把 422 误当成业务失败。

## 数据库

`backend/medication.db` 被 `.gitignore` 忽略（`*.db`）。它**只是开发时随手产生的
本地文件**，不是项目资产，删了会被重新创建。

迁移走 `PRAGMA table_info` 检测 + `ALTER TABLE ... ADD COLUMN`，
只有改外键这类不能直接 ALTER 的结构才重建表，且必须在同一事务内完成、失败回滚。

## 绝不做的事

- **日志里不许出现计划内容、识别结果、图片字节**——那些是健康数据
- **AI 服务未配置不许退化成 mock**——要返回业务失败「AI 识别服务未配置」
- **低置信度不许硬判**——宁可要人工确认，也不能给一个错误的「一致」结论
```

**Expected**: 文件从 0 字节变为有实质内容。

- [ ] **Step 6: 写 `CONTRIBUTING.md`**

````markdown
# 参与开发

## 环境准备

### 后端（Python）

```bash
python3 -m venv .venv
.venv/bin/python -m pip install -r backend/requirements.txt
````

> `pip install` 在 PEP 668 的系统 Python 上会被拒（`externally-managed-environment`），
> 必须用虚拟环境。

### 客户端（Android）

```bash
cd android
./gradlew :app:assembleDebug
```

**必须用仓库内的 `./gradlew`**（wrapper 钉在 9.3.1）。`local.properties` 里要有
`sdk.dir=<你的 Android SDK 路径>`（该文件已 gitignore）。

## 测试

两条命令，都要跑：

```bash
# 后端（仓库根目录）
.venv/bin/python -m unittest backend.tests.test_api -v
.venv/bin/python -m unittest backend.tests.test_ai -v

# 客户端（android/ 目录下）
./gradlew :app:testDebugUnitTest
```

仪器测试需要模拟器，默认不在单元测试里跑：

```bash
cd android && ./gradlew :app:connectedDebugAndroidTest
```

## 提交信息

Conventional Commits，**中文正文**：

```
<type>(<scope>): <一句话概括>

<为什么这么改 —— 不只是改了什么>
```

| type | 用于 |
|---|---|
| `feat` | 新功能 |
| `fix` | 修 bug |
| `docs` | 只改文档 |
| `test` | 只改测试 |
| `chore` | 构建、配置、依赖等杂项 |

scope 用模块名：`android` / `backend` / `ai` / `docs` / `app`。

**例子**：

```
fix(ai): 身份认定不许靠子串包含，散装药片路线永远不判「一致」

上一版用"药名子串包含"来配对参考照片与本次照片。那条规则会让散装药片
永远判不出「一致」——它们没有药名可比。改成只看模型对"是不是同一种药"
的回答加足够置信度。
```

## 分支

- `main` — 稳定分支
- `dev` — 日常开发分支

功能分支从 `dev` 切出，合并回 `dev`。

## 文档同步（重要）

**改接口契约，先改 `docs/api_design.md`，再改代码与测试。**
契约以实现为准，但文档先行能避免"代码已经变了、文档还是旧的"。

`AGENTS.md` 里的「**关键陷阱**」章节记着每个坑的成因——
改到相关代码时，**先读那一节**。它不是过时的历史，是防重复踩坑的说明书。

## 代码风格

- Kotlin / Python：4 空格缩进；YAML / JSON：2 空格；UTF-8；LF 行尾
  （详见 `.editorconfig`）
- 没有 lint / format 工具配置——**跟随周围代码的风格**
- 后端只用标准库 `urllib.request` 调模型，不引入 httpx/requests
- 客户端手写 `ApiClient`，失败判定的顺序不能改
  （状态码 → 严格 UTF-8 → 解信封 → 解析 payload）
```

**Expected**: 文件创建。

- [ ] **Step 7: 写 `CHANGELOG.md`**

```markdown
# 更新日志

本文件记录 notable changes，格式参考
[Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循
[语义化版本](https://semver.org/lang/zh-CN/)。

项目尚未发布任何版本，故从 `[Unreleased]` 开始。

## [Unreleased]

### 文档

- 仓库结构与文档整理：删除 Flutter 时代的历史设计文档；`requirements.md`
  归入 `docs/archive/`；补齐 `CONTRIBUTING.md`、`CHANGELOG.md`、`.editorconfig`、
  `.gitattributes` 与 `docs/README.md` 索引；订正 `README.md` 与 `AGENTS.md` 中
  过时的事实陈述（依赖安装、AI 识别路线、backend 改动历史、`SMA_AI_MOCK` 取值）
- 修正 `.gitignore` 的无锚点通配规则，移除 `legacy/flutter-app/` 依赖的
  `!lib/` 反向补丁

### 维护

- 补上 `backend/` 与 `backend/tests/` 缺失的包声明文件

## [0.1.0] — 2026-11-25

首个可用版本。

### 新增

- **原生 Android 客户端**（Kotlin + Jetpack Compose，Pixel 风格版式）
  - 按计划到点用**精确闹钟 + 系统通知**提醒；开机后自动重建闹钟
  - **本地优先**：服药计划与服药记录存在手机本地，断网可看可改，
    联网时把本地改动同步回后端（本地是权威，后端是镜像）
  - 两个顶层页面（首页 + 设置）；服药记录是首页右上角悬浮按钮打开的底部弹层
  - 面向老人的设计：大字体、64dp 最小按钮高度、状态色明确
- **AI 拍照核对**（`POST /ai/identify` + `POST /verify-image`）
  - 建计划时识别药名与外观；服用前拍照核对参考照片
  - **只做辅助核对**：不改计划、不写记录、不决定该吃什么药
  - 低置信度与「说不准」一律转人工确认，**绝不硬判**
- **后端**（FastAPI + SQLite）：服药计划增删改查、今日计划、确认服用、
  稍后提醒、历史记录、AI 识别与核对接口

[Unreleased]: https://example.invalid/compare/0.1.0...HEAD
```

> **关于链接**：`[Unreleased]` 的比较链接指向 `example.invalid` 是占位——
> 本仓库是私有项目，没有公开的远程地址。**发布前**请把两处
> `example.invalid` 换成真实地址，或直接删掉这两行链接定义。

**Expected**: 文件创建。

- [ ] **Step 8: 验证：链接与文件就位**

```bash
python3 /tmp/checklinks.py
ls -la ai/README.md backend/README.md CONTRIBUTING.md CHANGELOG.md .editorconfig .gitattributes docs/README.md
```

**Expected**: 链接检查 `共 0 处断链`；`ls` 显示 7 个文件都存在，
且 `ai/README.md` 与 `backend/README.md` 的字节数**不再为 0**。

- [ ] **Step 9: 验证：`.gitattributes` 没有归一化 `gradlew.bat`**

```bash
file android/gradlew.bat
git diff --stat
```

**Expected**: `android/gradlew.bat` 仍显示 `with CRLF line terminators`；
`git diff --stat` **无输出**（`.gitattributes` 只影响将来的 checkout，
不会改动工作区现有内容——所以这一步不应该有任何 diff）。

> 若这里出现 diff，说明 `.gitattributes` 的 `* text=auto` 触发了归一化。
> **不要**执行 `git add --renormalize`——那会改动历史文件的行尾，
> 超出本次整理的范围。

- [ ] **Step 10: 提交**

```bash
git add -A CONTRIBUTING.md CHANGELOG.md .editorconfig .gitattributes docs/README.md ai/README.md backend/README.md
git commit -m "$(cat <<'EOF'
docs: 补齐通用规范文件与文档索引

新增 CONTRIBUTING.md（环境、测试、提交与分支规范）、CHANGELOG.md
（Keep a Changelog 格式）、.editorconfig、.gitattributes、docs/README.md
（文档索引：契约 / 设计 / 历史三类分开，注明每份文档什么时候该看）。

把 ai/README.md 与 backend/README.md 这两个 0 字节占位填成真正的模块文档——
空文件比没有文件更糟：它看起来像"有文档"，实际什么都没有。

.gitattributes 显式声明 *.bat 为 CRLF：gradlew.bat 是 Windows 上唯一的构建入口，
被归一化成 LF 就跑不起来了。

Co-Authored-By: Claude <noreply@anthropic.com>
EOF
)"
```

**Expected**: 提交成功。

---

## Task 3: 订正过时的事实陈述

**Files:**
- Modify: `README.md:11-16, 33-43, 50-58`
- Modify: `AGENTS.md:30-37, 336-340, 366-373`
- Modify: `docs/api_design.md:5, 1069-1090, 1134`

**Interfaces:**
- Consumes: Task 1、Task 2 已完成
- Produces: 仓库内没有任何文档把现状描述为 Flutter / OpenCV / YOLO

- [ ] **Step 1: 修 `README.md` 的 AI 描述**

把第 15–16 行：

```markdown
  - 认的是**药盒上的中文药名**或**散装药片的外观描述**
    （后者靠计划里人工填的「外观描述」来对）
```

替换为：

```markdown
  - **识别**（建计划时）读药盒上的中文药名，或描述散装药片的外观
  - **核对**（服用前）判定身份**只看「图对图」**：参考照片 vs 本次照片。
    散装药片靠颜色、形状、刻字、大小是否一致来判断，不读药名文字
```

**Expected**: 改后不再有"靠外观描述来对"的表述。

- [ ] **Step 2: 修 `README.md` 的快速开始依赖**

把第 36 行：

```bash
.venv/bin/python -m pip install fastapi uvicorn pydantic
```

替换为：

```bash
.venv/bin/python -m pip install -r backend/requirements.txt
```

并在代码块下方补一段：

```markdown
> `backend/requirements.txt` 里的 **`python-multipart` 是硬依赖**——
> `starlette.request.form()` 本身也要它。漏装它，AI 的两个端点会直接 500。
```

**Expected**: 改后 `grep -n "pip install" README.md` 只显示 `-r backend/requirements.txt`。

- [ ] **Step 3: 修 `README.md` 的文档表格**

把第 50–58 行（`## 文档` 整节）替换为：

```markdown
## 文档

| 文档 | 内容 |
|---|---|
| [`docs/README.md`](docs/README.md) | **文档索引**——先看它，知道该读哪份 |
| [`docs/api_design.md`](docs/api_design.md) | 后端接口契约 |
| [`docs/page_design.md`](docs/page_design.md) | 页面设计说明 |
| [`docs/android_client_design.md`](docs/android_client_design.md) | 原生客户端设计（本地优先、数据流、闹钟、权限、视觉） |
| [`docs/archive/`](docs/archive/) | 归档的历史文档（第一版需求基线等） |
| [`CONTRIBUTING.md`](CONTRIBUTING.md) | 上手指引：环境、测试、提交与分支规范 |
| [`CHANGELOG.md`](CHANGELOG.md) | 更新日志 |
| [`AGENTS.md`](AGENTS.md) | **仓库的"给 agent 的说明书"**：开发命令、**关键陷阱**、本机环境注意事项 |
| [`legacy/flutter-app/`](legacy/flutter-app/) | 归档的 Flutter 客户端（历史版本，非主线） |
```

**Expected**: 表格里的每个链接目标都存在。

- [ ] **Step 4: 修 `AGENTS.md` 的仓库结构段**

把第 30–37 行：

```markdown
- `backend/` — FastAPI 服务与测试（**一行未改**）
  - `main.py` — API 路由、Pydantic 模型
  - `database.py` — SQLite 连接、DDL、内联迁移
  - `tests/test_api.py` — 唯一测试模块
- `docs/` — `api_design.md`（接口契约）、`page_design.md`（页面设计）、
  `requirements.md`（需求）、`android_client_design.md`（原生端设计）、
  `superpowers/`（历史设计与实施计划，归档的 Flutter 时代用）
```

替换为：

```markdown
- `backend/` — FastAPI 服务与测试
  - `main.py` — API 路由、Pydantic 模型
  - `database.py` — SQLite 连接、DDL、内联迁移
  - `tests/test_api.py` — 接口契约测试
  - `tests/test_ai.py` — AI 模块的纯函数测试
- `docs/` — `README.md`（**文档索引，先看它**）、`api_design.md`（接口契约）、
  `page_design.md`（页面设计）、`android_client_design.md`（原生端设计）、
  `archive/`（归档的历史文档）、`superpowers/`（superpowers 工具的 spec / plan 工作区）
```

**Expected**: 不再有"一行未改"与"唯一测试模块"。

- [ ] **Step 5: 补 `AGENTS.md` 的 Android 目录结构**

在第 30 行之前（`backend/` 那行之前），把 `android/` 段的子项列表补全为：

```markdown
  - `data/remote/` — `ApiClient`（手写 HTTP 客户端）、DTO
  - `data/local/` — **本地库**（DataStore + JSON）：计划、记录、同步状态
  - `data/prefs/` — `SettingsStore`（闹钟状态、设置项）
  - `data/media/` — 照片压缩、参考照片仓库
  - `data/repo/` — 仓库层与 DTO→领域模型映射
  - `data/sync/` — **对账**（纯函数）+ **同步引擎**（推/拉）
  - `domain/` — 领域模型（`domain/model/`）、状态枚举、`TimeFormat`、`TodayPlanner`（挑"下一顿"）
  - `alarm/` — 闹钟调度、通知、开机重建（**只读本地库，不碰网络**）
  - `ui/` — Compose 界面（每屏 = Screen + ViewModel）、Pixel 主题、共享组件、导航
  - `config/` — `ApiConfig`（后端地址与明文豁免名单）
  - `di/` — 手工依赖容器 `AppContainer` + ViewModel 工厂
```

**Expected**: 与 `android/app/src/main/java/com/smartmedication/assistant/` 下的实际目录一致。

- [ ] **Step 6: 修 `AGENTS.md` 的 `SMA_AI_MOCK` 取值**

把第 339 行：

```markdown
  `SMA_AI_MOCK`（`echo`/`different`/`mismatch`/`short`/`unknown`，**测试专用**，
```

替换为：

```markdown
  `SMA_AI_MOCK`（`echo`/`different`/`mismatch`/`extra`/`short`/`unknown`，
  **测试专用**，
```

**Expected**: 6 个模式与 `ai/mock_recognizer.py` 一致。

- [ ] **Step 7: 修 `AGENTS.md` 的 ai 能力描述**

把第 370–372 行：

```markdown
  它有**两个**能力：`identify()`（建计划时识别药名与外观）与
  `judge()`（核对时判定参考照片与本次照片是不是同一种药）。
```

替换为：

```markdown
  它有**三个**能力：`identify()`（建计划时识别药名与外观）、
  `judge()`（核对时判定参考照片与本次照片是不是同一种药）与
  `compare()`（**纯函数**：把判定结果与服药计划比对，得出核对结论）。
```

**Expected**: 三个能力，与 `ai/` 下的实际公开函数一致。

- [ ] **Step 8: 修 `docs/api_design.md` 的 §1 措辞**

把第 5 行：

```markdown
本文件用于约定 Flutter App 前端与后端之间的数据交互格式。
```

替换为：

```markdown
本文件用于约定客户端与后端之间的数据交互格式。
```

**Expected**: 不再有 "Flutter App"。

- [ ] **Step 9: 换掉 `docs/api_design.md` §11 的假数据**

把第 1069–1090 行（从 `## 11. 前端第一阶段可以使用的模拟数据` 到 `---` 之前）
整段替换为：

````markdown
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
      "status": "pending"
    },
    "plans": [
      {"plan_id": 1, "time": "08:00", "status": "completed"},
      {"plan_id": 2, "time": "13:00", "status": "completed"},
      {"plan_id": 3, "time": "20:00", "status": "pending"}
    ]
  }
}
````

⚠️ `time` 必须是**补零**的 `HH:MM`——后端用字符串比较挑"下一顿"，
`"9:00"` 会排在 `"10:00"` 后面而挑错。
```

**Expected**: 字段名与 `backend/main.py:134` 起的 `get_today_plans()` 真实返回一致
（`date` / `next_plan` / `plans`），不再是 `next_time` / `today_status`。
**章节编号不变**，§12 仍是「第一版接口清单」。

- [ ] **Step 10: 修 `docs/api_design.md` §13 的标题**

把第 1134 行：

```markdown
### Flutter App 前端
```

替换为：

```markdown
### 客户端
```

**Expected**: `grep -n "Flutter" docs/api_design.md` 无输出。

- [ ] **Step 11: 验证：README 的依赖清单足以让 AI 端点跑起来**

```bash
grep -n "pip install" README.md
grep -n "python-multipart" backend/requirements.txt
```

**Expected**: 第一条只显示 `pip install -r backend/requirements.txt`；
第二条显示 `python-multipart>=0.0.18`。

> **Review Focus #3**：全新 clone 后照 README 快速开始装依赖，AI 两个端点必须**不 500**。
> `python-multipart` 缺失时 `starlette.request.form()` 直接抛错——
> 缺它不是"功能不可用"，是端点 500。README 现在指向 `requirements.txt`，
> 那个文件里有它。

- [ ] **Step 12: 验证：核对路径确实只靠图对图**

```bash
grep -n "appearance" ai/prompt.py
```

**Expected**: `appearance` 只出现在**识别**提示词里（`ai/prompt.py:14` 的输出格式样例
与 `:32` 的要求），**不出现在** `build_compare_prompt()` 里——
核对提示词从构造到输出都不提 `appearance`，身份认定只靠 `is_same_drug`。

这印证了 README 改后的表述：「识别」读药名或外观描述，「核对」只看图对图。
计划里的「外观描述」字段用于识别与展示，**不参与**核对判定。

> **Review Focus #4**：散装药片没有药盒文字可读。若核对真的依赖药名或外观描述，
> 散装药片就永远判不出「一致」。上面这条 `grep` 是"它确实不依赖"的证据。

- [ ] **Step 13: 验证：仓库内无过时表述**

```bash
grep -rn "前端计划采用 Flutter\|前端采用 Flutter\|Flutter App 前端\|约定 Flutter\|使用 OpenCV\|、YOLO" \
  --include='*.md' . \
  | grep -v '^./legacy/' | grep -v '^./docs/archive/' | grep -v '^./docs/superpowers/'
grep -n "一行未改\|唯一测试模块\|next_time\|today_status" AGENTS.md README.md docs/api_design.md
```

**Expected**: 两条命令**均无输出**。

> ⚠️ **不要用 `grep -i "flutter"` 这种宽泛模式**——它会把正当的历史沿革陈述
> 也判成过时表述，比如 `AGENTS.md:8` 的「前端已从 Flutter 换成原生 Kotlin」、
> `android_client_design.md:3` 的「客户端已从 Flutter 换成原生 Kotlin + Jetpack Compose」。
> 那些是**正确**的（记录演进过程），改掉反而丢信息。
>
> 排除 `docs/superpowers/` 是因为那里是**设计过程记录**，本来就要提 Flutter 时代。
>

> `docs/archive/requirements.md` 里的 Flutter / OpenCV / YOLO 是**有意保留**的
> 历史原文——那是归档文档存在的意义，由 Task 1 的 banner 说明它已过时。

- [ ] **Step 14: 验证：链接与后端测试**

```bash
python3 /tmp/checklinks.py
.venv/bin/python -m unittest backend.tests.test_api 2>&1 | tail -3
```

**Expected**: `共 0 处断链`；后端 `OK`（88 用例）。

- [ ] **Step 15: 提交**

```bash
git add -A README.md AGENTS.md docs/api_design.md
git commit -m "$(cat <<'EOF'
docs: 订正过时的事实陈述

README 的快速开始漏装 python-multipart——照着做装完，AI 的两个端点直接 500
（starlette.request.form() 本身就要它，不只是 UploadFile）。

README 说散装药片"靠计划里人工填的外观描述来对"，与最新路线冲突：
核对路径的提示词里根本没有 appearance 字段，身份认定只看图对图。

api_design.md §11 的模拟数据字段名（next_time / today_status）和真实契约
（date / next_plan / plans）对不上——那是一份从来就没对上契约的假数据，
谁照着写客户端就会写错字段。换成真实形状。章节编号保持不变，
VerifyImageScreen.kt 引用了"第 10 章"。

AGENTS.md 说 backend"一行未改"、tests/test_api.py 是"唯一测试模块"，
实际已有两个 AI 端点与两个测试模块；SMA_AI_MOCK 漏了 extra 模式；
ai/ 的能力漏了 compare()。

Co-Authored-By: Claude <noreply@anthropic.com>
EOF
)"
```

**Expected**: 提交成功。

---

## Task 4: 修正 gitignore 的通配锚定

**Files:**
- Modify: `.gitignore:11, 13-15, 17-23, 40, 52`
- Modify: `android/.gitignore`（补 `.kotlin/`）
- Modify: `legacy/flutter-app/.gitignore:58-60`（移除 `!lib/` 补丁）

**Interfaces:**
- Consumes: Task 0 记录的 `/tmp/sma_ignored_before.txt` 基线
- Produces: 无锚点通配全部锚定到仓库根；忽略集合只多 `.kotlin/`

- [ ] **Step 1: 记录锚定前的忽略集合**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git status --porcelain --ignored | sort > /tmp/sma_ignored_before.txt
wc -l /tmp/sma_ignored_before.txt
git check-ignore -v legacy/flutter-app/lib/app.dart
```

**Expected**: 输出行数；`git check-ignore` 指出命中的是**根** `.gitignore` 的
`lib/` 规则（这就是隐患的证据）。

- [ ] **Step 2: 锚定根 `.gitignore` 的无锚点通配**

把第 11、13-15、17-23 行：

```
build/
dist/
downloads/
eggs/
lib/
lib64/
parts/
sdist/
var/
wheels/
```

改为：

```
/build/
/dist/
/downloads/
/eggs/
/lib/
/lib64/
/parts/
/sdist/
/var/
/wheels/
```

把第 23 行 `share/python-wheels/` 改为 `/share/python-wheels/`；
把第 40 行 `htmlcov/` 改为 `/htmlcov/`；把第 52 行 `cover/` 改为 `/cover/`。

**保留** `*.db`（第 219 行）**不动**——`AGENTS.md` 明文写了这个规则，
且 `backend/medication.db` 确实该被忽略。

**Expected**: 改后根 `.gitignore` 里没有会误伤子工程同名目录的无锚点规则。

- [ ] **Step 3: 移除 `legacy/flutter-app/.gitignore` 的 `!lib/` 补丁**

把第 58–60 行：

```
# Root repo .gitignore has a generic `lib/` rule for Python site-packages;
# re-include the Flutter app's lib/ directory using a pattern relative to this file.
!lib/
```

连同其后的空行**整块删除**。

**Expected**: 补丁消失。根规则锚定后 `legacy/flutter-app/lib/` 本就不被匹配，
这条反向规则已是多余——**它正是"靠补丁维持的隐患"本身**。

- [ ] **Step 4: 补 `android/.gitignore` 的 `.kotlin/`**

在 `android/.gitignore` 的 Gradle 段（`.gradle/` 附近）加入：

```gitignore
.kotlin/
```

改后该段为：

```gitignore
# Gradle
.gradle/
.kotlin/
build/
local.properties
```

**Expected**: `android/.kotlin/` 被忽略（Kotlin 编译守护进程的会话目录）。

- [ ] **Step 5: 验证：忽略集合只多 `.kotlin/`**

```bash
git status --porcelain --ignored | sort > /tmp/sma_ignored_after.txt
diff /tmp/sma_ignored_before.txt /tmp/sma_ignored_after.txt
```

**Expected**: diff **只显示新增的 `!! android/.kotlin/`** 一类行。若出现任何
"消失的行"，说明某个原本被忽略的东西现在不被忽略了——**必须查清**。

- [ ] **Step 6: 验证：Flutter 归档的 `lib/` 仍被跟踪**

```bash
git check-ignore -v legacy/flutter-app/lib/app.dart || echo "未被忽略（正确）"
git ls-files legacy/flutter-app/lib/ | head -3
```

**Expected**: 第一条输出 `未被忽略（正确）`；第二条列出 `lib/` 下的已跟踪文件。

> **Review Focus #5**：在 `legacy/flutter-app/lib/` 下新增一个 Dart 文件，
> 它必须能被 Git 跟踪（`git status` 显示为 `??`，不被自动忽略）。

- [ ] **Step 7: 验证：构建产物仍然被忽略**

```bash
for p in android/build android/app/build legacy/flutter-app/build android/.gradle legacy/flutter-app/.dart_tool .venv backend/medication.db; do
  git check-ignore -q "$p" && echo "已忽略: $p" || echo "!!! 未忽略: $p"
done
```

**Expected**: 七行全部是 `已忽略:`。

- [ ] **Step 8: 提交**

```bash
git add -A .gitignore android/.gitignore legacy/flutter-app/.gitignore
git commit -m "$(cat <<'EOF'
chore: 修正 gitignore 的通配锚定

根 .gitignore 是 GitHub 的 Python 模板，lib/ lib64/ share/ var/ build/
是无锚点通配，匹配任意层级的同名目录。legacy/flutter-app/lib/ 就被它
误伤过一次——他们只好在子目录补一条 !lib/ 反向规则救回来。那条补丁是
"靠补丁维持的隐患"本身。

改成锚定到仓库根（/lib/、/lib64/ ……），并移除 legacy 那条补丁。
保留 *.db 不动：AGENTS.md 明文写了这条规则。

顺带补上 android/.kotlin/——.gradle/ 与 build/ 都忽略了，就漏了它。

Co-Authored-By: Claude <noreply@anthropic.com>
EOF
)"
```

**Expected**: 提交成功。

---

## Task 5: 补上 backend 缺失的包声明

**Files:**
- Create: `backend/__init__.py`
- Create: `backend/tests/__init__.py`

**Interfaces:**
- Consumes: 无（独立任务）
- Produces: `backend` 与 `backend.tests` 成为**常规包**（而非隐式命名空间包），
  与 `ai/` 的约定一致

- [ ] **Step 1: 写 `backend/__init__.py`**

```python
"""FastAPI 后端：客户端的远端镜像（多端共享的副本）。

**不是**客户端的读取路径——客户端本地优先，计划与记录存在手机本地，
联网时把本地改动同步回来。本地是权威，后端是镜像。

接口契约见 ``docs/api_design.md``。
"""
```

**Expected**: 文件创建，与 `ai/__init__.py` 的风格一致（docstring 一句话说明职责）。

- [ ] **Step 2: 写 `backend/tests/__init__.py`**

```python
"""后端测试。

用标准库 ``unittest``，不引入 pytest：

    .venv/bin/python -m unittest backend.tests.test_api -v
    .venv/bin/python -m unittest backend.tests.test_ai -v
"""
```

**Expected**: 文件创建。

- [ ] **Step 3: 验证：两个测试模块全绿**

```bash
.venv/bin/python -m unittest backend.tests.test_api -v 2>&1 | tail -4
.venv/bin/python -m unittest backend.tests.test_ai -v 2>&1 | tail -4
```

**Expected**: `Ran 88 tests` → `OK`；`Ran 42 tests` → `OK`。

- [ ] **Step 4: 验证：包结构一致**

```bash
ls ai/__init__.py backend/__init__.py backend/tests/__init__.py
.venv/bin/python -c "import backend.main, ai; print('import ok')"
```

**Expected**: 三个文件都列出；输出 `import ok`。

- [ ] **Step 5: 验证：客户端不受影响**

```bash
cd android && ./gradlew :app:testDebugUnitTest
```

**Expected**: `BUILD SUCCESSFUL`。

> 首次构建可能需要 10–20 分钟下载依赖（`~/.gradle/caches` 可能为空）。
> 若构建卡在 Kotlin 编译守护进程的握手上，等 `~/.gradle/gradle.properties` 里
> 加上 `kotlin.compiler.execution.strategy=in-process` 再重试——那是**机器级**
> 配置，不进仓库。

- [ ] **Step 6: 提交**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
git add backend/__init__.py backend/tests/__init__.py
git commit -m "$(cat <<'EOF'
chore(backend): 补上缺失的包声明

ai/ 有 __init__.py，backend/ 与 backend/tests/ 没有——同仓两种包约定。
backend/ 现在靠 PEP 420 隐式命名空间包工作，能跑，但 unittest 的发现
行为依赖它。补上后两个测试模块照旧全绿（88 + 42）。

Co-Authored-By: Claude <noreply@anthropic.com>
EOF
)"
```

**Expected**: 提交成功。

---

## Task 6: 收尾验证

**Files:** 无文件改动（只做验证与可能的收尾）

**Interfaces:**
- Consumes: Task 1–5 全部完成
- Produces: 全绿验证证据

- [ ] **Step 1: 后端测试**

```bash
.venv/bin/python -m unittest backend.tests.test_api 2>&1 | tail -3
.venv/bin/python -m unittest backend.tests.test_ai 2>&1 | tail -3
```

**Expected**: 两条都输出 `OK`。

- [ ] **Step 2: 客户端测试**

```bash
cd android && ./gradlew :app:testDebugUnitTest 2>&1 | tail -5
```

**Expected**: `BUILD SUCCESSFUL`。

- [ ] **Step 3: 链接完整性**

```bash
cd /home/j0shua/Projects/smart-medication-assistant
python3 /tmp/checklinks.py
```

**Expected**: `共 0 处断链`。

- [ ] **Step 4: 无 0 字节占位文件**

```bash
git ls-files -z | xargs -0 -I{} sh -c '[ -f "{}" ] && [ ! -s "{}" ] && echo "空文件: {}"' 2>/dev/null
```

**Expected**: **无输出**。

- [ ] **Step 5: 无过时表述**

```bash
grep -rn "前端计划采用 Flutter\|前端采用 Flutter\|Flutter App 前端\|约定 Flutter\|使用 OpenCV\|、YOLO" \
  --include='*.md' . \
  | grep -v '^./legacy/' | grep -v '^./docs/archive/' | grep -v '^./docs/superpowers/'
grep -rn "一行未改\|唯一测试模块\|next_time\|today_status" --include='*.md' . \
  | grep -v '^./docs/superpowers/'
```

**Expected**: 两条都**无输出**。

> 同 Task 3 的说明：**不要**用宽泛的 `grep -i "flutter"`——正当的历史沿革陈述
> （"客户端已从 Flutter 换成原生 Kotlin"）不是过时表述。
>
> 排除 `docs/superpowers/` 的理由同上：那里是**设计与实施记录**，
> **引用**过时说法正是它们的用途（记录"要改什么"）。

- [ ] **Step 6: 行尾未被破坏**

```bash
file android/gradlew.bat
git diff --stat
```

**Expected**: `android/gradlew.bat` 仍显示 `with CRLF line terminators`；
`git diff --stat` 无输出（工作区干净）。

- [ ] **Step 7: 确认 `AGENTS.md` 的关键陷阱没被删**

**基准是 `044d76b`**（本次仓库整理的起点，即在途工作提交）。
⚠️ **不能用 `main`**——`main` 分支上还没有 `AGENTS.md`（它在 `dev` 上开发），
拿 `main` 比会显示 487 行"新增"，证明不了任何事。
⚠️ **也不能用 `e6cfa8e`**——那是在途工作**之前**，而 WIP 本身合法地改了
`AGENTS.md`（补 `/ai/identify` 相关内容），会误报 20 处删除。

相对 `044d76b` 的删除**只应出现在「仓库结构」与「仓库」两个小节**——
那正是计划要订正的（"一行未改"、"唯一测试模块"、目录结构、
`SMA_AI_MOCK` 取值、ai 能力数量）。「关键陷阱」章节必须一字未动：

```bash
# 关键陷阱章节未删：删除行只应落在允许订正的两个小节里
git diff 044d76b -- AGENTS.md | grep "^-" | grep -v "^---" \
  | grep -vE "data/sync/|domain/|backend/|tests/test_api|docs/|requirements.md|android_client_design.md|superpowers/|SMA_AI_MOCK|identify\(\)|judge\(\)|一行未改|唯一测试模块"
```

**Expected**: **无输出**。

若要确认关键陷阱章节本身完整，可对比行数（当前应 ≥ 基准）：

```bash
git show 044d76b:AGENTS.md | wc -l
wc -l AGENTS.md
```

**Expected**: 当前的行数**不少于**基准行数。

- [ ] **Step 8: 最终提交状态**

```bash
git status --short
git log --oneline -7
```

**Expected**: 工作区干净；最近 7 条提交是设计稿 + Task 0–5 的分组提交。

---

## 完成标准

- [ ] `backend.tests.test_api` 88 用例、`backend.tests.test_ai` 42 用例全绿
- [ ] `cd android && ./gradlew :app:testDebugUnitTest` 通过
- [ ] 所有 `*.md` 的相对链接无断链
- [ ] 忽略集合相对基线只多 `android/.kotlin/`
- [ ] `android/gradlew.bat` 仍是 CRLF
- [ ] `docs/` 与根 `README.md` / `AGENTS.md` 中无 Flutter / OpenCV / YOLO 表述
- [ ] `AGENTS.md` 的「关键陷阱」章节相对 `main` **无任何删除**
- [ ] 仓库内无 0 字节占位文件
- [ ] 五个分组提交各自独立可评审
