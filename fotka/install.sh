#!/usr/bin/env bash
# ---------------------------------------------------------------------------
#  Фотка AI — установка одной командой (Android / Termux)
#
#     curl -fsSL https://raw.githubusercontent.com/Korimuspast1/pr/arena/0f8e9b0b-pr/fotka/install.sh | bash
#
#  Скрипт: ставит python (если нет), скачивает 11 файлов, набор фото и
#  настоящую модель navec (300-мерные векторы на 1 млрд слов), делает
#  команду `fotka` и обучает модель на настоящих фотографиях,
#  настраивает доступ к памяти телефона и запускает программу.
#  Никаких API-ключей, ничего не отправляется в интернет при работе.
# ---------------------------------------------------------------------------
set -e

BASE="${FOTKA_BASE:-https://raw.githubusercontent.com/Korimuspast1/pr/arena/0f8e9b0b-pr/fotka}"
DIR="$HOME/.fotka"
FILES="fotkamodel.py fotkarender.py fotkaphoto.py fotkapix.py fotkanlu.py fotkatrain.py fotkamind.py fotkamindtrain.py fotkarandom.py fotkavec.py fotka.py"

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
# обучающий набор фото (2 МБ) — необязателен, но без него нечего учить
if [ -f "./dataset.tar.gz" ]; then
  cp "./dataset.tar.gz" "$TMP"
else
  ($DL "$BASE/dataset.tar.gz" > "$TMP") || true
fi
if [ -s "$TMP" ]; then
  mkdir -p "$DIR/dataset"
  tar xzf "$TMP" -C "$DIR" 2>/dev/null || true
  N=$(ls -1 "$DIR"/dataset/*/* 2>/dev/null | wc -l | tr -d ' ')
  if [ "${N:-0}" -gt 0 ]; then ok "набор фото: $N штук"; else warn "набор фото не распаковался"; fi
else
  warn "набор фото не скачался — можно положить свои в $DIR/dataset"
fi
rm -f "$TMP"
ok "файлы на месте"

# --- 4. проверка, что всё запускается -------------------------------------
if ! (cd "$DIR" && FOTKA_HOME="$DIR" python3 -c "import fotkamodel, fotkarender, fotkaphoto, fotkapix, fotkanlu, fotkatrain, fotkamind, fotkamindtrain, fotkarandom, fotka" >/dev/null 2>&1); then
  die "модули не импортируются. Попробуй ещё раз позже."
fi
ok "модель проверена"

# --- 4a. настоящая модель navec (основа) ------------------------------------
if [ -f "$DIR/navec.tar" ] && [ "$(wc -c < "$DIR/navec.tar" | tr -d ' ')" -gt 20000000 ]; then
  ok "модель navec уже на месте"
else
  c "  → качаю настоящую модель navec (26 МБ: 250 000 слов русского)…"
  (cd "$DIR" && FOTKA_HOME="$DIR" python3 "$DIR/fotkavec.py" --download \
        >/tmp/fotka-navec.log 2>&1) || true
  if [ -f "$DIR/navec.tar" ] && [ "$(wc -c < "$DIR/navec.tar" | tr -d ' ')" -gt 20000000 ]; then
    ok "модель navec на месте ($(du -h "$DIR/navec.tar" | cut -f1), 250 000 слов)"
  else
    warn "модель не скачалась — программа будет работать на хэш-векторах"
    warn "позже можно: fotka model --download"
  fi
fi

# --- 4b. морфология (открытая модель pymorphy3, необязательна) --------------
if python3 -c "import pymorphy3" >/dev/null 2>&1; then
  ok "морфология уже стоит (pymorphy3)"
else
  c "  → ставлю морфологию pymorphy3 (необязательно, ~9 МБ)…"
  PIP_OK=0
  for FLAGS in "" "--user" "--break-system-packages" "--user --break-system-packages"; do
    if (python3 -m pip install --quiet --disable-pip-version-check $FLAGS \
          pymorphy3 pymorphy3-dicts-ru >/dev/null 2>&1) \
       && python3 -c "import pymorphy3" >/dev/null 2>&1; then
      PIP_OK=1; break
    fi
  done
  if [ "$PIP_OK" = "1" ]; then
    ok "pymorphy3 установлен — модель понимает падежи"
  else
    warn "pymorphy3 не встал — будет встроенный простой разбор (тоже работает)"
  fi
fi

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

# --- 7. обучение на фото и запуск ------------------------------------------
if [ "${FOTKA_SKIP_TRAIN:-0}" != "1" ] && [ -d "$DIR/dataset" ]; then
  c "  → обучаю модель на настоящих фото (несколько секунд)…"
  if (cd "$DIR" && FOTKA_HOME="$DIR" python3 "$DIR/fotka.py" learn --epochs 6 \
        >/tmp/fotka-learn.log 2>&1); then
    ok "$(grep -E 'обучено|потеря' /tmp/fotka-learn.log | tail -2 | tr '\n' ' ')"
  else
    warn "обучение не прошло — потом можно: fotka learn"
  fi
fi
if [ "${FOTKA_SKIP_TRAIN:-0}" != "1" ]; then
  c "  → обучаю мышление (своя маленькая сеть: темы, настроение, движок)…"
  if (cd "$DIR" && FOTKA_HOME="$DIR" python3 "$DIR/fotkamindtrain.py" --epochs 8 \
        >/tmp/fotka-mind.log 2>&1); then
    ok "$(grep -E 'точность обучение|потеря' /tmp/fotka-mind.log | tail -2 | sed 's/точность обучение/обучение/' | tr '\n' ' ')"
  else
    warn "мышление не обучилось — потом можно: fotka mind --epochs 10"
  fi
fi
c ""
c "  ✅ Готово! Модель знает фото-вид, думает над промптом и учится на твоих 👍/👎."
c ""
c "  Как пользоваться:"
c "     fotka                      меню"
c "     fotka горы и озеро --photo фотореалистичный кадр"
c "     fotka кот в космосе        сразу сгенерировать (арт)"
c "     fotka serve                веб-интерфейс в браузере телефона"
c "     fotka learn                обучить на фото из ~/.fotka/dataset"
c "     fotka dataset              что в наборе и что выучено"
c "     fotka stats                что модель о тебе запомнила"
c ""

if [ -t 0 ] && [ -t 1 ]; then
  exec "$BINDIR/fotka"
else
  $("$BINDIR/fotka" serve >/dev/null 2>&1 &) || true
  c "  Веб-режим запущен в фоне. Открой в браузере: http://127.0.0.1:8765"
  c "  (или запусти заново: fotka serve)"
fi
