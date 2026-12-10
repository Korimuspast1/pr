"""Фотка AI — сердце утилиты.

Здесь живёт:
  1) словарь концептов (что понимает наш промпт),
  2) банк палитр,
  3) обучаемая модель предпочтений: логистическая регрессия (предсказывает,
     понравится ли тебе картинка) + REINFORCE-обновления для базовых
     параметров стиля и палитр. Обучается ТОЛЬКО на твоих оценках да/нет.
Никаких API-ключей, всё локально, чистый Python stdlib.
"""

import json
import math
import os
import random
import re
import time
import zlib

# ---------------------------------------------------------------------------
# Данные: куда складывать модель и картинки
# ---------------------------------------------------------------------------

DATA_DIR = os.environ.get("FOTKA_HOME") or os.path.join(os.path.expanduser("~"), ".fotka")
IMAGES_DIR = os.path.join(DATA_DIR, "images")
MODEL_PATH = os.path.join(DATA_DIR, "model.json")
HISTORY_PATH = os.path.join(DATA_DIR, "history.jsonl")


def ensure_dirs():
    os.makedirs(IMAGES_DIR, exist_ok=True)


# ---------------------------------------------------------------------------
# Палитры (наш банк цветовых миров)
# ---------------------------------------------------------------------------

PALETTES = {
    "sunset": dict(
        sky=[(0.0, (70, 40, 110)), (0.45, (230, 110, 90)), (1.0, (255, 190, 120))],
        ground=(60, 34, 60), primary=(255, 150, 90), secondary=(120, 70, 140),
        accent=(255, 220, 160), glow=(255, 170, 110), ink=(46, 24, 52), sun=(255, 210, 150),
    ),
    "dawn": dict(
        sky=[(0.0, (110, 130, 190)), (0.5, (250, 190, 190)), (1.0, (255, 235, 205))],
        ground=(90, 96, 130), primary=(255, 180, 170), secondary=(150, 160, 210),
        accent=(255, 245, 225), glow=(255, 215, 200), ink=(52, 50, 76), sun=(255, 235, 200),
    ),
    "day": dict(
        sky=[(0.0, (70, 130, 220)), (0.55, (130, 185, 240)), (1.0, (215, 235, 250))],
        ground=(96, 140, 96), primary=(255, 255, 255), secondary=(110, 170, 230),
        accent=(255, 240, 150), glow=(255, 250, 220), ink=(30, 44, 66), sun=(255, 240, 170),
    ),
    "night": dict(
        sky=[(0.0, (8, 10, 34)), (0.55, (24, 30, 74)), (1.0, (54, 62, 116))],
        ground=(16, 18, 42), primary=(140, 160, 230), secondary=(60, 74, 140),
        accent=(230, 238, 255), glow=(170, 190, 255), ink=(8, 9, 22), sun=(225, 232, 250),
    ),
    "cosmic": dict(
        sky=[(0.0, (16, 8, 44)), (0.5, (70, 24, 110)), (1.0, (20, 60, 130))],
        ground=(22, 14, 50), primary=(190, 120, 255), secondary=(90, 60, 220),
        accent=(120, 240, 255), glow=(210, 160, 255), ink=(14, 10, 34), sun=(250, 240, 255),
    ),
    "neon": dict(
        sky=[(0.0, (6, 4, 18)), (0.6, (18, 8, 40)), (1.0, (8, 16, 34))],
        ground=(10, 8, 24), primary=(255, 45, 149), secondary=(0, 255, 240),
        accent=(180, 255, 60), glow=(255, 80, 190), ink=(6, 6, 16), sun=(255, 120, 220),
    ),
    "forest": dict(
        sky=[(0.0, (34, 60, 60)), (0.5, (86, 130, 96)), (1.0, (190, 220, 160))],
        ground=(30, 66, 42), primary=(120, 200, 120), secondary=(56, 110, 74),
        accent=(255, 236, 150), glow=(210, 255, 190), ink=(18, 38, 28), sun=(255, 244, 190),
    ),
    "sea": dict(
        sky=[(0.0, (30, 90, 150)), (0.5, (80, 160, 210)), (1.0, (200, 235, 240))],
        ground=(22, 90, 130), primary=(90, 220, 220), secondary=(30, 130, 180),
        accent=(255, 255, 235), glow=(170, 245, 255), ink=(14, 44, 64), sun=(255, 250, 220),
    ),
    "arctic": dict(
        sky=[(0.0, (140, 170, 200)), (0.5, (200, 222, 238)), (1.0, (245, 250, 255))],
        ground=(225, 236, 246), primary=(255, 255, 255), secondary=(160, 200, 230),
        accent=(200, 240, 255), glow=(240, 250, 255), ink=(52, 74, 96), sun=(255, 255, 245),
    ),
    "desert": dict(
        sky=[(0.0, (120, 90, 140)), (0.45, (240, 160, 110)), (1.0, (255, 220, 160))],
        ground=(214, 168, 106), primary=(255, 200, 120), secondary=(190, 130, 80),
        accent=(255, 245, 200), glow=(255, 215, 150), ink=(86, 56, 40), sun=(255, 235, 180),
    ),
    "ember": dict(
        sky=[(0.0, (12, 6, 8)), (0.55, (60, 16, 14)), (1.0, (150, 52, 24))],
        ground=(24, 10, 10), primary=(255, 120, 40), secondary=(190, 50, 30),
        accent=(255, 220, 120), glow=(255, 130, 60), ink=(16, 8, 8), sun=(255, 180, 90),
    ),
    "pastel": dict(
        sky=[(0.0, (186, 200, 255)), (0.5, (255, 214, 232)), (1.0, (255, 244, 224))],
        ground=(216, 226, 210), primary=(255, 170, 200), secondary=(174, 200, 255),
        accent=(255, 250, 200), glow=(255, 225, 240), ink=(96, 88, 120), sun=(255, 250, 235),
    ),
    "noir": dict(
        sky=[(0.0, (8, 8, 10)), (0.55, (44, 44, 50)), (1.0, (120, 120, 128))],
        ground=(24, 24, 28), primary=(235, 235, 240), secondary=(120, 120, 130),
        accent=(255, 60, 60), glow=(220, 220, 230), ink=(8, 8, 10), sun=(245, 245, 250),
    ),
    "candy": dict(
        sky=[(0.0, (255, 170, 210)), (0.5, (255, 210, 170)), (1.0, (255, 245, 200))],
        ground=(255, 205, 220), primary=(255, 105, 160), secondary=(255, 170, 90),
        accent=(255, 250, 160), glow=(255, 190, 220), ink=(140, 70, 100), sun=(255, 250, 220),
    ),
    "gothic": dict(
        sky=[(0.0, (6, 6, 10)), (0.5, (34, 22, 34)), (1.0, (86, 50, 60))],
        ground=(16, 12, 18), primary=(200, 40, 60), secondary=(90, 60, 90),
        accent=(220, 200, 210), glow=(200, 80, 100), ink=(8, 6, 10), sun=(230, 210, 220),
    ),
    "spring": dict(
        sky=[(0.0, (120, 190, 230)), (0.5, (190, 230, 220)), (1.0, (240, 250, 210))],
        ground=(120, 180, 110), primary=(255, 190, 210), secondary=(150, 210, 140),
        accent=(255, 240, 130), glow=(240, 255, 210), ink=(46, 74, 52), sun=(255, 248, 200),
    ),
}

