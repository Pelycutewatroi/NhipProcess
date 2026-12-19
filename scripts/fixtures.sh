#!/bin/bash
set -euo pipefail
# Repackage only our test application on the disposable Actions runner.
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
sdk="$ANDROID_HOME/build-tools/35.0.0"
dir=$(mktemp -d)
unzip -p dist/probe-debug.apk classes.dex > "$dir/classes.dex"
keytool -genkeypair -keystore "$dir/test.jks" -alias probe -storepass android -keypass android -keyalg RSA -validity 2 -dname CN=Probe >/dev/null
for i in $(seq 2 31); do
  shared=""
  if [ "$i" = 31 ]; then shared='android:sharedUserId="vn.probe.shared"'; fi
  sed -e "s|<manifest |<manifest package=\"vn.probe.p$i\" $shared |" -e 's/android:name="\.Probe/android:name="vn.probe.Probe/g' probe/src/main/AndroidManifest.xml > "$dir/AndroidManifest.xml"
  "$sdk/aapt2" link -I "$ANDROID_HOME/platforms/android-35/android.jar" --manifest "$dir/AndroidManifest.xml" --min-sdk-version 30 --target-sdk-version 35 -o "$dir/test.apk"
  (cd "$dir" && zip -q test.apk classes.dex)
  "$sdk/zipalign" -f 4 "$dir/test.apk" "$dir/aligned.apk"
  "$sdk/apksigner" sign --ks "$dir/test.jks" --ks-pass pass:android --out "$dir/signed.apk" "$dir/aligned.apk"
  adb install "$dir/signed.apk"
done
