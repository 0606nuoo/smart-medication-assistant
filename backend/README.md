# `backend/` — FastAPI 服务

客户端的**远端镜像**（多端共享的副本），**不是**客户端的读取路径。
客户端本地优先——计划与记录存在手机本地，联网时把本地改动同步回来。

**契约一个字没改**，见 [`../docs/api_design.md`](../docs/api_design.md)。

## 跑起来

```bash
cd <仓库根>
python3 -m venv .venv
.venv/bin/python -m pip install -r backend/requirements.txt
./start-backend.sh                                       # http://127.0.0.1:8000
```

> 这个脚本**只启动，不装环境**：`.venv` 或依赖缺失时，它会把该敲的
> 安装命令原样打出来再退出；端口已被占用时也会给一句人话，而不是裸的
> `Address already in use`。

> **模拟器/真机连本机后端**：用仓库根目录的 `./connect-device.sh`
> （建 `adb reverse` 隧道 + 报告 APK 里烧的地址）。隧道**不跨模拟器
> 重启存活**，每次重启模拟器后都要重跑它。

> `backend/requirements.txt` 里的 **`python-multipart` 是硬依赖**——
> 不只是 `UploadFile` 要它，`starlette.request.form()` 本身也要。
> 漏装它，`POST /ai/identify` 与 `POST /verify-image` 会直接 500。

## AI 配置

拍照识别与拍照核对要调模型服务，**三个环境变量全部必填**：

```bash
export SMA_AI_BASE_URL=<模型服务地址>
export SMA_AI_API_KEY=<密钥>
export SMA_AI_MODEL=<模型名>
```

- **仓库里没有任何默认值**——地址、密钥、模型名都由部署方给。
- **缺任何一个都算未配置**，两个 AI 端点返回业务失败
  「AI 识别服务未配置」，**绝不退化成 mock**。
  （配了密钥却忘了配地址，**不会**静默打到某个默认地址。）
- 不配也能起后端：计划与记录接口照常可用，只是 AI 那两个端点不通。
- **API key 绝不进仓库**；仓库里也没有 `.env` 约定，别新建。

### 启动时的引导输入

`./start-backend.sh` 发现 AI 没配好时，会在终端里**逐项问**：

```
  模型服务地址（SMA_AI_BASE_URL）:
  密钥（SMA_AI_API_KEY，输入不回显）:
  模型名（SMA_AI_MODEL）:
```

- **密钥输入不回显**——终端不显示字符，防止肩膀捤或录屏泄露。
- 填的值**只 export 进本次进程**，**不落盘、不写任何文件**，
  脚本退出即失效。想留到下次，自己 export 进 shell 配置。
- 三个都直接回车 = 跳过，继续起后端（AI 端点仍报未配置）。
- 已经配好、或**非交互式运行**（管道、CI、`nohup`）时**不弹引导**——
  否则会卡在等输入上。

## 跑测试

```bash
.venv/bin/python -m unittest backend.tests.test_api -v    # 接口契约，129 个用例
.venv/bin/python -m unittest backend.tests.test_ai -v      # AI 模块纯函数，54 个用例
```

> ⚠️ **接口测试里有 32 个用例依赖 `python-multipart`**（`/ai/identify` 与
> `/verify-image` 的 multipart 用例），接近全部用例的四分之一。
> **没装 `python-multipart` 时它们会静默跳过，而不是失败**——
> 看到 `OK` 别以为 multipart 那条链路测过了。先装上：
>
> ```bash
> .venv/bin/python -m pip install -r backend/requirements.txt
> ```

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

库文件位置可以用环境变量 `SMA_DB_PATH` 改（NAS、容器挂载点、外部盘）。
**测试不要用它**——测试用 `unittest.mock.patch.object(database, "DB_PATH", ...)`
指向临时文件。

迁移走 `PRAGMA table_info` 检测 + `ALTER TABLE ... ADD COLUMN`，
只有改外键这类不能直接 ALTER 的结构才重建表，且必须在同一事务内完成、失败回滚。

## 日志

日志级别用 `SMA_LOG_LEVEL` 调（默认 `INFO`，设成 `WARNING` 只留告警）。

日志**只记「发生了什么」，不记「里面有什么」**：请求记方法 + 路由模板 + 状态码 +
耗时，AI 调用记成败 + 耗时 + 异常类型。**异常只记类型不记消息**——
模型返回的内容可能就在消息里。

## 部署与鉴权

**后端不做鉴权。** 按**局域网 / 单机部署**设计：所有计划与记录在一个全局池子里，
没有用户、没有隔离。客户端的冲突策略是 `LOCAL_WINS`，多台设备共用一个后端会互相覆盖。

**不要把后端暴露到公网**——任何能访问到它的人都能读写全部服药数据。
需要多用户或家属端时，先加鉴权（那是一次破坏性的契约变更）。

## 绝不做的事

- **日志里不许出现计划内容、识别结果、图片字节**——那些是健康数据
- **AI 服务未配置不许退化成 mock**——要返回业务失败「AI 识别服务未配置」。
  地址、密钥、模型名**缺任何一个**都算未配置
- **低置信度不许硬判**——宁可要人工确认，也不能给一个错误的「一致」结论