PALETTE_NAMES = sorted(PALETTES.keys())

# ---------------------------------------------------------------------------
# Концепты: что понимает промпт и что рисует
# ---------------------------------------------------------------------------
# layer: sky | back | mid | subject | fx | none (только цвет/палитра/стиль)

CONCEPTS = {
    # --- животные ---
    "cat":      dict(ru=["кот", "котик", "кошка", "кошечка", "котя", "котики",
                         "котёнок", "котенок", "котэ"], en=["cat", "kitten", "kitty"], motif="quadruped", pal=["pastel", "night", "sunset", "candy"], layer="subject"),
    "animal":   dict(ru=["зверь", "животное", "существо", "зверек", "зверёк", "звери",
                         "создание", "тварь", "зверушка", "монстр", "чудовище"],
                     en=["animal", "beast", "creature"], motif="quadruped",
                     pal=["forest", "desert", "night"], layer="subject"),
    "dog":      dict(ru=["собака", "пёс", "пес", "щенок", "собачка"], en=["dog", "puppy", "pooch"], motif="quadruped", pal=["day", "desert", "spring"], layer="subject"),
    "wolf":     dict(ru=["волк", "волчица", "волчонок"], en=["wolf"], motif="quadruped", pal=["night", "arctic", "gothic"], layer="subject"),
    "fox":      dict(ru=["лиса", "лисичка", "лисёнок", "лисенок"], en=["fox"], motif="quadruped", pal=["sunset", "forest", "ember"], layer="subject"),
    "lion":     dict(ru=["лев", "львёнок", "львенок"], en=["lion"], motif="quadruped", pal=["desert", "ember", "sunset"], layer="subject"),
    "horse":    dict(ru=["лошадь", "конь", "жеребёнок", "жеребенок"], en=["horse", "pony"], motif="quadruped", pal=["day", "desert", "sunset"], layer="subject"),
    "bird":     dict(ru=["птица", "птичка", "ворон", "сокол", "голубь", "сова"], en=["bird", "crow", "eagle", "dove", "owl"], motif="bird", pal=["day", "sunset", "noir"], layer="subject"),
    "fish":     dict(ru=["рыба", "рыбка", "акула", "кит", "дельфин"], en=["fish", "shark", "whale", "dolphin"], motif="fish", pal=["sea", "cosmic", "arctic"], layer="subject"),
    "butterfly": dict(ru=["бабочка", "мотылёк", "мотылек"], en=["butterfly", "moth"], motif="butterfly", pal=["pastel", "spring", "candy"], layer="subject"),
    "dragon":   dict(ru=["дракон", "драконша", "дракончик"], en=["dragon", "wyvern"], motif="dragon", pal=["gothic", "ember", "cosmic"], layer="subject"),
    # --- люди ---
    "person":   dict(ru=["человек", "девушка", "парень", "портрет", "лицо", "девочка", "мальчик", "женщина", "мужчина", "ребёнок", "ребенок", "призрак", "фантом"], en=["person", "girl", "boy", "portrait", "face", "woman", "man", "people", "ghost"], motif="bust", pal=["noir", "pastel", "sunset"], layer="subject"),
    "eye":      dict(ru=["глаз", "глаза"], en=["eye", "eyes"], motif="eye", pal=["noir", "cosmic", "gothic"], layer="subject"),
    # --- природа ---
    "mountain": dict(ru=["гора", "горы", "вершина", "пик", "сопки"], en=["mountain", "mountains", "peak", "peaks"], motif="mountains", pal=["arctic", "sunset", "cosmic"], layer="back"),
    "sea":      dict(ru=["море", "океан", "пляж", "берег", "прибой", "озеро", "река",
                         "озёра", "озера", "пруд", "залив", "бухта", "вода", "волны"],
                     en=["sea", "ocean", "beach", "shore", "lake", "river", "pond", "bay", "water"],
                     motif="sea", pal=["sea", "sunset", "arctic"], layer="back"),
    "wave":     dict(ru=["волна", "цунами"], en=["wave", "tsunami"], motif="wave", pal=["sea", "neon", "arctic"], layer="mid"),
    "autumn":   dict(ru=["осень", "осенний", "осенняя", "осеннее", "листопад", "золотая осень"],
                     en=["autumn", "fall season", "foliage"], motif="none",
                     pal=["sunset", "ember", "desert"], layer="style_pal"),
    "forest":   dict(ru=["лес", "тайга", "роща", "джунгли"], en=["forest", "woods", "jungle"], motif="forest", pal=["forest", "spring", "gothic"], layer="back"),
    "tree":     dict(ru=["дерево", "дуб", "берёза", "береза", "клен", "деревья",
                         "деревце"], en=["tree", "oak", "birch"], motif="tree", pal=["forest", "sunset", "spring"], layer="mid"),
    "fir":      dict(ru=["ёлка", "елка", "ель", "ёлочка", "елочка", "сосна", "ели", "елки",
                         "ёлки", "хвоя", "пихта", "кедр"], en=["fir", "spruce", "pine", "christmas"],
                     motif="fir", pal=["forest", "night", "arctic"], layer="mid"),
    "flower":   dict(ru=["цветок", "цветы", "роза", "тюльпан", "ромашка", "лилия", "пион"], en=["flower", "flowers", "rose", "tulip", "daisy"], motif="flower", pal=["pastel", "spring", "candy"], layer="mid"),
    "desert":   dict(ru=["пустыня", "пески", "дюны"], en=["desert", "dunes", "sand"], motif="dunes", pal=["desert", "ember", "sunset"], layer="back"),
    "island":   dict(ru=["остров", "тропики", "лагуна"], en=["island", "tropics", "lagoon"], motif="island", pal=["sea", "spring", "day"], layer="mid"),
    "waterfall": dict(ru=["водопад"], en=["waterfall"], motif="waterfall", pal=["forest", "sea", "arctic"], layer="mid"),
    # --- город и постройки ---
    "city":     dict(ru=["город", "небоскрёб", "небоскреб", "улица", "столица", "мегаполис"], en=["city", "town", "street", "skyline", "building"], motif="city", pal=["neon", "noir", "sunset"], layer="back"),
    "house":    dict(ru=["дом", "изба", "коттедж", "хижина", "домик"], en=["house", "cottage", "cabin", "home"], motif="house", pal=["spring", "sunset", "arctic"], layer="mid"),
    "castle":   dict(ru=["замок", "крепость", "дворец", "башня"], en=["castle", "fortress", "palace", "tower"], motif="castle", pal=["gothic", "arctic", "noir"], layer="back"),
    "lighthouse": dict(ru=["маяк"], en=["lighthouse"], motif="lighthouse", pal=["sea", "noir", "sunset"], layer="mid"),
    "ship":     dict(ru=["корабль", "парусник", "лодка", "яхта", "каравелла"], en=["ship", "boat", "sailboat", "yacht"], motif="ship", pal=["sea", "sunset", "noir"], layer="mid"),
    "car":      dict(ru=["машина", "автомобиль", "авто", "мотоцикл"], en=["car", "auto", "motorcycle"], motif="car", pal=["neon", "noir", "ember"], layer="mid"),
    "cactus":   dict(ru=["кактус"], en=["cactus"], motif="cactus", pal=["desert", "day", "pastel"], layer="mid"),
    "palm":     dict(ru=["пальма", "пальмы"], en=["palm", "palms"], motif="palm", pal=["sea", "spring", "sunset"], layer="mid"),
    # --- предметы / символы ---
    "sword":    dict(ru=["меч", "клинок", "сабля"], en=["sword", "blade"], motif="sword", pal=["arctic", "gothic", "noir"], layer="subject"),
    "crown":    dict(ru=["корона", "король", "королева", "трон"], en=["crown", "king", "queen"], motif="crown", pal=["desert", "gothic", "cosmic"], layer="subject"),
    "heart":    dict(ru=["сердце", "любовь", "люблю", "влюблен"], en=["heart", "love"], motif="heart", pal=["candy", "pastel", "ember"], layer="subject"),
    "skull":    dict(ru=["череп", "смерть", "скелет", "кости"], en=["skull", "death", "skeleton"], motif="skull", pal=["gothic", "noir", "ember"], layer="subject"),
    "clock":    dict(ru=["часы", "время", "час", "часов"], en=["clock", "time", "watch"], motif="clock", pal=["noir", "desert", "cosmic"], layer="subject"),
    "book":     dict(ru=["книга", "чтение", "библиотека", "песочница"[:4]], en=["book", "reading", "library"], motif="book", pal=["desert", "forest", "sunset"], layer="subject"),
    "guitar":   dict(ru=["гитара", "музыка", "барабан"], en=["guitar", "music"], motif="guitar", pal=["ember", "noir", "sunset"], layer="subject"),
    # --- небо ---
    "sun":      dict(ru=["солнце", "солнечный", "луч"], en=["sun", "sunny"], motif="sun", pal=["day", "desert", "dawn"], layer="sky"),
    "sunset":   dict(ru=["закат", "рассвет", "сумерки", "золотой час"], en=["sunset", "sunrise", "dusk", "dawn"], motif="sunset", pal=["sunset", "dawn", "ember"], layer="sky"),
    "moon":     dict(ru=["луна", "луны", "полная луна", "полночь"], en=["moon"], motif="moon", pal=["night", "cosmic", "gothic"], layer="sky"),
    "stars":    dict(ru=["звёзды", "звезды", "звезда", "созвездие", "мираж"[:3]], en=["stars", "star", "constellation"], motif="stars", pal=["night", "cosmic", "arctic"], layer="sky"),
    "galaxy":   dict(ru=["космос", "галактика", "вселенная", "туманность", "чёрная дыра", "черная дыра", "орбита"], en=["galaxy", "space", "universe", "nebula", "cosmos"], motif="galaxy", pal=["cosmic", "neon", "night"], layer="sky"),
    "planet":   dict(ru=["планета", "сатурн", "марс"], en=["planet", "saturn", "mars"], motif="planet", pal=["cosmic", "night", "desert"], layer="sky"),
    "rainbow":  dict(ru=["радуга"], en=["rainbow"], motif="rainbow", pal=["spring", "pastel", "candy"], layer="sky"),
    "cloud":    dict(ru=["облако", "облака", "туча", "тучи"], en=["cloud", "clouds"], motif="clouds", pal=["day", "arctic", "sunset"], layer="sky"),
    # --- погода / эффекты ---
    "rain":     dict(ru=["дождь", "ливень", "морось", "дождик"], en=["rain", "drizzle", "shower"], motif="rain", pal=["noir", "arctic", "sea"], layer="fx"),
    "snow":     dict(ru=["снег", "метель", "вьюга", "снежинки", "мороз", "зима", "зимний"], en=["snow", "blizzard", "flurry"], motif="snow", pal=["arctic", "night", "pastel"], layer="fx"),
    "lightning": dict(ru=["молния", "гром", "гроза", "шторм"], en=["lightning", "thunder", "storm"], motif="lightning", pal=["gothic", "neon", "noir"], layer="fx"),
    "fire":     dict(ru=["огонь", "пламя", "костёр", "костер", "жар", "пожар"], en=["fire", "flame", "bonfire"], motif="fire", pal=["ember", "desert", "gothic"], layer="fx"),
    "fog":      dict(ru=["туман", "дымка", "мгла"], en=["fog", "mist", "haze"], motif="fog", pal=["noir", "arctic", "forest"], layer="fx"),
    "sky":      dict(ru=["небо", "небеса", "небосвод", "горизонт", "закатное небо"],
                     en=["sky", "heavens", "horizon"], motif="none",
                     pal=["day", "dawn", "sunset"], layer="sky"),
    "night":    dict(ru=["ночь", "ночью", "темнота", "ночной"], en=["night", "midnight", "dark"], motif=None, pal=["night", "neon", "gothic"], layer="none"),
    "aurora":   dict(ru=["северное сияние", "полярное сияние", "сияние"], en=["aurora", "borealis"], motif="aurora", pal=["cosmic", "arctic", "night"], layer="sky"),
}

