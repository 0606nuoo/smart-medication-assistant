# `ai/` — AI 识别与核对模块

一个独立的 Python 包，负责**看照片**，不负责任何决策。

## 两个能力

`ai/recognizer.py` 里是**接口**（Protocol）与工厂；**实现**分两份——
云端在 `ai/vlm_recognizer.py`，测试用的假实现 `ai/mock_recognizer.py`。

| 能力 | 接口在哪 | 实现在哪 | 干什么 |
|---|---|---|---|
| `identify(image_bytes)` | `ai/recognizer.py` | `ai/vlm_recognizer.py` / `ai/mock_recognizer.py` | 建计划时识别照片里的药：读出药盒上的中文药名，或描述散装药片的外观 |
| `judge(image_bytes, references, plan)` | `ai/recognizer.py` | `ai/vlm_recognizer.py` / `ai/mock_recognizer.py` | 服用前判定：参考照片与本次照片**是不是同一种药** |
| `compare(plan, judgement)` | `ai/compare.py` | 就是它自己 | **纯函数**：把判定结果与服药计划比对，得出核对结论 |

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
| `SMA_AI_BASE_URL` | **无，必填** | 模型服务地址 |
| `SMA_AI_API_KEY` | **无，必填** | 密钥 |
| `SMA_AI_MODEL` | **无，必填** | 模型名 |
| `SMA_AI_TIMEOUT_SECONDS` | 45 | 单次调用超时 |
| `SMA_AI_MOCK` | 空 | **测试专用**。非空时强制走假实现 |

**前三个全部必填，仓库里不留任何默认地址或默认模型名。**
缺任意一项都算「未配置」，此时两个 AI 端点返回业务失败
「AI 识别服务未配置」，**绝不退化成 mock**。

`SMA_AI_MOCK` 的取值：`echo` / `different` / `mismatch` / `extra` / `short` / `unknown`
——分别模拟：正常、认成不同的药、片数多一片、有计划外的药、缺一味、认不出。

**API key 绝不进仓库**，异常消息里也不许带 key。

### 模型服务地址由部署方提供

地址、密钥、模型名都由**部署方通过环境变量给**：
后端自己部署在哪台机器上，就让它去调那台机器能访问到的模型服务。
仓库里没有兜底值——配了密钥却忘了配地址，**不会**静默打到某个默认地址，
而是当成未配置，老老实实报「AI 识别服务未配置」。

本机开发走 **magpie 网关**（它同时也是 Responses API 的兼容层，
`{base_url}/responses` 原样可用）。**下面是示例，按你自己的部署改**：

```bash
SMA_AI_BASE_URL=http://127.0.0.1:3425/v1 \
SMA_AI_API_KEY=<magpie 客户端令牌> \
SMA_AI_MODEL=auto/minimax-m3.1-flash \
.venv/bin/python -m uvicorn backend.main:app --host 127.0.0.1 --port 8000
```

- `SMA_AI_MODEL` 用 **magpie 的路由组** `auto/minimax-m3.1-flash`：
  某个厂商额度用尽时，magpie 会自动切到别的 provider
  （例如 MiniMax 中国区 429 时切 OpenRouter），**不会整条 AI 链路跟着挂**。
- 令牌取 magpie 的客户端令牌（codex 的 `~/.codex/config.toml` 里
  `experimental_bearer_token` 就是它）。**不要写进仓库**。
- 其它可用的模型 id 用 `magpie models` 看（形如 `provider/model`）。

## 测试

```bash
.venv/bin/python -m unittest backend.tests.test_ai -v
```

纯函数用例，不碰网络、不碰数据库。

## 硬要求

- 只用标准库 `urllib.request` 调模型——仓库的依赖清单里没有 httpx/requests
- 输出**只吐 JSON**，不诊断、不给用药建议、不说该吃什么药
- 拿不准就给 `null` / 低分，绝不硬猜
