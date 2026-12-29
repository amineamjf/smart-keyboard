#!/bin/sh
# Installe la version 658, puis la version restauree par dessus (mise a jour, sans desinstaller)
set -eu
P=com.smartkeyboard.releve
start() {
  adb logcat -c
  adb shell monkey -p $P -c android.intent.category.LAUNCHER 1 >/dev/null
  sleep 15
  adb shell pidof $P
  if adb logcat -d -b crash | grep -q "$P"; then adb logcat -d -b crash; exit 1; fi
}
adb install current.apk
start
adb shell "run-as $P sh -c 'mkdir -p files && echo conserve > files/zz_marker'"
adb shell "run-as $P ls -R files shared_prefs databases" > before.txt 2>/dev/null || true
adb shell am force-stop $P
adb install -r restored.apk
adb shell "run-as $P cat files/zz_marker" | grep -q conserve
adb shell dumpsys package $P | grep -q versionCode=2099000659
start
adb shell "run-as $P cat files/zz_marker" | grep -q conserve
cat before.txt
echo UPDATE_OK
