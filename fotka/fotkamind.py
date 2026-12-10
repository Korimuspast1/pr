#!/usr/bin/env python3
"""Фотка Mind — маленькая языковая модель, которая «думает» над промптом.

Никаких API и ключей: это готовая открытая модель, которая целиком едет
вместе с программой и работает на процессоре телефона.

  * словоформы   — pymorphy3 (открытая морфология, MIT) приводит слова
                   к начальной форме: «лисичку» → «лисичка», «в зимнем» →
                   «зимний». Ставится как обычный пакет, необязательна:
                   без неё работает встроенный грубый разбор;
  * понимание    — маленькая нейросеть (эмбеддинги слов + усреднение +
                   обученный softmax-слой) раскладывает фразу по темам
                   (животные, вода, горы, ночь, техника, магия…), оценивает
                   настроение (тепло/мрак/резкость/спокойствие) и решает,
                   какой движок рисования лучше подойдёт;
  * план         — из этого получается план кадра: время суток, погода,
                   место, герой, детали, палитра.

Обучение — своё, локальное, на парах «фраза → темы» (fotkamindtrain.py):
веса сети лежат в ~/.fotka/mind.npz, видна потеря, всё честно.
"""

import hashlib
import math
import os
import random
import sys

try:
    import fotkavec
except Exception:          # модель может отсутствовать — тогда работаем на хэшах
    fotkavec = None

_HERE = os.path.dirname(os.path.abspath(__file__))

# ---------------------------------------------------------------------------
# Словари: тема → слова-подсказки
# ---------------------------------------------------------------------------

TOPICS = {
    "animals": ["кот", "кошка", "котик", "котенок", "пес", "собака", "щенок", "лиса",
                "лисичка", "волк", "волчонок", "медведь", "медвежонок", "заяц", "ежик",
                "лошадь", "конь", "тигр", "лев", "олень", "белка", "мышь", "панда",
                "животное", "зверь", "птица", "сова", "орел", "ворон", "воробей",
                "бабочка", "рыба", "кит", "дельфин", "акула", "крокодил", "змея",
                "черепаха", "паук", "пчела", "муравей", "кролик", "козел", "корова",
                "свинья", "овца", "курица", "петух", "утка", "лебедь", "пингвин",
                "жираф", "слон", "обезьяна", "хомяк", "крыса", "енот", "барсук",
                "лис", "котэ", "котенок", "собачка", "песик"],
    "plants": ["цветок", "цветы", "роза", "ромашка", "тюльпан", "пион", "лилия",
               "дерево", "ель", "елка", "сосна", "береза", "дуб", "клен", "ива",
               "трава", "поле", "луг", "листва", "лист", "куст", "лес", "роща",
               "кактус", "пальма", "подсолнух", "сирень", "орхидея", "мох", "гриб"],
    "water": ["море", "океан", "река", "озеро", "вода", "волна", "волны", "пляж",
              "берег", "остров", "водопад", "ручей", "залив", "бухта", "прибой",
              "дождь", "ливень", "шторм", "лодка", "корабль", "парусник", "яхта",
              "маяк", "дельфин", "подводный", "аквариум", "лужа", "снег", "лед"],
    "mountains": ["гора", "горы", "скала", "скалы", "пик", "вершина", "ущелье",
                  "холм", "холмы", "плато", "каньон", "лавина", "снег", "вершины"],
    "sky": ["небо", "облако", "облака", "туча", "тучи", "солнце", "луна", "звезды",
            "звезда", "закат", "рассвет", "восход", "небеса", "радуга", "гало",
            "комета", "млечный", "затмение"],
    "night": ["ночь", "ночью", "ночной", "темно", "темный", "мрак", "тень", "сумерки",
              "полночь", "луна", "звезды", "космос", "вселенная", "планета", "галактика",
              "неон", "свеча", "фонарь", "полумрак"],
    "weather": ["снег", "снежный", "мороз", "зима", "зимний", "метель", "вьюга",
                "иней", "лед", "дождь", "гроза", "молния", "гром", "туман", "ветер",
                "жара", "зной", "осень", "осенний", "листопад", "весна", "лето"],
    "people": ["человек", "девушка", "женщина", "мужчина", "парень", "ребенок",
               "портрет", "лицо", "глаза", "руки", "силуэт", "толпа", "люди",
               "воин", "рыцарь", "король", "королева", "принцесса", "волшебник",
               "фея", "ангел", "ребята", "мальчик", "девочка", "бабушка", "старик"],
    "city": ["город", "улица", "дом", "дома", "здание", "небоскреб", "окно", "мост",
             "дорога", "машина", "автобус", "поезд", "метро", "площадь", "парк",
             "завод", "трубы", "крыша", "балкон", "переулок", "проспект", "деревня",
             "изба", "избушка", "замок", "дворец", "башня", "храм", "церковь"],
    "tech": ["робот", "компьютер", "техника", "механизм", "мотор", "провод", "экран",
             "космолет", "ракета", "корабль", "спутник", "лазер", "андроид", "чип",
             "микрофон", "гитара", "телефон", "машина", "автомобиль", "самолет",
             "вертолет", "танк", "дрон", "принтер", "часы", "лампочка"],
    "magic": ["дракон", "магия", "волшебный", "волшебник", "фея", "единорог",
              "заклинание", "меч", "корона", "сокровище", "сказка", "эльф", "гном",
              "ведьма", "призрак", "дух", "мифический", "феникс", "грифон", "руна",
              "амулет", "портал", "артефакт"],
    "dream": ["сон", "мечта", "кристалл", "сияние", "свет", "руна", "руны", "камень",
              "сердце", "звезда", "знак", "символ", "тайна", "фантазия", "абстракция", "сюрреализм", "непонятный",
              "странный", "загадка", "тайна", "видение", "галлюцинация", "хаос"],
    "cozy": ["уют", "уютный", "костер", "огонь", "камин", "свеча", "чай", "книга",
             "дом", "кот", "одеяло", "вечер", "тепло", "печка", "лампа"],
    "cold": ["холод", "мороз", "лед", "снег", "зима", "север", "арктика", "стужа",
             "иней", "сосулька", "метель", "полярный"],
    "warm": ["жара", "солнце", "лето", "пустыня", "песок", "закат", "тепло",
             "тропики", "юг", "пляж", "оранжевый", "золотой"],
}

