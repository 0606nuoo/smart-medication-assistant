#!/usr/bin/env bash
# 一键拉起后端（FastAPI + SQLite）。
#
# 用法：
#   ./start-backend.sh                       # 127.0.0.1:8000（模拟器走 adb reverse）
#   ./start-backend.sh --host 100.73.24.49   # 真机联调：只听 Tailscale 隧道口
#   ./start-backend.sh --port 9000
#
# ⚠️ **真机联调为什么是 Tailscale 地址，不是 0.0.0.0**：
# 绑 `0.0.0.0` = **所有网卡**都听着，同一校园网里的任何设备都能摸到这个后端——
# 而它里面是服药计划与服药记录（健康数据），而且**没有鉴权**。
# 绑 `100.73.24.49`（Tailscale 地址）就只对 tailnet 里的设备开放，
# 校园网那一侧完全够不着。
# 代价：绑了这个地址之后**本机回环（127.0.0.1）不再服务**，
# 所以模拟器的 `adb reverse` 那条路要改用默认的 127.0.0.1 启动。
#
# 手机要能连上这个地址，还需要三样：Tailscale 隧道通、
# `sudo ufw allow in on tailscale0 to any port 8000 proto tcp`、
# 手机装 Tailscale 并登同一个账号。
#
# 只启动，不装环境：.venv 或依赖缺失时打印可照抄的安装命令后退出。
# 仓库根的 .venv 解释器可用 SMA_PY 覆盖（特殊场景）。
#
# AI 未配置时会**引导输入**（地址、密钥、模型名），值只 export 进本次进程，
# **不落盘、不写任何文件**——退出脚本即失效。非交互式运行（管道、CI、
# nohup）时不引导，避免卡在等输入上。

set -euo pipefail

