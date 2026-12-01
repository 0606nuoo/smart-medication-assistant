#!/usr/bin/env bash
# 把模拟器/手机接到本机后端上。
#
# 用法：
#   ./connect-device.sh              # 自动探测已连接的设备
#   ./connect-device.sh emulator-5554
#
# 它做三件事：
#   1. 建 adb reverse 隧道：设备的 127.0.0.1:8000 → 本机 127.0.0.1:8000
#   2. 报告 APK 里烧的后端地址（构建期定的，隧道救不了旧包）
#   3. 地址不对时，给出重建并重装的那条命令
#
# 为什么必须有隧道：本机 ufw 是开的，模拟器直连宿主别名 10.0.2.2 的
# TCP 会被静默丢弃（ICMP 正常、TCP 超时）。adb reverse 走 adbd 通道，
# 不受 ufw 的 INPUT 规则影响。
#
# 注意：隧道不跨模拟器重启存活——每次重启模拟器后都要重跑这个脚本。

set -euo pipefail

PORT="${SMA_PORT:-8000}"
ADB="${ADB:-~/Android/Sdk/platform-tools/adb}"
ADB="${ADB/#\~/$HOME}"

cd "$(cd -P "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

if [ ! -x "$ADB" ]; then
    echo "[错误] 找不到 adb：$ADB" >&2
    echo "用 SMA_ADB 或 ADB 环境变量指定 adb 的完整路径。" >&2
    exit 1
fi

# --- 选设备 ---
SERIAL="${1:-}"
if [ -z "$SERIAL" ]; then
    # 取第一台 state 为 device 的设备
    SERIAL="$("$ADB" devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi
if [ -z "$SERIAL" ]; then
    # 区分「压根没设备」与「设备在但还没就绪」
    PENDING="$("$ADB" devices | awk 'NR>1 && $2!="device" && NF>0 {print $1" ("$2")"}')"
    if [ -n "$PENDING" ]; then
        echo "[错误] 设备还没就绪：" >&2
        echo "    $PENDING" >&2
        echo "" >&2
        echo "等它变成 device 再跑本脚本（模拟器开机约 40 秒）。" >&2
    else
        echo "[错误] 没有找到设备。" >&2
        echo "" >&2
        echo "先启动模拟器：" >&2
        echo "    ~/Android/Sdk/emulator/emulator -avd Medium_Phone_API_37.0 -no-window -no-audio -no-snapshot" >&2
        echo "等它开机完成（adb devices 里状态变成 device）再跑本脚本。" >&2
    fi
    exit 1
fi
echo "设备：$SERIAL"

# --- 建隧道 ---
if ! "$ADB" -s "$SERIAL" reverse "tcp:$PORT" "tcp:$PORT"; then
    echo "[错误] 建 adb reverse 隧道失败。" >&2
    exit 1
fi
echo "隧道：设备 127.0.0.1:$PORT → 本机 127.0.0.1:$PORT"

# --- 报告 APK 里烧的地址 ---
PKG="com.smartmedication.assistant"
if ! "$ADB" -s "$SERIAL" shell pm path "$PKG" >/dev/null 2>&1; then
    echo "[提示] 设备上还没装 App，装完再重跑本脚本。" >&2
    exit 0
fi

# APK 的 baseUrl 是构建期烧进去的。设备上装的是哪一份，看它的安装时间，
# 再跟本地构建产物的时间对一下，就能判断是不是"带正确地址的那份"。
INSTALLED_AT="$("$ADB" -s "$SERIAL" shell dumpsys package "$PKG" 2>/dev/null \
    | grep -oE 'lastUpdateTime=[0-9-]+ [0-9:]+' | head -1 | cut -d= -f2-)"
APK="android/app/build/outputs/apk/debug/app-debug.apk"
BUILT_AT=""
if [ -f "$APK" ]; then
    BUILT_AT="$(date -r "$APK" '+%Y-%m-%d %H:%M:%S')"
fi

echo ""
echo "App 安装时间：${INSTALLED_AT:-未知}"
echo "本地 APK 时间：${BUILT_AT:-未构建}"
if [ -n "$BUILT_AT" ] && grep -q 'API_BASE_URL = "http://127.0.0.1:' \
        android/app/build/generated/source/buildConfig/debug/com/smartmedication/assistant/BuildConfig.java 2>/dev/null; then
    echo "本地这份构建用的是 http://127.0.0.1（与隧道一致）"
fi

echo ""
echo "如果 App 还报「网络连接失败」，多半是装的是旧包——地址是构建期"
echo "烧进 APK 的，隧道救不了它。重装本地这一份："
echo ""
echo "    cd android && ./gradlew :app:assembleDebug -Psma.apiBaseUrl=http://127.0.0.1:$PORT"
echo "    $ADB -s $SERIAL install -r $APK"
echo ""
echo "（重装后不用再跑本脚本，隧道还在。）"