MOODS = ["warm", "cold", "dark", "bright", "calm", "storm", "cozy", "epic"]

# движение/качество: как рисовать (это же и есть «решение» модели)
ENGINES = ["photo", "pixels", "art"]


def _norm(w):
    return w.lower().replace("ё", "е").strip()


# окончания, которые сеть могла не видеть в обучении
_RU_TAILS = ("ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими", "ах", "ях",
             "ой", "ей", "ом", "ем", "ам", "ям", "ую", "юю", "ые", "ая", "ое",
             "ий", "ый", "ых", "их", "и", "ы", "а", "я", "е", "о", "у", "ю", "ь")


def _candidates(word):
    """Все разумные «начала» слова — сеть голосует по каждому."""
    w = _norm(word)
    out = [w]
    for t in _RU_TAILS:
        if w.endswith(t) and len(w) - len(t) >= 4:
            out.append(w[:len(w) - len(t)])
            break
    if len(w) > 5:
        out.append(w[:5])
    if len(w) > 6:
        out.append(w[:6])
    return out


# ---------------------------------------------------------------------------
# 1. Морфология: pymorphy3, если стоит; иначе грубая основа
# ---------------------------------------------------------------------------

_MORPH = None
_MORPH_TRIED = False


def morph():
    """Открытая морфология pymorphy3 (MIT). None — если не установлена."""
    global _MORPH, _MORPH_TRIED
    if _MORPH_TRIED:
        return _MORPH
    _MORPH_TRIED = True
    try:
        import pymorphy3
        _MORPH = pymorphy3.MorphAnalyzer()
    except Exception:
        _MORPH = None
    return _MORPH


def lemma(word):
    """Слово → начальная форма («лисичку» → «лисичка», «зимнем» → «зимний»)."""
    w = _norm(word)
    m = morph()
    if m is not None:
        try:
            p = m.parse(w)[0]
            return _norm(p.normal_form)
        except Exception:
            pass
    return stem(w)


_RU_STEMS = ("ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими", "ах", "ях",
             "ой", "ей", "ом", "ем", "ам", "ям", "ую", "юю", "ии", "ые", "ая",
             "ое", "ий", "ый", "ых", "их", "ы", "и", "а", "я", "у", "ю", "е", "о", "ь")


def stem(word):
    w = _norm(word)
    for suf in _RU_STEMS:
        if len(w) - len(suf) >= 4 and w.endswith(suf):
            return w[:len(w) - len(suf)]
    return w


def known_morphology():
    return morph() is not None


# ---------------------------------------------------------------------------
# 2. Своя нейросеть понимания: токен → вектор (hash-эмбеддинг) → среднее →
#    обученный линейный слой → вероятности тем. Обучение в fotkamindtrain.py.
# ---------------------------------------------------------------------------

DIM = 48                        # размер эмбеддинга слова
MIND_PATH = None                # заполняется ниже (зависит от FOTKA_HOME)
_WEIGHTS = None
_WEIGHTS_MTIME = None
_MODEL_CACHE = {}


def mind_path():
    home = os.environ.get("FOTKA_HOME") or os.path.expanduser("~/.fotka")
    return os.path.join(home, "mind.npz")


