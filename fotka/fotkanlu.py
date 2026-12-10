"""Фотка AI — понимание любого слова.

Раньше понимались только слова из готового списка. Теперь каждое слово
превращается в вектор из своих букв и морфем:

  * буквенные триграммы (subword-эмбеддинги, как BPE в больших моделях);
  * суффиксы/приставки русского языка — «котик», «кошечка», «лисичка»;
  * транслитерация латиницы в кириллицу — «kot», «lisichka»;
  * тематические кластеры: зверь, птица, вода, небо, огонь, лес, город, зима…

Вектор слова сравнивается с векторами 600+ опорных понятий, и модель
получает набор понятий с весами — даже если точного слова в словаре нет.
Плюс «настроение» промпта: тёплый/холодный, светлый/тёмный, спокойный/резкий.

Чистый Python, без интернета и ключей.
"""

import math
import re

# ---------------------------------------------------------------------------
# Алфавит и фонетика
# ---------------------------------------------------------------------------

RU_ALPHABET = "абвгдежзийклмнопрстуфхцчшщъыьэюя"
LAT2RU = {
    "a": "а", "b": "б", "c": "к", "d": "д", "e": "е", "f": "ф", "g": "г",
    "h": "х", "i": "и", "j": "дж", "k": "к", "l": "л", "m": "м", "n": "н",
    "o": "о", "p": "п", "q": "к", "r": "р", "s": "с", "t": "т", "u": "у",
    "v": "в", "w": "в", "x": "кс", "y": "и", "z": "з",
}

# мягкие согласные и «звонкие/глухие» — для похожести слов
VOICED = set("бвгджзлмнрй")
HISS = set("шщчцжсз")

CONSONANTS = set("бвгджзйклмнпрстфхцчшщ")
VOWELS = set("аеёиоуыэюя")

# ---------------------------------------------------------------------------
# Морфология: отрезаем окончания, чтобы «кошке» и «кошка» стали одним словом
# ---------------------------------------------------------------------------

RU_SUFFIXES = sorted([
    "иями", "ями", "ами", "ыми", "ими", "ого", "его", "ому", "ему",
    "ией", "иям", "иях", "ов", "ев", "ёв", "ий", "ый", "ой", "ая", "яя",
    "ое", "ее", "ые", "ие", "ых", "их", "ым", "им", "ом", "ем", "ах", "ях",
    "ами", "ию", "ья", "ье", "ьи", "ов", "ам", "ям", "ю", "я", "ы", "и",
    "а", "о", "е", "у", "ь", "й",
], key=len, reverse=True)

# уменьшительно-ласкательные и «детёныши»
DIMINUTIVES = ["ик", "чик", "ёк", "ек", "к", "очк", "ечк", "оньк", "еньк",
               "ышк", "ишк", "ушк", "юшк", "ёныш", "еныш", "онок", "ёнок"]


def base_form(word):
    """Грубая основа слова: «кошечке» → «кошк», «лисичка» → «лис»."""
    w = word.lower().replace("ё", "е")
    for suf in RU_SUFFIXES:
        if len(w) - len(suf) >= 4 and w.endswith(suf):
            w = w[:len(w) - len(suf)]
            break
    for suf in DIMINUTIVES:
        if len(w) - len(suf) >= 4 and w.endswith(suf):
            w = w[:len(w) - len(suf)]
            break
    return w


def translit(word):
    """Латинское слово → кириллическая форма (kot → кот, lisa → лиса)."""
    out = []
    i = 0
    w = word.lower()
    while i < len(w):
        two = w[i:i + 2]
        if two in ("sh", "ch", "zh", "th", "ph", "kh"):
            out.append({"sh": "ш", "ch": "ч", "zh": "ж", "th": "т",
                        "ph": "ф", "kh": "х"}[two])
            i += 2
            continue
        out.append(LAT2RU.get(w[i], w[i]))
        i += 1
    return "".join(out)


# ---------------------------------------------------------------------------
# Вектор слова: буквенные триграммы + грубая «фонетика»
# ---------------------------------------------------------------------------


# классы звуков для «скелета» слова (как Soundex, но для русского)
SOUND_CLASS = {}
for _c in "бп":
    SOUND_CLASS[_c] = "P"
for _c in "вф":
    SOUND_CLASS[_c] = "F"
for _c in "гкх":
    SOUND_CLASS[_c] = "K"
for _c in "дт":
    SOUND_CLASS[_c] = "T"
for _c in "зсц":
    SOUND_CLASS[_c] = "S"
for _c in "жшчщ":
    SOUND_CLASS[_c] = "H"