# Стили: смещают параметры θ, палитры и добавляют спецэффекты
STYLES = {
    "neon":      dict(ru=["неон", "киберпанк", "синтвейв", "synthwave"], en=["neon", "cyberpunk", "synthwave"], theta=dict(glow=0.35, sat=0.15, contrast=0.1), pal={"neon": 6, "cosmic": 2}, fx=["grid"]),
    "minimal":   dict(ru=["минимализм", "минимал", "простой", "лаконичный"], en=["minimal", "minimalism", "simple"], theta=dict(complexity=-0.45, glow=-0.1), pal={"arctic": 3, "day": 2, "pastel": 2}, fx=[]),
    "retro":     dict(ru=["ретро", "винтаж", "80s", "восьмидесятые"], en=["retro", "vintage", "80s"], theta=dict(sat=0.1, warmth=0.15), pal={"sunset": 3, "candy": 2, "desert": 2}, fx=["scanlines"]),
    "pixel":     dict(ru=["пиксель", "пиксельный", "8-бит", "8бит", "аркада"], en=["pixel", "8bit", "arcade", "voxel"], theta=dict(complexity=-0.2), pal={"neon": 3, "candy": 2, "day": 2}, fx=["pixelate"]),
    "gothic":    dict(ru=["готика", "готический", "мрачный", "тёмный", "темный", "мрак"], en=["gothic", "dark", "grim"], theta=dict(bright=-0.25, glow=0.1, contrast=0.15), pal={"gothic": 6, "noir": 3, "ember": 2}, fx=[]),
    "pastel":    dict(ru=["пастель", "пастельный", "мягкий", "нежный"], en=["pastel", "soft", "gentle"], theta=dict(sat=-0.1, bright=0.1, contrast=-0.1), pal={"pastel": 6, "candy": 4, "spring": 3}, fx=[]),
    "anime":     dict(ru=["аниме", "мультяшный", "cartoon", "дисней"], en=["anime", "cartoon", "toon"], theta=dict(sat=0.2, contrast=0.12, glow=0.1), pal={"candy": 3, "pastel": 3, "neon": 2, "spring": 2}, fx=[]),
    "fantasy":   dict(ru=["фэнтези", "сказка", "сказочный", "магия", "магический"], en=["fantasy", "fairy", "magic", "magical"], theta=dict(glow=0.3, sat=0.15, complexity=0.15), pal={"cosmic": 3, "forest": 3, "sunset": 3, "gothic": 2}, fx=[]),
    "abstract":  dict(ru=["абстракция", "абстрактный", "геометрия"], en=["abstract", "geometry", "geometric"], theta=dict(complexity=0.3, sat=0.15), pal={"neon": 3, "cosmic": 3, "candy": 2, "noir": 2}, fx=[]),
}