# --- 定位仓库根（解析软链接，兼容 macOS 的 BSD readlink）---
_source="${BASH_SOURCE[0]}"
while [ -L "$_source" ]; do
    _dir="$(cd -P "$(dirname "$_source")" && pwd)"
    _source="$(readlink "$_source")"
    case "$_source" in
        /*) ;;
        *) _source="$_dir/$_source" ;;
    esac
done
ROOT="$(cd -P "$(dirname "$_source")" && pwd)"
cd "$ROOT"

# --- 解析 --host / --port ---
# uvicorn 用 argparse，同一个选项写两次时后写的覆盖先写的，
# 所以这里解析出来的值只用于「端口预检」，真正生效的是最后传给 uvicorn 的参数。
HOST=127.0.0.1
PORT=8000
if [ "$#" -gt 0 ]; then
    _prev=""
    for _arg in "$@"; do
        case "$_arg" in
            --host=*) HOST="${_arg#*=}" ;;
            --port=*) PORT="${_arg#*=}" ;;
        esac
        case "$_prev" in
            --host) HOST="$_arg" ;;
            --port) PORT="$_arg" ;;
        esac
        _prev="$_arg"
    done
fi

case "$PORT" in
    ''|*[!0-9]*)
        echo "[错误] 端口号不合法：$PORT" >&2
        exit 1
        ;;
esac

# 探测占用时不能连 0.0.0.0（那是通配地址），换成回环地址
CHECK_HOST="$HOST"
if [ "$CHECK_HOST" = "0.0.0.0" ] || [ "$CHECK_HOST" = "::" ]; then
    CHECK_HOST=127.0.0.1
fi

# --- 找解释器 ---
PY="${SMA_PY:-$ROOT/.venv/bin/python}"
if [ ! -x "$PY" ]; then
    echo "[错误] 找不到虚拟环境解释器：$PY" >&2
    echo "" >&2
    echo "在仓库根目录执行下面两行建好环境：" >&2
    echo "    python3 -m venv .venv" >&2
    echo "    .venv/bin/python -m pip install -r backend/requirements.txt" >&2
    exit 1
fi

# --- 依赖体检 ---
# python-multipart 是硬依赖：漏装时 POST /ai/identify 与 POST /verify-image 直接 500。
# import fastapi 即覆盖 pydantic（fastapi 依赖它）。
if ! "$PY" -c "import fastapi, uvicorn, multipart" >/dev/null 2>&1; then
    echo "[错误] 后端依赖没装齐（缺 fastapi / uvicorn / python-multipart 之一）。" >&2
    echo "" >&2
    echo "在仓库根目录执行：" >&2
    echo "    $PY -m pip install -r backend/requirements.txt" >&2
    exit 1
fi

# --- 端口预检（用同一个解释器探测，不依赖 ss/lsof/netstat）---
if "$PY" -c "import socket,sys;s=socket.socket();s.settimeout(1.0);sys.exit(0 if s.connect_ex((sys.argv[1],int(sys.argv[2])))==0 else 1)" "$CHECK_HOST" "$PORT" >/dev/null 2>&1; then
    echo "[错误] 端口 $PORT 已被占用——可能已经有一个后端在跑了。" >&2
    echo "" >&2
    echo "换个端口：./start-backend.sh --port 9000" >&2
    echo "（本脚本不会去杀占用端口的进程。）" >&2
    exit 1
fi

# --- 监听地址在本机上存在吗 ---
# 绑 Tailscale 地址时，Tailscale 没起就会走到这一步：地址不在本机上，
# uvicorn 会报一句含糊的 "address not available"。这里提前说清楚。
if [ "$HOST" != "127.0.0.1" ] && [ "$HOST" != "localhost" ] && [ "$HOST" != "0.0.0.0" ] \
   && command -v ip >/dev/null 2>&1; then
    if ! ip -4 addr show 2>/dev/null | grep -q "inet ${HOST}/"; then
        echo "[错误] 本机没有这个 IP：$HOST" >&2
        echo "" >&2
        echo "Tailscale 没起？先跑 'tailscale up'；" >&2
        echo "当前地址用 'tailscale ip -4' 查（换地址了就把 --host 换成新的）。" >&2
        exit 1
    fi
fi

# --- 启动横幅 ---
echo "后端启动中…"
echo "  接口地址  : http://$HOST:$PORT"
echo "  接口文档  : http://$HOST:$PORT/docs"
if [ "$HOST" = "127.0.0.1" ] || [ "$HOST" = "localhost" ]; then
    echo "  手机访问  : adb reverse tcp:$PORT tcp:$PORT"
    echo "               然后用 -Psma.apiBaseUrl=http://127.0.0.1:$PORT 重新构建 APK"
    echo "  （模拟器直连 10.0.2.2 在部分机器上 TCP 不通，adb reverse 更可靠；"
    echo "    地址是构建期烧进 APK 的，隧道救不了已装的旧包。）"
    echo "  真机联调请改用：./start-backend.sh --host 100.73.24.49"
else
    echo "  手机访问  : http://$HOST:$PORT"
    echo "               （后端只监听这个地址；手机要能连上它，需要 Tailscale 隧道通、"
    echo "                 ufw 放行 tailscale0、手机装 Tailscale 登同一账号）"
fi
# --- AI 配置 ---
# 三个变量全部必填，缺任何一个都算未配置（见 ai/config.py）。
# 仓库里不留任何默认地址或默认模型名——只报变量名，不报值。
#
# 交互式运行且有缺失时引导输入；输入的值只 export 进本进程，
# **不落盘、不写任何文件**，脚本退出即失效。
# 非交互式（管道、CI、nohup）不引导——否则会卡在等输入上。
if [ -z "${SMA_AI_MOCK:-}" ]; then
    _ai_missing=""
    if [ -z "${SMA_AI_BASE_URL:-}" ]; then _ai_missing="$_ai_missing SMA_AI_BASE_URL"; fi
    if [ -z "${SMA_AI_API_KEY:-}" ]; then _ai_missing="$_ai_missing SMA_AI_API_KEY"; fi
    if [ -z "${SMA_AI_MODEL:-}" ]; then _ai_missing="$_ai_missing SMA_AI_MODEL"; fi

    if [ -n "$_ai_missing" ] && [ -t 0 ]; then
        echo ""
        echo "AI 未配置（缺少${_ai_missing}）。"
        echo "现在配置一下，三个都留空则跳过（只影响本次运行，不保存）。"
        echo ""

        printf "  模型服务地址（SMA_AI_BASE_URL）: "
        read -r _ai_base_url || _ai_base_url=""
        printf "  密钥（SMA_AI_API_KEY，输入不回显）: "
        read -rs _ai_api_key || _ai_api_key=""
        echo ""
        printf "  模型名（SMA_AI_MODEL）: "
        read -r _ai_model || _ai_model=""
        echo ""

        # 空白的输入按没填算——用户敲了空格不算数。
        _ai_base_url="$(printf '%s' "${_ai_base_url:-}" | tr -d '[:space:]')"
        _ai_api_key="$(printf '%s' "${_ai_api_key:-}" | tr -d '[:space:]')"
        _ai_model="$(printf '%s' "${_ai_model:-}" | tr -d '[:space:]')"

        if [ -n "$_ai_base_url" ]; then export SMA_AI_BASE_URL="$_ai_base_url"; fi
        if [ -n "$_ai_api_key" ]; then export SMA_AI_API_KEY="$_ai_api_key"; fi
        if [ -n "$_ai_model" ]; then export SMA_AI_MODEL="$_ai_model"; fi
        unset _ai_base_url _ai_api_key _ai_model

        # 只报「配没配」，绝不回显输入的值——密钥尤其不能出现在屏幕上。
        _ai_still_missing=""
        if [ -z "${SMA_AI_BASE_URL:-}" ]; then _ai_still_missing="$_ai_still_missing SMA_AI_BASE_URL"; fi
        if [ -z "${SMA_AI_API_KEY:-}" ]; then _ai_still_missing="$_ai_still_missing SMA_AI_API_KEY"; fi
        if [ -z "${SMA_AI_MODEL:-}" ]; then _ai_still_missing="$_ai_still_missing SMA_AI_MODEL"; fi
        if [ -n "$_ai_still_missing" ]; then
            echo "  AI 仍缺${_ai_still_missing}——拍照端点会返回业务失败「AI 识别服务未配置」。"
        else
            echo "  AI 已配置（仅本次运行有效，不保存）。"
        fi
        unset _ai_still_missing
    elif [ -n "$_ai_missing" ]; then
        echo "  [提示] AI 未配置：缺少环境变量${_ai_missing}。"
        echo "         拍照识别与拍照核对端点会返回业务失败「AI 识别服务未配置」；"
        echo "         其余接口（计划/记录）照常可用。"
    fi
    unset _ai_missing
fi
echo ""

# exec：让 Ctrl-C 直接透传给 uvicorn，不被脚本吞掉
# 解析出的 HOST/PORT 放在最后：argparse 后写覆盖先写，于是横幅与预检的端口
# 必然等于实际监听的端口，不会出现"横幅说 A、实际听 B"。
if [ "$#" -gt 0 ]; then
    exec "$PY" -m uvicorn backend.main:app --reload "$@" --host "$HOST" --port "$PORT"
else
    exec "$PY" -m uvicorn backend.main:app --reload --host "$HOST" --port "$PORT"
fi
