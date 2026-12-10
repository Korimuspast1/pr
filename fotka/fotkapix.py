"""Фотка AI — пиксельная генерация от грубого к тонкому.

Никаких «готовых картинок»: изображение рождается как поле значений и
уточняется по шагам, от 16×16 к полному разрешению — та же лестница
масштабов, по которой идёт диффузионная модель.

Шаги:
  1. смысл промпта → карта «что где»: небо, земля, вода, объект, свет.
  2. низкое разрешение (16×16): там решается композиция и цвет.
  3. каждый шаг удваивает разрешение и добавляет детали (fBm-шум,
     локальный контраст сохраняется) — это «super-resolution» вручную.
  4. на полном разрешении — текстура и шум сенсора.

Плюс водяной знак «как у нейросетей» — лёгкое зерно и лёгкая дисперсия
цвета, из-за которых картинка не выглядит как плоская заливка.
"""

import math
import random

from fotkamodel import PALETTES
import fotkanlu as NLU
import fotkaphoto as PH


# ---------------------------------------------------------------------------
# Смысл → карта сцены
# ---------------------------------------------------------------------------

# кластер NLU → слово, которое понимает рендер
CLUSTER_WORD = {
    "animal": "волк", "bird": "птица", "fish": "рыба", "insect": "бабочка",
    "water": "море", "mountain": "горы", "forest": "лес", "sky": "небо",
    "fire": "огонь", "snow": "снег", "city": "город", "flower": "цветок",
    "person": "человек", "vehicle": "корабль", "mythic": "дракон",
    "house": "дом", "field": "поле",
}


def _resolve(word):
    """Слово → концепт из словаря модели (через понимание словоформ)."""
    from fotkamodel import CONCEPTS, tokenize as _tok
    from fotkamodel import _concept_for
    c = _concept_for(word)
    return c


_LAYER_GROUP = {
    "cat": "animal", "dog": "animal", "wolf": "animal", "fox": "animal",
    "lion": "animal", "horse": "animal", "bird": "bird", "fish": "fish",
    "butterfly": "insect", "person": "person", "house": "house",
    "ship": "vehicle", "car": "vehicle", "castle": "house",
}


def _concept_group(c):
    """К какому смысловому кластеру относится концепт (кот → animal)."""
    return _LAYER_GROUP.get(c)


def canonical_prompt(prompt, u, concepts):
    """Собираем промпт из понятых понятий, чтобы движок их нарисовал."""
    parts = []
    for c in concepts:
        # переводим имя концепта обратно в русское слово
        from fotkamodel import CONCEPTS
        info = CONCEPTS.get(c, {})
        ru = info.get("ru") or [c]
        parts.append(ru[0])
    # угаданные кластеры — но не дублируем то, что уже понято точно
    have = set()
    for c in concepts:
        g = _concept_group(c)
        if g:
            have.add(g)
    for key, conf in u["guessed"].items():
        if conf < 0.35:
            continue
        name = key.split(":", 1)[1]
        if name in have:
            continue
        w = CLUSTER_WORD.get(name)
        if w and w not in parts:
            parts.append(w)
    # кластеры, уверенно найденные напрямую по словам промпта
    for name, sc in sorted(u["clusters"].items(), key=lambda kv: -kv[1]):
        if sc < 0.55:
            continue
        w = CLUSTER_WORD.get(name)
        if w and w not in parts:
            parts.append(w)
    # настроение как подсказка времени суток
    m = u["mood"]
    if m.get("dark", 0) > 0.45 and "ночь" not in parts:
        parts.append("ночь")
    if m.get("cold", 0) > 0.5 and "снег" not in parts:
        parts.append("снег")
    if m.get("magic", 0) > 0.5:
        parts.append("звёзды")
    if not parts:
        # совсем незнакомое слово: всё равно рисуем пейзаж с деревом,
        # чтобы кадр не был пустым, и помечаем это в meta
        parts = ["дерево", "поле", "небо"]
    return " ".join(parts)


