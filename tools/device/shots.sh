#!/usr/bin/env bash
# 在已開機的裝置上裝 APK、截圖。用法：tools/device/shots.sh <apk> <輸出資料夾>
set -euo pipefail

apk=${1:?用法：shots.sh <apk> <輸出資料夾>}
out=${2:?用法：shots.sh <apk> <輸出資料夾>}
adb=${ADB:-adb}
package=tw.tradegate
mkdir -p "$out"

shot() {
    "$adb" exec-out screencap -p >"$out/$1.png"
    # 截圖失敗時 screencap 可能只吐文字，結束碼仍是 0
    if [ "$(head -c 4 "$out/$1.png" | tail -c 3)" != PNG ]; then
        echo "$1 不是 PNG" >&2
        return 1
    fi
    echo "截圖：$out/$1.png"
}

# default 映像檔可以取得 root；換語言後要重開系統介面才會生效
use_chinese() {
    "$adb" root >/dev/null
    "$adb" wait-for-device
    [ "$("$adb" shell getprop persist.sys.locale | tr -d '\r')" = zh-Hant-TW ] && return
    "$adb" shell setprop persist.sys.locale zh-Hant-TW
    "$adb" shell setprop sys.boot_completed 0
    "$adb" shell stop
    "$adb" shell start
    local end=$((SECONDS + ${BOOT_TIMEOUT:-600}))
    until [ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
        if [ "$SECONDS" -ge "$end" ]; then
            echo "換語言後沒有開回來" >&2
            return 1
        fi
        sleep 3
    done
}

"$adb" wait-for-device
# 要在換語言重開之前設，已經跳出來的視窗才會跟著消失
# 慢的模擬器常跳「系統 UI 沒有回應」蓋住畫面。這也會藏掉當機視窗，所以下面另外查 App 還活著
"$adb" shell settings put global hide_error_dialogs 1
use_chinese
"$adb" shell settings put global window_animation_scale 0
"$adb" shell settings put global transition_animation_scale 0
"$adb" shell settings put global animator_duration_scale 0
"$adb" install -r "$apk"
"$adb" shell input keyevent KEYCODE_WAKEUP
"$adb" shell wm dismiss-keyguard
"$adb" shell input keyevent KEYCODE_HOME
sleep "${SETTLE:-5}"
shot home

# 找不到時 resolve-activity 印的是 No activity found，結束碼仍是 0
launcher=$("$adb" shell cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$package" |
    tr -d '\r' | tail -1)
case $launcher in
"$package"/*)
    "$adb" shell am start -W -n "$launcher"
    sleep "${SETTLE:-5}"
    shot app
    if ! "$adb" shell pidof "$package" >/dev/null; then
        echo "App 開起來就當掉了" >&2
        "$adb" logcat -d -b crash | tail -40 >&2
        exit 1
    fi
    ;;
*) echo "App 還沒有可以開的畫面，只截桌面" ;;
esac

# 之後的階段在這裡加：放中、大尺寸小工具，切深淺色（cmd uimode night yes|no）、
# 大字體（settings put system font_scale 1.3），以及過期、失敗狀態。
