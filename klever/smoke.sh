#!/usr/bin/env bash
# Диагностика запуска Клевера на устройстве/эмуляторе.
# Ставит APK, открывает приложение, забирает logcat, снимок экрана, состояние
# активностей и отчёт о сбое из профиля приложения (files/profile/last-crash.txt).
# Всё складывается в каталог smoke/, ход выполнения — в start.txt.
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
  sleep 15
  echo "pid после первого запуска: $(adb shell pidof dev.klever.android)"
  # Второй запуск: если прошлый раз приложение упало, на экране будет отчёт о сбое.
  adb shell am start -W -n dev.klever.android/.KleverActivity
  sleep 12
  echo "pid после второго запуска: $(adb shell pidof dev.klever.android)"
  adb shell dumpsys activity activities > smoke/activities.txt
} > smoke/start.txt 2>&1
cat smoke/start.txt
adb exec-out screencap -p > smoke/app.png 2>> smoke/start.txt
{
  echo "--- last-crash.txt ---"
  adb shell run-as dev.klever.android cat files/profile/last-crash.txt 2>&1
} >> smoke/start.txt 2>&1
adb shell uiautomator dump /sdcard/klever-ui.xml > /dev/null 2>&1 || true
adb shell cat /sdcard/klever-ui.xml > smoke/ui.xml 2>&1 || true
grep -o 'text="[^"]*"' smoke/ui.xml 2>/dev/null | sort -u | head -n 40 >> smoke/start.txt 2>&1 || true
adb logcat -d -v threadtime > smoke/full.log 2>&1
grep -E "AndroidRuntime|FATAL|dev\.klever\.android|chromium|cr_|Klever|WebView" \
  smoke/full.log > smoke/logcat.txt 2>&1
wc -l smoke/logcat.txt smoke/full.log
exit 0
