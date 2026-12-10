#!/usr/bin/env bash
# ---------------------------------------------------------------------------
#  Фотка AI — установка одной командой (Android / Termux)
#
#     curl -fsSL https://raw.githubusercontent.com/Korimuspast1/pr/arena/0f8e9b0b-pr/fotka/install.sh | bash
#
#  Скрипт: ставит python (если нет), скачивает 7 файлов, делает команду `fotka`,
#  настраивает доступ к памяти телефона и запускает программу.
#  Никаких API-ключей, ничего не отправляется в интернет при работе.
# ---------------------------------------------------------------------------
set -e

BASE="${FOTKA_BASE:-https://raw.githubusercontent.com/Korimuspast1/pr/arena/0f8e9b0b-pr/fotka}"
DIR="$HOME/.fotka"
FILES="fotkamodel.py fotkarender.py fotkaphoto.py fotkapix.py fotkanlu.py fotkatrain.py fotka.py"

c() { printf '\033[1;35m%s\033[0m\n' "$*"; }
ok() { printf '\033[1;32m  ✓ %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m  ! %s\033[0m\n' "$*"; }
die() { printf '\033[1;31m  ✗ %s\033[0m\n' "$*"; exit 1; }

c ""
c "  🎨  Фотка AI — установка"
c ""

# --- 1. termux / android ---------------------------------------------------
if [ -n "$PREFIX" ] && [ -d "$PREFIX" ]; then
  IS_TERMUX=1
  ok "Termux найден ($PREFIX)"
else
  IS_TERMUX=0
  warn "Это не Termux — ставлю как обычную программу в \$HOME"
fi

# --- 2. python -------------------------------------------------------------
if command -v python3 >/dev/null 2>&1; then
  ok "python3 уже есть ($(python3 -V 2>&1))"
else
  c "  → устанавливаю Python…"
  if [ "$IS_TERMUX" = "1" ]; then
    # обновление индекса пакетов бывает медленным, делаем best-effort
    (yes | pkg update -y >/dev/null 2>&1) || true
    (pkg install -y python >/dev/null 2>&1) || true
  fi
  if ! command -v python3 >/dev/null 2>&1; then
    if command -v apt-get >/dev/null 2>&1; then
      (apt-get install -y python3 >/dev/null 2>&1) || true
    elif command -v dnf >/dev/null 2>&1; then
      (dnf install -y python3 >/dev/null 2>&1) || true
    elif command -v apk >/dev/null 2>&1; then
      (apk add python3 >/dev/null 2>&1) || true
    fi
  fi
  command -v python3 >/dev/null 2>&1 || die "не получилось поставить python3 — выполни: pkg update && pkg install python"
  ok "python3 установлен ($(python3 -V 2>&1))"
fi

# --- 3. скачивание файлов --------------------------------------------------
mkdir -p "$DIR/images"
c "  → скачиваю программу в $DIR"
if command -v curl >/dev/null 2>&1; then
  DL="curl -fsSL"
else
  DL="wget -qO-"
fi
TMP="$DIR/.dl.tmp"
for f in $FILES; do
  # если скрипт запущен из папки с исходниками — берём локальные файлы
  if [ -f "./$f" ]; then
    cp "./$f" "$DIR/$f"
  else
    $DL "$BASE/$f" > "$TMP" || die "не смог скачать $f (проверь интернет)"
    mv "$TMP" "$DIR/$f"
  fi
  [ -s "$DIR/$f" ] || die "файл $f пустой — прервано"
done
rm -f "$TMP"
ok "файлы на месте"

# --- 4. проверка, что всё запускается -------------------------------------
if ! (cd "$DIR" && FOTKA_HOME="$DIR" python3 -c "import fotkamodel, fotkarender, fotkaphoto, fotka" >/dev/null 2>&1); then
  die "модули не импортируются. Попробуй ещё раз позже."
fi
ok "модель проверена"

# --- 5. команда `fotka` ----------------------------------------------------
BINDIR=""
if [ -n "$PREFIX" ]; then BINDIR="$PREFIX/bin"; fi
if [ -z "$BINDIR" ] || [ ! -d "$BINDIR" ] || [ ! -w "$BINDIR" ]; then
  BINDIR="$HOME/.local/bin"
  mkdir -p "$BINDIR"
fi
cat > "$BINDIR/fotka" <<EOF
#!/usr/bin/env bash
export FOTKA_HOME="\${FOTKA_HOME:-$DIR}"
exec python3 "$DIR/fotka.py" "\$@"
EOF
chmod +x "$BINDIR/fotka"
ok "команда установлена: $BINDIR/fotka"
case ":$PATH:" in
  *":$BINDIR:"*) ;;
  *) warn "добавь в PATH: export PATH=\"$BINDIR:\$PATH\"" ;;
esac

# --- 6. доступ к галерее телефона -----------------------------------------
if [ "$IS_TERMUX" = "1" ]; then
  if [ ! -d "$HOME/storage" ]; then
    (termux-setup-storage >/dev/null 2>&1) || warn "разреши доступ к памяти вручную: termux-setup-storage"
  fi
  ok "картинки будут копироваться в ~/storage/shared/Pictures/Fotka"
fi

# --- 7. запуск -------------------------------------------------------------
c ""
c "  ✅ Готово! Модель обучена не была — она учится на твоих 👍/👎."
c ""
c "  Как пользоваться:"
c "     fotka                      меню"
c "     fotka горы и озеро --photo фотореалистичный кадр"
c "     fotka кот в космосе        сразу сгенерировать (арт)"
c "     fotka serve                веб-интерфейс в браузере телефона"
c "     fotka stats                что модель о тебе запомнила"
c ""

if [ -t 0 ] && [ -t 1 ]; then
  exec "$BINDIR/fotka"
else
  $("$BINDIR/fotka" serve >/dev/null 2>&1 &) || true
  c "  Веб-режим запущен в фоне. Открой в браузере: http://127.0.0.1:8765"
  c "  (или запусти заново: fotka serve)"
fi
