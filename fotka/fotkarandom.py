#!/usr/bin/env python3
"""Фотка Random — кадры, которых нет ни в наборе, ни в промптах.

Обычные режимы рисуют по готовым шаблонам: «дерево», «горы», «кошка».
Этот режим собирает **новый** мир из случайных решений:

  * другая физика света — до трёх источников, свои веса и цвета;
  * другая планета — небо не из палитр, а из случайных кривых;
  * другая геометрия — сцена из случайных слоёв (плоскости, купола, кольца,
    башни, парящие камни), а не «лес у моря»;
  * другие существа — тело из случайной палитры форм: ядро, сегменты, щупы,
    крылья, глаза. Они не из датасета и не повторяют набор животных;
  * другая оптика — сдвиг объектива, виньетка, хроматические края, зерно.

Всё детерминировано seed: тот же seed — тот же мир.
"""

import math
import random

from fotkaphoto import Noise, _lin, _over


# ---------------------------------------------------------------------------
# Палитра, которой нет в готовых наборах: цвет из цветового круга
# ---------------------------------------------------------------------------

def _hsv(h, s, v):
    h = h % 1.0
    i = int(h * 6)
    f = h * 6 - i
    p = v * (1 - s)
    q = v * (1 - f * s)
    t = v * (1 - (1 - f) * s)
    r, g, b = [(v, t, p), (q, v, p), (p, v, t), (p, q, v), (t, p, v), (v, p, q)][i % 6]
    return (r, g, b)


def _rand_palette(rng):
    """5–7 цветов из круга, связанных одним настроением."""
    base_h = rng.random()
    scheme = rng.choice(["analog", "split", "triad", "mono", "duo"])
    if scheme == "analog":
        hues = [base_h + k * rng.uniform(0.04, 0.10) for k in range(5)]
    elif scheme == "split":
        hues = [base_h, base_h + 0.5, base_h + 0.44, base_h + 0.56, base_h + 0.06]
    elif scheme == "triad":
        hues = [base_h, base_h + 1 / 3, base_h + 2 / 3, base_h + 0.05, base_h + 0.38]
    elif scheme == "duo":
        hues = [base_h, base_h, base_h + 0.5, base_h + 0.5, base_h + 0.02]
    else:
        hues = [base_h + k * 0.015 for k in range(5)]
    sat_hi = rng.uniform(0.35, 0.95)
    val_hi = rng.uniform(0.55, 1.0)
    cols255 = []
    for i, h in enumerate(hues):
        s = sat_hi * rng.uniform(0.45, 1.0)
        v = val_hi * rng.uniform(0.60, 1.0)
        cols255.append(tuple(int(round(255 * x)) for x in _hsv(h, s, v)))
    dark = tuple(int(round(255 * x)) for x in
                 _hsv(base_h + rng.uniform(-0.03, 0.03), rng.uniform(0.3, 0.8),
                      rng.uniform(0.05, 0.22)))
    light = tuple(int(round(255 * x)) for x in
                  _hsv(cols255[0][0], rng.uniform(0.02, 0.25), rng.uniform(0.85, 1.0)))
    cols = cols255
    return dict(cols=cols, dark=dark, light=light, base_h=base_h, scheme=scheme)


# ---------------------------------------------------------------------------
# Небо: своя кривая, до трёх светил
# ---------------------------------------------------------------------------

