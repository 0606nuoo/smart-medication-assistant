# AGENTS.md

智能服药助手：Flutter App (Dart) + FastAPI (Python) + SQLite + AI 视觉模块。
后端与 Flutter 客户端均已可用；`ai/`（AI 视觉模块）仍是占位 README，无代码。

## 仓库结构

- `backend/` — FastAPI 服务与测试
  - `main.py` — API 路由、Pydantic 模型
  - `database.py` — SQLite 连接、DDL、内联迁移
  - `tests/test_api.py` — 唯一测试模块
- `docs/` — `api_design.md`（接口契约）、`page_design.md`、`requirements.md`、`superpowers/`（设计与实施计划）
- `app/` — Flutter 客户端（Android-only，fvm 锁 3.47.6）
  - `lib/models/` — 数据模型与状态枚举，字段对应 `docs/api_design.md`
  - `lib/data/` — `ApiClient`（真实 HTTP）与 `data/mock/`（const 假数据）
  - `lib/state/` — 两个 Provider，**公开表面只有 `load()` + 四个 getter**
  - `lib/pages/` — 3 个底部 tab 页 + 3 个 push 页
  - `lib/theme/` — Material 3 主题，全局字号 ×1.5、按钮 64×64 dp
  - `test/` — widget / 单元测试；`test/live_backend_test.dart` 默认跳过，需真实后端
- `ai/` — AI 视觉模块占位（计划中）

## 开发命令

所有命令从仓库根目录执行，安装、启动和测试使用同一个 Python 虚拟环境。仓库**没有** `requirements.txt` / `pyproject.toml`。安装运行所需依赖：

```bash
python -m pip install fastapi uvicorn pydantic
```

启动后端开发服务器：

```bash
python -m uvicorn backend.main:app --reload
# 监听 http://127.0.0.1:8000，文档在 /docs
```

运行测试（现有测试使用标准库 `unittest`，继续使用该运行方式，不引入 pytest；其他运行器的兼容性尚未验证）：

```bash
python -m unittest backend.tests.test_api -v
```

Windows PowerShell 下，如果使用已有 `.venv` 但尚未激活，可直接指定解释器，避免误用全局 Python：

```powershell
.\.venv\Scripts\python.exe -m uvicorn backend.main:app --reload
.\.venv\Scripts\python.exe -m unittest backend.tests.test_api -v
```

受限 Windows 沙箱中，如果默认临时目录报 `unable to open database file` 或清理时报权限错误，可以仅为本次测试把临时目录设为仓库根目录，仍使用自动清理的独立临时数据库：

```powershell
.\.venv\Scripts\python.exe -c "import os, tempfile, runpy; tempfile.tempdir = os.getcwd(); runpy.run_module('unittest', run_name='__main__')" backend.tests.test_api -v
```

如果 API 测试仍在启动阶段失败，检查本地套接字权限；沙箱可能阻塞 Windows asyncio 初始化所需的回环连接。在获准的执行环境重跑后再判断接口是否失败，不要为绕过环境限制改成连接现有数据库。

Flutter 端的命令一律在 `app/` 下执行，并且**必须以 `fvm flutter` 开头**（fvm 锁 Flutter 3.47.6；裸 `flutter` 会用错版本）：

```bash
cd app
fvm flutter pub get
fvm flutter test          # 默认 hermetic；真后端集成测试默认跳过
fvm flutter analyze
fvm flutter build apk --debug
```

`app/test/live_backend_test.dart` 是唯一对着真后端跑的测试，默认 `skip`（依赖外部进程的套件不是套件）。开启方式见该文件头部。

## 关键陷阱

- **首次导入或重新加载应用会触发 DB 初始化。** `main.py` 在模块顶层调用 `init_db()`，可创建数据库、执行迁移及回填旧记录。测试必须先用 `unittest.mock.patch.object(database, "DB_PATH", ...)` 指向临时文件，再导入 `backend.main`；不要在未 patch 时直接导入应用。
- **数据库文件 `backend/medication.db` 被 `.gitignore`（`*.db`）忽略**，只表示不纳入 Git，并不表示可以随意删除或重建。测试只操作临时数据库；清空三张表和 `sqlite_sequence` 的操作也只能用于临时测试库。
- **开发服务器的 `--reload` 可能再次执行初始化。** 修改 Python 文件时，运行中的服务可能重载并对现有数据库执行迁移。区分“测试连接指向临时库”和“开发服务仍在使用现有库”，不要仅凭前者宣称现有数据库未变化。
- **测试时间通过 `patch.object(main, "datetime", FixedDatetime)` 冻结**（固定到 2026-10-07 12:00，不随实际日期变化）。`main.py` 内继续使用 `datetime.now()`：这里引用的模块全局 `datetime` 正是被 patch 的对象。其他模块独立导入的 `datetime` 不受该 patch 影响，提取时钟逻辑时需要同步调整测试。
- **测试启动真实 uvicorn 服务器**（端口 0，系统分配），通过 `urllib.request` 发 HTTP 请求。**不是** `fastapi.testclient.TestClient`。
- **`ai/` 暂时为空 README**，不要在它下面创建无意义的脚手架，除非任务明确要求。（`app/` 已有完整 Flutter 工程，见「仓库结构」。）
- **没有 CI 配置、没有 pre-commit、没有 lint/format 工具配置**——不要假设存在这些。
- **没有远程子模块、`.env` 示例、Dockerfile**——本地开发就是直接 `pip install` + `uvicorn`。