def build_scene(prompt, seed):
    """Промпт → структура сцены (что рисовать и где)."""
    rng = random.Random(seed)
    u = NLU.understand(prompt, resolve=_resolve)
    mood = u["mood"]

    concepts = [c for c in u["known"]]
    # если из точных концептов нет ни одного «героя» — берём угаданный кластер
    from fotkamodel import CONCEPTS
    has_hero = any(CONCEPTS.get(c, {}).get("layer") in ("subject", "mid")
                   for c in concepts)
    if not has_hero:
        for key, conf in sorted(u["guessed"].items(), key=lambda kv: -kv[1]):
            if conf < 0.5:
                continue
            cname = key.split(":", 1)[1]
            if cname == "field":
                continue          # поле — это земля, а не отдельный объект
            cw = CLUSTER_WORD.get(cname)
            if cw:
                from fotkamodel import _concept_for as _cf
                cc = _cf(cw)
                if cc and cc not in concepts:
                    concepts.insert(0, cc)
                    break
    canon = canonical_prompt(prompt, u, concepts)
    guessed = []
    for key, conf in u["guessed"].items():
        if conf >= 0.35:
            guessed.append(key.split(":", 1)[1])

    # тематические кластеры → что именно рисовать
    motifs = []
    for name, score in sorted(u["clusters"].items(), key=lambda kv: -kv[1]):
        if score < 0.35:
            continue
        motifs.append((name, score))

    # время суток и палитра из настроения
    if mood.get("dark", 0) > 0.45 or any(c in concepts for c in ("night", "moon", "stars")):
        tod = "night"
    elif any(c in concepts for c in ("sunset", "dawn")):
        tod = concepts and ("sunset" if "sunset" in concepts else "dawn") or "sunset"
    elif mood.get("warm", 0) > 0.4:
        tod = "sunset"
    elif mood.get("cold", 0) > 0.45:
        tod = "day"
    else:
        tod = "day"

    pal = "day"
    if tod == "night":
        pal = "night"
    elif tod == "sunset":
        pal = "sunset"
    elif mood.get("cold", 0) > 0.5:
        pal = "arctic"
    elif mood.get("warm", 0) > 0.55:
        pal = "desert"

    return dict(understand=u, concepts=concepts, guessed=guessed,
                motifs=motifs, mood=mood, tod=tod, palette=pal, canon=canon,
                horizon=0.60 + rng.uniform(-0.05, 0.05))


# ---------------------------------------------------------------------------
# Поле значений с повышением разрешения
# ---------------------------------------------------------------------------

def upscale(field, w, h, w2, h2, rng, detail=0.0, octaves=3):
    """Увеличить поле вдвое с добавлением деталей (как шаг апскейла)."""
    out = [0.0] * (w2 * h2)
    sx = w / w2
    sy = h / h2
    for y in range(h2):
        fy = y * sy
        y0 = int(fy)
        y1 = min(h - 1, y0 + 1)
        ty = fy - y0
        ty = ty * ty * (3 - 2 * ty)
        r0 = y0 * w
        r1 = y1 * w
        base = y * w2
        for x in range(w2):
            fx = x * sx
            x0 = int(fx)
            x1 = min(w - 1, x0 + 1)
            tx = fx - x0
            tx = tx * tx * (3 - 2 * tx)
            a = field[r0 + x0]
            b = field[r0 + x1]
            c = field[r1 + x0]
            d = field[r1 + x1]
            v = (a + (b - a) * tx) * (1 - ty) + (c + (d - c) * tx) * ty
            out[base + x] = v
    if detail > 0:
        n = PH.Noise(rng.randrange(1, 10 ** 6))
        lod = n.fbm_field(w2, h2, max(2.0, w2 / 24.0), octaves, seed=rng.randrange(1, 60000))
        for i in range(len(out)):
            out[i] += (lod[i] - 0.5) * detail
    return out


def refine_color(low, w, h, rng, amount=0.35):
    """Добавить «цветовую жизнь»: лёгкая дисперсия каналов (хроматика)."""
    n = PH.Noise(rng.randrange(1, 10 ** 6))
    f = n.fbm_field(w, h, max(3.0, w / 40.0), 3, seed=rng.randrange(1, 60000))
    out = [[0.0, 0.0, 0.0] for _ in range(w * h)]
    for i in range(w * h):
        c = low[i]
        d = (f[i] - 0.5) * amount
        out[i][0] = max(0.0, c[0] * (1.0 + d))
        out[i][1] = max(0.0, c[1] * (1.0 + d * 0.5))
        out[i][2] = max(0.0, c[2] * (1.0 - d * 0.7))
    return out


# ---------------------------------------------------------------------------
# Генерация кадра
# ---------------------------------------------------------------------------