def _sky(buf, w, h, rng, pal, lights):
    cols = pal["cols"]
    n_stops = rng.randint(2, 4)
    ts = [0.0] + sorted(rng.uniform(0.05, 0.95) for _ in range(n_stops)) + [1.0]
    cs = [_lin(cols[i % len(cols)]) for i in range(len(ts))]
    # склон неба: иногда светлое снизу, иногда наоборот
    flip = rng.random() < 0.25
    gamma = rng.uniform(0.6, 1.6)
    rows = []
    for y in range(h):
        t = (y / max(1, h)) ** gamma
        if flip:
            t = 1.0 - t
        col = cs[-1]
        for i in range(len(ts) - 1):
            if ts[i] <= t <= ts[i + 1]:
                k = (t - ts[i]) / max(1e-6, ts[i + 1] - ts[i])
                a, b = cs[i], cs[i + 1]
                col = (a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k,
                       a[2] + (b[2] - a[2]) * k)
                break
        rows.append(col)
    for y in range(h):
        base = rows[y]
        off = y * w * 3
        for x in range(w):
            k = off + x * 3
            buf[k] = base[0]
            buf[k + 1] = base[1]
            buf[k + 2] = base[2]
    # светила: диски + гало
    for (lx, ly, lr, lcol, inten) in lights:
        cx, cy = lx * w, ly * h
        rad = lr * h
        rr = max(2, int(rad * 9))
        for y in range(max(0, int(cy - rr)), min(h, int(cy + rr))):
            for x in range(max(0, int(cx - rr)), min(w, int(cx + rr))):
                d = math.hypot(x - cx, y - cy) / max(1.0, rad)
                if d > 9:
                    continue
                g = inten * (1.0 / (1.0 + d * d * 3.0)) ** 2
                if d < 1.0:
                    g += (1.0 - d) * inten
                k = (y * w + x) * 3
                buf[k] += lcol[0] * g
                buf[k + 1] += lcol[1] * g
                buf[k + 2] += lcol[2] * g
    # ровные градиенты на 8 битах дают полосы — разбиваем их мелким шумом
    amp = 0.006
    for i in range(len(buf)):
        buf[i] += (rng.random() - 0.5) * amp


# ---------------------------------------------------------------------------
# Слои сцены: свободная геометрия, а не «лес/горы/город»
# ---------------------------------------------------------------------------

def _silhouette(buf, w, h, rng, prof, col, base_y, alpha=1.0, rim=None,
                haze=None, haze_amt=0.0, tex=None):
    """Заливка под кривой prof (снизу вверх) с дымкой и текстурой материала."""
    tex_field = tex or [0.5] * (w * h)
    for x in range(w):
        top = base_y - prof[x] * h
        t0 = max(0, int(top))
        for y in range(t0, h):
            k = (y * w + x) * 3
            n = tex_field[y * w + x]
            # материал: светлее у кромки (свет с неба), темнее в глубине
            depth = min(1.0, (y - t0) / max(6.0, h * 0.35))
            shade = (1.0 - 0.45 * depth) * (0.75 + 0.5 * n)
            c = (col[0] * shade, col[1] * shade, col[2] * shade)
            if haze is not None:
                c = (c[0] + (haze[0] - c[0]) * haze_amt,
                     c[1] + (haze[1] - c[1]) * haze_amt,
                     c[2] + (haze[2] - c[2]) * haze_amt)
            if rim is not None and y - t0 < 2:
                c = (rim[0], rim[1], rim[2])
            dith = (rng.random() - 0.5) * 0.004
            buf[k] = buf[k] * (1 - alpha) + (c[0] + dith) * alpha
            buf[k + 1] = buf[k + 1] * (1 - alpha) + (c[1] + dith) * alpha
            buf[k + 2] = buf[k + 2] * (1 - alpha) + (c[2] + dith) * alpha


def _prof_line(w, h, rng, amp, freq, rough):
    """Кривая рельефа: сумма синусов + сглаженный шум (без пиксельных зубцов)."""
    ph = [rng.uniform(0, 6.28) for _ in range(5)]
    oct_n = rng.randint(2, 5)
    noise = Noise(rng.randrange(1, 99999))
    field = noise.fbm_field(w, 1, max(2.0, w / (freq * 6.0)), oct_n,
                            seed=rng.randrange(1, 99999))
    out = []
    for x in range(w):
        t = x / max(1, w)
        v = 0.0
        for i in range(4):
            v += math.sin(t * freq * (i + 1) * 6.28 + ph[i]) / (i + 1)
        n = field[x] - 0.5
        out.append((v * 0.5 + n * 2.2 * rough) * amp)
    return out


