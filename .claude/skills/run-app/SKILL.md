---
name: run-app
description: 在本机把智能服药助手跑起来看看——Android 模拟器 + 临时库后端 + fvm flutter run。当用户说「跑起来看看」「预览一下」「在模拟器上看看效果」，或需要在真机上验证 App 的联网与交互行为时使用。
---

# 把 App 跑起来看看

三个东西要同时活着：**模拟器**、**后端**、**App 进程**。三者的关键约定：

- 模拟器访问宿主机回环要用 `10.0.2.2`，**不是** `127.0.0.1`（模拟器里的
  127.0.0.1 是模拟器自己）
- 后端必须监听 `0.0.0.0` 或 `127.0.0.1`（`10.0.2.2` 走的是宿主机回环）
- 后端**必须用临时库**，绝不能用 `backend/medication.db`

---

## 0. 先确认工具在

```bash
ls ~/Android/Sdk/platform-tools/adb ~/Android/Sdk/emulator/emulator
```

不在的话说明没装 Android SDK 命令行工具，先处理这个，别往下走。

## 1. 起后端（临时库）

**不要**用 `uvicorn backend.main:app --reload` 直接跑——那会连到仓库里的
`backend/medication.db`，也就是真实数据。这个 App 是给人试用的，别把试出来的
数据留在正式库里。

写一个临时启动脚本（放 `/tmp` 下，别进仓库）：

```python
# /tmp/sma-run/run_server.py
import os
import sys
import tempfile

REPO = "/home/j0shua/Projects/smart-medication-assistant"
sys.path.insert(0, REPO)

os.environ["SMA_DB"] = os.path.join(tempfile.gettempdir(), "sma-dev.db")

import backend.database as database

database.DB_PATH = os.environ["SMA_DB"]

if __name__ == "__main__":
    import uvicorn
    uvicorn.run("backend.main:app", host="127.0.0.1", port=8000, log_level="info")
```

> `database.DB_PATH` 必须在 `import backend.main` **之前**改。`main.py` 顶层就
> 调 `init_db()`——晚一步，库已经建在正式路径上了。
> `get_connection()` 在**调用时**才读模块全局的 `DB_PATH`，所以 patch 生效。

跑起来（venv 见 AGENTS.md 的「本机环境注意事项」）：

```bash
cd /home/j0shua/Projects/smart-medication-assistant
/tmp/sma-run/venv/bin/python /tmp/sma-run/run_server.py
```

**验证它活了**（别跳过这步）：

```bash
curl -s http://127.0.0.1:8000/plans/today
# 应看到 {"success":true,...}
```

空库时 `next_plan` 是 `null`、而 `plans` 为空数组——这是正常的。想看到有内容的
界面，往临时库里塞几条数据：

```bash
curl -s -X POST http://127.0.0.1:8000/plans -H 'Content-Type: application/json' \
  -d '{"title":"早间服药","time":"08:00","medicines":[{"name":"A类药物","count":1}]}'
```

`time` 必须是**补零**的 `HH:MM`：`/plans/today` 用字符串比较挑下一顿，
`"9:00"` 会排在 `"10:00"` 后面而挑错。

## 2. 起模拟器

```bash
~/Android/Sdk/emulator/emulator -avd Medium_Phone_API_37.0 &
```

等它完全起来（`boot completed`），别急着装 APK：

```bash
~/Android/Sdk/platform-tools/adb wait-for-device
until [ "$(~/Android/Sdk/platform-tools/adb shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done
```

> `getprop` 的输出带 `\r`，**必须** `tr -d '\r'` 去掉，否则永远等不到。
> 另外 `wait-for-device` 只等设备**连上**，不等**启动完**。
> AVD 名字要用 `emulator -list-avds` 查到的那个，目录名常和 AVD 名对不上。

## 3. 跑 App

```bash
cd /home/j0shua/Projects/smart-medication-assistant/app
FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn \
  PUB_HOSTED_URL=https://pub.flutter-io.cn \
  fvm flutter run
```

**必须是 `fvm flutter`**——裸 `flutter` 会用错版本（本项目锁 3.47.6）。

