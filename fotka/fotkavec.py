#!/usr/bin/env python3
"""Фотка Vec — настоящая готовая модель, на которой всё стоит.

Основа: **navec** (`news_v1_1B_250K_300d_100q`) — открытые эмбеддинги русского
языка, обученные на 1 млрд слов новостей. 250 002 слова, вектор 300 чисел на
слово. Автор — команда natasha/navec (MIT), файлы лежат в репозитории
`mawo-ru/mawo-slovnet` (data/test/navec_news_v1_1B_250K_300d_100q.tar).

Читаем формат сами, без numpy и без pip — он простой:

  vocab.bin  gzip → uint32 кол-во слов → uint32[count] частоты → слова через \\n
  pq.bin     4 × uint32 (vectors, dim, qdim, centroids) → uint8[vectors×qdim]
             индексы → float32[qdim][centroids][dim/centroids] кодовые книги

Вектор слова = сумма 100 кусочков по 3 числа. Восстановление одного слова —
300 сложений, поэтому на телефоне это мгновенно.

Что даёт модель:
  * смысл слова, а не только его буквы: «лиса» и «волк» рядом, «лиса» и «робот» — нет;
  * понимание слов, которых нет в наших словарях: ближайший концепт ищется
    в настоящем семантическом пространстве, а не по совпадению букв;
  * базу для маленькой сети мышления (fotkamindtrain.py) — она учится уже
    на настоящих векторах, а не на хэшах.

Скачать один раз:
    python3 fotkavec.py --download      # ~26 МБ, кладёт в ~/.fotka/navec.tar
"""

import gzip
import math
import os
import struct
import sys
import urllib.request

PACK_NAME = "navec.tar"
NAVEC_URL = ("https://api.github.com/repos/mawo-ru/mawo-slovnet/contents/"
             "data/test/navec_news_v1_1B_250K_300d_100q.tar")
PACK_SIZE = 26634240

PROJ_DIM = 48          # до какой размерности сжимаем (сохраняет расстояния)
_PROJ = None
_PACK = None
_CACHE = {}


def base_dir():
    return os.environ.get("FOTKA_HOME") or os.path.expanduser("~/.fotka")


def pack_path():
    """Где искать файл модели: рядом с программой, в ~/.fotka, или в /tmp."""
    here = os.path.dirname(os.path.abspath(__file__))
    cands = [
        os.path.join(base_dir(), PACK_NAME),
        os.path.join(here, PACK_NAME),
        os.path.join(here, "navec", PACK_NAME),
        "/tmp/navec/" + PACK_NAME,
    ]
    for p in cands:
        if os.path.isfile(p) and os.path.getsize(p) > 1000000:
            return p
    return None


def available():
    return pack_path() is not None


def info():
    p = pack_path()
    if not p:
        return dict(ok=False, path=None, words=0, size=0)
    pk = load()
    return dict(ok=True, path=p, words=len(pk["words"]), dim=pk["dim"],
                size=os.path.getsize(p), name=pk.get("name", ""))


# ---------------------------------------------------------------------------
# Чтение набора navec (чистый stdlib)
# ---------------------------------------------------------------------------