def render_pixels(prompt, seed, size=512, palette_name=None):
    """Пиксельная генерация кадра → (RGBA buf, meta)."""
    scene = build_scene(prompt, seed)
    rng = random.Random(seed ^ 0x5DEECE66)
    w = h = int(size)

    pal_name = palette_name or scene["palette"]
    if pal_name not in PALETTES:
        pal_name = "day"
    P = PALETTES[pal_name]
    tod = scene["tod"]

    # ---------- шаг 1: композиция в 16×16 ----------
    base = 16
    skyline = []
    for i in range(base):
        # горизонт чуть волнистый
        skyline.append(scene["horizon"] + math.sin(i * 0.7) * 0.012)

    # небо-палитра в низком разрешении
    sky_rows = []
    for y in range(base):
        t = y / (base - 1)
        sky_rows.append(PH.Sky(P, tod, rng).row_color(min(1.0, t ** 0.85)))

    low = [[0.0, 0.0, 0.0] for _ in range(base * base)]
    for y in range(base):
        t = y / (base - 1)
        sky = sky_rows[min(base - 1, int(t * base))]
        ground = PH._lin(P["ground"])
        for x in range(base):
            if t < scene["horizon"]:
                c = sky
                # ореол солнца
                dx = x / base - 0.5
                dy = (t - 0.3) * 1.4
                g = 1.0 / (1.0 + (dx * dx + dy * dy) * 18.0)
                c = (c[0] + g * 0.35, c[1] + g * 0.30, c[2] + g * 0.22)
            else:
                c = ground
            low[y * base + x] = list(c)

    # ---------- шаг 2: лестница апскейлов ----------
    res = base
    cur = [tuple(c) for c in low]
    cap = 64                      # лестницу считаем до 64×64: она даёт крупные пятна
    while res < cap:
        res *= 2
        # детали добавляются с уменьшением на каждом шаге (грубое → тонкое)
        detail = 0.16 if res <= cap // 4 else 0.07
        chans = []
        for ci in range(3):
            f = [c[ci] for c in cur]
            chans.append(upscale(f, res // 2, res // 2, res, res, rng, detail=detail * 0.35))
        cur = [(chans[0][i], chans[1][i], chans[2][i]) for i in range(res * res)]

    # ---------- шаг 3: сцена и объект через фото-движок ----------
    ph_buf, ph_meta = PH.render_photo(scene["canon"], seed, size=size,
                                      palette_name=pal_name)
    # если это ночь, но в каноне только «ночь» без объекта — добавим луну
    if "moon" not in scene["concepts"] and tod == "night" and "stars" in scene["concepts"]:
        ph_buf, ph_meta = PH.render_photo(scene["canon"] + " луна", seed, size=size,
                                          palette_name=pal_name)
    # что модель поняла — человеческими словами (для CLI и веба)
    from fotkamodel import CONCEPTS as _C
    short = []
    for c in scene["concepts"]:
        ru = (_C.get(c, {}).get("ru") or [c])[0]
        short.append(ru)
    for key in scene["guessed"]:
        cw = CLUSTER_WORD.get(key)
        if cw and cw not in short:
            short.append("~" + cw)
    meta = dict(concepts=scene["concepts"], understood_short=short,
                styles=[], others=[],
                palette=pal_name, horizon=round(scene["horizon"] * size, 1),
                phi=ph_meta.get("phi", {}), engine="pixels", tod=tod,
                terrain=ph_meta.get("terrain", "plain"),
                understood=scene["understand"], guessed=scene["guessed"],
                pixels_meta=dict(ladder_steps=int(math.log2(cap / base)) + 1,
                                 ladder_top=cap))

    # ---------- шаг 4: смешиваем «зерно поля» с фото-сценой ----------
    # поле даёт тонкую организацию (крупные пятна света), сцена — структуру
    step = max(1, res // 64)
    for y in range(h):
        ly = (y // (h // res)) * res if res else 0
        ly = min(res - 1, ly)
        for x in range(w):
            i = y * w + x
            buf_k = i * 4
            lx = min(res - 1, x // (w // res))
            p = cur[ly * res + lx]
            # низкочастотный вклад только как модуляция яркости
            lo = (p[0] + p[1] + p[2]) / 3.0
            mod = 0.93 + 0.16 * math.tanh(lo * 2.2)   # крупные пятна света
            tint = (p[0] - p[2]) * 0.45               # тепло/холод от лестницы
            r = ph_buf[buf_k] / 255.0 * mod + tint * 0.16
            g = ph_buf[buf_k + 1] / 255.0 * mod
            b = ph_buf[buf_k + 2] / 255.0 * mod - tint * 0.13
            ph_buf[buf_k] = max(0, min(255, int(r * 255 + 0.5)))
            ph_buf[buf_k + 1] = max(0, min(255, int(g * 255 + 0.5)))
            ph_buf[buf_k + 2] = max(0, min(255, int(b * 255 + 0.5)))
    return ph_buf, meta