THETA_KEYS = ["bright", "sat", "contrast", "complexity", "warmth", "glow"]
PHI_KEYS = ["bright", "sat", "contrast", "warmth", "complexity", "glow", "edge", "huevar"]

# ---------------------------------------------------------------------------
# Токенизация промпта → концепты + стили + неизвестные слова
# ---------------------------------------------------------------------------

_WORD2CONCEPT = {}
_STEM_PRIORITY = {}


_STEM2CONCEPT = {}
for _name, _c in CONCEPTS.items():
    for _w in _c["ru"] + _c["en"]:
        _w = _w.lower().replace("ё", "е").strip()
        _WORD2CONCEPT.setdefault(_w, _name)

_STEM_ORDER = ["fog", "snow", "rain", "forest", "mountain", "sea"]   # частые путаницы первыми
for _name in _STEM_ORDER + [c for c in CONCEPTS if c not in _STEM_ORDER]:
    _c = CONCEPTS[_name]
    for _w in _c["ru"] + _c["en"]:
        _w = _w.lower().replace("ё", "е").strip()
        # русские падежи: «осенний» → «осенн…», «лесу» → «лес…»
        if len(_w) >= 4:
            _STEM2CONCEPT.setdefault(_w[:4], _name)
        if len(_w) >= 5:
            _STEM2CONCEPT.setdefault(_w[:5], _name)
        if len(_w) >= 6:
            _STEM2CONCEPT.setdefault(_w[:6], _name)