def _ring_shape(buf, w, h, cx, cy, r_outer, r_inner, col, alpha=1.0, tilt=0.35):
    for y in range(max(0, int(cy - r_outer * 1.2)), min(h, int(cy + r_outer * 1.2))):
        for x in range(max(0, int(cx - r_outer * 1.3)), min(w, int(cx + r_outer * 1.3))):
            dx = (x - cx) / max(1.0, r_outer)
            dy = (y - cy) / max(1.0, r_outer * tilt)
            d = math.hypot(dx, dy)
            if r_inner / r_outer <= d <= 1.0:
                k = (y * w + x) * 3
                edge = min(1.0, (1.0 - abs(d - (r_inner / r_outer + 1) / 2) * 2.4))
                a = alpha * max(0.0, edge)
                buf[k] = buf[k] * (1 - a) + col[0] * a
                buf[k + 1] = buf[k + 1] * (1 - a) + col[1] * a
                buf[k + 2] = buf[k + 2] * (1 - a) + col[2] * a


def _floating_rocks(buf, w, h, rng, noise, col, n, horizon, rim=None):
    for _ in range(n):
        cx = rng.uniform(0, w)
        cy = rng.uniform(h * 0.15, horizon * 1.05)
        rx = w * rng.uniform(0.02, 0.09)
        ry = rx * rng.uniform(0.4, 1.1)
        seed = rng.randrange(1, 99999)
        nz = Noise(seed)
        field = nz.fbm_field(max(2, int(rx * 2) + 2), max(2, int(ry * 2) + 2), 3, 2, seed=seed)
        fw = max(2, int(rx * 2) + 2)
        fh = max(2, int(ry * 2) + 2)
        for y in range(max(0, int(cy - ry)), min(h, int(cy + ry))):
            for x in range(max(0, int(cx - rx)), min(w, int(cx + rx))):
                dx = (x - cx) / rx
                dy = (y - cy) / ry
                if dx * dx + dy * dy > 1.0:
                    continue
                n = field[min(fh - 1, int((y - (cy - ry)) / (2 * ry) * fh)) * fw +
                          min(fw - 1, int((x - (cx - rx)) / (2 * rx) * fw))]
                if n < 0.35:
                    continue
                shade = 0.55 + 0.65 * n
                k = (y * w + x) * 3
                buf[k] = buf[k] * 0.15 + col[0] * shade
                buf[k + 1] = buf[k + 1] * 0.15 + col[1] * shade
                buf[k + 2] = buf[k + 2] * 0.15 + col[2] * shade


def _towers(buf, w, h, rng, col, horizon, n, tex=None, light_col=None):
    """Структуры на горизонте: плотные, с градиентом и деталями, а не серые полосы."""
    tex = tex or [0.5] * (w * h)
    for _ in range(n):
        cx = rng.uniform(w * 0.04, w * 0.96)
        tw = w * rng.uniform(0.012, 0.040)
        th = h * rng.uniform(0.10, 0.42)
        top = horizon - th
        lean = rng.uniform(-0.3, 0.3)
        tint = rng.uniform(0.75, 1.25)
        base = (col[0] * tint, col[1] * tint, col[2] * tint)
        band = rng.uniform(3.0, 12.0)          # «этажи»
        tint2 = _hsv((pal_h + rng.uniform(-0.05, 0.05)) % 1.0,
                     rng.uniform(0.2, 0.7), rng.uniform(0.12, 0.35)) if False else None
        for y in range(max(0, int(top)), min(h, int(horizon + h * 0.45))):
            t = (y - top) / max(1.0, th)
            if t > 1.25:
                continue
            shrink = 1.0 - 0.25 * (1.0 - min(1.0, t))
            x0 = cx - tw * shrink * (1.0 + lean * (1 - min(1.0, t)))
            x1 = cx + tw * shrink * (1.0 - lean * (1 - min(1.0, t)))
            # свет: левый край светлее (светило слева), к низу темнее
            for x in range(max(0, int(x0)), min(w, int(x1))):
                fx = (x - x0) / max(1.0, x1 - x0)
                shade = (0.30 + 1.30 * (1.0 - fx) ** 1.5) * (1.25 - 0.60 * min(1.0, t))
                shade *= 1.0 + 0.20 * math.sin(t * 40.0)
                n_ = tex[y * w + x]
                shade *= 0.9 + 0.2 * n_
                # редкие «окна»/полосы
                if rng.random() < 0.0:
                    pass
                k = (y * w + x) * 3
                buf[k] = base[0] * shade
                buf[k + 1] = base[1] * shade
                buf[k + 2] = base[2] * shade
        # горизонтальные членения — читаются как этажи
        k_top = max(0, int(top))
        y = k_top + band
        while y < min(h, int(horizon + h * 0.45)):
            a = 0.18
            for x in range(max(0, int(cx - tw * 1.1)), min(w, int(cx + tw * 1.1))):
                k = (int(y) * w + x) * 3
                buf[k] *= (1 - a)
                buf[k + 1] *= (1 - a)
                buf[k + 2] *= (1 - a)
            y += band * rng.uniform(0.8, 1.4)