`FLUTTER_STORAGE_BASE_URL` 是**必须**的：Gradle 会从 `download.flutter.io`
拉引擎产物（`io.flutter:flutter_embedding_*` 和各 ABI 的 `flutter_*_debug`），
默认的 `storage.googleapis.com` 在本机只有 ~90 KB/s，一个 1.6 MB 的包要
18 秒，几十个包就是几十分钟；镜像实测 1.9 MB/s。**第一次构建必然要下载这些
东西**，它们不在 Gradle 的依赖缓存里。

App 起来后连的是 `http://10.0.2.2:8000`（`ApiConfig.baseUrl`）。这个地址在
`network_security_config.xml` 的明文豁免名单里，所以明文 HTTP 能通。

## 4. 看效果

```bash
~/Android/Sdk/platform-tools/adb exec-out screencap -p > /tmp/shot.png
```

然后用 Read 工具看 `/tmp/shot.png`。

导航到别的页面：

```bash
~/Android/Sdk/platform-tools/adb shell input tap <x> <y>
```

## 5. 验证错误态（这一步值得做）

「加载失败」+「重试」是这一轮的核心产出，得亲眼看一次。

**顺序很重要**：已经加载成功之后**没有任何办法重新拉数据**——页面在
`IndexedStack` 里，切 tab 不会重新请求；下拉刷新在列表不够一屏时
`maxScrollExtent == 0`，也点不动。所以要看到错误态，必须让**冷启动**的
那一次请求就失败：

```bash
# 1) 先杀掉后端
kill <pid>            # 或 pkill -f sma-run/run_server.py

# 2) 冷启动 App：首帧那一次请求必然失败，页面应该变成「加载失败」+ 重试按钮，
#    **绝不能**是「今日无服药计划」
~/Android/Sdk/platform-tools/adb shell am force-stop com.smartmedication.assistant
~/Android/Sdk/platform-tools/adb shell am start -n com.smartmedication.assistant/.MainActivity

# 3) 重起后端，再点「重试」，数据应该回来
/tmp/sma-run/venv/bin/python /tmp/sma-run/run_server.py &
```

## 6. 收工

```bash
~/Android/Sdk/platform-tools/adb emu kill     # 关模拟器
```

后端进程按需 kill。临时库 `/tmp/sma-dev.db` 不用管，`/tmp` 会自己清。

---

## 环境坑（不在仓库里，但每次都会踩）

- **PEP 668**：`python -m pip install fastapi uvicorn pydantic` 在 Arch 等系统上
  会被拒。用 `python3 -m venv .venv`。
- **Gradle 发行包**：`services.gradle.org` 会 307 跳到 GitHub，本机网络到不了
  GitHub，表现为下载卡住、`.part` 文件 0 字节。解法是从镜像**预置**到
  `~/.gradle/wrapper/dists/`，**不要**改仓库里的 `gradle-wrapper.properties`。
- **Flutter 引擎产物要走镜像**：设
  `FLUTTER_STORAGE_BASE_URL=https://storage.flutter-io.cn`（顺带
  `PUB_HOSTED_URL=https://pub.flutter-io.cn`）。默认的
  `storage.googleapis.com/download.flutter.io` 在本机只有 ~90 KB/s，实测
  一个 1.6 MB 的 `flutter_embedding_debug` 要 18 秒；镜像 1.9 MB/s，快 20 倍。
  **症状**：构建长时间"零输出、缓存目录不增长"，Gradle 线程栈停在
  `DownloadAction.execute` 读 SSL socket 上。
- **构建无限等待**：机器 99% 空闲、零下载、永不结束——是 composite build
  (`includeBuild(flutter_tools/gradle)`) 卡在 Gradle ↔ Kotlin 编译守护进程的
  握手上。解法：`~/.gradle/gradle.properties` 里设
  `kotlin.compiler.execution.strategy=in-process`（实测从无限等待变成 8.2 秒）。
  注意这个症状和上面那条**下载慢**很像，区别是：下载慢时线程栈在
  `DownloadAction`，死锁时线程栈在 `DefaultBuildControllers.awaitCompletion`。
- **`adb` 不在 PATH**：`~/Android/Sdk/platform-tools/adb`，本机 `ANDROID_HOME`
  是空的。

## 别做的事

- 别用仓库里的 `backend/medication.db` 起开发服务器
- 别为了让模拟器访问后端就把 `ApiConfig.baseUrl` 改成 `127.0.0.1`
- 别为了跑通就全局打开 `usesCleartextTraffic`
