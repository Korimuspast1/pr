"""Фотка AI — фоторежим.

Отличие от арт-режима (fotkarender): здесь мы считаем СВЕТ, а не заливки.

Что это даёт визуально:
  * небо считается как градиент освещённости с ореолом вокруг солнца (Mie);
  * горы/дюны/город затеняются по нормали к рельефу (ламберт) и уходят
    в дымку с расстоянием (воздушная перспектива);
  * вода отражает небо с френелем и рябью, плюс солнечная дорожка (Блинн-Фонг);
  * облака — объёмные, с подсвеченным краем со стороны солнца;
  * земля и камни получают текстуру (fBm), трава — отдельные травинки;
  * объекты (кот, дом, маяк…) рисуются силуэтом с контровым светом и тенью;
  * оптическая часть: глубина резкости, дисторсия света, киноплёночная
    тональная кривая (ACES), виньетка, сенсорный шум с зависимостью от яркости.

Всё в линейном пространстве, тон-маппинг в конце — как в настоящей камере.
Чистый Python stdlib, никаких ключей и сетевых вызовов.
"""

import math
import random

from fotkamodel import PALETTES, parse_prompt
import fotkarender as AR

# ---------------------------------------------------------------------------
# Мелочи
# ---------------------------------------------------------------------------


def _cl(v, a=0.0, b=1.0):
    return a if v < a else (b if v > b else v)


def _sm(t):
    t = _cl(t)
    return t * t * (3.0 - 2.0 * t)


def _lerp(a, b, t):
    return a + (b - a) * t


def _lerp3(a, b, t):
    return (a[0] + (b[0] - a[0]) * t,
            a[1] + (b[1] - a[1]) * t,
            a[2] + (b[2] - a[2]) * t)


def _mul3(c, f):
    return (c[0] * f, c[1] * f, c[2] * f)


def _srgb(c):
    """Линейный RGB (0..∞) → 0..255 после sRGB-кривой."""
    if c <= 0.0:
        return 0
    v = c if c <= 1.0 else (1.0 + math.log(c, 2.2) * 0.0)  # защита от пересвета
    if v > 1.0:
        v = 1.0
    v = 12.92 * v if v <= 0.0031308 else 1.055 * (v ** (1 / 2.4)) - 0.055
    return int(v * 255.0 + 0.5)


# ---------------------------------------------------------------------------
# Шум: свой, быстрый, с кэшем сетки
# ---------------------------------------------------------------------------


class Noise:
    """Двумерный value-noise с билинейной интерполяцией и fBm."""

    def __init__(self, seed):
        self.rng = random.Random(seed)

    def grid(self, gw, gh):
        r = self.rng
        return [r.random() for _ in range(gw * gh)]

    def fbm_field(self, w, h, scale, octaves, seed=0):
        """Поле fBm в полном разрешении (для текстур земли, воды, камня)."""
        rng = random.Random(seed)
        out = [0.0] * (w * h)
        amp = 1.0
        total = 0.0
        s = max(2.0, scale)
        for _ in range(octaves):
            gw = int(w / s) + 3
            gh = int(h / s) + 3
            g = [rng.random() for _ in range(gw * gh)]
            inv = 1.0 / s
            for y in range(h):
                gy = y * inv
                y0 = int(gy)
                fy = gy - y0
                sy = fy * fy * (3 - 2 * fy)
                r0 = y0 * gw
                r1 = (y0 + 1) * gw
                base = y * w
                for x in range(w):
                    gx = x * inv
                    x0 = int(gx)
                    fx = gx - x0
                    sx = fx * fx * (3 - 2 * fx)
                    v0 = g[r0 + x0] + (g[r0 + x0 + 1] - g[r0 + x0]) * sx
                    v1 = g[r1 + x0] + (g[r1 + x0 + 1] - g[r1 + x0]) * sx
                    out[base + x] += (v0 + (v1 - v0) * sy) * amp
            total += amp
            amp *= 0.5
            s = max(1.0, s * 0.5)
        k = 1.0 / total
        for i in range(len(out)):
            out[i] *= k
        return out


# ---------------------------------------------------------------------------
# Модель неба: цвет по высоте + ореол солнца
# ---------------------------------------------------------------------------


class Sky:
    def __init__(self, P, tod, rng):
        self.stops = P["sky"]
        self.P = P
        # положение солнца (экранные доли)
        if tod == "night":
            self.sun_x = rng.uniform(0.15, 0.85)
            self.sun_y = 1.35          # солнце под горизонтом
            self.intensity = 0.05
        elif tod == "sunset":
            self.sun_x = rng.uniform(0.2, 0.8)
            self.sun_y = 0.93
            self.intensity = 1.5
        elif tod == "dawn":
            self.sun_x = rng.uniform(0.2, 0.8)
            self.sun_y = 0.88
            self.intensity = 1.0
        else:  # day
            self.sun_x = rng.uniform(0.15, 0.85)
            self.sun_y = rng.uniform(0.10, 0.30)
            self.intensity = 2.2
        self.tod = tod
        self.sun_col = self._norm(P["sun"])
        self.sun_col_lin = (_pow_col(self.sun_col, 1.0))

    @staticmethod
    def _norm(c):
        m = max(1, max(c))
        return (c[0] / 255.0 * (255.0 / m), c[1] / 255.0 * (255.0 / m), c[2] / 255.0 * (255.0 / m))

    def row_color(self, t):
        """Цвет неба по нормированной высоте t (0 — зенит, 1 — горизонт)."""
        st = self.stops
        if t <= st[0][0]:
            return _lin(st[0][1])
        for i in range(len(st) - 1):
            t0, c0 = st[i]
            t1, c1 = st[i + 1]
            if t0 <= t <= t1:
                return _lin(_lerp3(c0, c1, (t - t0) / max(1e-6, t1 - t0)))
        return _lin(st[-1][1])

    def sun_glow(self, x, y, w, h):
        """Ореол вокруг солнца (гаусс по угловому расстоянию)."""
        dx = (x / w - self.sun_x)
        dy = (y / h - self.sun_y) * (h / w)
        d2 = dx * dx + dy * dy
        g = 1.0 / (1.0 + d2 * 1200.0)
        g = g * g * self.intensity
        wide = 1.0 / (1.0 + d2 * 26.0) * 0.22 * self.intensity
        return g + wide


def _lin(c):
    """8-бит → линейный 0..1."""
    return (_srgb_inv(c[0] / 255.0), _srgb_inv(c[1] / 255.0), _srgb_inv(c[2] / 255.0))


def _srgb_inv(v):
    return v / 12.92 if v <= 0.04045 else ((v + 0.055) / 1.055) ** 2.4


def _pow_col(c, k):
    return (c[0] ** k, c[1] ** k, c[2] ** k)


# ---------------------------------------------------------------------------
# Основной рендер
# ---------------------------------------------------------------------------