# ---------------------------------------------------------------------------
# Существа: тело из случайных частей (не из набора животных)
# ---------------------------------------------------------------------------

def _creature(buf, w, h, rng, pal, cx, cy, scale, light_col):
    """Собирает существо из ядра, сегментов, щупов, крыльев и глаз."""
    cols = pal["cols"]
    # тело должно читаться на фоне: берём цвет и сильно притемняем,
    # иначе существо растворяется в небе того же тона
    c0 = _lin(cols[rng.randrange(len(cols))])
    c1 = _lin(cols[rng.randrange(len(cols))])
    body_c = tuple(c * rng.uniform(0.06, 0.18) for c in c0)
    accent = tuple(c * rng.uniform(0.25, 0.50) for c in c1)
    # контурная подсветка среды: существо читается на любом фоне
    rmul = rng.uniform(0.55, 1.0)
    dark = pal["dark"]
    S = h * scale
    parts = []          # (x, y, rx, ry, color)

    kind = rng.choice(["worm", "orb", "insect", "leaf", "crystal"])
    n_seg = rng.randint(2, 7)
    if kind == "worm":
        # изогнутое тело из сегментов, сужается к хвосту
        ang = rng.uniform(-0.6, 0.6)
        x, y = cx - S * 0.9, cy
        for i in range(n_seg):
            t = i / max(1, n_seg - 1)
            r = S * (0.34 - 0.20 * t)
            parts.append((x, y, r, r * rng.uniform(0.8, 1.1),
                          body_c if i % 2 == 0 else accent))
            ang += rng.uniform(-0.5, 0.5)
            x += math.cos(ang) * S * 0.34
            y += math.sin(ang) * S * 0.26
    elif kind == "orb":
        parts.append((cx, cy, S * 0.55, S * 0.55, body_c))
        for i in range(rng.randint(3, 6)):
            a = rng.uniform(0, 6.28)
            d = S * rng.uniform(0.35, 0.7)
            parts.append((cx + math.cos(a) * d, cy + math.sin(a) * d * 0.7,
                          S * rng.uniform(0.09, 0.22), S * rng.uniform(0.09, 0.2),
                          accent))
    elif kind == "insect":
        parts.append((cx, cy, S * 0.22, S * 0.5, body_c))
        for s in (-1, 1):
            for i in range(rng.randint(2, 4)):
                r = S * rng.uniform(0.18, 0.36)
                parts.append((cx + s * S * rng.uniform(0.25, 0.6),
                              cy - S * rng.uniform(0.0, 0.5), r, r * 0.7,
                              accent if i % 2 else body_c))
    elif kind == "leaf":
        parts.append((cx, cy, S * 0.18, S * 0.6, body_c))
        for i in range(rng.randint(3, 6)):
            t = rng.uniform(0.2, 1.0)
            parts.append((cx + rng.uniform(-0.35, 0.35) * S * t,
                          cy - S * t, S * 0.16 * (1 - t * 0.5),
                          S * 0.12, accent))
    else:   # crystal
        parts.append((cx, cy, S * 0.34, S * 0.34, body_c))
        for i in range(rng.randint(2, 5)):
            a = rng.uniform(0, 6.28)
            parts.append((cx + math.cos(a) * S * 0.3, cy + math.sin(a) * S * 0.3,
                          S * 0.16, S * 0.05, accent))

    for (px, py, rx, ry, col) in parts:
        x0, x1 = int(px - rx), int(px + rx)
        y0, y1 = int(py - ry), int(py + ry)
        for y in range(max(0, y0), min(h, y1)):
            for x in range(max(0, x0), min(w, x1)):
                dx = (x - px) / max(0.5, rx)
                dy = (y - py) / max(0.5, ry)
                d = math.hypot(dx, dy)
                if d > 1.0:
                    continue
                a = min(1.0, (1.0 - d) * 6.0)
                # подсветка с одной стороны: светило сверху-слева
                lit = 1.0 + 0.55 * (-dx - dy) * 0.5
                if d > 0.72:
                    rim = (d - 0.72) / 0.28
                    col = tuple(c + (lc - c) * rim * rmul
                                for c, lc in zip(col, light_col))
                k = (y * w + x) * 3
                r = col[0] * lit + light_col[0] * 0.10 * max(0.0, -dy)
                g = col[1] * lit + light_col[1] * 0.10 * max(0.0, -dy)
                b = col[2] * lit + light_col[2] * 0.10 * max(0.0, -dy)
                buf[k] = buf[k] * (1 - a) + r * a
                buf[k + 1] = buf[k + 1] * (1 - a) + g * a
                buf[k + 2] = buf[k + 2] * (1 - a) + b * a
    # глаза — не всегда, но часто
    if rng.random() < 0.6:
        n_eye = rng.choice([1, 2, 3, 4])
        for i in range(n_eye):
            ex = cx + (i - (n_eye - 1) / 2) * S * 0.22
            ey = cy - S * rng.uniform(0.05, 0.28)
            er = S * rng.uniform(0.035, 0.08)
            for y in range(max(0, int(ey - er)), min(h, int(ey + er) + 1)):
                for x in range(max(0, int(ex - er)), min(w, int(ex + er) + 1)):
                    if math.hypot(x - ex, y - ey) <= er:
                        k = (y * w + x) * 3
                        buf[k] = light_col[0] * 1.4
                        buf[k + 1] = light_col[1] * 1.4
                        buf[k + 2] = light_col[2] * 1.4