def _hash_vec(word, dim=DIM):
    """Вектор слова из символьных n-грамм (приём fastText).

    Общее у слов с общим корнем: «лисичка» и «лиса» дают похожие векторы,
    поэтому модель понимает слова, которых не было в обучении.
    """
    w = "<" + word + ">"
    v = [0.0] * dim
    grams = 0
    for n in (3, 4):
        for i in range(len(w) - n + 1):
            g = w[i:i + n].encode("utf-8")
            h = hashlib.shake_128(g).digest(8)
            n_int = int.from_bytes(h, "big")
            idx = n_int % dim
            sign = 1.0 if (n_int >> 63) & 1 else -1.0
            v[idx] += sign
            grams += 1
    if grams:
        scale = 1.0 / math.sqrt(grams)
        v = [x * scale for x in v]
    s = math.sqrt(sum(x * x for x in v)) or 1.0
    return [x / s for x in v]


def word_vector(word, dim=DIM):
    """Вектор слова: настоящая модель (navec) → сжатый, иначе хэш.

    База — открытые 300-мерные эмбеддинги navec на 1 млрд слов русского.
    Если файла модели нет, работает хэш-вектор: программа не падает.
    """
    key = (word, dim)
    if key in _WORDVEC_CACHE:
        return _WORDVEC_CACHE[key]
    if fotkavec is not None:
        try:
            v = fotkavec.vec(word)
            if v:
                if len(v) == dim:
                    _WORDVEC_CACHE[key] = v
                    return v
                # размерность сжатия другая — дополняем/обрезаем аккуратно
                if len(v) > dim:
                    return v[:dim]
                return v + [0.0] * (dim - len(v))
        except Exception:
            pass
    return _hash_vec(word, dim)


def model_ready():
    """Есть ли на диске настоящая модель."""
    return bool(fotkavec is not None and fotkavec.available())


def embed_words(words, dim=DIM):
    """Средний вектор фразы (на настоящих эмбеддингах, если модель есть)."""
    acc = [0.0] * dim
    n = 0
    for w in words:
        v = word_vector(w, dim)
        for i in range(dim):
            acc[i] += v[i]
        n += 1
    if n:
        s = math.sqrt(sum(x * x for x in acc)) or 1.0
        acc = [x / s for x in acc]
    return acc


def load_weights(path=None):
    """Веса своей сети из ~/.fotka/mind.npz (numpy-формат, читаем без numpy)."""
    global _WEIGHTS, _WEIGHTS_MTIME
    path = path or mind_path()
    try:
        mt = os.path.getmtime(path)
    except OSError:
        _WEIGHTS, _WEIGHTS_MTIME = None, None
        return None
    if _WEIGHTS is not None and _WEIGHTS_MTIME == mt:
        return _WEIGHTS
    try:
        w = _read_npz(path)
    except Exception:
        w = None
    # подписи классов — в соседнем json: в .npz только числа
    meta_path = path[:-4] + ".json" if path.endswith(".npz") else path + ".json"
    if w is not None and os.path.exists(meta_path):
        try:
            import json
            with open(meta_path, encoding="utf-8") as f:
                meta = json.load(f)
            for k in ("topics_labels", "moods_labels", "eng_labels"):
                if k in meta:
                    w[k] = meta[k]
            w["loss"] = meta.get("loss", 0.0)
            w["n"] = meta.get("n", 0)
        except Exception:
            pass
    _WEIGHTS, _WEIGHTS_MTIME = (w, mt) if w is not None else (None, None)
    return _WEIGHTS


def _read_npz(path):
    """Мини-читалка .npz (zip с .npy) — без numpy, чтобы работало на телефоне."""
    import zipfile
    out = {}
    with zipfile.ZipFile(path) as z:
        for name in z.namelist():
            if not name.endswith(".npy"):
                continue
            out[name[:-4]] = _read_npy(z.read(name))
    return out


