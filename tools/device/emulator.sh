#!/usr/bin/env bash
# 建立並開啟沒有視窗的模擬器，等到開機完成。用法：tools/device/emulator.sh <API>
# 要先裝好 emulator、platform-tools 和 system-images;android-<API>;default;x86_64。
# 沒有 KVM 時設 ACCEL=off ANDROID_I_WANT_MY_TCG=yes：非常慢，BOOT_TIMEOUT（秒）要拉長。
set -euo pipefail

api=${1:?用法：emulator.sh <API>}
sdk=${ANDROID_HOME:?要設 ANDROID_HOME}
timeout=${BOOT_TIMEOUT:-600}
log=${EMULATOR_LOG:-emulator.log}
# avdmanager 和 emulator 預設找的資料夾不一定相同，固定成同一個
export ANDROID_AVD_HOME=${ANDROID_AVD_HOME:-$HOME/.android/avd}
mkdir -p "$ANDROID_AVD_HOME"
adb=$sdk/platform-tools/adb
avdmanager=${AVDMANAGER:-$sdk/cmdline-tools/latest/bin/avdmanager}

echo no | "$avdmanager" create avd --force --name "shots-$api" \
    --package "system-images;android-$api;default;x86_64" --device pixel_5

nohup "$sdk/emulator/emulator" -avd "shots-$api" -no-window -no-audio -no-boot-anim -no-snapshot \
    -no-metrics -gpu swiftshader_indirect -accel "${ACCEL:-on}" -memory 2048 >"$log" 2>&1 &
pid=$!

end=$((SECONDS + timeout))
until [ "$("$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do
    if ! kill -0 "$pid" 2>/dev/null; then
        echo "模擬器自己結束了：" >&2
        tail -40 "$log" >&2
        exit 1
    fi
    if [ "$SECONDS" -ge "$end" ]; then
        echo "等了 $timeout 秒還沒開完機" >&2
        kill "$pid"
        tail -40 "$log" >&2
        exit 1
    fi
    sleep 3
done
echo "開機完成，${SECONDS} 秒"