# ---------------------------------------------------------------------------
# Оптика: виньетка, хроматика, зерно, тональная кривая
# ---------------------------------------------------------------------------

def _optics(buf, w, h, rng, pal, seed):
    dark = pal["dark"]
    vig = rng.uniform(0.15, 0.55)
    shift = rng.uniform(0.0, 0.0035)
    cx, cy = w * 0.5, h * 0.5
    inv = 1.0 / max(1.0, math.hypot(cx, cy))
    for y in range(h):
        for x in range(w):
            k = (y * w + x) * 3
            d = math.hypot(x - cx, y - cy) * inv
            v = 1.0 - vig * (d ** 2.2)
            buf[k] *= v
            buf[k + 1] *= v
            buf[k + 2] *= v
            if shift > 0.0005:
                # хроматическая аберрация к краям
                sx = int((x - cx) * shift * 6)
                sy = int((y - cy) * shift * 6)
                xx = min(w - 1, max(0, x + sx))
                yy = min(h - 1, max(0, y + sy))
                k2 = (yy * w + xx) * 3
                buf[k] = buf[k] * 0.94 + buf[k2] * 0.06
    # тональная кривая: приподнятые тени, чуть приглушённые света
    lift = rng.uniform(0.0, 0.08)
    knee = rng.uniform(0.85, 1.0)
    for i in range(0, len(buf), 3):
        for c in range(3):
            v = buf[i + c]
            v = v * knee + lift
            v = 1.0 - math.exp(-max(0.0, v) * rng.uniform(1.0, 1.0))
            buf[i + c] = v
    return buf


def _tonemap(buf, w, h, rng, seed):
    out = bytearray(w * h * 4)
    rng_g = random.Random(seed ^ 0xC0FFEE)
    expo = rng.uniform(0.85, 1.5)
    for y in range(h):
        for x in range(w):
            k = (y * w + x) * 3
            o = (y * w + x) * 4
            for c in range(3):
                v = buf[k + c] * expo
                v = v / (1.0 + v) if v > 0 else 0.0
                v = v ** 0.4545
                v = min(1.0, max(0.0, v))
                out[o + c] = int(v * 255 + (rng_g.random() - 0.5) * 6)
            out[o + 3] = 255
    return out