## 本机环境注意事项

这些是**机器级**的坑，不在仓库里，但会让第一次构建/启动的人白花几十分钟。按需查看，不必每次都读。

- **`pip install` 在 PEP 668 系统上会被拒。** Arch 等发行版把系统 Python 标记为 `externally-managed-environment`，`python -m pip install fastapi uvicorn pydantic` 会直接失败。改用虚拟环境：

  ```bash
  python3 -m venv .venv && .venv/bin/python -m pip install fastapi uvicorn pydantic
  ```

- **Gradle 发行包要绕开 GitHub。** `services.gradle.org` 会 307 跳转到 GitHub，而 GitHub 在部分网络下不可达（表现为下载卡住、`.part` 文件不增长）。解法是**预置**到 wrapper 缓存目录，而不是改仓库里的 `gradle-wrapper.properties`——仓库里必须保持官方 URL，否则其他开发者会拉到镜像上的东西：

  ```bash
  D=~/.gradle/wrapper/dists/gradle-9.3.1-all/<hash>
  curl -L -o "$D/gradle-9.3.1-all.zip" <镜像地址>
  # 删掉同目录下的 .part 和 .lck，让 wrapper 自己校验并解压
  ```

- **Flutter 引擎产物要走镜像。** Gradle 会从 `download.flutter.io` 拉 `io.flutter:flutter_embedding_*` 与各 ABI 的 `flutter_*_debug`，这些**不在 Gradle 的依赖缓存里**，第一次构建必然要下载。默认的 `storage.googleapis.com` 在部分网络下只有 ~90 KB/s（实测一个 1.6 MB 的包要 18 秒），镜像 `storage.flutter-io.cn` 是 1.9 MB/s。构建前设：

  ```bash
  export FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn
  export PUB_HOSTED_URL=https://pub.flutter-io.cn
  ```

  **症状**：构建长时间零输出、`~/.gradle/caches` 大小不增长，Gradle 线程栈停在 `DownloadAction.execute` 读 SSL socket 上。注意它和下面的 Kotlin 死锁症状相似，区别在栈顶。

- **构建卡死（机器 99% 空闲、零下载、永不结束）时，怀疑 Kotlin 编译守护进程的握手。** 症状：Gradle 的 worker 线程 park 在 `DefaultBuildControllers.awaitCompletion` 的 latch 上，Kotlin 守护进程在 `ServerSocket.accept` 等连接，两边碰不上头。解法是让编译在 Gradle 自己的 JVM 里进行（**机器级配置，不进仓库**）：

  > 与上一条的「下载慢」症状相似，区别在栈顶：下载慢时线程栈停在
  > `DownloadAction.execute`，死锁时停在 `DefaultBuildControllers.awaitCompletion`。

  ```bash
  # ~/.gradle/gradle.properties
  kotlin.compiler.execution.strategy=in-process
  ```

  实测同一台机器上，从"无限等待"变成 8.2 秒。

- **跑起来看看**的完整流程（模拟器 + 临时库后端 + `fvm flutter run`）见 `.claude/skills/run-app/SKILL.md`。

## 测试结构提示

- `ApiTests.setUpClass`：临时 DB + 启动 uvicorn + 冻结时钟。
- `ApiTests.setUp`：清空三张表 + `sqlite_sequence`，让 AUTOINCREMENT 从 1 重启。
- 主要接口：`GET /plans/today`、`GET /plans`、`GET /plans/{plan_id}`、`POST /plans`、`PUT /plans/{plan_id}`、`DELETE /plans/{plan_id}`、`POST /records/confirm`、`POST /records/snooze`、`GET /records`。
- 业务响应使用 `{success, message, data}`，包括计划不存在等失败，目前均返回 HTTP 200（见 `docs/api_design.md`）。FastAPI/Pydantic 参数校验失败保留 HTTP 422 和 `detail` 格式，已有测试验证这一行为。
- `/plans/today` 的 GET 路由必须定义在 `/plans/{plan_id}` 之前，避免 `today` 被当作整数计划编号校验。

## 修改前先看

- 接口契约以 `docs/api_design.md` 为准；如果改动与之冲突，**先更新文档**，再改代码与测试。
- 简单新增字段：先检测 `PRAGMA table_info`，字段缺失时再 `ALTER TABLE ... ADD COLUMN`，不要为此复制替换整张表。修改外键等不能直接 ALTER 的结构时，才参考 `migrate_records_for_plan_deletion`，在同一事务内复制数据、替换表、保留自增序号，失败时回滚；迁移应可重复执行。
- 状态契约包括 `pending`、`completed`、`delayed`、`unconfirmed`。`pending/unconfirmed` 都未完成；`delayed` 表示延迟完成，不能用于表达 snooze。`completed/delayed` 的重复 confirm 返回已有确认结果，不新增完成记录；snooze 则返回已确认的业务错误（见 `get_confirmed_record`）。数据库目前没有状态 CHECK 约束，不要擅自收紧既有状态。
- 历史保留：`medicines.plan_id` 使用 `ON DELETE CASCADE`；`records.plan_id` 可空并使用 `ON DELETE SET NULL`。删除计划保留记录，历史查询不能依赖与 `plans` 的 INNER JOIN。
- `records.plan_title` 是名称快照：confirm 和首次 snooze 新建记录时保存；重复操作、修改或删除计划均不覆盖。旧数据仅回填仍关联计划且快照为空的记录；无法恢复的名称保留 NULL，不猜测名称。