# «туманность» — космос, но «туманный/туман» — погода: короткие основы не путаем
for _k in ("туман", "туманн", "туманно"):
    _STEM2CONCEPT[_k] = "fog"
for _k in ("туманнос", "туманност"):
    _STEM2CONCEPT[_k] = "galaxy"

_WORD2STYLE = {}
for _name, _s in STYLES.items():
    for _w in _s["ru"] + _s["en"]:
        _w = _w.lower().replace("ё", "е")
        _WORD2STYLE.setdefault(_w, _name)

_TOKEN_RE = re.compile(r"[a-zа-я0-9]+")


def tokenize(text):
    return _TOKEN_RE.findall(text.lower().replace("ё", "е"))


_RU_ENDINGS = ("ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими", "ах", "ях",
               "ой", "ей", "ом", "ем", "ам", "ям", "ы", "и", "а", "я", "у", "ю", "е", "о")


def _lookup(word):
    c = _WORD2CONCEPT.get(word)
    if c:
        return c
    for ln in (6, 5, 4):
        if len(word) >= ln:
            c = _STEM2CONCEPT.get(word[:ln])
            if c:
                return c
    return None


def _concept_for(tok):
    """Точное слово → отбрасывание окончания («лесу» → «лес») → основа словаря."""
    tok = tok.lower().replace("ё", "е")
    c = _WORD2CONCEPT.get(tok)
    if c:
        return c
    # «горах» → «гор» → «гора»; «лесу» → «лес»; «мороз» → «моро»
    for end in _RU_ENDINGS:
        if tok.endswith(end) and len(tok) - len(end) >= 3:
            base = tok[:len(tok) - len(end)]
            c = _STEM2CONCEPT.get(base)
            if c:
                return c
            c = _WORD2CONCEPT.get(base)
            if c:
                return c
            for tail in ("а", "я", "о", "е", "ы", "и", "ь", "й"):
                c = _WORD2CONCEPT.get(base + tail)
                if c:
                    return c
            c = _lookup(base)
            if c:
                return c
    return _lookup(tok)


