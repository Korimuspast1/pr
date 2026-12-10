#!/usr/bin/env bash
# pixelforge — установка одной командой (Termux/Android, Linux, macOS, a-Shell/iOS).
#
#   curl -fsSL https://raw.githubusercontent.com/Korimuspast1/pr/main/tools/pixelforge/install.sh | bash
#
# что делает: находит/ставит python → скачивает утилиту → кладёт команду `pixelforge`
# в PATH → прогоняет самопроверку → поднимает интерфейс и открывает браузер.
# ничего не спрашивает, ничего не ломает; повторный запуск = обновление.

set -u

REPO="${PF_REPO:-Korimuspast1/pr}"
REF="${PF_REF:-}"
DIR="${PF_DIR:-$HOME/pixelforge}"
PORT="${PF_PORT:-8765}"

# где искать исходник: сначала репозиторий, потом ветка этой сессии (до мержа в main)
REFS="$REF main arena/7326641c-pr"

say()  { printf '%s\n' "$*"; }
ok()   { printf '✅ %s\n' "$*"; }
warn() { printf '⚠️  %s\n' "$*"; }
die()  { printf '❌ %s\n' "$*" >&2; exit 1; }

IS_TERMUX=0
case "${PREFIX:-}" in
  *com.termux*) IS_TERMUX=1 ;;
esac

say ""
say "⚡ pixelforge — ставлю генератор картинок с обучением"
say "   ─────────────────────────────────────────────"

# ---------------------------------------------------------------- 1. python
PY=""
for c in python3 python; do
  if command -v "$c" >/dev/null 2>&1; then
    if "$c" -c 'import sys; raise SystemExit(0 if sys.version_info >= (3,8) else 1)' 2>/dev/null; then
      PY="$c"; break
    fi
  fi
done

if [ -z "$PY" ]; then
  warn "python не найден — ставлю (это единственная зависимость)"
  if [ "$IS_TERMUX" = 1 ]; then
    pkg update -y >/dev/null 2>&1 || true
    pkg install -y python || die "не смог поставить python: pkg install python"
  elif command -v apt-get >/dev/null 2>&1; then
    (apt-get update -qq && apt-get install -y python3) || die "не смог поставить python3 (нужен root?)"
  elif command -v dnf >/dev/null 2>&1; then
    dnf install -y python3 || die "не смог поставить python3"
  elif command -v apk >/dev/null 2>&1; then
    apk add python3 || die "не смог поставить python3"
  elif command -v brew >/dev/null 2>&1; then
    brew install python3 || die "не смог поставить python3"
  elif [ "$(uname -s)" = "Darwin" ]; then
    die "поставь python3: https://www.python.org/downloads/ (или brew install python3)"
  else
    die "поставь python3 сам и запусти установку ещё раз"
  fi
  for c in python3 python; do
    command -v "$c" >/dev/null 2>&1 && PY="$c" && break
  done
  [ -n "$PY" ] || die "python всё ещё не найден"
fi
ok "python: $($PY -V 2>&1)"

# ---------------------------------------------------------------- 2. скачивание
mkdir -p "$DIR" || die "не могу создать $DIR"
TARGET="$DIR/pixelforge.py"
TMP="$DIR/.download.$$"

fetch() {  # fetch <url> <out>
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL --retry 3 --retry-delay 1 --connect-timeout 20 --max-time 120 "$1" -o "$2" 2>/dev/null
  elif command -v wget >/dev/null 2>&1; then
    wget -q -T 120 -O "$2" "$1" 2>/dev/null
  elif [ "$IS_TERMUX" = 1 ]; then
    pkg install -y curl >/dev/null 2>&1
    command -v curl >/dev/null 2>&1 && curl -fsSL "$1" -o "$2" 2>/dev/null
  else
    return 1
  fi
}