def load(path=None):
    """Загрузить модель в память (кэшируется)."""
    global _PACK
    if _PACK is not None:
        return _PACK
    path = path or pack_path()
    if not path:
        return None
    import io
    import tarfile
    with tarfile.open(path) as tar:
        names = tar.getnames()
        vocab_raw = tar.extractfile("vocab.bin").read()
        pq_raw = tar.extractfile("pq.bin").read()
        meta = {}
        if "meta.json" in names:
            try:
                import json
                meta = json.loads(tar.extractfile("meta.json").read().decode("utf-8"))
            except Exception:
                meta = {}

    # --- словарь
    blob = gzip.decompress(vocab_raw)
    count = struct.unpack("<I", blob[:4])[0]
    counts = struct.unpack("<%dI" % count, blob[4:4 + 4 * count])
    words = blob[4 + 4 * count:].decode("utf-8", "replace").split("\n")[:count]
    word_ids = {w: i for i, w in enumerate(words)}

    # --- сжатые векторы (product quantization)
    vectors, dim, qdim, centroids = struct.unpack("<4I", pq_raw[:16])
    off = 16
    indexes = pq_raw[off:off + vectors * qdim]
    codes_raw = pq_raw[off + vectors * qdim:]
    per = dim // qdim
    codes = struct.unpack("<%df" % (len(codes_raw) // 4), codes_raw)
    _PACK = dict(
        name=meta.get("id", ""), words=words, word_ids=word_ids, counts=counts,
        dim=dim, qdim=qdim, centroids=centroids, per=per,
        indexes=indexes, codes=codes, vectors=vectors,
    )
    return _PACK


def raw_vec(word):
    """Вектор слова из 100 кусочков по 3 числа (список float)."""
    pk = _PACK or load()
    if pk is None:
        return None
    wid = pk["word_ids"].get(word)
    if wid is None:
        return None
    qdim, per, centroids = pk["qdim"], pk["per"], pk["centroids"]
    codes = pk["codes"]
    base = wid * qdim
    index = pk["indexes"]
    out = []
    span = centroids * per
    for q in range(qdim):
        c = index[base + q]
        start = (q * span + c * per) * 1
        out.extend(codes[start:start + per])
    return out


def count(word):
    pk = _PACK or load()
    if pk is None:
        return 0
    wid = pk["word_ids"].get(word)
    return pk["counts"][wid] if wid is not None else 0


# ---------------------------------------------------------------------------
# Сжатие 300 → 48 фиксированным случайным проецированием
# (Джонсон–Линденштраус: расстояния сохраняются, считать в 6 раз быстрее)
# ---------------------------------------------------------------------------

def _matrix(dim_in, dim_out=PROJ_DIM, seed=1234):
    """Детерминированная матрица проекции (без numpy, без файла)."""
    import hashlib
    rows = []
    for i in range(dim_out):
        h = hashlib.shake_128(("proj%d" % i).encode()).digest(dim_in * 2)
        vals = []
        for d in range(dim_in):
            v = (h[2 * d] * 256 + h[2 * d + 1]) / 32767.5 - 1.0
            vals.append(v / math.sqrt(dim_out))
        rows.append(vals)
    return rows


def projected(word):
    """Вектор слова, сжатый до PROJ_DIM (кэшируется)."""
    global _PROJ
    if word in _CACHE:
        return _CACHE[word]
    v = raw_vec(word)
    if v is None:
        return None
    if _PROJ is None:
        _PROJ = _matrix(len(v), PROJ_DIM)
    out = []
    for row in _PROJ:
        s = 0.0
        for a, b in zip(row, v):
            s += a * b
        out.append(s)
    _CACHE[word] = out
    return out


def normalized(word):
    v = projected(word)
    if not v:
        return None
    n = math.sqrt(sum(x * x for x in v)) or 1.0
    return [x / n for x in v]


def cosine(a, b):
    if not a or not b:
        return 0.0
    return sum(x * y for x, y in zip(a, b))


# ---------------------------------------------------------------------------
# Поиск слова в модели: точная форма → морфология → префиксы
# ---------------------------------------------------------------------------

def _find_word(word):
    pk = _PACK or load()
    if pk is None:
        return None
    w = word.lower().replace("ё", "е").strip()
    ids = pk["word_ids"]
    if w in ids:
        return w
    # 1) начальная форма через морфологию (pymorphy3, если есть)
    try:
        import fotkamind
        lem = fotkamind.lemma(w)
        if lem in ids:
            return lem
    except Exception:
        pass
    # 2) отбрасываем окончания, пока не попадём в словарь
    tails = ("ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими", "ах", "ях",
             "ой", "ей", "ом", "ем", "ам", "ям", "ую", "юю", "ые", "ая", "ое",
             "ий", "ый", "ых", "их", "и", "ы", "а", "я", "е", "о", "у", "ю", "ь")
    for t in tails:
        if w.endswith(t) and len(w) - len(t) >= 3:
            cand = w[:len(w) - len(t)]
            if cand in ids:
                return cand
    # 3) уменьшительные: «лисичка» → «лиса», «котик» → «кот»
    for suf in ("ичк", "ечк", "очк", "ик", "ек", "ок", "к", "ушк", "юшк", "еньк"):
        if w.endswith(suf) and len(w) - len(suf) >= 3:
            base = w[:len(w) - len(suf)]
            for tail in ("а", "я", "", "о", "е"):
                if base + tail in ids:
                    return base + tail
    return None


def vec(word):
    """Нормализованный вектор слова или None, если слова нет в модели."""
    found = _find_word(word)
    return normalized(found) if found else None


_POOL = None


def pool(min_count=400, limit=12000):
    """Частые слова для быстрого поиска соседей (редкие не нужны)."""
    global _POOL
    if _POOL is not None:
        return _POOL
    pk = _PACK or load()
    if pk is None:
        return []
    ids = pk["word_ids"]
    counts = pk["counts"]
    cand = [(counts[i], w) for w, i in ids.items()
            if len(w) >= 3 and w.isalpha() and counts[i] >= min_count]
    cand.sort(reverse=True)
    _POOL = [w for _c, w in cand[:limit]]
    return _POOL


def similar(word, k=8, pool_words=None):
    """Ближайшие слова по смыслу — видно, что модель действительно понимает."""
    v = vec(word)
    if v is None:
        return []
    out = []
    for w in (pool_words or pool()):
        if w == word.lower():
            continue
        pv = normalized(w)
        if not pv:
            continue
        s = cosine(v, pv)
        out.append((round(s, 3), w))
    out.sort(reverse=True)
    return out[:k]


def neighbours_text(word, k=4):
    """Короткая строка: что модель считает близким по смыслу."""
    neigh = similar(word, k)
    return ", ".join(w for _s, w in neigh)


# ---------------------------------------------------------------------------
# Скачивание (одна команда, без ключей)
# ---------------------------------------------------------------------------

def download(dest=None, log=print):
    dest = dest or os.path.join(base_dir(), PACK_NAME)
    if os.path.isfile(dest) and os.path.getsize(dest) > 1000000:
        log(f"  модель уже есть: {dest}")
        return dest
    os.makedirs(os.path.dirname(dest), exist_ok=True)
    urls = [
        (NAVEC_URL, {"Accept": "application/vnd.github.raw",
                     "User-Agent": "fotka"}),
        (NAVEC_URL.replace("https://api.github.com/repos/", "https://raw.githubusercontent.com/")
                        .replace("/contents/", "/"),
         {"User-Agent": "fotka"}),
    ]
    last = None
    for url, headers in urls:
        try:
            log("  скачиваю navec (26 МБ, один раз)…")
            tmp = dest + ".part"
            # качаем кусками через Range: так соединение не рвётся на середине
            step = 4 * 1024 * 1024
            done = 0
            with open(tmp, "wb") as f:
                while done < PACK_SIZE:
                    end = min(PACK_SIZE - 1, done + step - 1)
                    h = dict(headers)
                    h["Range"] = "bytes=%d-%d" % (done, end)
                    req = urllib.request.Request(url, headers=h)
                    with urllib.request.urlopen(req, timeout=180) as r:
                        chunk = r.read()
                    if not chunk:
                        break
                    f.write(chunk)
                    done += len(chunk)
                    log("  %d%%  %.1f / %.1f МБ" % (
                        done * 100 // PACK_SIZE, done / 1e6, PACK_SIZE / 1e6))
            if os.path.getsize(tmp) < PACK_SIZE // 2:
                raise IOError("файл недокачался")
            os.replace(tmp, dest)
            return dest
        except Exception as e:
            last = e
            log(f"  не вышло: {e}")
    raise IOError(f"не смог скачать модель: {last}")


def main(argv):
    if "--download" in argv:
        p = download()
        return 0 if p else 1
    inf = info()
    if not inf["ok"]:
        print("  модель navec не найдена. Скачать: python3 fotkavec.py --download")
        return 1
    print(f"  модель: navec {inf['name']}")
    print(f"  слов: {inf['words']} · вектор: {inf['dim']} · файл: {inf['path']} "
          f"({inf['size'] / 1e6:.1f} МБ)")
    for w in argv:
        v = vec(w)
        print(f"  «{w}»: {'есть' if v else 'нет'} · "
              f"ближайшие: " + ", ".join(f"{s} {x}" for s, x in similar(w, 5)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