def parse_prompt(text):
    """Вернёт (concepts, styles, other_tokens)."""
    concepts, styles, others = [], [], []
    seen_c, seen_s = set(), set()
    for tok in tokenize(text):
        c = _concept_for(tok)
        if c:
            if c not in seen_c:
                seen_c.add(c)
                concepts.append(c)
            continue
        s = _WORD2STYLE.get(tok) or (_find_style_stem(tok) if len(tok) >= 5 else None)
        if s:
            if s not in seen_s:
                seen_s.add(s)
                styles.append(s)
            continue
        others.append(tok)
    return concepts, styles, others


_STYLE_STEM = {}
for _n, _s in STYLES.items():
    for _w in _s["ru"] + _s["en"]:
        _w = _w.lower().replace("ё", "е")
        if len(_w) >= 5:
            _STYLE_STEM.setdefault(_w[:5], _n)


def _find_style_stem(tok):
    return _STYLE_STEM.get(tok[:5])


# ---------------------------------------------------------------------------
# Признаки для модели
# ---------------------------------------------------------------------------

CONCEPT_ORDER = sorted(CONCEPTS.keys())
CONCEPT_INDEX = {c: i for i, c in enumerate(CONCEPT_ORDER)}
N_CONCEPTS = len(CONCEPT_ORDER)
N_BUCKET = 32
N_PHI = len(PHI_KEYS)
FEAT_DIM = 1 + N_CONCEPTS + N_BUCKET + N_PHI


def bucket_of(tok):
    return zlib.crc32(tok.encode("utf-8")) % N_BUCKET


def featurize(prompt, phi):
    """Вектор признаков: bias + концепты + хэш-бакеты слов + изображенческие признаки."""
    concepts, _styles, others = parse_prompt(prompt)
    x = [0.0] * FEAT_DIM
    x[0] = 1.0
    for c in concepts:
        x[1 + CONCEPT_INDEX[c]] += 1.0
    base = 1 + N_CONCEPTS
    for t in others[:24]:
        x[base + bucket_of(t)] += 1.0
    pbase = base + N_BUCKET
    for i, k in enumerate(PHI_KEYS):
        x[pbase + i] = float(phi.get(k, 0.5))
    return x


def sigmoid(z):
    if z >= 0:
        return 1.0 / (1.0 + math.exp(-z))
    e = math.exp(z)
    return e / (1.0 + e)


def dot(a, b):
    s = 0.0
    for i in range(len(a)):
        s += a[i] * b[i]
    return s


# ---------------------------------------------------------------------------
# Модель
# ---------------------------------------------------------------------------

