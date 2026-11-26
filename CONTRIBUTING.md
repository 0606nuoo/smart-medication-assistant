# 参与开发

## 环境准备

### 后端（Python）

```bash
python3 -m venv .venv
.venv/bin/python -m pip install -r backend/requirements.txt
```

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