def render_photo(prompt, seed, size=512, theta=None, palette_name=None,
                 extra_concepts=None):
    """Промпт → фотографичный кадр. Возвращает (buf RGBA, meta).

    extra_concepts — то, что нашла настоящая модель (navec) и мышление:
    концепты, которых нет в буквах промпта («пушистый друг» → cat).
    """
    theta = theta or {}
    rng = random.Random(seed)
    w = h = int(size)
    concepts, styles, others = parse_prompt(prompt)
    for c in (extra_concepts or []):
        if c not in concepts:
            concepts.append(c)

    tod = "day"
    if any(c in concepts for c in ("night", "galaxy", "stars", "moon")):
        tod = "night"
    elif "sunset" in concepts:
        tod = "sunset"
    elif "dawn" in concepts:
        tod = "dawn"
    elif "fog" in concepts:
        tod = "day"

    pal = palette_name or "day"
    if pal not in PALETTES:
        pal = "day"
    # в фоторежиме палитра не должна перебивать время суток из промпта:
    # «закат» всегда тёплый, «ночь» всегда синяя
    if "sunset" in concepts or any(c in concepts for c in ("night", "galaxy", "stars")):
        forced = {"sunset": "sunset", "night": "night", "galaxy": "night", "stars": "night"}
        for c in concepts:
            if c in forced:
                pal = forced[c]
                break
    # в фоторежиме палитра нужна только как цветовая подсказка неба
    P = dict(PALETTES[pal])

    sky = Sky(P, tod, rng)
    noise = Noise(seed)

    buf = [0.0] * (w * h * 3)
    depth = [1.0] * (w * h)      # 1.0 далеко, 0.0 близко

    weather_rain = "rain" in concepts or "lightning" in concepts
    weather_snow = "snow" in concepts
    foggy = "fog" in concepts
    # ночью дождь не должен «отбеливать» кадр туманом и облаками
    nightish = tod in ("night", "dawn")
    if weather_rain and nightish:
        foggy = True          # ночью видимость падает от дождя, но тумана нет

    # ---------------- небо ----------------
    rows = [sky.row_color(min(1.0, (y / max(1, h)) ** 0.85)) for y in range(h)]
    sun_col = sky.sun_col_lin
    inten = sky.intensity
    for y in range(h):
        base = rows[y]
        off = (y * w) * 3
        for x in range(w):
            g = sky.sun_glow(x, y, w, h)
            k = off + x * 3
            buf[k] = base[0] + sun_col[0] * g
            buf[k + 1] = base[1] + sun_col[1] * g
            buf[k + 2] = base[2] + sun_col[2] * g

    # солнце/луна диском
    horizon_y = h * (0.62 + rng.uniform(-0.04, 0.04))
    if tod != "night":
        sx = sky.sun_x * w
        sy = sky.sun_y * h
        rad = h * (0.028 if tod == "day" else 0.045)
        _disc(buf, w, h, sx, sy, rad * 3.2, _mul3(sun_col, inten * 0.35), soft=1.0)
        _disc(buf, w, h, sx, sy, rad, _mul3(sun_col, inten * 1.6), soft=0.25)
    else:
        # луна и звёзды
        mx, my = w * rng.uniform(0.55, 0.85), h * rng.uniform(0.10, 0.25)
        _disc(buf, w, h, mx, my, h * 0.035, (0.95, 0.94, 0.86), soft=0.2)
        _disc(buf, w, h, mx, my, h * 0.09, (0.35, 0.38, 0.44), soft=1.0)
        _stars(buf, w, h, rng, h)

    # ---------------- облака ----------------
    cloud_amt = 0.0 if weather_snow else (0.75 if weather_rain else 0.45)
    if weather_rain and nightish:
        cloud_amt = 0.38          # в ночь облака почти не видны
    if "cloud" in concepts:
        cloud_amt = 0.85
    if cloud_amt > 0:
        _clouds(buf, w, h, noise, sky, rng, horizon_y, cloud_amt,
                dark=weather_rain or foggy)

    # ---------------- рельеф ----------------
    has_water = any(c in concepts for c in ("sea", "wave", "beach", "island",
                                           "ship", "lighthouse", "waterfall"))
    terrain = "plain"
    if "mountain" in concepts:
        terrain = "mountain"
    elif "desert" in concepts:
        terrain = "desert"
    elif "forest" in concepts:
        terrain = "forest"
    elif "city" in concepts:
        terrain = "city"
    elif has_water:
        terrain = "coast"

    haze = _lerp3(rows[int(h * 0.42)], _lin(P["secondary"]), 0.35)
    # haze уже в линейном пространстве — вода и рельеф работают с ним же
    if foggy:
        fog_mix = 0.10 if nightish else 0.35
        fog_wall = (0.10, 0.11, 0.15) if nightish else (0.62, 0.63, 0.66)
        haze = _lerp3(haze, fog_wall, fog_mix)
    if weather_snow:
        # под снегом воздух нейтральный: зелёная дымка палитры даёт болото
        gray = sum(haze) / 3.0
        haze = _lerp3(haze, (gray * 1.02, gray * 1.03, gray * 1.06), 0.85)

    if terrain in ("mountain", "desert", "forest", "city", "coast", "plain"):
        _terrain(buf, w, h, noise, rng, sky, terrain, horizon_y, haze, foggy,
                 snowy=weather_snow)

    if has_water:
        _water(buf, w, h, noise, rng, sky, horizon_y, haze, tod)

    # ---------------- передний план ----------------
    if terrain in ("plain", "forest") and not has_water and not weather_snow:
        _foreground(buf, w, h, noise, rng, sky, horizon_y)

    # ---------------- объект ----------------
    _subject(buf, w, h, noise, rng, concepts, sky, horizon_y, haze, depth)

    # ---------------- погода ----------------
    if weather_rain:
        _rain(buf, w, h, rng, tod)
    if weather_snow:
        _snow(buf, w, h, rng)
    if foggy and not weather_rain:
        has_hero = any(c in concepts for c in (
            "cat", "dog", "fox", "wolf", "horse", "lion", "animal", "bird", "owl",
            "person", "dragon", "house", "lighthouse", "ship", "tree", "fir",
            "castle", "car", "butterfly", "fish", "palm", "cactus", "flower",
            "sword", "crown", "heart", "clock", "book", "guitar", "skull", "eye"))
        _fog(buf, w, h, rng, horizon_y, strength=0.45 if has_hero else 1.0)

    # ---------------- оптика ----------------
    _dof(buf, w, h, depth, amount=0.30)
    _bloom(buf, w, h, threshold=0.95, strength=0.5, occ=depth)
    out = _tonemap(buf, w, h, P, tod, theta, rng)

    phi = AR.measure_phi(out, w, h)
    return out, dict(concepts=concepts, styles=styles, others=others,
                     palette=pal, horizon=round(horizon_y, 1), phi=phi,
                     engine="photo", tod=tod, terrain=terrain)


# ---------------------------------------------------------------------------
# Примитивы с мягким краем (антиалиасинг)
# ---------------------------------------------------------------------------



def _over(buf, k, col, a):
    """Alpha-композитинг: кладём цвет поверх, а не складываем (иначе пересвет)."""
    if a <= 0.0:
        return
    if a >= 1.0:
        buf[k] = col[0]
        buf[k + 1] = col[1]
        buf[k + 2] = col[2]
        return
    ia = 1.0 - a
    buf[k] = buf[k] * ia + col[0] * a
    buf[k + 1] = buf[k + 1] * ia + col[1] * a
    buf[k + 2] = buf[k + 2] * ia + col[2] * a