for _c in "л":
    SOUND_CLASS[_c] = "L"
for _c in "м":
    SOUND_CLASS[_c] = "M"
for _c in "н":
    SOUND_CLASS[_c] = "N"
for _c in "р":
    SOUND_CLASS[_c] = "R"
for _c in "й":
    SOUND_CLASS[_c] = "J"
for _c in "аеёиоуыэюя":
    SOUND_CLASS[_c] = "V"


def sound_skeleton(w):
    """Скелет звучания: «кошечка» → KVHK, «котик» → KTVK, «кот» → KT."""
    w = w.lower().replace("ё", "е")
    out = []
    for ch in w:
        cl = SOUND_CLASS.get(ch)
        if not cl:
            continue
        if out and out[-1] == cl:
            continue
        out.append(cl)
    return "".join(out)


def skeleton_keys(w):
    """Ключи скелета: с начала и с конца (для приставок и суффиксов)."""
    sk = sound_skeleton(w)
    keys = ["s:" + sk]
    if len(sk) >= 3:
        keys.append("s:" + sk[:3])      # начало слова важнее
        keys.append("e:" + sk[-3:])     # и конец тоже
    if len(sk) >= 4:
        keys.append("m:" + sk[:2] + sk[-2:])
    return sk, keys


def _grams(w):
    g = {}
    padded = "^" + w + "$"
    for n in (2, 3, 4):
        for i in range(len(padded) - n + 1):
            key = padded[i:i + n]
            g[key] = g.get(key, 0.0) + 1.0
    return g


def _phon(w):
    """Грубый фонетический код: согласные + классы гласных."""
    out = []
    prev_v = False
    for ch in w:
        if ch in VOWELS:
            if not prev_v:
                out.append("V")
            prev_v = True
        elif ch in CONSONANTS:
            out.append(ch)
            prev_v = False
    return "".join(out)[:10]


def word_vector(word):
    """Разреженный вектор слова: триграммы + фонетика + длина."""
    w = word.lower().replace("ё", "е")
    w = re.sub(r"[^a-zа-я0-9]", "", w)
    if not w:
        return {}
    cands = [w]
    if re.search(r"[a-z]", w) and not re.search(r"[а-я]", w):
        cands.append(translit(w))
    bf = base_form(w)
    vec = {}
    for c in cands:
        for k, v in _grams(c).items():
            vec["g:" + k] = vec.get("g:" + k, 0.0) + v
        ph = _phon(c)
        for i in range(max(1, len(ph) - 1)):
            key = "p:" + ph[i:i + 2]
            vec[key] = vec.get(key, 0.0) + 1.0
    for k, v in _grams(bf).items():
        vec["b:" + k] = vec.get("b:" + k, 0.0) + v
    sk, keys = skeleton_keys(bf)
    for k in keys:
        vec[k] = vec.get(k, 0.0) + 1.6
    vec["len"] = min(1.0, len(w) / 12.0)
    return vec


def _cosine(a, b):
    if not a or not b:
        return 0.0
    dot = 0.0
    for k, v in a.items():
        w = b.get(k)
        if w:
            dot += v * w
    if dot <= 0.0:
        return 0.0
    na = math.sqrt(sum(v * v for v in a.values()))
    nb = math.sqrt(sum(v * v for v in b.values()))
    return dot / (na * nb + 1e-9)


# ---------------------------------------------------------------------------
# Тематические кластеры: помогают «понять» слово по смыслу букв
# ---------------------------------------------------------------------------

