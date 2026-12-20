#!/usr/bin/env bash
# Диагностика запуска Клевера на устройстве/эмуляторе.
# Ставит APK, открывает приложение, забирает logcat, снимок экрана и состояние
# активностей. Всё складывается в каталог smoke/, а ход выполнения — в trace.log,
# чтобы причина была видна, даже если что-то сорвалось посередине.
set -x
mkdir -p smoke
apk=$(ls klever/build/outputs/apk/debug/*.apk | head -n 1)
{
  echo "apk: $apk"
  date -u
  adb wait-for-device
  adb shell getprop ro.build.version.release
  adb shell getprop ro.product.cpu.abi
  adb install -r "$apk"
  adb logcat -c
  adb shell am start -W -n dev.klever.android/.KleverActivity
  sleep 20
  echo "pid: $(adb shell pidof dev.klever.android)"
  adb shell dumpsys activity activities > smoke/activities.txt
} > smoke/start.txt 2>&1
cat smoke/start.txt
adb exec-out screencap -p > smoke/app.png 2>> smoke/start.txt
adb logcat -d -v threadtime > smoke/full.log 2>&1
grep -E "AndroidRuntime|FATAL|dev\.klever\.android|chromium|cr_|Klever|WebView" \
  smoke/full.log > smoke/logcat.txt 2>&1
wc -l smoke/logcat.txt smoke/full.log
exit 0
