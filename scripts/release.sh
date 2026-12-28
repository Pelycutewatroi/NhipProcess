#!/bin/bash
set -euo pipefail
# For a disposable CI emulator only.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
mkdir -p evidence
trap 'adb logcat -d -s NhipTest:I NhipLoad:I AndroidRuntime:E Shizuku:D ActivityManager:W > evidence/logcat.txt' EXIT
adb shell getprop ro.build.version.sdk > evidence/sdk.txt
adb install manager.apk
adb install dist/probe-debug.apk
keytool -genkeypair -keystore "$RUNNER_TEMP/smoke.p12" -storepass android -keypass android -alias ci -dname CN=CI -keyalg RSA -validity 2
"$ANDROID_HOME/build-tools/35.0.0/apksigner" sign --ks "$RUNNER_TEMP/smoke.p12" --ks-pass pass:android --out "$RUNNER_TEMP/smoke.apk" dist/app-release-unsigned.apk
adb install "$RUNNER_TEMP/smoke.apk"
adb shell pm grant vn.nhip moe.shizuku.manager.permission.API_V23
adb shell pm grant vn.nhip android.permission.POST_NOTIFICATIONS
adb shell am start -W -n moe.shizuku.privileged.api/moe.shizuku.manager.MainActivity || true
BASE=$(adb shell pm path moe.shizuku.privileged.api | head -1 | tr -d '\r' | cut -d: -f2)
adb shell "${BASE%/*}/lib/x86_64/libshizuku.so"
sleep 5
adb shell ps -A -o PID,UID,RSS,NAME | grep shizuku | tee evidence/baseline.txt
adb shell am start -W -n vn.probe/.Probe
sleep 1
adb shell am start -W -n vn.nhip/.Main
sleep 6
python3 scripts/filter-ui.py
grep -q 'text="Task Manager"' evidence/release.xml
grep -q 'UID 2000' evidence/release.xml
adb shell ps -A -o UID,NAME | grep 'vn.nhip:bridge'

python3 scripts/measure.py Release 12 > evidence/release.json
python3 scripts/motion.py
adb shell pm revoke vn.nhip moe.shizuku.manager.permission.API_V23
# Revoking kills the app asynchronously; -S stops it first so the start cannot land on the dying instance.
adb shell am start -S -W -n vn.nhip/.Main
sleep 6
adb shell uiautomator dump /data/local/tmp/revoked.xml
adb pull /data/local/tmp/revoked.xml evidence/revoked.xml
grep -q 'Cấp quyền' evidence/revoked.xml
! grep -q 'UID 2000' evidence/revoked.xml