CLUSTERS = {
    "animal": dict(
        seeds=["кот", "кошка", "собака", "пес", "волк", "лиса", "зверь", "животное",
               "бегемот", "гиппопотам", "капибара", "носорог", "жираф", "слон", "обезьяна",
               "кенгуру", "верблюд", "антилопа", "газель", "панда", "коала", "лемур",
               "лошадь", "лев", "тигр", "медведь", "кролик", "заяц", "мышь", "олень",
               "котенок", "щенок", "лисенок", "ежик", "еж", "зубр", "бизон", "буйвол",
               "лось", "кабан", "бобр", "барсук", "хорек", "сурок", "нутрия", "лама",
               "cat", "dog", "wolf", "fox", "animal", "beast", "boar", "moose"],
        motif=("quadruped", 0.85)),
    "bird": dict(
        seeds=["птица", "сова", "ворон", "орел", "голубь", "воробей", "синица",
               "птичка", "bird", "owl", "crow", "eagle"],
        motif=("bird", 0.8)),
    "fish": dict(
        seeds=["рыба", "рыбка", "акула", "кит", "дельфин", "осетр", "fish", "shark", "whale"],
        motif=("fish", 0.75)),
    "insect": dict(
        seeds=["бабочка", "мотылек", "жук", "пчела", "стрекоза", "butterfly", "bee"],
        motif=("butterfly", 0.6)),
    "water": dict(
        seeds=["море", "океан", "озеро", "река", "вода", "волна", "берег", "пляж",
               "залив", "пруд", "ручей", "sea", "ocean", "lake", "river", "water"],
        motif=("sea", 0.7)),
    "mountain": dict(
        seeds=["гора", "горы", "хребет", "вершина", "пик", "скала", "ущелье",
               "mountain", "rock", "cliff"],
        motif=("mountain", 0.8)),
    "forest": dict(
        seeds=["лес", "тайга", "роща", "дерево", "ель", "сосна", "дуб", "береза",
               "forest", "tree", "wood"],
        motif=("forest", 0.7)),
    "sky": dict(
        seeds=["небо", "облако", "туча", "закат", "рассвет", "звезды", "космос",
               "луна", "солнце", "sky", "cloud", "sunset", "moon", "star"],
        motif=("sky", 0.6)),
    "fire": dict(
        seeds=["огонь", "пламя", "костер", "пожар", "лава", "искра", "fire", "flame"],
        motif=("fire", 0.6)),
    "snow": dict(
        seeds=["снег", "зима", "мороз", "лед", "вьюга", "метель", "иней",
               "snow", "winter", "frost", "ice"],
        motif=("snow", 0.6)),
    "city": dict(
        seeds=["город", "улица", "дом", "здание", "небоскреб", "мост", "city",
               "street", "building", "house"],
        motif=("city", 0.65)),
    "flower": dict(
        seeds=["цветок", "роза", "ромашка", "тюльпан", "пион", "лилия", "flower",
               "rose", "tulip"],
        motif=("flower", 0.7)),
    "person": dict(
        seeds=["человек", "девушка", "парень", "женщина", "мужчина", "лицо",
               "портрет", "ребенок", "person", "girl", "boy", "portrait"],
        motif=("bust", 0.7)),
    "mythic": dict(
        seeds=["дракон", "единорог", "феникс", "грифон", "тролль", "эльф", "русалка",
               "dragon", "unicorn", "phoenix", "griffin"],
        motif=("dragon", 0.7)),
    "field": dict(
        seeds=["поле", "луг", "трава", "трава", "газон", "пашня", "нива", "поляна",
               "степь", "равнина", "лужайка", "field", "meadow", "grass", "lawn"],
        motif=("meadow", 0.55)),
    "house": dict(
        seeds=["дом", "изба", "избушка", "терем", "хата", "хижина", "коттедж", "особняк", "дача", "house", "home", "cottage"],
        motif=("house", 0.75)),
    "vehicle": dict(
        seeds=["машина", "автомобиль", "корабль", "лодка", "самолет", "поезд",
               "car", "ship", "boat", "plane"],
        motif=("ship", 0.6)),
}

# опорные векторы кластеров считаем один раз
_CLUSTER_VECS = {}


def cluster_vectors():
    if not _CLUSTER_VECS:
        for name, c in CLUSTERS.items():
            for s in c["seeds"]:
                v = word_vector(s)
                for k, val in v.items():
                    key = (name, k)
                    _CLUSTER_VECS[key] = _CLUSTER_VECS.get(key, 0.0) + val
    return _CLUSTER_VECS


def _cluster_vector():
    """Усреднённый (||=1) вектор каждого кластера."""
    cv = cluster_vectors()
    out = {}
    for name in CLUSTERS:
        sub = {k[1]: v for k, v in cv.items() if k[0] == name}
        n = math.sqrt(sum(v * v for v in sub.values())) + 1e-9
        out[name] = {k: v / n for k, v in sub.items()}
    return out


_CV_NORM = {}


def _sound_hint(w, name):
    """Насколько основа слова «звучит как» слово из кластера. 0..1"""
    bf = base_form(w)
    sk = sound_skeleton(bf)
    best = 0.0
    hit_from = None
    for seed in CLUSTERS[name]["seeds"]:
        sb = base_form(seed)
        cand = 0.0
        if len(bf) >= 4 and len(sb) >= 4:
            n = 0
            while n < min(len(bf), len(sb)) and bf[n] == sb[n]:
                n += 1
            if n >= 4:
                cand = min(1.0, 0.58 + n * 0.10)
        ssk = sound_skeleton(sb)
        if sk and ssk and len(sk) >= 3:
            if sk == ssk:
                cand = max(cand, 0.86)
            elif len(ssk) >= 4 and len(sk) >= 4 and (
                    ssk.startswith(sk[:4]) or sk.startswith(ssk[:4])):
                # начало слова совпало — сильный сигнал
                cand = max(cand, 0.78)
            elif len(sk) >= 4 and len(ssk) >= 4 and sk[:2] == ssk[:2] and sk[-2:] == ssk[-2:]:
                cand = max(cand, 0.50)
        if cand > best:
            best = cand
            hit_from = seed
    return best, hit_from


