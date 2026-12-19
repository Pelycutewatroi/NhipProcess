#!/bin/bash
set -euo pipefail
# For a disposable CI emulator only.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
mkdir -p evidence
trap 'adb logcat -d -s NhipTest:I NhipLoad:I AndroidRuntime:E Shizuku:D ActivityManager:W > evidence/logcat.txt' EXIT
adb shell getprop ro.build.version.sdk > evidence/sdk.txt
adb install manager.apk
adb install dist/app-debug.apk
adb install dist/app-debug-androidTest.apk
adb install dist/probe-debug.apk
adb shell pm grant vn.nhip moe.shizuku.manager.permission.API_V23
adb shell pm grant vn.nhip android.permission.POST_NOTIFICATIONS
adb shell am start -W -n moe.shizuku.privileged.api/moe.shizuku.manager.MainActivity || true
BASE=$(adb shell pm path moe.shizuku.privileged.api | head -1 | tr -d '\r' | cut -d: -f2)
adb shell "${BASE%/*}/lib/x86_64/libshizuku.so"
sleep 5
adb shell ps -A -o PID,UID,RSS,NAME | grep shizuku | tee evidence/baseline.txt
adb shell am instrument -w -r -e class vn.nhip.DeviceTest vn.nhip.test/androidx.test.runner.AndroidJUnitRunner | tee evidence/instrumentation.txt
grep -q 'OK (' evidence/instrumentation.txt
adb shell am start -W -n vn.nhip/.Main
sleep 10
adb exec-out screencap -p > evidence/home.png
adb shell dumpsys gfxinfo vn.nhip reset >/dev/null
for i in {1..8}; do adb shell input swipe 480 1700 480 700 340; done
adb shell dumpsys gfxinfo vn.nhip > evidence/frames.txt
python3 scripts/measure.py B 12 | tee evidence/B.json
adb shell input keyevent KEYCODE_HOME
sleep 5
python3 scripts/measure.py C 12 | tee evidence/C.json
adb logcat -d -s NhipTest:I > evidence/functional.txt
bash scripts/fixtures.sh
python3 scripts/scenarios.py
# Separate signature, only on this disposable emulator. No release key is uploaded.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
adb uninstall vn.nhip.test
adb uninstall vn.nhip
keytool -genkeypair -keystore "$RUNNER_TEMP/smoke.p12" -storepass android -keypass android -alias ci -dname CN=CI -keyalg RSA -validity 2
"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign --ks "$RUNNER_TEMP/smoke.p12" --ks-pass pass:android --out "$RUNNER_TEMP/smoke.apk" dist/app-release-unsigned.apk
adb install "$RUNNER_TEMP/smoke.apk"
adb shell pm grant vn.nhip moe.shizuku.manager.permission.API_V23
adb shell am start -W -n vn.nhip/.Main
sleep 10
adb shell uiautomator dump /data/local/tmp/home.xml
adb pull /data/local/tmp/home.xml evidence/release.xml
adb exec-out screencap -p > evidence/release.png
grep -q 'UID 2000' evidence/release.xml
adb shell ps -A -o UID,NAME | grep 'vn.nhip:bridge'
