# AGENTS.md

智能服药助手：Flutter App (Dart) + FastAPI (Python) + SQLite + AI 视觉模块。
当前仓库只有后端实现可用；`app/` 与 `ai/` 目录是占位 README，无代码。

## 仓库结构

- `backend/` — FastAPI 服务与测试
  - `main.py` — API 路由、Pydantic 模型
  - `database.py` — SQLite 连接、DDL、内联迁移
  - `tests/test_api.py` — 唯一测试模块
- `docs/` — `api_design.md`（接口契约）、`page_design.md`、`requirements.md`
- `app/` — Flutter 端占位（计划中）
- `ai/` — AI 视觉模块占位（计划中）

## 开发命令

仓库**没有** `requirements.txt` / `pyproject.toml`。直接安装运行所需依赖：

```bash
pip install fastapi uvicorn pydantic
```

启动后端开发服务器：

```bash
uvicorn backend.main:app --reload
# 监听 http://127.0.0.1:8000，文档在 /docs
```

运行测试（**仅使用标准库 `unittest`**——不要用 pytest，会因导入路径与 DB 路径 patch 行为不同而失败）：

```bash
python -m unittest backend.tests.test_api -v
```

## 关键陷阱

- **导入会触发 DB 初始化。** `main.py` 在模块顶层调用 `init_db()`，意味着 `import backend.main` 会创建 `backend/medication.db`。测试用 `unittest.mock.patch.object(database, "DB_PATH", ...)` 重定向到临时文件，**不要**直接 `from backend.main import app` 走到生产 DB。
- **数据库文件 `backend/medication.db` 被 `.gitignore`（`*.db`）忽略**，不需要手动管理。测试不接触它。
- **测试时间通过 `patch.object(main, "datetime", FixedDatetime)` 冻结**（测试里固定到 2026-10-07 12:00）。涉及“今日/计划时间”判断的逻辑必须用 `main.datetime`（已被 monkey-patch），而不是 `datetime.now()` 直调。
- **测试启动真实 uvicorn 服务器**（端口 0，系统分配），通过 `urllib.request` 发 HTTP 请求。**不是** `fastapi.testclient.TestClient`。
- **`app/` 与 `ai/` 暂时为空 README**，不要在它们下面创建无意义的脚手架，除非任务明确要求。
- **没有 CI 配置、没有 pre-commit、没有 lint/format 工具配置**——不要假设存在这些。
- **没有远程子模块、`.env` 示例、Dockerfile**——本地开发就是直接 `pip install` + `uvicorn`。

## 测试结构提示

- `ApiTests.setUpClass`：临时 DB + 启动 uvicorn + 冻结时钟。
- `ApiTests.setUp`：清空三张表 + `sqlite_sequence`，让 AUTOINCREMENT 从 1 重启。
- 主要接口：`GET /plans/today`、`GET /plans`、`GET /plans/{plan_id}`、`POST /plans`、`PUT /plans/{plan_id}`、`DELETE /plans/{plan_id}`、`POST /records/confirm`、`POST /records/snooze`、`GET /records`。
- 接口返回统一结构 `{success, message, data}`（见 `docs/api_design.md`）。

## 修改前先看

- 接口契约以 `docs/api_design.md` 为准；如果改动与之冲突，**先更新文档**，再改代码与测试。
- `database.py` 的迁移函数（如 `migrate_records_for_plan_deletion`）是 SQLite 不可 `ALTER` 外键的内联迁移——新增迁移时请遵循同样模式（在同一事务内复制 + 改表名）。
- 状态机：`records.status ∈ {pending, completed, delayed}`。`delayed` 与 `completed` 都被视为已处理，不能再次确认/再 snooze（见 `get_confirmed_record`）。