MORPHEMES = [
    ("-завр", "mythic"), ("-заврик", "mythic"), ("динозавр", "mythic"),
    ("-бот", "mythic"), ("робот", "mythic"), ("киборг", "mythic"),
    ("-хвост", "animal"), ("-лап", "animal"), ("-кот", "animal"), ("-пёс", "animal"),
    ("-дракон", "mythic"), ("-единорог", "mythic"), ("-гном", "person"),
    ("-фея", "mythic"), ("-ведьм", "person"), ("-рыцар", "person"),
    ("-град", "city"), ("-город", "city"), ("-дом", "house"),
    ("-цвет", "flower"), ("-дерев", "forest"), ("-лес", "forest"),
    ("-звезд", "sky"), ("-звёзд", "sky"), ("-лун", "sky"), ("-солн", "sky"),
    ("хомяк", "animal"), ("хомяч", "animal"), ("пушист", "animal"), ("мохнат", "animal"),
    ("еж", "animal"), ("ежик", "animal"), ("ежат", "animal"),
]


def _morpheme_hint(word):
    """Знакомая часть внутри незнакомого слова («динозаврик» → дракон)."""
    bf = base_form(word).replace("ё", "е")
    raw = word.lower().replace("ё", "е")
    for suf, cluster in MORPHEMES:
        key = suf.lstrip("-")
        if key and (key in bf or key in raw):
            return cluster, 0.62, key
    return None, 0.0, None


def cluster_scores(word):
    """Насколько слово похоже на каждый тематический кластер (0..1)."""
    if not _CV_NORM:
        _CV_NORM.update(_cluster_vector())
    wv = word_vector(word)
    if not wv:
        return {}
    n = math.sqrt(sum(v * v for v in wv.values())) + 1e-9
    wv = {k: v / n for k, v in wv.items()}
    scores = {}
    for name, cv in _CV_NORM.items():
        cos = 0.0
        for k, v in wv.items():
            cvv = cv.get(k)
            if cvv:
                cos += v * cvv
        scores[name] = min(1.0, cos * 1.15)
    return scores


def best_cluster(word):
    """Один самый вероятный кластер + уверенность (после отбора победителя).

    Возвращает (cluster_name | None, confidence 0..1, откуда подсказка).
    """
    if not _CV_NORM:
        _CV_NORM.update(_cluster_vector())
    base = cluster_scores(word)
    hints = {}
    for name in CLUSTERS:
        h, src = _sound_hint(word, name)
        if h > 0.30:
            hints[name] = (h, src)
    cand = dict(base)
    for name, (h, src) in hints.items():
        cand[name] = max(cand.get(name, 0.0), h)
    # морфемы: знакомый корень/суффикс внутри незнакомого слова
    mname, mconf, msrc = _morpheme_hint(word)
    if mname:
        cand[mname] = max(cand.get(mname, 0.0), mconf)
        hints.setdefault(mname, (mconf, msrc))
    # сильная звуковая подсказка (общий корень слова) перебивает слабые догадки
    if mname:
        # знакомый корень внутри слова — самый точный сигнал для незнакомщины
        return mname, min(0.92, mconf + 0.15), msrc
    strong = [(n, h, src) for n, (h, src) in hints.items() if h >= 0.70]
    if strong:
        n0, h0, s0 = max(strong, key=lambda t: t[1])
        others = max([v for k, v in cand.items() if k != n0] or [0.0])
        if h0 >= others - 0.05 or h0 - others >= 0.10:
            return n0, min(0.95, h0), s0
    if not cand:
        return None, 0.0, None
    ranked = sorted(cand.items(), key=lambda kv: -kv[1])
    top, second = ranked[0], (ranked[1] if len(ranked) > 1 else (None, 0.0))
    name, score = top[0], top[1]
    # победитель должен быть заметно лучше второго
    margin = score - second[1]
    if score < 0.40 or margin < 0.12:
        # ничья: если есть точная звуковая подсказка — верим ей
        if name in hints and hints[name][0] >= 0.55:
            return name, hints[name][0], hints[name][1]
        return None, 0.0, None
    src = hints[name][1] if name in hints else None
    return name, score, src


