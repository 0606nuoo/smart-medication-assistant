#!/usr/bin/env bash
# 一键拉起后端（FastAPI + SQLite）。
#
# 用法：
#   ./start-backend.sh                 # 127.0.0.1:8000
#   ./start-backend.sh --host 0.0.0.0  # 真机联调：局域网可直连
#   ./start-backend.sh --port 9000
#
# 只启动，不装环境：.venv 或依赖缺失时打印可照抄的安装命令后退出。
# 仓库根的 .venv 解释器可用 SMA_PY 覆盖（特殊场景）。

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

# --- 启动横幅 ---
echo "后端启动中…"
echo "  接口地址  : http://$HOST:$PORT"
echo "  接口文档  : http://$HOST:$PORT/docs"
echo "  手机访问  : adb reverse tcp:$PORT tcp:$PORT"
echo "               然后用 -Psma.apiBaseUrl=http://127.0.0.1:$PORT 重新构建 APK"
echo "  （模拟器直连 10.0.2.2 在部分机器上 TCP 不通，adb reverse 更可靠；"
echo "    地址是构建期烧进 APK 的，隧道救不了已装的旧包。）"
if [ -z "${SMA_AI_API_KEY:-}" ] && [ -z "${SMA_AI_MOCK:-}" ]; then
    echo "  [提示] AI 未配置：拍照核对相关端点会返回业务失败「AI 识别服务未配置」。"
    echo "         其余接口（计划/记录）照常可用。"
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