class Model:
    """Логистическая регрессия + параметры генерации (θ) + веса палитр."""

    def __init__(self, path=MODEL_PATH):
        self.path = path
        self.w = [0.0] * FEAT_DIM           # веса предсказателя "понравится"
        self.theta = {k: 0.0 for k in THETA_KEYS}   # базовые параметры стиля
        self.pal_w = {c: {p: (2.0 if p in CONCEPTS[c]["pal"] else 0.35)
                          for p in PALETTE_NAMES} for c in CONCEPT_ORDER}
        self.global_pal = {p: 1.0 for p in PALETTE_NAMES}
        self.n_ratings = 0
        self.n_pos = 0
        self.created = time.time()
        self.version = 1
        if os.path.exists(path):
            try:
                self._load()
            except Exception:
                pass

    # -- сохранение --------------------------------------------------------
    def _load(self):
        with open(self.path, "r", encoding="utf-8") as f:
            d = json.load(f)
        if len(d.get("w", [])) == FEAT_DIM:
            self.w = d["w"]
        self.theta = {k: float(d.get("theta", {}).get(k, 0.0)) for k in THETA_KEYS}
        for c in CONCEPT_ORDER:
            src = d.get("pal_w", {}).get(c)
            if src:
                for p in PALETTE_NAMES:
                    if p in src:
                        self.pal_w[c][p] = float(src[p])
        gp = d.get("global_pal")
        if gp:
            for p in PALETTE_NAMES:
                if p in gp:
                    self.global_pal[p] = float(gp[p])
        self.n_ratings = int(d.get("n_ratings", 0))
        self.n_pos = int(d.get("n_pos", 0))
        self.created = float(d.get("created", self.created))

    def save(self):
        ensure_dirs()
        tmp = self.path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump({
                "version": self.version,
                "w": self.w,
                "theta": self.theta,
                "pal_w": self.pal_w,
                "global_pal": self.global_pal,
                "n_ratings": self.n_ratings,
                "n_pos": self.n_pos,
                "created": self.created,
                "updated": time.time(),
            }, f, ensure_ascii=False)
        os.replace(tmp, self.path)

    # -- предсказание ------------------------------------------------------
    def predict(self, x):
        return sigmoid(dot(self.w, x))

    def sigma_exploration(self):
        """Шум исследования: сначала активно пробуем, потом всё точнее."""
        return max(0.04, 0.30 / (1.0 + 0.09 * self.n_ratings))

    def sample_theta_dev(self, rng, styles):
        """θ для новой картинки + какое отклонение от ожидания было выбрано.

        Отклонение нужно обучению: θ_base двигаем на lr * adv * dev,
        тогда любые стили и шум в среднем не дают смещения.
        """
        th, dev = {}, {}
        sig = self.sigma_exploration()
        for k in THETA_KEYS:
            base = self.theta[k]
            expect = base
            for s in styles:
                expect += STYLES[s]["theta"].get(k, 0.0)
            d = rng.gauss(0.0, sig)
            val = max(-0.6, min(0.6, expect + d))
            dev[k] = val - expect
            th[k] = val
        return th, dev

    def sample_theta(self, rng, styles):
        """θ для новой картинки: база + стили + шум исследования."""
        return self.sample_theta_dev(rng, styles)[0]

    def sample_palette(self, rng, concepts, styles):
        """Сэмплим палитру из смеси весов по концептам (+стиль-байасы)."""
        weights = {}
        for p in PALETTE_NAMES:
            w = self.global_pal.get(p, 1.0)
            for c in concepts:
                w *= self.pal_w[c].get(p, 0.35)
            for s in styles:
                w *= STYLES[s].get("pal", {}).get(p, 1.0)
            # лёгкий разогрев, чтобы не всегда один и тот же выбор
            w *= (0.85 + 0.3 * rng.random())
            weights[p] = max(w, 1e-9)
        total = sum(weights.values())
        r = rng.random() * total
        acc = 0.0
        for p in PALETTE_NAMES:
            acc += weights[p]
            if r <= acc:
                return p
        return "sunset"

    # -- дообучение --------------------------------------------------------
    def train_batch(self, rows, epochs=8, lr=0.1, verbose=False):
        """Полный SGD по всей истории. Возвращает (accuracy, loss)."""
        if not rows:
            return 0.0, 0.0
        data = []
        for row in rows:
            x = featurize(row["prompt"], row.get("phi", {}))
            data.append((x, 1.0 if row.get("rating") else 0.0))
        rng = random.Random(1234)
        w = list(self.w)
        n = len(data)
        correct = 0
        loss = 0.0
        for ep in range(epochs):
            rng.shuffle(data)
            for x, y in data:
                p = sigmoid(dot(w, x))
                err = p - y
                for i in range(FEAT_DIM):
                    if x[i]:
                        w[i] -= lr * err * x[i]
        for x, y in data:
            p = sigmoid(dot(w, x))
            loss += -(y * math.log(max(p, 1e-9)) + (1 - y) * math.log(max(1 - p, 1e-9)))
            if (p >= 0.5) == (y >= 0.5):
                correct += 1
        self.w = w
        return correct / n, loss / n

    def reinforce(self, row, rating, pred):
        """Обучение на оценке «да/нет».

        Что реально управляемо: θ (яркость, насыщенность, контраст, сложность,
        тепло, свечение) и палитра. Поэтому:
          * считаем «цель» — каким по этим осям был понравившийся кадр
            (по измеренным признакам самой картинки);
          * «да» тянет θ_base к этой цели, «нет» — от неё;
          * шаг тем больше, чем сильнее оценка разошлась с прогнозом модели;
          * палитра и веса палитр по словам промпта сдвигаются к показанной.
        """
        r = float(rating)
        adv = r - pred                       # от -1 до 1: насколько мы удивились
        phi = row.get("phi") or {}
        lr_th = 0.18

        def target(k):
            v = phi.get(k, 0.5)
            if k == "bright":
                return max(-0.6, min(0.6, (v - 0.45) * 2.4))
            if k == "glow":
                return max(-0.6, min(0.6, (v - 0.30) * 2.6))
            return max(-0.6, min(0.6, (v - 0.50) * 1.8))

        if phi:
            for k in THETA_KEYS:
                base = self.theta[k]
                t = target(k)
                self.theta[k] = max(-0.6, min(0.6, base + lr_th * adv * (t - base)))
        else:
            # θ картинки не сохранён — двигаем по сохранённому действию политики
            action = row.get("theta") or {}
            for k in THETA_KEYS:
                base = self.theta[k]
                act = float(action.get(k, base))
                self.theta[k] = max(-0.6, min(0.6, base + 0.35 * adv * (act - base)))

        pal = row.get("palette", "sunset")
        if pal not in PALETTE_NAMES:
            pal = "sunset"
        # забываем по чуть-чуть, чтобы вкус мог меняться со временем
        for c, dist in self.pal_w.items():
            hit = c in row.get("concepts", ())
            for p2 in dist:
                dist[p2] = max(0.10, dist[p2] * (0.985 if hit else 0.999))
        for c in row.get("concepts", []):
            dist = self.pal_w.get(c)
            if not dist:
                continue
            dist[pal] = max(0.10, min(6.0, dist.get(pal, 0.5) + 0.85 * adv))
            # держим средний уровень ~1, чтобы палитра не «съедала» остальные
            tot = sum(dist.values())
            for p2 in dist:
                dist[p2] = max(0.10, min(6.0, dist[p2] / tot * len(dist)))
        g = self.global_pal
        for p2 in g:
            g[p2] = max(0.15, g[p2] * 0.990)
        g[pal] = max(0.15, min(4.0, g.get(pal, 1.0) + 0.55 * adv))
        # держим средний вес 1, иначе палитры «схлопываются» за долгую историю
        mean = sum(g.values()) / len(g)
        if mean > 0:
            for p2 in g:
                g[p2] = max(0.15, min(4.0, g[p2] / mean))

    def apply_rating(self, row, rating, history_rows):
        """Оценили картинку → записать оценку в историю, переобучить, сохранить."""
        row["rating"] = 1 if rating else 0
        row["ts"] = time.time()
        rated = [r for r in history_rows if r.get("rating") is not None]
        ensure_dirs()
        with open(HISTORY_PATH, "w", encoding="utf-8") as f:
            for r in history_rows:
                f.write(json.dumps(r, ensure_ascii=False) + "\n")
        pred = float(row.get("pred", 0.5))
        acc, loss = self.train_batch(rated, epochs=10, lr=0.12)
        self.reinforce(row, row["rating"], pred)
        self.n_ratings += 1
        self.n_pos += row["rating"]
        self.save()
        return dict(accuracy=acc, loss=loss, n=self.n_ratings,
                    n_pos=self.n_pos, pred=pred)

    def sync_counters(self, history_rows):
        rated = [r for r in history_rows if r.get("rating") is not None]
        self.n_ratings = len(rated)
        self.n_pos = sum(1 for r in rated if r.get("rating"))