# ---------------------------------------------------------------------------
# Настроение промпта
# ---------------------------------------------------------------------------

MOOD_WORDS = {
    "warm": ["тепло", "теплый", "жарко", "лето", "юг", "солнечно", "уютно",
             "warm", "hot", "summer", "cozy"],
    "cold": ["холод", "холодный", "зима", "мороз", "лед", "снег", "север",
             "cold", "winter", "frost", "ice", "snow"],
    "bright": ["светло", "яркий", "солнце", "день", "сияет", "белый",
               "bright", "sunny", "day", "light"],
    "dark": ["темно", "темный", "ночь", "мрак", "тень", "сумрак",
             "dark", "night", "shadow", "grim"],
    "calm": ["тихо", "спокойно", "мирно", "покой", "тишина", "мягко",
             "calm", "quiet", "peace", "soft"],
    "sharp": ["резкий", "ярко", "контраст", "дерзко", "агрессивно", "мощно",
              "sharp", "contrast", "bold", "loud"],
    "vintage": ["старый", "винтаж", "ретро", "пленка", "старина",
                "vintage", "retro", "old", "film"],
    "magic": ["магия", "волшебство", "сказка", "чудо", "мистика", "фэнтези",
              "magic", "fairy", "mystic", "fantasy"],
}

_MOOD_VECS = {}


def mood_scores(words):
    """Настроение по всем словам промпта: {warm: 0.7, dark: 0.4, ...}."""
    if not _MOOD_VECS:
        for name, ws in MOOD_WORDS.items():
            for w in ws:
                v = word_vector(w)
                for k, val in v.items():
                    key = (name, k)
                    _MOOD_VECS[key] = _MOOD_VECS.get(key, 0.0) + val
    out = {}
    for name in MOOD_WORDS:
        sub = {k[1]: v for k, v in _MOOD_VECS.items() if k[0] == name}
        best = 0.0
        for w in words:
            s = _cosine(word_vector(w), sub)
            if s > best:
                best = s
        out[name] = max(0.0, (best - 0.2) / 0.5)
    return out


# ---------------------------------------------------------------------------
# Понимание промпта целиком
# ---------------------------------------------------------------------------

STOPWORDS = set("""и в во на с со из от до по за под над при о об у к не ни
a an the of in on at to with and or for from by""".split())

_TOKEN_RE = re.compile(r"[a-zа-яё0-9]+")


def tokenize(text):
    return _TOKEN_RE.findall(text.lower().replace("ё", "е"))


def understand(prompt, known_concepts=None, resolve=None):
    """Главная функция: промпт → что понято.

    Возвращает dict:
      words      — все слова
      known      — найденные точные концепты (['cat', 'mountain'])
      guessed    — угаданные понятия ({'quadruped': 0.55}) для незнакомых слов
      clusters   — веса тематических кластеров
      mood       — настроение промпта (тепло/темно/резко…)
      unknown    — слова, которые так и остались непонятыми
      weight     — насколько «богатый» промпт (сколько понято)
    """
    words = [w for w in tokenize(prompt)]
    content = [w for w in words if w not in STOPWORDS and len(w) > 1]

    known = []
    guessed = {}
    guessed_src = {}
    unknown = []

    for w in content:
        hit = None
        if resolve:
            hit = resolve(w)
        if hit:
            if hit not in known:
                known.append(hit)
            continue
        # незнакомое слово: понимаем по звучанию/смыслу через кластеры
        cname, conf, src = best_cluster(w)
        if cname and conf >= 0.40:
            motif = CLUSTERS[cname]["motif"]
            name = motif[0]
            weight = conf * motif[1]
            key = "cluster:" + cname
            if key not in guessed or weight > guessed[key]:
                guessed[key] = round(weight, 3)
            if src:
                guessed_src[key] = src
        else:
            unknown.append(w)

    clusters = {}
    for w in content:
        for name, s in cluster_scores(w).items():
            if s > 0.16:
                clusters[name] = max(clusters.get(name, 0.0), s)

    mood = mood_scores(content)

    understood = len(known) + sum(1 for v in guessed.values() if v > 0.4)
    weight = min(1.0, understood / max(2.0, len(content) * 0.6))

    return dict(words=words, content=content, known=known, guessed=guessed,
                guessed_src=guessed_src, clusters=clusters, mood=mood,
                unknown=unknown, weight=weight)