def _disc(buf, w, h, cx, cy, r, c, soft=0.35):
    if r <= 0:
        return
    x0 = max(0, int(cx - r - 2))
    x1 = min(w - 1, int(cx + r + 2))
    y0 = max(0, int(cy - r - 2))
    y1 = min(h - 1, int(cy + r + 2))
    # ширина сглаживания — фиксированная (1-2 px), иначе диск превращается в квадрат
    edge = max(0.8, min(2.0, r * 0.12 * soft))
    for y in range(y0, y1 + 1):
        dy = y - cy
        off = (y * w) * 3
        for x in range(x0, x1 + 1):
            dx = x - cx
            d = math.sqrt(dx * dx + dy * dy)
            if d > r + edge:
                continue
            cov = _cl((r + edge - d) / edge)
            cov = cov * cov * (3 - 2 * cov)
            if cov <= 0.0:
                continue
            _over(buf, off + x * 3, c, cov)


def _stars(buf, w, h, rng, hh):
    n = int(w * hh * 0.0016)
    for _ in range(n):
        x = rng.randrange(w)
        y = int(rng.random() ** 1.6 * hh * 0.75)
        b = rng.random() ** 3 * 1.4 + 0.05
        tint = rng.choice(((1.0, 1.0, 1.0), (0.85, 0.92, 1.0), (1.0, 0.93, 0.80)))
        k = (y * w + x) * 3
        buf[k] += tint[0] * b
        buf[k + 1] += tint[1] * b
        buf[k + 2] += tint[2] * b


# ---------------------------------------------------------------------------
# Облака: fBm, подсветка со стороны солнца
# ---------------------------------------------------------------------------