# если запускаем из клона репозитория — берём файл рядом со скриптом, без сети.
# (без BASH_SOURCE, чтобы работал и `| sh` в dash/a-Shell)
SELF="$0"
case "$SELF" in
  */*) ;;
  *) SELF="" ;;   # запущено из PATH или из пайпа — файла рядом нет
esac
SRC_LOCAL=""
if [ -n "$SELF" ] && [ -f "$SELF" ]; then
  CAND="$(cd "$(dirname "$SELF")" 2>/dev/null && pwd)/pixelforge.py"
  [ -f "$CAND" ] && SRC_LOCAL="$CAND"
fi

if [ -n "$SRC_LOCAL" ]; then
  cp "$SRC_LOCAL" "$TMP" && ok "исходник: локальная копия"
else
  say "▶ скачиваю утилиту…"
  GOT=0
  for r in $REFS; do
    for url in \
      "https://raw.githubusercontent.com/$REPO/$r/tools/pixelforge/pixelforge.py" \
      "https://cdn.jsdelivr.net/gh/$REPO@$r/tools/pixelforge/pixelforge.py"
    do
      if fetch "$url" "$TMP" && [ -s "$TMP" ] && grep -q "pixelforge" "$TMP" 2>/dev/null; then
        GOT=1; ok "скачано (ветка $r)"; break 2
      fi
    done
  done
  [ "$GOT" = 1 ] || { rm -f "$TMP"; die "не смог скачать. проверь интернет, потом:
   PF_REF=main  (или своя ветка) и запусти установку заново"; }
fi

if [ -f "$TARGET" ]; then
  SAME=0
  if command -v cmp >/dev/null 2>&1; then
    cmp -s "$TMP" "$TARGET" && SAME=1
  else
    [ "$(wc -c <"$TMP" 2>/dev/null)" = "$(wc -c <"$TARGET" 2>/dev/null)" ] && SAME=1
  fi
  if [ "$SAME" = 0 ]; then
    cp "$TARGET" "$TARGET.bak" 2>/dev/null
    say "  (старая версия сохранена как pixelforge.py.bak)"
  fi
fi
mv "$TMP" "$TARGET" || die "не могу записать $TARGET"
chmod +x "$TARGET"
ok "файлы: $DIR"

# ---------------------------------------------------------------- 3. команда `pixelforge`
BIN_DIR=""
if [ "$IS_TERMUX" = 1 ]; then
  BIN_DIR="${PREFIX}/bin"
elif [ -w /usr/local/bin ] 2>/dev/null; then
  BIN_DIR="/usr/local/bin"
else
  BIN_DIR="$HOME/.local/bin"
fi
mkdir -p "$BIN_DIR" 2>/dev/null

if [ -n "$BIN_DIR" ] && [ -w "$BIN_DIR" ]; then
  cat > "$BIN_DIR/pixelforge" <<EOF
#!/bin/sh
# ярлык pixelforge (создан install.sh)
exec "$PY" "$TARGET" "\$@"
EOF
  chmod +x "$BIN_DIR/pixelforge"
  ok "команда: pixelforge  →  $BIN_DIR/pixelforge"
else
  warn "не смог положить ярлык в PATH — запускай так: $PY $TARGET"
fi
case ":$PATH:" in
  *":$BIN_DIR:"*) : ;;
  *) warn "добавь $BIN_DIR в PATH, чтобы работало просто «pixelforge»:"
     say  "   echo 'export PATH=\"\$PATH:$BIN_DIR\"' >> ~/.bashrc" ;;
esac

# ---------------------------------------------------------------- 4. проверка
say "▶ проверяю, что всё живое…"
if "$PY" "$TARGET" selftest >/tmp/pf-selftest.log 2>&1; then
  ok "самопроверка пройдена (учится: доля попаданий растёт)"
else
  cat /tmp/pf-selftest.log
  die "самопроверка не прошла — пришли текст выше"
fi

# ---------------------------------------------------------------- 5. запуск
command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock 2>/dev/null

say ""
say "🚀 запускаю интерфейс на http://127.0.0.1:$PORT"
say "   телефон должен открыть браузер сам. если нет — скопируй ссылку вручную."
say "   остановить: Ctrl+C   ·   запустить снова: pixelforge serve --open"
say ""
exec "$PY" "$TARGET" serve --port "$PORT" --open