# ---------------------------------------------------------------------------
# Главный вход
# ---------------------------------------------------------------------------

def render_random(seed, size=512, kind=None, log=None):
    """Полностью случайный кадр. Возвращает (buf RGBA, meta)."""
    w = h = int(size)
    rng = random.Random(seed ^ 0x5EED)
    pal = _rand_palette(rng)
    cols = pal["cols"]
    buf = [0.0] * (w * h * 3)

    # 1–3 источника света
    n_lights = rng.randint(1, 3)
    lights = []
    for i in range(n_lights):
        lx = rng.uniform(-0.1, 1.1)
        ly = rng.uniform(-0.1, 0.8)
        lr = rng.uniform(0.02, 0.16) * (1.6 if i == 0 else 1.0)
        lcol = _lin(cols[rng.randrange(len(cols))])
        inten = rng.uniform(0.7, 2.6) * (1.0 if i else 1.4)
        lights.append((lx, ly, lr, lcol, inten))

    _sky(buf, w, h, rng, pal, lights)
    light_col = lights[0][3]

    noise = Noise(seed)
    horizon = h * rng.uniform(0.42, 0.72)

    # слои сцены: от дальних к близким; дальние тонут в дымке неба
    n_layers = rng.randint(1, 3)
    haze = _lin(cols[rng.randrange(len(cols))])
    tex = noise.fbm_field(w, h, max(2.5, w / 120.0), 4, seed=rng.randrange(1, 99999))
    for i in range(n_layers):
        t = i / max(1, n_layers - 1) if n_layers > 1 else 0.5
        col = _lin(_hsv(pal["base_h"] + rng.uniform(-0.08, 0.08),
                        rng.uniform(0.2, 0.8), 0.10 + 0.26 * t))
        amp = rng.uniform(0.04, 0.14) * (1.0 + 0.5 * t)
        freq = rng.uniform(0.8, 2.6)
        prof = _prof_line(w, h, rng, amp, freq, rng.uniform(0.2, 0.9))
        base = horizon + (h - horizon) * (0.10 + 0.24 * t)
        _silhouette(buf, w, h, rng, prof, col, base, alpha=1.0,
                    rim=light_col if i == 0 and rng.random() < 0.5 else None,
                    haze=haze, haze_amt=max(0.0, 0.55 - 0.28 * i), tex=tex)

    # случайные структуры поверх: башни, парящие камни, кольца
    if rng.random() < 0.55:
        _towers(buf, w, h, rng, _lin(pal["dark"]), horizon,
                rng.randint(2, 7), tex=tex, light_col=light_col)
    if rng.random() < 0.5:
        _floating_rocks(buf, w, h, rng, noise, _lin(pal["dark"]),
                        rng.randint(2, 7), horizon, light_col)
    if rng.random() < 0.3:
        _ring_shape(buf, w, h, w * rng.uniform(0.2, 0.8), h * rng.uniform(0.15, 0.6),
                    h * rng.uniform(0.18, 0.42), h * rng.uniform(0.1, 0.3),
                    _lin(cols[rng.randrange(len(cols))]), alpha=0.55)

    # существо: своё, не из датасета
    creatures = 0
    if rng.random() < 0.75:
        creatures = rng.randint(1, 2)
        for i in range(creatures):
            cx = w * rng.uniform(0.2, 0.8)
            cy = horizon * rng.uniform(0.55, 0.95)
            _creature(buf, w, h, rng, pal, cx, cy, rng.uniform(0.16, 0.34),
                      light_col)

    _optics(buf, w, h, rng, pal, seed)
    out = _tonemap(buf, w, h, rng, seed)

    hsv0 = cols[0]
    meta = dict(engine="random", palette=None,
                concepts=["random"], styles=["random"],
                creatures=creatures, lights=n_lights,
                scheme=pal["scheme"],
                hue=round(pal["base_h"], 3),
                color=list(hsv0),
                horizon=round(horizon, 1))
    if log:
        log(f"  мир: схема {pal['scheme']}, светил {n_lights}, существ {creatures}")
    return out, meta