def _clouds(buf, w, h, noise, sky, rng, horizon, amount, dark=False):
    """Облака: fBm-поле в низком разрешении, апсемпл с подсветкой со стороны солнца."""
    cw = max(16, w // 3)
    ch = max(16, h // 3)
    field = noise.fbm_field(cw, ch, max(5.0, cw / 7.0), 5, seed=rng.randrange(1, 60000))
    detail = noise.fbm_field(cw, ch, max(2.0, cw / 22.0), 3, seed=rng.randrange(1, 60000))
    thr = 1.0 - amount
    lit = sky.sun_col_lin
    inten = sky.intensity
    sun_x = sky.sun_x
    shadow = (0.26, 0.29, 0.38) if dark else (0.48, 0.52, 0.62)
    bright = (0.78, 0.79, 0.82) if dark else (0.97, 0.97, 0.98)
    sx = cw / w
    limit_y = int(min(h, max(0.0, horizon)))
    for y in range(limit_y):
        gy_f = y * sx
        gy = min(ch - 2, int(gy_f))
        fy = gy_f - gy
        i0 = gy * cw
        i1 = (gy + 1) * cw
        row = y * w * 3
        for x in range(w):
            gx_f = x * sx
            gx = min(cw - 2, int(gx_f))
            fx = gx_f - gx
            n00 = field[i0 + gx]
            n10 = field[i0 + gx + 1]
            n01 = field[i1 + gx]
            n11 = field[i1 + gx + 1]
            nv = (n00 + (n10 - n00) * fx) * (1 - fy) + (n01 + (n11 - n01) * fx) * fy
            d = (nv - thr) * 3.2
            if d <= 0.0:
                continue
            cov = _sm(d)
            m00 = detail[i0 + gx]
            m10 = detail[i0 + gx + 1]
            m01 = detail[i1 + gx]
            m11 = detail[i1 + gx + 1]
            mv = (m00 + (m10 - m00) * fx) * (1 - fy) + (m01 + (m11 - m01) * fx) * fy
            cov = _cl(cov * (0.6 + 0.8 * mv))
            if cov <= 0.01:
                continue
            # освещение: верх облака светлее, низ темнее; край со стороны солнца ярче
            sx_rel = (x / w - sun_x)
            shade = _cl(0.28 + 0.45 * _cl(1.0 - d * 1.1) + 0.30 * _cl(1.0 - abs(sx_rel) * 2.4))
            base = _lerp3(shadow, bright, shade)
            rim = _cl(1.0 - abs(sx_rel) * 2.6) * _cl(1.0 - d * 1.5)
            col = (base[0] + lit[0] * rim * 0.30 * inten,
                   base[1] + lit[1] * rim * 0.30 * inten,
                   base[2] + lit[2] * rim * 0.30 * inten)
            _over(buf, row + x * 3, col, cov * 0.92)


# ---------------------------------------------------------------------------
# Рельеф
# ---------------------------------------------------------------------------


def _ridge_profile(w, rng, base_y, amp, freq, rough=0.35, peaks=None):
    """Хребет из отдельных пиков: у каждого свой центр, высота и склоны.

    Так получаются узнаваемые горные силуэты — острые вершины, вогнутые
    склоны, седловины — вместо одинаковых синусоидальных волн.
    """
    if peaks is None:
        peaks = max(3, int(freq * 5))
    pts = []
    for _ in range(peaks):
        cx = rng.uniform(-0.1, 1.1) * w
        hh = amp * rng.uniform(0.45, 1.0)
        # разные склоны слева и справа, вогнутые (степень < 1 даёт купол, > 1 остриё)
        wl = w * rng.uniform(0.05, 0.16)
        wr = w * rng.uniform(0.05, 0.16)
        pl = rng.uniform(0.75, 1.5)
        pr = rng.uniform(0.75, 1.5)
        pts.append((cx, hh, wl, wr, pl, pr))
    # мелкая рвань по хребту
    jag = [rng.random() for _ in range(max(8, w // 6) + 2)]
    y = [0.0] * w
    for x in range(w):
        best = 0.0
        for cx, hh, wl, wr, pl, pr in pts:
            dx = x - cx
            if dx >= 0:
                t = dx / wr if wr > 0 else 9.0
            else:
                t = -dx / wl if wl > 0 else 9.0
            if t >= 1.0:
                continue
            p = pr if dx >= 0 else pl
            v = hh * (1.0 - t) ** p
            if v > best:
                best = v
        # рвань: лёгкие зубцы, привязанные к индексу
        jt = x / 6.0
        ji = int(jt)
        jf = jt - ji
        jf = jf * jf * (3 - 2 * jf)
        j = jag[ji] + (jag[ji + 1] - jag[ji]) * jf
        best *= (1.0 + (j - 0.5) * rough * 0.35)
        y[x] = base_y - best
    # сглаживаем: убираем скачки на стыках пиков (иначе вертикальные полосы)
    sm = y[:]
    k = 4
    for x in range(w):
        a = max(0, x - k)
        b = min(w, x + k + 1)
        acc = 0.0
        for xx in range(a, b):
            acc += y[xx]
        sm[x] = acc / (b - a)
    return sm


def _terrain(buf, w, h, noise, rng, sky, kind, horizon, haze, foggy, snowy=False):
    """Рельеф: хребты с затенением по нормали, воздушной перспективой, снегом."""
    layers = []
    if kind == "mountain":
        layers = [(0.03, 0.22, 2.2, 0.28), (0.08, 0.15, 2.8, 0.60), (0.15, 0.09, 3.6, 1.0)]
    elif kind == "desert":
        layers = [(0.03, 0.07, 1.2, 0.45), (0.09, 0.05, 1.8, 0.8)]
    elif kind == "forest":
        layers = [(0.03, 0.13, 2.4, 0.45), (0.11, 0.08, 3.4, 1.0)]
    elif kind == "city":
        layers = [(0.0, 0.11, 3.4, 0.5), (0.05, 0.14, 5.0, 1.0)]
    elif kind == "coast":
        layers = [(0.045, 0.075, 1.6, 0.6)]
    else:
        layers = [(0.0, 0.055, 0.9, 1.0)]

    ground = _lin(sky.P["ground"])
    prim = _lin(sky.P["primary"])
    sec = _lin(sky.P["secondary"])
    sun_x = sky.sun_x
    sun_col = sky.sun_col_lin
    inten = sky.intensity

    tex = None
    if kind in ("mountain", "desert", "forest"):
        tex = noise.fbm_field(w, h, max(8.0, w / 26.0), 3, seed=rng.randrange(1, 60000))
        strata = noise.fbm_field(w, h, max(12.0, w / 9.0), 2, seed=rng.randrange(1, 60000))
    else:
        strata = None

    base_horizon = horizon
    for li, (dy, amp, freq, close) in enumerate(layers):
        base_y = base_horizon + dy * h
        prof = _ridge_profile(w, rng, base_y, h * amp, freq, rough=0.55 + li * 0.25)
        dist = close
        aer = _cl(1.0 - dist) * 0.70
        if foggy:
            aer = _cl(aer + 0.16)

        if kind == "city":
            col = _lerp3(_lerp3(haze, sec, 0.45), (0.03, 0.035, 0.05), 0.70 * dist)
            col = _lerp3(col, haze, aer)
            _silhouette(buf, w, h, prof, col, dist, texture=None)
            continue
        if kind == "forest":
            dark_green = (0.72, 0.80, 0.90) if snowy else (0.01, 0.035, 0.02)
            col = _lerp3(_lerp3(ground, dark_green, 0.65), haze, aer)
            _silhouette(buf, w, h, prof, col, dist, texture=tex, tex_amt=0.30,
                        fuzzy=0.45, sun_x=sun_x)
            continue
        if kind == "desert":
            col = _lerp3(_lerp3((0.78, 0.60, 0.40), prim, 0.30), haze, aer)
            _silhouette(buf, w, h, prof, col, dist, texture=tex, tex_amt=0.16,
                        sun_x=sun_x, sand=True, strata=strata)
            continue
        if kind == "mountain":
            rock = _lerp3((0.13, 0.13, 0.16), sec, 0.32 * dist)
            col = _lerp3(rock, haze, aer)
            _silhouette(buf, w, h, prof, col, dist, texture=tex, tex_amt=0.28,
                        sun_x=sun_x, strata=strata, snow=li >= 1,
                        snow_line=base_y - h * amp * 0.55, amp=h * amp)
        else:
            # трава/снег: от тёмной у камеры к светлой у горизонта, без «ступеней»
            grass_col = (0.88, 0.90, 0.95) if snowy else (0.10, 0.18, 0.06)
            col = _lerp3(_lerp3(_mul3(ground, 0.55), grass_col, 0.75), haze, aer)
            _silhouette(buf, w, h, prof, col, dist, texture=None, fuzzy=h * 0.02,
                        sun_x=sun_x, grad=True)


def _ground_plane(buf, w, h, noise, rng, sky, horizon, haze, foggy, snowy=False):
    """Земля/газон: плавный градиент к горизонту + зернистость, без швов."""
    grass = noise.fbm_field(w, max(8, h), max(2.0, w / 140.0), 3, seed=rng.randrange(1, 60000))
    y0 = max(0, int(horizon))
    if y0 >= h:
        return
    if snowy:
        snow_lit = (0.70, 0.73, 0.80)
        far = _lerp3(_mul3(snow_lit, 0.68), haze, 0.30)
        mid = _lerp3((0.56, 0.59, 0.67), snow_lit, 0.50)
        near = (0.40, 0.43, 0.50)
    else:
        far = _lerp3(_mul3(_lin(sky.P["secondary"]), 0.55), haze, 0.45)
        near = _mul3(_lin(sky.P["ground"]), 0.45)
        mid = _lerp3((0.06, 0.12, 0.03), near, 0.45)
    for y in range(y0, h):
        t = (y - y0) / max(1.0, h - y0)
        # три опорные точки: у горизонта — дымка, дальше зелень, у камеры — тень
        if t < 0.35:
            col = _lerp3(far, mid, _sm(t / 0.35))
        else:
            col = _lerp3(mid, near, _sm((t - 0.35) / 0.65))
        row = (y * w) * 3
        for x in range(w):
            n = grass[(min(h - 1, y)) * w + x]
            # зернистость: мелкая трава, сильнее у камеры
            g = 1.0 + (n - 0.5) * (0.16 + 0.30 * t)
            _over(buf, row + x * 3, (col[0] * g, col[1] * g, col[2] * g), 1.0)


def _silhouette(buf, w, h, prof, col, dist, texture=None, tex_amt=0.3,
                sun_x=0.5, strata=None, snow=False, snow_line=0.0, amp=1.0,
                fuzzy=0.0, sand=False, grad=False):
    """Заливка рельефа: мягкий край, ламберт по нормали, текстура, снег."""
    def prof_at(x):
        return prof[x] if 0 <= x < w else (prof[0] if x < 0 else prof[w - 1])

    tex_len = len(texture) if texture else 0
    str_len = len(strata) if strata else 0
    sun_dir = (sun_x - 0.5) * 2.0      # -1 свет слева, +1 справа
    snow_col = (0.86, 0.89, 0.94)
    for x in range(w):
        top = prof[x]
        y0 = int(top)
        if y0 >= h:
            continue
        # нормаль по склону (учитываем только видимый профиль)
        dl = prof_at(x) - prof_at(max(0, x - 7))
        dr = prof_at(min(w - 1, x + 7)) - prof_at(x)
        slope = (dl + dr) / 14.0
        # ламберт: свет сбоку (sun_dir), нормаль (slope, 1)
        nlen = math.sqrt(slope * slope + 1.0)
        lam = (-slope * sun_dir * 0.9 + 0.55) / nlen
        lam = _cl(0.42 + 0.62 * _cl(lam + 0.30))
        # перевёрнутые склоны (ущелья) — глубже в тень
        if dr < -0.15 and dl > 0.15:
            lam *= 0.86
        if y0 < 0:
            y0 = 0
        for y in range(y0, h):
            cov = 1.0
            if fuzzy and (y - top) < fuzzy:
                cov = _sm((y - top) / fuzzy)
            t = _cl((y - top) / max(1.0, h - top))
            mod = 1.0
            if tex_len:
                ti = y * w + x
                if ti < tex_len:
                    mod = 1.0 + (texture[ti] - 0.5) * tex_amt * 2.0
            if str_len:
                # слоистость породы: медленная горизонтальная вариация
                si = (y >> 2) * w + x
                if si < str_len:
                    mod *= 1.0 + (strata[si] - 0.5) * 0.55
            shade = lam * mod
            # к камере темнее (склон уходит в тень)
            if grad:
                shade *= (1.0 - 0.62 * _sm(t))
                # мягкая «травиная» зернистость вместо полос
                if tex_len:
                    gi = (y * w + x) % tex_len
                    shade *= 0.94 + 0.12 * texture[gi]
            else:
                shade *= (1.0 - 0.22 * t * dist)
            c = (col[0] * shade, col[1] * shade, col[2] * shade)
            if snow:
                # снег на верхней части хребта и на пологих участках
                above = snow_line - y
                sn = _cl((above / max(1.0, amp * 0.85))) * _cl(1.0 - abs(slope) * 0.7)
                sn = sn * sn
                if sn > 0.01:
                    lift = 0.75 + 0.5 * lam
                    c = (_lerp(c[0], snow_col[0] * lift, sn),
                         _lerp(c[1], snow_col[1] * lift, sn),
                         _lerp(c[2], snow_col[2] * lift * 1.02, sn))
            if sand:
                # пустыня: светлая, с косой штриховкой барханов
                c = _mul3(c, 1.25)
            _over(buf, (y * w + x) * 3, c, cov)


# ---------------------------------------------------------------------------
# Вода
# ---------------------------------------------------------------------------


def _water(buf, w, h, noise, rng, sky, horizon, haze, tod):
    """Вода: отражение неба + горизонтальные валы + мягкая солнечная дорожка."""
    y_start = max(0, int(horizon))
    if y_start >= h - 2:
        return
    wh = h - y_start
    is_night = tod == "night"
    sun_x = sky.sun_x
    sun_col = sky.sun_col_lin
    inten = sky.intensity

    surf = noise.fbm_field(w, wh, max(3.0, w / 55.0), 4, seed=rng.randrange(1, 60000))
    phase = [rng.uniform(0, 6.28) for _ in range(3)]

    for y in range(y_start, h):
        d = (y - y_start) / max(1.0, wh)        # 0 горизонт → 1 камера
        ry = min(wh - 1, y - y_start)
        base_row = (y * w) * 3
        # цвет неба, отражённый в этой полосе воды
        mirror = max(0.0, horizon - (y - horizon) * 0.85)
        sky_r = sky.row_color(min(1.0, (mirror / max(1.0, h)) ** 0.85))
        # вода = отражение неба, приглушённое и затемнённое к камере
        water = _mul3(sky_r, 0.26 + 0.30 * (1.0 - d) ** 1.3)
        # горизонтальные валы: модуляция яркости по строкам
        band = (0.5 + 0.5 * math.sin(d * 26.0 + phase[0])) * 0.5 \
             + (0.5 + 0.5 * math.sin(d * 11.0 + phase[1])) * 0.3 \
             + (0.5 + 0.5 * math.sin(d * 47.0 + phase[2])) * 0.2
        band = _lerp(0.90, 1.16, band)
        water = _mul3(water, band)
        # вблизи вода темнее и «плотнее»
        water = _mul3(water, _lerp(1.0, 0.62, d))
        fres = _cl(0.10 + 0.55 * (1.0 - d) ** 2.2)
        for x in range(w):
            n = surf[ry * w + x]
            # мелкая рябь: лёгкая вариация по x
            v = water
            # рябь: заметнее у камеры, с тонкими волновыми линиями
            rw = (0.86 + 0.28 * n) * (0.90 + 0.20 * d)
            m = rw
            col = (v[0] * m, v[1] * m, v[2] * m)
            # солнечная дорожка: мягкая, без «пятен»
            dx = abs(x / w - sun_x)
            lane = math.exp(-dx * dx * 16.0) * (1.0 - 0.45 * d)
            gl = lane * (0.22 + 0.30 * n) * inten * (0.20 if is_night else 0.45)
            _over(buf, base_row + x * 3,
                  (col[0] + sun_col[0] * gl,
                   col[1] + sun_col[1] * gl,
                   col[2] + sun_col[2] * gl), 1.0)
        # у горизонта вода «сливается» с небом
        if d < 0.25:
            a = (1.0 - d / 0.25) * 0.55
            for x in range(w):
                k = base_row + x * 3
                buf[k] = _lerp(buf[k], haze[0], a)
                buf[k + 1] = _lerp(buf[k + 1], haze[1], a)
                buf[k + 2] = _lerp(buf[k + 2], haze[2], a)


# ---------------------------------------------------------------------------
# Объект: силуэт с контровым светом, взятый из арт-мотивов
# ---------------------------------------------------------------------------


_SUBJECT_MAP = {
    "quadruped": "animal", "bird": "bird", "house": "house", "lighthouse": "lighthouse",
    "ship": "ship", "tree": "tree", "bust": "person", "castle": "castle",
    "palm": "palm", "fish": "fish", "butterfly": "butterfly", "dragon": "dragon",
    "car": "car",
}



_FUR = {
    "cat": (0.075, 0.078, 0.090), "dog": (0.090, 0.062, 0.034),
    "wolf": (0.062, 0.066, 0.074), "fox": (0.150, 0.055, 0.012),
    "lion": (0.135, 0.080, 0.022), "horse": (0.070, 0.044, 0.026),
    "quadruped": (0.080, 0.068, 0.055), "animal": (0.085, 0.072, 0.052),
}

_SYMBOLS = {"heart", "sword", "crown", "skull", "clock", "book", "guitar",
            "eye", "planet", "castle", "island", "waterfall"}


def _blur_mask(mask, w, h, passes=2):
    """Размытие карты покрытия: из «плоской маски» получается карта толщины."""
    cur = list(mask)
    for _ in range(passes):
        nxt = [0.0] * (w * h)
        for y in range(h):
            row = y * w
            up = (y - 1) * w if y > 0 else row
            dn = (y + 1) * w if y < h - 1 else row
            for x in range(w):
                l = x - 1 if x > 0 else x
                r = x + 1 if x < w - 1 else x
                nxt[row + x] = (cur[row + l] + cur[row + r] +
                                cur[up + x] + cur[dn + x] + cur[row + x] * 2.0) / 6.0
        cur = nxt
    return cur


def _subject(buf, w, h, noise, rng, concepts, sky, horizon, haze, depth):
    kinds = []
    for c in concepts:
        from fotkamodel import CONCEPTS
        layer = CONCEPTS[c]["layer"]
        if layer == "subject":
            kinds.append(c)
    # если героя нет — берём средний план (дерево, дом, корабль, цветы)
    if not kinds:
        for c in concepts:
            from fotkamodel import CONCEPTS
            if CONCEPTS[c]["layer"] == "mid":
                kinds.append(c)
    if not kinds:
        if "house" in concepts:
            kinds = ["house"]
        elif "ship" in concepts:
            kinds = ["ship"]
        elif "lighthouse" in concepts:
            kinds = ["lighthouse"]
        elif "castle" in concepts:
            kinds = ["castle"]
        else:
            return

    def _paint(kind, sc=1.0, dx=0.0):
        scale = (w / 512.0) * sc
        mw = w
        mask = bytearray(mw * h * 4)
        mod = AR
        silh = (255, 255, 255)
        P = {k: (255, 255, 255) for k in sky.P}   # маска: всё белое
        S = dict(complexity=0.0, glow=0.0)
        ground = horizon + h * 0.055          # чуть ниже линии горизонта
        try:
            if kind in ("mountain", "sea") or kind in _SUBJECT_MAP:
                pass
            if kind == "quadruped" or kind in ("cat", "dog", "wolf", "fox", "lion",
                                               "horse", "animal"):
                mod.m_quadruped(mask, mw, h, rng, P, S, ground, silh, species=kind, x=w * 0.42, scale=scale * 0.9)
            elif kind == "bird" or kind in ("owl",):
                mod.m_bird(mask, mw, h, rng, P, S, ground, silh, x=w * (0.55 + dx),
                           y=h * 0.30, scale=scale * 0.9, flying=True)
            elif kind == "bust" or kind == "person":
                mod.m_bust(mask, mw, h, rng, P, S, ground, silh, x=w * (0.45 + dx), scale=scale)
            elif kind == "house":
                mod.m_house(mask, mw, h, rng, P, S, ground, silh, scale=scale * 1.1)
            elif kind == "lighthouse":
                mod.m_lighthouse(mask, mw, h, rng, P, S, ground, silh, sea=True)
            elif kind == "ship":
                mod.m_ship(mask, mw, h, rng, P, S, ground, silh, scale=scale)
            elif kind == "fir":
                mod.m_fir(mask, mw, h, rng, P, S, ground, silh,
                          x=w * (0.45 + dx + rng.uniform(-0.05, 0.05)),
                          scale=max(0.6, sc * 1.0))
            elif kind == "tree":
                mod.m_tree(mask, mw, h, rng, P, S, ground, silh,
                           x=w * (0.45 + dx + rng.uniform(-0.06, 0.06)),
                           scale=max(0.55, sc * 1.0))
            elif kind == "castle":
                mod.m_castle(mask, mw, h, rng, P, S, ground, silh)
            elif kind == "palm":
                mod.m_palm(mask, mw, h, rng, P, S, ground, silh, scale=scale * 1.4)
            elif kind == "fish":
                mod.m_fish(mask, mw, h, rng, P, S, ground, silh,
                           x=w * (0.45 + dx), y=horizon + h * 0.12)
            elif kind == "dragon":
                mod.m_dragon(mask, mw, h, rng, P, S, ground, silh, x=w * (0.45 + dx), scale=scale)
            elif kind == "car":
                mod.m_car(mask, mw, h, rng, P, S, ground, silh)
            elif kind == "flower":
                for k in range(3):
                    mod.m_flower(mask, mw, h, rng, P, S, ground,
                                 x=w * (0.25 + 0.25 * k + dx + rng.uniform(-0.04, 0.04)),
                                 scale=scale * 1.1)
            elif kind == "palm":
                mod.m_palm(mask, mw, h, rng, P, S, ground, silh, x=w * 0.6, scale=scale * 1.3)
            elif kind == "butterfly":
                mod.m_butterfly(mask, mw, h, rng, P, S, ground, silh, x=w * (0.5 + dx), y=h * 0.4)
            elif kind == "island":
                mod.m_island(mask, mw, h, rng, P, S, horizon, silh, scale=max(1.5, sc))
            elif kind == "waterfall":
                mod.m_waterfall(mask, mw, h, rng, P, S, horizon, silh)
            elif kind in _SYMBOLS:
                # символьные мотивы (сердце, меч, корона…) — в кадре, крупно
                getattr(mod, "m_" + kind)(mask, mw, h, rng, P, S, horizon, silh,
                                          scale=max(0.8, scale * 1.25))
            else:
                pass
        except Exception:
            pass

        # посадка на землю: низ маски должен касаться земли
        bottom = -1
        for y in range(h - 1, -1, -1):
            row = y * w * 4
            if any(mask[row + x * 4] > 40 for x in range(0, w, 2)):
                bottom = y
                break
        if bottom > 0:
            dy = int(ground + h * 0.02) - bottom
            if dy != 0 and kind not in ("island", "waterfall"):
                shifted = bytearray(len(mask))
                for y in range(h):
                    sy = y - dy
                    if 0 <= sy < h:
                        shifted[y * w * 4:(y + 1) * w * 4] = mask[sy * w * 4:(sy + 1) * w * 4]
                mask = shifted

        cov = [0.0] * (w * h)
        for y in range(h):
            for x in range(w):
                cov[y * w + x] = mask[(y * w + x) * 4] / 255.0
        return cov

    def _draw_object(kind):
        cov_map = _paint(kind)
        _shade(cov_map, kind)

    def _shade(cov_map, kind):
        # тонкие штрихи (ветви, листья пальмы, стволы) при 256px тоньше пикселя —
        # слегка утолщаем маску, иначе они «съедаются» полупрозрачностью
        fat = list(cov_map)
        for y in range(h):
            row = y * w
            up = (y - 1) * w if y > 0 else row
            dn = (y + 1) * w if y < h - 1 else row
            for x in range(w):
                i = row + x
                v = fat[i]
                if v < 0.05:
                    continue
                if x > 0 and fat[row + x - 1] < v: cov_map[row + x - 1] = max(cov_map[row + x - 1], v * 0.9)
                if x < w - 1 and fat[row + x + 1] < v: cov_map[row + x + 1] = max(cov_map[row + x + 1], v * 0.9)
                if fat[up + x] < v: cov_map[up + x] = max(cov_map[up + x], v * 0.9)
                if fat[dn + x] < v: cov_map[dn + x] = max(cov_map[dn + x], v * 0.9)
        if kind in ("tree", "fir", "forest", "flower", "palm", "cactus"):
            # растения — плотные объекты: тонкие ветки не должны быть «призрачными»
            for i in range(len(cov_map)):
                v = cov_map[i]
                if v > 0.07:
                    cov_map[i] = 1.0
                elif v > 0.02:
                    cov_map[i] = 0.55
            trunk = list(cov_map)
            filled = _blur_mask(cov_map, w, h, passes=6)
            for i in range(len(filled)):
                crown = _cl((filled[i] - 0.10) * 3.2)
                cov_map[i] = max(trunk[i], crown * 0.94)
        # внешний контур: сильно размытая маска даёт «тело» объекта без листвы
        outer = _blur_mask(cov_map, w, h, passes=9)
        for i in range(len(outer)):
            pass

        # центр ствола: средняя x плотной нижней части объекта
        trunk_x = w * 0.5
        _rows = [y for y in range(h) if cov_map[y * w + w // 2] > 0.5]
        if _rows:
            low = max(_rows)
            xs = [x for x in range(w) if cov_map[low * w + x] > 0.5]
            if xs:
                trunk_x = sum(xs) / len(xs)

        # ---- объём: маска → карта толщины → нормали → затенение ----
        height = _blur_mask(cov_map, w, h, passes=3)
        height2 = _blur_mask(height, w, h, passes=2)
        sun_x = sky.sun_x
        sun_col = sky.sun_col_lin
        sun_dx = 1.0 if sun_x > 0.5 else -1.0
        sun_dy = -0.6

        # контактная тень под объектом (мягкая, радиальная)
        y_from = max(0, int(horizon) - int(h * 0.02))
        for y in range(y_from, h):
            for x in range(w):
                i = y * w + x
                if cov_map[i] > 0.30:
                    continue
                near = 0.0
                for dx in (-3, 0, 3):
                    for dy in (-2, 0, 2):
                        xx, yy = x + dx, y + dy
                        if 0 <= xx < w and 0 <= yy < h:
                            v = cov_map[yy * w + xx]
                            if v > near:
                                near = v
                if near > 0.25:
                    k = i * 3
                    a = near * 0.35
                    buf[k] *= (1.0 - a)
                    buf[k + 1] *= (1.0 - a * 0.98)
                    buf[k + 2] *= (1.0 - a * 0.9)

        # сам объект: материал зависит от того, что рисуем
        is_plant = kind in ("tree", "fir", "forest", "flower", "palm", "cactus")
        SYM_COL = {
            "heart": (0.46, 0.035, 0.07), "sword": (0.42, 0.45, 0.50),
            "crown": (0.52, 0.38, 0.07), "clock": (0.48, 0.38, 0.22),
            "book": (0.42, 0.10, 0.12), "guitar": (0.48, 0.24, 0.08),
            "skull": (0.62, 0.60, 0.52), "eye": (0.30, 0.42, 0.55),
            "castle": (0.34, 0.32, 0.36),
            "waterfall": (0.16, 0.34, 0.52), "island": (0.10, 0.30, 0.10),
        }
        if is_plant:
            base_dark = (0.014, 0.042, 0.018)                                    # листва
            trunk_col = (0.026, 0.018, 0.012)                                     # ствол
        elif kind in _FUR:
            # мех: основной тон + чуть воздуха сцены, но остаётся тёмным силуэтом
            base_dark = _FUR[kind]
        elif kind in SYM_COL:
            base_dark = SYM_COL[kind]                                            # свой цвет
        else:
            base_dark = _lerp3(_mul3(haze, 0.22), (0.010, 0.014, 0.022), 0.80)   # тело
        inten = sky.intensity
        texfield = noise.fbm_field(w, h, 2.4, 3, seed=rng.randrange(1, 60000))
        for y in range(h):
            for x in range(w):
                i = y * w + x
                cov = cov_map[i]
                if cov <= 0.01:
                    continue
                hx = height[y * w + min(w - 1, x + 1)] - height[y * w + max(0, x - 1)]
                hy = height[min(h - 1, y + 1) * w + x] - height[max(0, y - 1) * w + x]
                thick = height2[i]
                if kind in SYM_COL:
                    thick = cov * 0.35 + height2[i] * 0.75
                if is_plant:
                    thick = cov  # листва непрозрачная: объём только по краю
                # ламберт: нормаль к «форме» + свет сбоку
                diff = (hx * sun_dx + hy * sun_dy) * 3.6
                lam = _cl(0.30 + 0.75 * thick + diff)
                # контровой ободок по краю маски
                edge = 1.0 - _cl(thick * 2.4)
                rim = edge * edge * 0.85
                if is_plant:
                    # листва: объём мягкий, ободок только по внешнему контуру дерева
                    is_trunk = cov > 0.85 and height2[i] < 0.66 and abs(x - trunk_x) < w * 0.035
                    body = trunk_col if is_trunk else base_dark
                    edge_out = _cl((0.42 - outer[i]) * 3.2)
                    rim2 = edge_out * edge_out * cov
                    shade = 0.62 + 0.55 * cov + diff * 0.45
                    shade = max(0.32, min(1.5, shade))
                    rk = 0.22 * inten
                    col = (body[0] * shade + min(sun_col[0], 0.7) * rim2 * rk,
                           body[1] * shade + min(sun_col[1], 0.7) * rim2 * rk,
                           body[2] * shade + min(sun_col[2], 0.7) * rim2 * rk)
                elif kind in _FUR:
                    # шерсть: тёмная масса, свет только на верхней части спины
                    grain = (texfield[i] - 0.5) * 0.20
                    sh = 0.38 + 0.55 * lam + grain
                    sh = max(0.18, min(1.15, sh))
                    rk = rim * 0.30 * inten
                    col = (base_dark[0] * sh + min(sun_col[0], 0.6) * rk,
                           base_dark[1] * sh + min(sun_col[1], 0.6) * rk,
                           base_dark[2] * sh + min(sun_col[2], 0.6) * rk)
                elif kind in SYM_COL:
                    # матовый материал: мягкий свет + мелкое зерно, без «неона»
                    grain = (texfield[i] - 0.5) * 0.16
                    sh = 0.62 + 0.42 * lam + grain
                    sh = max(0.25, min(1.55, sh))
                    col = (base_dark[0] * sh + sun_col[0] * rim * 0.75 * inten,
                           base_dark[1] * sh + sun_col[1] * rim * 0.75 * inten,
                           base_dark[2] * sh + sun_col[2] * rim * 0.75 * inten)
                else:
                    col = (
                        base_dark[0] * (0.5 + lam * 1.9) + sun_col[0] * rim * 0.7 * inten,
                        base_dark[1] * (0.5 + lam * 1.9) + sun_col[1] * rim * 0.7 * inten,
                        base_dark[2] * (0.5 + lam * 1.9) + sun_col[2] * rim * 0.7 * inten,
                    )
                _over(buf, i * 3, col, cov)
                depth[i] = 0.02

    # ---------------------------------------------------------------------------
    # Погода
    # ---------------------------------------------------------------------------


    _draw_object(kinds[0])
    # спутники: второй/третий объект меньше и в стороне (напр. «дом и дерево»)
    for idx, k in enumerate(kinds[1:3]):
        side = -0.24 if (idx % 2 == 0) else 0.24
        cov2 = _paint(k, sc=0.55, dx=side)
        _shade(cov2, k)

def _rain(buf, w, h, rng, tod):
    dim = 0.55 if tod == "night" else 0.75
    for i in range(len(buf)):
        buf[i] *= dim
    n = int(w * h * 0.0012)
    for _ in range(n):
        x = rng.randrange(w)
        y = rng.randrange(h)
        ln = rng.randint(6, 22)
        a = rng.uniform(0.25, 0.7)
        for k in range(ln):
            yy = y + k
            xx = x + int(k * 0.25)
            if yy >= h or xx >= w:
                break
            i = (yy * w + xx) * 3
            buf[i] += a
            buf[i + 1] += a
            buf[i + 2] += a * 1.05


def _snow(buf, w, h, rng):
    n = int(w * h * 0.0022)
    for _ in range(n):
        x = rng.randrange(w)
        y = rng.randrange(h)
        r = rng.choice((0.8, 1.2, 1.8))
        _disc(buf, w, h, x, y, r, (0.95, 0.96, 1.0), soft=1.4)


def _fog(buf, w, h, rng, horizon, strength=1.0):
    fog_col = (0.60, 0.61, 0.64)
    for y in range(h):
        t = abs(y - horizon) / max(1.0, h * 0.6)
        a = _cl(0.55 - t * 0.45) * 0.85 * strength
        if a <= 0.01:
            continue
        for x in range(w):
            k = (y * w + x) * 3
            buf[k] = _lerp(buf[k], fog_col[0], a)
            buf[k + 1] = _lerp(buf[k + 1], fog_col[1], a)
            buf[k + 2] = _lerp(buf[k + 2], fog_col[2], a)



def _foreground(buf, w, h, noise, rng, sky, horizon):
    """Трава у самой камеры: рваная кромка без ступеней."""
    blade = noise.fbm_field(w, h, max(2.0, w / 120.0), 3, seed=rng.randrange(1, 60000))
    dark = _mul3(_lin(sky.P["ground"]), 0.22)
    light = _lerp3(_lin(sky.P["secondary"]), (0.09, 0.12, 0.06), 0.50)
    y_from = int(h * 0.82)
    span = max(1.0, h - y_from)
    for y in range(y_from, h):
        t = (y - y_from) / span
        row = (y * w) * 3
        for x in range(w):
            n = blade[y * w + x]
            # травинки: кромка по шуму, плавно уходит вниз
            edge = n * 0.8 + t * 0.6
            a = _cl((edge - 0.45) * 2.2) * _sm(t * 1.6) * 0.9
            if a <= 0.02:
                continue
            c = _lerp3(dark, light, 0.15 + 0.70 * n)
            _over(buf, row + x * 3, c, a)


# ---------------------------------------------------------------------------
# Оптика
# ---------------------------------------------------------------------------


def _blur_pass(buf, w, h, radius):
    """Горизонтально-вертикальный box-blur по копии."""
    r = max(1, int(radius))
    tmp = [0.0] * len(buf)
    norm = 1.0 / (2 * r + 1)
    for y in range(h):
        row = (y * w) * 3
        for ch in range(3):
            acc = 0.0
            for x in range(-r, r + 1):
                acc += buf[row + _cl(x, 0, w - 1).__int__() * 3 + ch] if False else buf[row + (0 if x < 0 else (w - 1 if x >= w else x)) * 3 + ch]
            for x in range(w):
                tmp[row + x * 3 + ch] = acc * norm
                add = buf[row + (min(w - 1, x + r)) * 3 + ch]
                sub = buf[row + (max(0, x - r)) * 3 + ch]
                acc += add - sub
    out = [0.0] * len(buf)
    for x in range(w):
        col = x * 3
        for ch in range(3):
            acc = 0.0
            for y in range(-r, r + 1):
                acc += tmp[(0 if y < 0 else (h - 1 if y >= h else y)) * w * 3 + col + ch]
            for y in range(h):
                out[(y * w) * 3 + col + ch] = acc * norm
                acc += tmp[(min(h - 1, y + r) * w) * 3 + col + ch] - tmp[(max(0, y - r) * w) * 3 + col + ch]
    return out


def _dof(buf, w, h, depth, amount=0.5):
    """Лёгкая глубина резкости: дальний фон мягче."""
    blurred = _blur_pass(buf, w, h, 2)
    for y in range(h):
        for x in range(w):
            i = y * w + x
            dz = _cl(1.0 - depth[i])          # 0 близко, 1 далеко
            a = dz * dz * amount * 0.9
            if a <= 0.01:
                continue
            k = i * 3
            buf[k] = _lerp(buf[k], blurred[k], a)
            buf[k + 1] = _lerp(buf[k + 1], blurred[k + 1], a)
            buf[k + 2] = _lerp(buf[k + 2], blurred[k + 2], a)


def _bloom(buf, w, h, threshold=1.0, strength=0.4, occ=None):
    """Ореол от ярких участков (как у настоящей оптики)."""
    src = [0.0] * len(buf)
    for i in range(len(buf)):
        v = buf[i]
        src[i] = max(0.0, v - threshold)
    if not any(src):
        return
    small = _blur_pass(src, w, h, max(2, w // 120))
    small = _blur_pass(small, w, h, max(2, w // 90))
    n3 = len(buf) // 3
    for i in range(len(buf)):
        k = 1.0
        if occ is not None and i // 3 < n3 and occ[i // 3] < 0.3:
            k = 0.15          # объект закрывает свет: ореол не протекает сквозь него
        buf[i] += small[i] * strength * k


def _tonemap(buf, w, h, P, tod, theta, rng):
    """ACES-подобная кривая + баланс белого + зерно → 8-битный RGBA."""
    out = bytearray(w * h * 4)
    bright = 1.0 + theta.get("bright", 0.0) * 0.55
    sat = 1.0 + theta.get("sat", 0.0) * 0.8
    con = 1.0 + theta.get("contrast", 0.0) * 0.6
    warm = theta.get("warmth", 0.0)
    # киноплёночный оттенок по времени суток
    if tod == "sunset":
        wb = (1.06, 1.00, 0.94)
    elif tod == "night":
        wb = (0.94, 0.98, 1.10)
    elif tod == "dawn":
        wb = (1.03, 1.00, 1.03)
    else:
        wb = (1.01, 1.00, 0.99)
    wb = (wb[0] * (1 + warm * 0.25), wb[1] * (1 + warm * 0.08), wb[2] * (1 - warm * 0.25))
    expo = bright * (0.85 if tod != "night" else 2.6)

    cy = h * 0.5
    cx = w * 0.5
    inv_r2 = 1.0 / (cx * cx + cy * cy)
    rng_g = rng
    for y in range(h):
        dy = y - cy
        row = y * w
        for x in range(w):
            k = (row + x) * 3
            v = (buf[k] * wb[0] * expo,
                 buf[k + 1] * wb[1] * expo,
                 buf[k + 2] * wb[2] * expo)
            # лёгкая дисторсия света — как у дешёвой оптики: холодные тени
            lum = 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2]
            if con != 1.0:
                v = ((v[0] - lum) * con + lum, (v[1] - lum) * con + lum, (v[2] - lum) * con + lum)
            if sat != 1.0:
                lum = 0.2126 * v[0] + 0.7152 * v[1] + 0.0722 * v[2]
                v = (lum + (v[0] - lum) * sat, lum + (v[1] - lum) * sat, lum + (v[2] - lum) * sat)
            # ACES-фильмик
            r = _aces(v[0])
            g = _aces(v[1])
            b = _aces(v[2])
            # виньетка
            dx = x - cx
            vig = 1.0 - 0.30 * ((dx * dx + dy * dy) * inv_r2) ** 1.2
            r *= vig
            g *= vig
            b *= vig
            # зерно, сильнее в тенях
            grain_amt = 0.022 if tod == "night" else 0.034
            gs = (rng_g.random() - 0.5) * (grain_amt - 0.02 * _cl(r))
            r += gs
            g += gs * 0.9
            b += gs * 1.05
            o = (row + x) << 2
            out[o] = _srgb(r)
            out[o + 1] = _srgb(g)
            out[o + 2] = _srgb(b)
            out[o + 3] = 255
    return out


def _aces(x):
    if x <= 0.0:
        return 0.0
    a, b, c, d, e = 2.51, 0.03, 2.43, 0.59, 0.14
    v = (x * (a * x + b)) / (x * (c * x + d) + e)
    return _cl(v)
