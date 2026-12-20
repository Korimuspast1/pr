#!/usr/bin/env bash
# Устанавливает release APK на эмулятор, запускает его и собирает признаки жизни:
# живой процесс, текст на экране и отсутствие FATAL EXCEPTION в logcat.
set -e

APK="${1:-apk/PhoneAgent.apk}"
PKG="com.phoneagent.app"
ACT="$PKG/com.phoneagent.app.MainActivity"

mkdir -p smoke

echo "== APK =="
ls -la "$APK"
"$ANDROID_HOME"/build-tools/*/aapt dump badging "$APK" | head -n 8 | tee smoke/badging.txt

echo "== install =="
adb wait-for-device
adb shell input keyevent 82 >/dev/null 2>&1 || true
adb install -r -t "$APK" | tee smoke/install.txt

echo "== launch =="
adb logcat -c
adb shell am start -W -n "$ACT" | tee smoke/start.txt

sleep 25

PID="$(adb shell pidof "$PKG" | tr -d '\r')"
echo "pid: ${PID:-<процесс не найден>}" | tee -a smoke/start.txt

echo "== ui =="
adb shell uiautomator dump /sdcard/phoneagent_ui.xml >/dev/null 2>&1 || true
adb pull /sdcard/phoneagent_ui.xml smoke/ui.xml >/dev/null 2>&1 || true
if [ -f smoke/ui.xml ]; then
  grep -o 'text="[^"]*"' smoke/ui.xml | sort -u | head -n 40 | tee smoke/ui_text.txt
fi

echo "== logcat =="
adb logcat -d > smoke/logcat.txt
grep -E "FATAL EXCEPTION|AndroidRuntime|phoneagent" smoke/logcat.txt | tail -n 40 || true

if [ -z "$PID" ]; then
  echo "::error::PhoneAgent не запустился (процесс отсутствует)"
  exit 1
fi
if [ -f smoke/ui.xml ] && ! grep -q "PhoneAgent" smoke/ui.xml; then
  echo "::error::На экране нет подписи PhoneAgent"
  exit 1
fi
if grep -q "FATAL EXCEPTION" smoke/logcat.txt; then
  echo "::error::В logcat есть FATAL EXCEPTION"
  exit 1
fi
echo "SMOKE OK: приложение запущено, экран отрисован, падений нет"
