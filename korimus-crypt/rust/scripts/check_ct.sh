#!/usr/bin/env bash
# ЭВРИСТИКА, а не доказательство: считаем условные переходы в релизном бинарнике.
# Настоящая проверка константного времени — dudect/ctgrind на реальном железе.
set -euo pipefail
BIN="${1:-target/release/korimus-crypt}"
if [ ! -f "$BIN" ]; then
  echo "бинарник не найден: $BIN"; exit 1
fi
objdump -d "$BIN" > /tmp/korimus.disasm
total=$(grep -cE '\s(j[a-z]{1,5})\s+[0-9a-f]' /tmp/korimus.disasm || true)
echo "== Условные/безусловные переходы во всём бинарнике: ${total} =="
echo
echo "== Разбивка по крипто-символам (эвристика) =="
for sym in chacha20poly1305 xchacha poly1305 mlkem ml_kem mldsa ml_dsa blake3 ratchet threshold; do
  # считаем переходы между двумя последовательными метками, содержащими имя символа
  n=$(awk -v s="$sym" 'BEGIN{inside=0; c=0}
      /^[0-9a-f]+ <.*>:/ { inside = index(tolower($0), s) > 0 }
      inside && /[[:space:]](j[a-z]{1,5})[[:space:]]/ { c++ }
      END { print c }' /tmp/korimus.disasm)
  printf "  %-20s %s\n" "$sym" "$n"
done
echo
echo "ВАЖНО: ноль переходов здесь ничего не доказывает — это лишь сигнал."
echo "Константное время подтверждается только измерениями (dudect) и аудитом."