def load_history(path=HISTORY_PATH):
    rows = []
    if os.path.exists(path):
        with open(path, "r", encoding="utf-8") as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue
                try:
                    rows.append(json.loads(line))
                except Exception:
                    pass
    return rows


def full_retrain(model, rows, epochs=300):
    """Командная тренировка: держим валидацию, честно считаем точность."""
    rows = [r for r in rows if r.get("rating") is not None]
    if not rows:
        return dict(n=0)
    data = list(rows)
    rng = random.Random(42)
    rng.shuffle(data)
    cut = max(1, int(len(data) * 0.8))
    train, test = data[:cut], data[cut:]
    acc_tr, loss_tr = model.train_batch(train, epochs=epochs, lr=0.1)
    w_backup = list(model.w)
    acc_te = None
    if test:
        # точность на валидации текущими весами (после обучения на train)
        correct = 0
        for row in test:
            x = featurize(row["prompt"], row.get("phi", {}))
            p = sigmoid(dot(model.w, x))
            if (p >= 0.5) == bool(row.get("rating")):
                correct += 1
        acc_te = correct / len(test)
    # финально дообучаем на всём
    model.train_batch(data, epochs=max(40, epochs // 4), lr=0.08)
    model.save()
    return dict(n=len(data), train_acc=acc_tr, test_acc=acc_te,
                loss=loss_tr, w_backup=len(w_backup))


def top_words(model, rows, k=8):
    """Слова/концепты, сильнее всего влияющие на оценку «да»."""
    items = []
    for c in CONCEPT_ORDER:
        items.append((c, model.w[1 + CONCEPT_INDEX[c]]))
    items.sort(key=lambda t: -abs(t[1]))
    return [(c, round(v, 3)) for c, v in items[:k] if abs(v) > 1e-6]