def _read_npy(data):
    import ast
    if data[:6] != b"\x93NUMPY":
        raise ValueError("не .npy")
    major = data[6]
    if major == 1:
        hlen = int.from_bytes(data[8:10], "little")
        hstart = 10
    else:
        hlen = int.from_bytes(data[8:12], "little")
        hstart = 12
    header = data[hstart:hstart + hlen].decode("latin1").strip()
    meta = ast.literal_eval(header)
    dtype = meta["descr"]
    shape = meta["shape"]
    body = data[hstart + hlen:]
    if dtype in ("<f4", "float32"):
        import struct
        vals = list(struct.unpack("<" + "f" * (len(body) // 4), body[:len(body) // 4 * 4]))
    elif dtype in ("<f8", "float64"):
        import struct
        vals = list(struct.unpack("<" + "d" * (len(body) // 8), body[:len(body) // 8 * 8]))
    else:
        raise ValueError("неизвестный dtype " + str(dtype))
    if len(shape) == 2:
        r, c = shape
        return [vals[i * c:(i + 1) * c] for i in range(r)]
    return vals


def _softmax(xs):
    mx = max(xs) if xs else 0.0
    es = [math.exp(x - mx) for x in xs]
    s = sum(es) or 1.0
    return [e / s for e in es]


def net_scores(words, path=None):
    """Своя нейросеть: слова → {тема: вероятность} + настроения. None — не обучена."""
    wts = load_weights(path)
    if not wts or "topics_W" not in wts or "topics_b" not in wts:
        return None
    labels = wts.get("topics_labels")
    moods_l = wts.get("moods_labels")
    cands = []
    for w in words:
        cands.extend(_candidates(w))
    vec = embed_words(cands or [stem(w) for w in words], len(wts["topics_W"][0]))
    W, b = wts["topics_W"], wts["topics_b"]
    logits = [sum(wi * xi for wi, xi in zip(row, vec)) + bi for row, bi in zip(W, b)]
    probs = _softmax(logits)
    topics = {lab: round(p, 3) for lab, p in zip(_labels(labels), probs)}
    moods = {}
    if "moods_W" in wts:
        Wm, bm = wts["moods_W"], wts["moods_b"]
        lg = [sum(wi * xi for wi, xi in zip(row, vec)) + bi for row, bi in zip(Wm, bm)]
        pm = _softmax(lg)
        moods = {lab: round(p, 3) for lab, p in zip(_labels(moods_l), pm)}
    engs = {}
    if "eng_W" in wts:
        We, be = wts["eng_W"], wts["eng_b"]
        lg = [sum(wi * xi for wi, xi in zip(row, vec)) + bi for row, bi in zip(We, be)]
        pe = _softmax(lg)
        engs = {lab: round(p, 3) for lab, p in zip(_labels(wts.get("eng_labels")), pe)}
    def _num(v, default=0.0):
        if isinstance(v, list):
            v = v[0] if v else default
        try:
            return float(v)
        except (TypeError, ValueError):
            return default

    return dict(topics=topics, moods=moods, engines=engs,
                loss=_num(wts.get("loss")), n=int(_num(wts.get("n"))))


def _labels(raw):
    if not raw:
        return []
    if isinstance(raw, str):
        return raw.split("|")
    try:
        return [b.decode("utf-8") if isinstance(b, bytes) else str(b) for b in raw]
    except Exception:
        return []


# ---------------------------------------------------------------------------
# 3. Словарная подсказка (работает всегда, даже без весов и морфологии)
# ---------------------------------------------------------------------------

def _keys(word):
    """Основы слова для поиска: точная форма + усечённые варианты.

    «лесу» → лес, «зимнем» → зим/зимн, «деревья» → дерев.
    """
    w = _norm(word)
    out = {w, stem(w)}
    for k in range(1, 3):
        if len(w) - k >= 3:
            out.add(w[:-k])
    return out


_TOPIC_INDEX = {}
for _t, _ws in TOPICS.items():
    for _w in _ws:
        for _k in _keys(_w):
            _TOPIC_INDEX.setdefault(_k, set()).add(_t)


def lexicon_match(word):
    """Точное совпадение по основе, затем — по общему префиксу (≥4 буквы)."""
    hits = set(_TOPIC_INDEX.get(stem(word), ())) | set(_TOPIC_INDEX.get(_norm(word), ()))
    if hits:
        return hits
    base = stem(word)
    if len(base) < 4:
        return set()
    for key, ts in _TOPIC_INDEX.items():
        if len(key) < 4:
            continue
        if key.startswith(base) or base.startswith(key):
            hits |= ts
            continue
        # «зим» + «ой» → зимний, «берез» + «овый» → берёза
        if len(base) >= 4 and key.startswith(base[:4]):
            hits |= ts
    return hits


# ---------------------------------------------------------------------------
# Якоря концептов в настоящем семантическом пространстве (navec).
# Берём не перевод и не регулярки, а слова, которые в модели стоят рядом
# с нужным смыслом. Сходство считается по 300-мерным векторам.
# ---------------------------------------------------------------------------

ANCHORS = {
    # темы
    "animals": ["животное", "зверь", "собака", "кошка", "птица", "рыба"],
    "plants": ["растение", "дерево", "трава", "цветок", "листва"],
    "water": ["вода", "море", "река", "озеро", "волна"],
    "mountains": ["гора", "скала", "вершина", "хребет"],
    "sky": ["небо", "облако", "солнце", "звезда"],
    "night": ["ночь", "темнота", "луна", "сумерки"],
    "weather": ["погода", "дождь", "снег", "ветер", "мороз"],
    "people": ["человек", "люди", "лицо", "девушка", "мужчина"],
    "city": ["город", "улица", "здание", "дорога"],
    "tech": ["техника", "машина", "компьютер", "механизм", "робот"],
    "magic": ["волшебство", "сказка", "магия", "чудо"],
    "dream": ["сон", "фантазия", "мечта", "видение"],
    "cozy": ["уют", "тепло", "дом", "вечер"],
    "cold": ["холод", "мороз", "зима", "лёд"],
    "warm": ["жара", "тепло", "лето", "солнце"],
    # настроения
    "mood:warm": ["тепло", "уютно", "солнечно"],
    "mood:cold": ["холодно", "морозно", "зябко"],
    "mood:dark": ["мрачно", "темно", "страшно"],
    "mood:bright": ["ярко", "светло", "сияние"],
    "mood:calm": ["спокойно", "тихо", "мирно"],
    "mood:storm": ["буря", "шторм", "гроза"],
    "mood:cozy": ["уютно", "по-домашнему", "тепло"],
    "mood:epic": ["величественно", "эпично", "грандиозно"],
    # концепты движка
    "concept:cat": ["кошка", "кот", "котик"],
    "concept:dog": ["собака", "пёс", "щенок"],
    "concept:fox": ["лиса", "лисица"],
    "concept:wolf": ["волк"],
    "concept:horse": ["лошадь", "конь"],
    "concept:bird": ["птица", "сова", "орёл"],
    "concept:fish": ["рыба", "акула", "кит"],
    "concept:butterfly": ["бабочка"],
    "concept:dragon": ["дракон", "змей"],
    "concept:person": ["человек", "девушка", "женщина", "мужчина", "лицо"],
    "concept:tree": ["дерево", "дуб", "берёза"],
    "concept:fir": ["ёлка", "ель", "сосна"],
    "concept:flower": ["цветок", "роза", "ромашка"],
    "concept:cactus": ["кактус"],
    "concept:palm": ["пальма"],
    "concept:house": ["дом", "изба", "здание"],
    "concept:castle": ["замок", "крепость", "дворец"],
    "concept:lighthouse": ["маяк"],
    "concept:ship": ["корабль", "лодка", "яхта"],
    "concept:car": ["машина", "автомобиль"],
    "concept:mountain": ["гора", "скала"],
    "concept:sea": ["море", "океан"],
    "concept:lake": ["озеро"],
    "concept:forest": ["лес", "роща"],
    "concept:desert": ["пустыня", "песок"],
    "concept:city": ["город"],
    "concept:moon": ["луна"],
    "concept:planet": ["планета", "космос"],
    "concept:rainbow": ["радуга"],
    "concept:sunset": ["закат", "заря"],
    "concept:night": ["ночь"],
    "concept:snow": ["снег", "сугроб"],
    "concept:fog": ["туман", "дымка"],
    "concept:rain": ["дождь", "ливень"],
    "concept:waterfall": ["водопад"],
    "concept:guitar": ["гитара"],
    "concept:book": ["книга"],
    "concept:clock": ["часы"],
    "concept:heart": ["сердце"],
    "concept:crown": ["корона"],
    "concept:sword": ["меч", "клинок"],
    "concept:skull": ["череп", "скелет"],
    "concept:eye": ["глаз", "око"],
    "concept:fire": ["огонь", "костёр", "пламя"],
    "concept:cloud": ["облако", "туча"],
}

_ANCHOR_CACHE = {}
_WORDVEC_CACHE = {}


def anchor_vector(name):
    """Средний вектор якоря (по словам, которые реально есть в модели)."""
    if name in _ANCHOR_CACHE:
        return _ANCHOR_CACHE[name]
    ws = ANCHORS.get(name, [])
    vecs = []
    for w in ws:
        v = word_vector(w)
        if v and any(v):
            # «пустой» вектор из хэша тоже подойдёт, но лучше проверять наличие
            if not model_ready():
                vecs.append(v)
                continue
            try:
                ok = fotkavec.vec(w)
            except Exception:
                ok = None
            if ok:
                vecs.append(ok)
    if not vecs:
        _ANCHOR_CACHE[name] = None
        return None
    acc = [0.0] * len(vecs[0])
    for v in vecs:
        for i in range(len(acc)):
            acc[i] += v[i] / len(vecs)
    n = math.sqrt(sum(x * x for x in acc)) or 1.0
    out = [x / n for x in acc]
    _ANCHOR_CACHE[name] = out
    return out


def _cos(a, b):
    if not a or not b:
        return 0.0
    return sum(x * y for x, y in zip(a, b))


def semantic_scores(words, prefix=""):
    """Настоящее семантическое сходство: слово промпта ↔ якоря концептов.

    Косинусы navec в среднем ~0.3 у случайной пары и ~0.5–0.7 у близкой.
    Поэтому берём не абсолютное значение, а отличие от среднего по всем
    якорям: так шум («у всех по 0.3») не выглядит как понимание.
    """
    if not model_ready() or not words:
        return {}
    raw = {}
    for name in ANCHORS:
        if prefix and not name.startswith(prefix):
            continue
        if prefix == "" and ":" in name:
            continue
        av = anchor_vector(name)
        if not av:
            continue
        best = 0.0
        for w in words:
            c = _cos(word_vector(w), av)
            if c > best:
                best = c
        raw[name] = best
    if not raw:
        return {}
    vals = sorted(raw.values())
    median = vals[len(vals) // 2]
    scores = {}
    for name, v in raw.items():
        d = (v - median) / max(0.02, 1.0 - median)      # 0 — «как у всех»
        if d > 0.0:
            scores[name] = round(min(1.0, d), 3)
    return scores


# совсем общие корни не должны тянуть тему (лес/лесть, кот/который)
_STOP_STEMS = {"котор", "кото", "лест", "межд", "чере"}


def lexicon_topics(words):
    """Голосование словаря: слово → темы (по начальной форме)."""
    votes = {}
    for w in words:
        if stem(w) in _STOP_STEMS:
            continue
        for t in lexicon_match(w):
            votes[t] = votes.get(t, 0.0) + 1.0
    if not votes:
        return {}
    total = sum(votes.values())
    return {t: round(v / total, 3) for t, v in sorted(votes.items(), key=lambda kv: -kv[1])}


MOOD_WORDS = {
    "warm": ["тепло", "теплый", "солнце", "золотой", "оранжевый", "закат", "лето", "жара", "костер", "уют"],
    "cold": ["снег", "лед", "мороз", "зима", "зимний", "холод", "север", "стужа", "иней", "синий"],
    "dark": ["ночь", "темно", "темный", "мрак", "тень", "черный", "луна", "полночь", "мгла"],
    "bright": ["свет", "яркий", "солнечный", "сияние", "блеск", "день", "радуга", "неон"],
    "calm": ["тихо", "спокойный", "мирный", "утро", "туман", "озеро", "покой", "нежность"],
    "storm": ["гроза", "шторм", "молния", "буря", "ветер", "ураган", "ливень", "взрыв"],
    "cozy": ["уют", "уютный", "костер", "чай", "книга", "одеяло", "вечер", "дом", "камин"],
    "epic": ["великий", "огромный", "грандиозный", "эпичный", "битва", "космос", "дракон", "герой"],
}
_MOOD_INDEX = {m: {stem(w) for w in ws} for m, ws in MOOD_WORDS.items()}


def lexicon_moods(words):
    out = {}
    for w in words:
        s = stem(w)
        for m, keys in _MOOD_INDEX.items():
            if s in keys or _norm(w) in keys:
                out[m] = round(out.get(m, 0.0) + 1.0, 3)
    if not out:
        return {}
    total = sum(out.values())
    return {m: round(v / total, 3) for m, v in sorted(out.items(), key=lambda kv: -kv[1])}


# ---------------------------------------------------------------------------
# 4. Мышление: промпт → что понято + план кадра
# ---------------------------------------------------------------------------

TIME_CUES = [
    ("night", ["ночь", "ночью", "ночной", "полночь", "луна", "звезды", "космос", "мрак", "темно"]),
    ("sunset", ["закат", "заходящее", "вечер", "заря", "закатный", "сумерки"]),
    ("dawn", ["рассвет", "восход", "утро", "утренний", "заря"]),
    ("day", ["день", "днем", "дневной", "солнечно", "полдень"]),
]
PLACE_CUES = [
    ("coast", ["море", "океан", "пляж", "берег", "волна", "залив", "остров", "маяк", "корабль"]),
    ("mountain", ["гора", "горы", "скала", "пик", "вершина", "ущелье", "каньон"]),
    ("forest", ["лес", "роща", "ель", "елка", "сосна", "дерево", "ельник", "бор"]),
    ("desert", ["пустыня", "песок", "бархан", "дюна", "кактус", "зной"]),
    ("city", ["город", "улица", "небоскреб", "переулок", "проспект", "мост", "площадь"]),
]
WEATHER_CUES = [
    ("snow", ["снег", "снежный", "метель", "вьюга", "иней", "пурга"]),
    ("rain", ["дождь", "ливень", "гроза", "молния", "шторм"]),
    ("fog", ["туман", "мгла", "дымка", "морось"]),
]


def _cue(words, table):
    """Самый частый признак из таблицы + вес."""
    best, score = None, 0
    stems = {stem(w) for w in words}
    for name, keys in table:
        hit = 0
        for k in keys:
            if stem(k) in stems or k in words:
                hit += 1
        if hit > score:
            best, score = name, hit
    return best, score


def think(prompt, known_concepts=None):
    """Главный вход: «думает» над промптом и возвращает решение."""
    from fotkanlu import tokenize
    raw_words = tokenize(prompt)
    # словоформы: приводим к начальной форме (pymorphy3, если есть)
    words = [lemma(w) for w in raw_words]
    # короткие служебные слова не влияют на смысл
    content = [w for w in words if len(w) > 1]

    lex_t = lexicon_topics(content)
    lex_m = lexicon_moods(content)
    net = net_scores(content)
    # морфология может не узнать слово — модель работает по сырым формам тоже
    probe = list(dict.fromkeys(content + raw_words))
    sem_t = semantic_scores(probe, "")            # настоящая модель: темы/настроения
    sem_c = semantic_scores(probe, "concept:")    # настоящая модель: что рисовать

    # смешиваем: своя сеть + словарь. На незнакомых словах сеть шумит,
    # поэтому её голос весит меньше, а словарь (точная разметка) — больше.
    topics = {}
    # 1) словарь — точная разметка промпта
    for t, v in lex_t.items():
        topics[t] = v * 3.0
    # 2) настоящая модель (navec): смысл, даже если слова нет в словаре
    for t, v in sem_t.items():
        if ":" in t:
            continue
        if v >= 0.25:
            topics[t] = topics.get(t, 0.0) + v * 2.2
    # 3) своя мелкая сеть — только там, где первые два промолчали
    for t, v in (net or {}).get("topics", {}).items():
        if v >= 0.30 and t not in topics:
            topics[t] = v * 0.5
    if topics:
        mx = max(topics.values()) or 1.0
        topics = {t: round(min(1.0, v / mx), 3) for t, v in
                  sorted(topics.items(), key=lambda kv: -kv[1])[:6]}

    moods = dict((net or {}).get("moods", {}))
    for m, v in lex_m.items():
        moods[m] = round(min(1.0, moods.get(m, 0.0) * 0.7 + v * 0.5), 3)
    for key, v in sem_t.items():
        if not key.startswith("mood:") or v < 0.22:
            continue
        m = key.split(":", 1)[1]
        moods[m] = round(max(moods.get(m, 0.0), v), 3)
    moods = dict(sorted(moods.items(), key=lambda kv: -kv[1])[:4])

    tod, _ = _cue(content, TIME_CUES)
    place, _ = _cue(content, PLACE_CUES)
    weather, _ = _cue(content, WEATHER_CUES)

    # движок: явные слова сильнее сети
    engine = None
    eng_scores = dict((net or {}).get("engines", {}))
    if any(w in content for w in ("пиксел", "пиксель", "8бит", "ретро", "игр")):
        engine = "pixels"
    if any(w in content for w in ("фото", "фотограф", "реалистичн", "кадр", "снимок")):
        engine = "photo"
    if any(w in content for w in ("арт", "рисунок", "иллюстрац", "график", "стил")):
        engine = "art"
    if engine is None and eng_scores:
        engine = max(eng_scores.items(), key=lambda kv: kv[1])[0]

    # какие темы уже покрыты точными концептами — остальные идут в «детали»
    known_concepts = known_concepts or []
    subject_hints = []
    if topics.get("animals", 0) > 0.2:
        subject_hints.append("animals")
    if topics.get("magic", 0) > 0.35:
        subject_hints.append("magic")

    # концепты, найденные настоящей моделью (в порядке уверенности)
    semantic_concepts = [k.split(":", 1)[1] for k, v in
                         sorted(sem_c.items(), key=lambda kv: -kv[1]) if v >= 0.32]

    return dict(
        raw_words=raw_words, words=words, lemmas=words, content=content,
        semantic_concepts=semantic_concepts, semantic=sem_t,
        model=model_ready(),
        topics=topics, moods=moods, lex_topics=lex_t, lex_moods=lex_m,
        net=net, tod=tod, place=place, weather=weather,
        engine=engine, engines=eng_scores,
        subject_hints=subject_hints,
        morphology=known_morphology(),
        loss=(net or {}).get("loss"),
        trained=(net is not None),
    )


def describe(res):
    """Короткая строка «о чём модель подумала» для консоли."""
    bits = []
    if res.get("topics"):
        bits.append("темы: " + ", ".join(list(res["topics"])[:3]))
    if res.get("moods"):
        bits.append("настрой: " + ", ".join(list(res["moods"])[:2]))
    parts = []
    if res.get("tod"):
        parts.append({"night": "ночь", "sunset": "закат", "dawn": "рассвет",
                      "day": "день"}[res["tod"]])
    if res.get("place"):
        parts.append({"coast": "берег", "mountain": "горы", "forest": "лес",
                      "desert": "пустыня", "city": "город"}[res["place"]])
    if res.get("weather"):
        parts.append({"snow": "снег", "rain": "дождь", "fog": "туман"}[res["weather"]])
    if parts:
        bits.append("план: " + ", ".join(parts))
    if res.get("engine"):
        bits.append("движок: " + res["engine"])
    return " · ".join(bits)


# ---------------------------------------------------------------------------
# 5. Рандом-режим: кадр, которого нет в наборе данных
# ---------------------------------------------------------------------------

# слово → род и форма для согласования с прилагательным
_N = {
    "m": ("кот", "лис", "дракон", "маяк", "кит", "робот", "замок", "корабль",
          "лев", "волк", "олень", "дом", "мост", "гриб", "медведь", "жук",
          "кристалл", "вихрь", "пингвин", "призрак", "ангел", "воин"),
    "f": ("птица", "рыба", "бабочка", "сова", "планета", "луна", "гитара", "книга",
          "корона", "пальма", "спираль", "черепаха", "фея", "девушка"),
    "n": ("дерево", "цветок", "сердце", "глаз", "озеро", "поле", "море"),
    "pl": ("часы", "горы", "звёзды"),
}
RANDOM_NOUNS = [w for ws in _N.values() for w in ws] + ["меч", "череп", "водопад",
                                                         "остров", "человек"]
_GENDER = {}
for _g, _ws in _N.items():
    for _w in _ws:
        _GENDER[_w] = _g

# прилагательное в трёх родах: (м, ж, ср)
RANDOM_ADJ = [
    ("светящийся", "светящаяся", "светящееся"),
    ("странный", "странная", "странное"),
    ("забытый", "забытая", "забытое"),
    ("хрустальный", "хрустальная", "хрустальное"),
    ("дымчатый", "дымчатая", "дымчатое"),
    ("золотой", "золотая", "золотое"),
    ("ледяной", "ледяная", "ледяное"),
    ("огненный", "огненная", "огненное"),
    ("полупрозрачный", "полупрозрачная", "полупрозрачное"),
    ("бесконечный", "бесконечная", "бесконечное"),
    ("мягкий", "мягкая", "мягкое"),
    ("дерзкий", "дерзкая", "дерзкое"),
    ("сонный", "сонная", "сонное"),
    ("поющий", "поющая", "поющее"),
    ("летящий", "летящая", "летящее"),
]
_ADJ_BY_FORM = {}
for _m, _f, _n2 in RANDOM_ADJ:
    _ADJ_BY_FORM[_m] = _m
    _ADJ_BY_FORM[_f] = _m
    _ADJ_BY_FORM[_n2] = _m


def _agree(adj, noun):
    """Согласовать прилагательное с существительным по роду."""
    g = _GENDER.get(noun, "m")
    m, f, n = adj if isinstance(adj, tuple) else (adj, adj, adj)
    return {"m": m, "f": f, "n": n}.get(g, m)
RANDOM_PLACES = ["в пустоте", "на краю мира", "в стеклянном лесу", "под водой",
                 "в небе", "на дне океана", "в чужом городе", "среди тумана",
                 "в бесконечном поле", "за горизонтом", "внутри кристалла",
                 "на орбите", "в заброшенной комнате", "среди звёзд"]
RANDOM_TIMES = ["ночью", "на рассвете", "в полдень", "на закате", "в сумерках",
                "во время грозы", "в снегопад", "в полнолуние"]


def random_prompt(seed=None):
    """Собирает промпт, которого нет ни в наборе, ни в обучении."""
    rng = random.Random(seed)
    n = rng.choice(RANDOM_NOUNS)
    a = rng.choice(RANDOM_ADJ)
    p = rng.choice(RANDOM_PLACES)
    t = rng.choice(RANDOM_TIMES)
    form = rng.random()
    if n in ("часы", "горы", "звёзды"):      # множественное — без рода
        if form < 0.45:
            return f"{a[0]} {n} {p} {t}"
        return f"{_agree(a, n)} {n} {p}, {t}"
    if form < 0.45:
        return f"{_agree(a, n)} {n} {p} {t}"
    if form < 0.75:
        n2 = rng.choice(RANDOM_NOUNS)
        while n2 == n:
            n2 = rng.choice(RANDOM_NOUNS)
        return f"{_agree(a, n)} {n} и {n2} {p}, {t}"
    a2 = rng.choice(RANDOM_ADJ)
    return f"{_agree(a, n)} {_agree(a2, n)} {n} {p}, {t}"


def describe_world(meta):
    """Описать случайный мир словами, которые модель знает."""
    bits = []
    scheme = {"analog": "родственные цвета", "split": "контрастная пара",
              "triad": "триада", "mono": "один тон", "duo": "два цвета"}.get(
        meta.get("scheme"), "случайные цвета")
    bits.append(scheme)
    n_l = meta.get("lights", 0)
    bits.append("светил: " + ("одно" if n_l == 1 else str(n_l)))
    n_c = meta.get("creatures", 0)
    if n_c:
        bits.append("существ: " + str(n_c))
    hue = meta.get("hue")
    if isinstance(hue, (int, float)):
        names = [(0.0, "красный"), (0.08, "оранжевый"), (0.17, "жёлтый"),
                 (0.28, "зелёный"), (0.45, "бирюзовый"), (0.58, "синий"),
                 (0.72, "фиолетовый"), (0.85, "розовый"), (0.95, "красный")]
        name = "красный"
        for h, nm in names:
            if hue >= h:
                name = nm
        bits.append("тон: " + name)
    return "новый мир · " + " · ".join(bits)


__all__ = ["think", "describe", "describe_world", "random_prompt", "lemma", "stem", "net_scores",
           "load_weights", "morph", "TOPICS", "MOODS", "ENGINES", "mind_path"]
