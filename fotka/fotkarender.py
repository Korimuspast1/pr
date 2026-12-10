"""Фотка AI — генератор картинок.

Наша собственная генеративная модель: промпт → концепты → процедурная
компоновка сцены (слои, палитры, мотивы, эффекты) → PNG. Без API-ключей,
без внешних сервисов, чистый стандартный библиотека Python.
Качество картинки управляется вектором θ (яркость, насыщенность, контраст,
сложность, тепло, свечение) — его двигает обучение на твоих оценках.
"""

import math
import random
import struct
import zlib

from fotkamodel import CONCEPTS, PALETTES, parse_prompt, STYLES

# ---------------------------------------------------------------------------
# PNG
# ---------------------------------------------------------------------------

def write_png(path, w, h, buf):
    stride = w * 4
    raw = bytearray(h * (stride + 1))
    pos = 0
    for y in range(h):
        raw[pos] = 0
        pos += 1
        raw[pos:pos + stride] = buf[y * stride:(y + 1) * stride]
        pos += stride
    comp = zlib.compress(bytes(raw), 6)

    def chunk(tag, data):
        return (struct.pack(">I", len(data)) + tag + data +
                struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    with open(path, "wb") as f:
        f.write(b"\x89PNG\r\n\x1a\n")
        f.write(chunk(b"IHDR", ihdr))
        f.write(chunk(b"IDAT", comp))
        f.write(chunk(b"IEND", b""))


# ---------------------------------------------------------------------------
# Цветовые помощники
# ---------------------------------------------------------------------------

def mix(a, b, t):
    # страховка: дробная степень от отрицательного числа даёт complex —
    # берём действительную часть и держим t в [0, 1]
    if isinstance(t, complex):
        t = t.real
    t = 0.0 if t < 0.0 else (1.0 if t > 1.0 else t)
    return (a[0] + (b[0] - a[0]) * t,
            a[1] + (b[1] - a[1]) * t,
            a[2] + (b[2] - a[2]) * t)


def sc(c, f):
    return (max(0.0, min(255.0, c[0] * f)),
            max(0.0, min(255.0, c[1] * f)),
            max(0.0, min(255.0, c[2] * f)))


def luma(c):
    return 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]


def ic(c):
    return (int(c[0]), int(c[1]), int(c[2]))


# ---------------------------------------------------------------------------
# Растровые примитивы (буфер = bytearray RGBA, альфа всегда 255, блендим RGB)
# ---------------------------------------------------------------------------

def put(buf, w, x, y, c, af):
    x = int(x)
    y = int(y)
    if x < 0 or y < 0 or x >= w:
        return
    i = (y * w + x) << 2
    if i + 2 >= len(buf):
        return
    ir, ig, ib = int(c[0]), int(c[1]), int(c[2])
    if af >= 0.995:
        buf[i] = ir
        buf[i + 1] = ig
        buf[i + 2] = ib
    else:
        buf[i] = int(buf[i] + (ir - buf[i]) * af)
        buf[i + 1] = int(buf[i + 1] + (ig - buf[i + 1]) * af)
        buf[i + 2] = int(buf[i + 2] + (ib - buf[i + 2]) * af)


def rect(buf, w, h, x0, y0, x1, y1, c, a=255):
    x0 = max(0, int(x0))
    y0 = max(0, int(y0))
    x1 = min(w, int(x1))
    y1 = min(h, int(y1))
    if x1 <= x0 or y1 <= y0:
        return
    ir, ig, ib = int(c[0]), int(c[1]), int(c[2])
    if a >= 255:
        row = bytes((ir, ig, ib, 255)) * (x1 - x0)
        for y in range(y0, y1):
            off = (y * w + x0) << 2
            buf[off:off + (x1 - x0) * 4] = row
    else:
        af = a / 255.0
        for y in range(y0, y1):
            off = (y * w + x0) << 2
            for x in range(x0, x1):
                buf[off] = int(buf[off] + (ir - buf[off]) * af)
                buf[off + 1] = int(buf[off + 1] + (ig - buf[off + 1]) * af)
                buf[off + 2] = int(buf[off + 2] + (ib - buf[off + 2]) * af)
                off += 4


def ellipse(buf, w, h, cx, cy, rx, ry, c, a=255):
    if rx < 0.6 or ry < 0.6:
        return
    x0 = max(0, int(cx - rx))
    x1 = min(w - 1, int(cx + rx) + 1)
    y0 = max(0, int(cy - ry))
    y1 = min(h - 1, int(cy + ry) + 1)
    if x1 < x0 or y1 < y0:
        return
    ir, ig, ib = int(c[0]), int(c[1]), int(c[2])
    af = a / 255.0
    invx = 1.0 / (rx * rx)
    invy = 1.0 / (ry * ry)
    fast = af >= 0.995
    for y in range(y0, y1 + 1):
        dy2 = (y + 0.5 - cy) ** 2 * invy
        if dy2 > 1.0:
            continue
        row = (y * w) << 2
        for x in range(x0, x1 + 1):
            dx2 = (x + 0.5 - cx) ** 2 * invx
            if dx2 + dy2 > 1.0:
                continue
            i = row + (x << 2)
            if fast:
                buf[i] = ir
                buf[i + 1] = ig
                buf[i + 2] = ib
            else:
                buf[i] = int(buf[i] + (ir - buf[i]) * af)
                buf[i + 1] = int(buf[i + 1] + (ig - buf[i + 1]) * af)
                buf[i + 2] = int(buf[i + 2] + (ib - buf[i + 2]) * af)


def poly(buf, w, h, pts, c, a=255):
    if len(pts) < 3:
        return
    ys = [p[1] for p in pts]
    y0 = max(0, int(min(ys)))
    y1 = min(h - 1, int(max(ys)))
    n = len(pts)
    ir, ig, ib = int(c[0]), int(c[1]), int(c[2])
    af = a / 255.0
    fast = af >= 0.995
    for y in range(y0, y1 + 1):
        yc = y + 0.5
        xs = []
        for i in range(n):
            xa, ya = pts[i]
            xb, yb = pts[(i + 1) % n]
            if (ya <= yc < yb) or (yb <= yc < ya):
                t = (yc - ya) / (yb - ya)
                xs.append(xa + (xb - xa) * t)
        if len(xs) < 2:
            continue
        xs.sort()
        row = (y * w) << 2
        for j in range(0, len(xs) - 1, 2):
            sx = max(0, int(math.ceil(xs[j] - 0.5)))
            ex = min(w - 1, int(xs[j + 1] - 0.5))
            for x in range(sx, ex + 1):
                i = row + (x << 2)
                if fast:
                    buf[i] = ir
                    buf[i + 1] = ig
                    buf[i + 2] = ib
                else:
                    buf[i] = int(buf[i] + (ir - buf[i]) * af)
                    buf[i + 1] = int(buf[i + 1] + (ig - buf[i + 1]) * af)
                    buf[i + 2] = int(buf[i + 2] + (ib - buf[i + 2]) * af)


def line(buf, w, h, x0, y0, x1, y1, c, width=1.0, a=255):
    dx = x1 - x0
    dy = y1 - y0
    steps = int(max(abs(dx), abs(dy))) + 1
    if steps <= 1:
        ellipse(buf, w, h, x0, y0, width / 2, width / 2, c, a)
        return
    if width <= 1.6:
        af = a / 255.0
        for s in range(steps + 1):
            t = s / steps
            put(buf, w, int(x0 + dx * t), int(y0 + dy * t), c, af)
    else:
        r = width / 2
        for s in range(0, steps + 1, 2):
            t = s / steps
            ellipse(buf, w, h, x0 + dx * t, y0 + dy * t, r, r, c, a)


def glow_disc(buf, w, h, cx, cy, r, c, strength=1.0):
    if r < 2:
        return
    x0 = max(0, int(cx - r))
    x1 = min(w - 1, int(cx + r) + 1)
    y0 = max(0, int(cy - r))
    y1 = min(h - 1, int(cy + r) + 1)
    ir, ig, ib = int(c[0]), int(c[1]), int(c[2])
    for y in range(y0, y1 + 1):
        dy = y + 0.5 - cy
        row = (y * w) << 2
        for x in range(x0, x1 + 1):
            d = math.hypot(x + 0.5 - cx, dy) / r
            if d >= 1.0:
                continue
            af = (1.0 - d) ** 2 * strength
            if af <= 0.01:
                continue
            i = row + (x << 2)
            buf[i] = int(buf[i] + (ir - buf[i]) * af)
            buf[i + 1] = int(buf[i + 1] + (ig - buf[i + 1]) * af)
            buf[i + 2] = int(buf[i + 2] + (ib - buf[i + 2]) * af)


def fill_vgrad(buf, w, h, stops, xf=0.0, yf=1.0):
    """Градиент по диагонали/вертикали: stops = [(t, rgb), ...]."""
    n = len(stops)

    def color_at(t):
        if t <= stops[0][0]:
            return stops[0][1]
        for i in range(n - 1):
            t0, c0 = stops[i]
            t1, c1 = stops[i + 1]
            if t0 <= t <= t1:
                k = (t - t0) / max(1e-6, t1 - t0)
                return mix(c0, c1, k)
        return stops[-1][1]

    if abs(xf) < 1e-6:
        for y in range(h):
            c = ic(color_at(y / max(1, h - 1)))
            off = (y * w) << 2
            buf[off:off + w * 4] = (bytes(c) + b"\xff") * w
    else:
        # диагональ: считаем цвет по (x*f + y*(1-f))
        f = xf
        for y in range(h):
            base = (y / max(1, h - 1)) * (1 - f)
            row = (y * w) << 2
            for x in range(w):
                t = base + (x / max(1, w - 1)) * f
                c = ic(color_at(t))
                i = row + (x << 2)
                buf[i] = c[0]
                buf[i + 1] = c[1]
                buf[i + 2] = c[2]
                buf[i + 3] = 255


# ---------------------------------------------------------------------------
# Шум (value noise + fBm)
# ---------------------------------------------------------------------------

def value_noise(w, h, scale, rng, out=None, weight=1.0):
    gw = w // scale + 2
    gh = h // scale + 2
    grid = [rng.random() for _ in range(gw * gh)]
    if out is None:
        out = [0.0] * (w * h)
    smx = []
    for x in range(w + 1):
        fx = (x % scale) / scale
        smx.append(fx * fx * (3 - 2 * fx))
    for y in range(h):
        gy = y / scale
        y0 = int(gy)
        fy = gy - y0
        sy = fy * fy * (3 - 2 * fy)
        r0 = y0 * gw
        r1 = (y0 + 1) * gw
        base = y * w
        for x in range(w):
            gx = x / scale
            x0 = int(gx)
            sx = smx[x - x0 * scale] if False else (gx - x0)
            sx = sx * sx * (3 - 2 * sx)
            v00 = grid[r0 + x0]
            v10 = grid[r0 + x0 + 1]
            v01 = grid[r1 + x0]
            v11 = grid[r1 + x0 + 1]
            top = v00 + (v10 - v00) * sx
            bot = v01 + (v11 - v01) * sx
            out[base + x] += (top + (bot - top) * sy) * weight
    return out


def fbm(w, h, scale, octaves, rng, weight_fn=None):
    out = [0.0] * (w * h)
    total = 0.0
    s = max(2, scale)
    for o in range(octaves):
        wt = 1.0 / (2 ** o)
        total += wt
        value_noise(w, h, s, rng, out, wt)
        s = max(2, s // 2)
    inv = 1.0 / total
    for i in range(len(out)):
        out[i] *= inv
    return out


# ---------------------------------------------------------------------------
# Мотивы
# ---------------------------------------------------------------------------

def m_stars(buf, w, h, rng, P, S, density=1.0):
    n = int(w * h / 1100 * density * (0.6 + S["complexity"]))
    c = P["accent"]
    for _ in range(n):
        x = rng.randrange(w)
        y = rng.randrange(int(h * 0.85))
        b = rng.random()
        if b > 0.93:
            ellipse(buf, w, h, x, y, 2.2, 2.2, c, 235)
            ellipse(buf, w, h, x, y, 4.5, 4.5, c, 60)
        elif b > 0.6:
            put(buf, w, x, y, c, 0.95)
        else:
            put(buf, w, x, y, c, 0.55)


def m_sun(buf, w, h, rng, P, S, cx, cy, r):
    g = P["glow"]
    glow_disc(buf, w, h, cx, cy, r * 3.2, g, 0.5 + 0.4 * S["glow"])
    ellipse(buf, w, h, cx, cy, r, r, P["sun"], 255)
    ellipse(buf, w, h, cx, cy, r * 0.72, r * 0.72, mix(P["sun"], (255, 255, 255), 0.5), 160)
    if S["complexity"] > 0.25:
        for k in range(8):
            a = k * math.pi / 4 + 0.2
            line(buf, w, h,
                 cx + math.cos(a) * r * 1.35, cy + math.sin(a) * r * 1.35,
                 cx + math.cos(a) * r * 2.1, cy + math.sin(a) * r * 2.1,
                 g, 2.0, 130)


def m_moon(buf, w, h, rng, P, S, cx, cy, r):
    glow_disc(buf, w, h, cx, cy, r * 2.6, P["glow"], 0.4 + 0.3 * S["glow"])
    ellipse(buf, w, h, cx, cy, r, r, P["sun"], 255)
    for _ in range(5):
        a = rng.random() * math.pi * 2
        d = rng.random() * r * 0.55
        cr = r * (0.10 + rng.random() * 0.14)
        ellipse(buf, w, h, cx + math.cos(a) * d, cy + math.sin(a) * d,
                cr, cr, mix(P["sun"], P["ink"], 0.22), 200)


def m_sunset_glow(buf, w, h, rng, P, S, cx, horizon):
    g = P["glow"]
    r = h * 0.34
    glow_disc(buf, w, h, cx, horizon - h * 0.02, r, g, 0.55 + 0.3 * S["glow"])
    glow_disc(buf, w, h, cx, horizon - h * 0.02, r * 0.5, P["sun"], 0.5)
    ellipse(buf, w, h, cx, horizon - h * 0.01, h * 0.055, h * 0.055, P["sun"], 255)


def m_galaxy(buf, w, h, rng, P, S, cx, cy):
    n = fbm(w, h, max(6, w // 24), 3, random.Random(rng.randrange(1 << 30)))
    c1 = P["primary"]
    c2 = P["secondary"]
    ca = P["accent"]
    rr = math.hypot(w, h) * 0.5
    rot = rng.random() * math.pi
    cosr, sinr = math.cos(rot), math.sin(rot)
    band = h * 0.10 + S["complexity"] * h * 0.06
    step = 2
    for y in range(0, h, step):
        for x in range(0, w, step):
            v = n[y * w + x]
            dx = x - cx
            dy = y - cy
            rx = dx * cosr + dy * sinr
            ry = -dx * sinr + dy * cosr
            d = math.hypot(rx, ry / 0.45)
            spiral = math.sin(math.atan2(ry, rx) * 2 + d * 0.045)
            a = max(0.0, (v - 0.45) * 2.2) * (0.55 + 0.45 * spiral) * max(0.0, 1 - d / rr)
            if a <= 0.03:
                continue
            col = mix(c1, c2, v)
            if spiral > 0.55:
                col = mix(col, ca, 0.5)
            af = min(0.85, a)
            for yy in range(y, min(h, y + step)):
                for xx in range(x, min(w, x + step)):
                    put(buf, w, xx, yy, col, af)


def m_planet(buf, w, h, rng, P, S, cx, cy, r):
    ring_c = mix(P["accent"], P["primary"], 0.4)
    has_ring = rng.random() < 0.75
    if has_ring:
        # кольцо: точки вдоль эллипса (задняя половина — до тела)
        rx, ry = r * 1.75, r * 0.45
        band = max(2.5, r * 0.10)
        for t in range(360):
            a = t * math.pi / 180
            if math.sin(a) >= 0:
                continue
            ellipse(buf, w, h, cx + math.cos(a) * rx, cy + math.sin(a) * ry,
                    band, band * 0.6, ring_c, 190)
    glow_disc(buf, w, h, cx, cy, r * 2.2, P["glow"], 0.35 + 0.3 * S["glow"])
    # тело с полосами
    x0 = max(0, int(cx - r))
    x1 = min(w - 1, int(cx + r))
    y0 = max(0, int(cy - r))
    y1 = min(h - 1, int(cy + r))
    base = mix(P["primary"], P["secondary"], 0.4)
    dark = mix(P["secondary"], P["ink"], 0.45)
    for y in range(y0, y1 + 1):
        dy = (y + 0.5 - cy) / r
        if abs(dy) > 1:
            continue
        band_v = 0.5 + 0.5 * math.sin(dy * 9)
        col = mix(dark, base, band_v)
        row = (y * w) << 2
        for x in range(x0, x1 + 1):
            dx = (x + 0.5 - cx) / r
            if dx * dx + dy * dy > 1:
                continue
            shade = 1.0 - 0.55 * max(0.0, dx * 0.8 + dy * 0.4)
            c = sc(col, shade)
            i = row + (x << 2)
            buf[i] = int(c[0])
            buf[i + 1] = int(c[1])
            buf[i + 2] = int(c[2])
    if has_ring:
        # передняя дуга кольца поверх тела
        rx, ry = r * 1.75, r * 0.45
        band = max(2.5, r * 0.10)
        for t in range(360):
            a = t * math.pi / 180
            if math.sin(a) < 0:
                continue
            ellipse(buf, w, h, cx + math.cos(a) * rx, cy + math.sin(a) * ry,
                    band, band * 0.6, ring_c, 210)


def m_rainbow(buf, w, h, rng, P, S, cx, horizon):
    cols = [(255, 90, 90), (255, 170, 70), (255, 230, 90),
            (110, 220, 120), (90, 150, 255), (160, 110, 240)]
    r0 = h * 0.30
    step = max(3, int(h * 0.014))
    for k, c in enumerate(cols):
        r = r0 - k * step
        if r <= 4:
            break
        for t in range(0, 161):
            a = math.pi * t / 160
            x = cx - math.cos(a) * r
            y = horizon - math.sin(a) * r * 0.92
            ellipse(buf, w, h, x, y, step * 0.62, step * 0.62, c, 120)


def m_aurora(buf, w, h, rng, P, S, horizon):
    c1 = P["accent"]
    c2 = P["primary"]
    n = fbm(w, h, max(8, w // 16), 2, random.Random(rng.randrange(1 << 30)))
    top = h * 0.05
    bot = horizon * 0.85
    for x in range(0, w, 2):
        phase = math.sin(x * 0.02 + rng.random() * 0.0)  # плавно по x
        col = mix(c1, c2, 0.5 + 0.5 * math.sin(x * 0.013 + 1.7))
        for y in range(int(top), int(bot)):
            v = n[y * w + x]
            env = math.sin((y - top) / max(1, bot - top) * math.pi)
            af = env * (0.25 + 0.75 * v) * (0.35 + 0.5 * S["glow"])
            if af > 0.03:
                put(buf, w, x, y, col, min(0.8, af))
                if x + 1 < w:
                    put(buf, w, x + 1, y, col, min(0.8, af))


def m_clouds(buf, w, h, rng, P, S, horizon, n_clouds=5):
    col = mix(P["primary"], (255, 255, 255), 0.55)
    shadow = mix(col, P["secondary"], 0.5)
    sky_h = min(horizon, h)
    for k in range(n_clouds):
        cx = rng.random() * w
        cy = sky_h * (0.10 + rng.random() * 0.45)
        scale = h * (0.016 + rng.random() * 0.018)   # небольшие облака, не залепляют сцену
        puffs = rng.randint(4, 7)
        for p in range(puffs):
            px = cx + (p - puffs / 2) * scale * 0.85 + rng.uniform(-3, 3)
            py = cy + rng.uniform(-scale * 0.22, scale * 0.22)
            r = scale * (0.65 + rng.random() * 0.5)
            ellipse(buf, w, h, px, py, r, r * 0.70, col, 200)
        ellipse(buf, w, h, cx, cy + scale * 0.45, scale * 2.2, scale * 0.42, shadow, 90)


def _ridge_poly(horizon, amp, freq, phase, w, base_y=None):
    pts = []
    step = max(4, w // 90)
    for x in range(0, w + step, step):
        t = x / w * freq * math.pi * 2 + phase
        y = horizon - amp * (0.6 * math.sin(t) + 0.4 * math.sin(t * 2.3 + 1.1))
        if y > horizon - 2:  # хребет не уходит под горизонт
            y = horizon - 2
        pts.append((x, y))
    pts.append((w, base_y if base_y is not None else horizon + 4))
    pts.append((0, base_y if base_y is not None else horizon + 4))
    return pts


def m_mountains(buf, w, h, rng, P, S, horizon, silh):
    amp = h * (0.16 + 0.1 * rng.random())
    far = mix(silh, P["secondary"], 0.55)
    poly(buf, w, h, _ridge_poly(horizon, amp * 0.7, 1.6, rng.random() * 6, w), far, 235)
    near = mix(silh, P["ink"], 0.35)
    pts = _ridge_poly(horizon, amp, 2.2, rng.random() * 6, w)
    poly(buf, w, h, pts, near, 255)
    # снежные шапки
    snow = mix(P["accent"], (255, 255, 255), 0.7)
    step = max(4, w // 90)
    cap_pts = []
    for i, (x, y) in enumerate(pts[:len(pts) - 2]):
        t = y / max(1.0, horizon - amp)
        if t < 0.45:
            cap_pts.append((x, y))
    if len(cap_pts) >= 3:
        poly(buf, w, h, cap_pts + [(cap_pts[-1][0], cap_pts[-1][1] + amp * 0.30),
                                   (cap_pts[0][0], cap_pts[0][1] + amp * 0.30)], snow, 210)


def m_city(buf, w, h, rng, P, S, horizon, silh):
    x = -10
    neon = P["accent"] if S["glow"] > 0.15 else P["primary"]
    while x < w + 10:
        bw = int(w * (0.035 + rng.random() * 0.055))
        bh = h * (0.08 + rng.random() * (0.16 + 0.14 * S["complexity"]))
        y0 = horizon - bh
        col = mix(silh, P["ink"], 0.4)
        rect(buf, w, h, x, y0, x + bw, horizon + 3, col, 255)
        # окна
        cols_n = max(1, bw // max(6, int(w * 0.018)))
        rows_n = max(1, int(bh // max(6, int(h * 0.022))))
        wr = max(1.5, w * 0.004)
        for cxi in range(cols_n):
            for ryi in range(rows_n):
                if rng.random() < 0.42:
                    wx = x + (cxi + 0.5) * bw / cols_n
                    wy = y0 + (ryi + 0.55) * bh / rows_n
                    ellipse(buf, w, h, wx, wy, wr, wr, neon, 235)
        if S["glow"] > 0.3 and rng.random() < 0.5:
            line(buf, w, h, x + bw - 1, y0, x + bw - 1, horizon, neon, 1.5, 160)
        x += bw + max(1, int(w * 0.004))


def m_forest(buf, w, h, rng, P, S, horizon, silh):
    col = mix(silh, P["ink"], 0.35)
    for row, (dy, scf, alpha) in enumerate([(0, 0.55, 190), (0, 0.8, 255)]):
        x = -6
        while x < w + 6:
            th = h * (0.05 + rng.random() * 0.05) * scf * (1 + 0.3 * S["complexity"])
            tw = th * 0.45
            base_y = horizon + dy + row * h * 0.012
            c = col if row else mix(col, P["secondary"], 0.4)
            # ёлка: 3 треугольника
            for k in range(3):
                ky = base_y - th * (0.30 + 0.32 * k)
                kw = tw * (1.35 - 0.3 * k)
                poly(buf, w, h, [(x, ky - th * 0.34), (x - kw / 2, ky), (x + kw / 2, ky)], c, alpha)
            x += int(tw * (1.1 + rng.random() * 0.9)) + 2


def m_dunes(buf, w, h, rng, P, S, horizon, silh):
    for k in range(3):
        t = k / 2.0
        col = mix(P["ground"], P["primary"], 0.18 + 0.25 * t)
        pts = []
        step = max(6, w // 50)
        ph = rng.random() * 6
        amp = h * (0.05 + 0.05 * rng.random())
        for x in range(0, w + step, step):
            y = horizon - h * 0.01 * k + amp * math.sin(x / w * (2 + k) * math.pi + ph)
            pts.append((x, y))
        pts += [(w, h), (0, h)]
        poly(buf, w, h, pts, col, 255)


def m_sea(buf, w, h, rng, P, S, horizon):
    top = mix(P["secondary"], P["accent"], 0.25)
    bot = mix(P["ground"], P["ink"], 0.35)
    for y in range(max(0, int(horizon)), h):
        t = (y - horizon) / max(1.0, h - horizon)
        t = 0.0 if t < 0 else (1.0 if t > 1 else t)
        c = ic(mix(top, bot, t ** 0.8))
        off = (y * w) << 2
        buf[off:off + w * 4] = (bytes(c) + b"\xff") * w
    # блики и волны
    n_w = int(6 + 10 * (0.5 + S["complexity"]))
    for k in range(n_w):
        yy = horizon + (h - horizon) * ((k + 0.5) / n_w) ** 1.3
        amp = 1.2 + 3.5 * (k / n_w)
        c = mix(P["accent"], (255, 255, 255), 0.3)
        x = rng.randrange(-20, w)
        length = rng.randint(int(w * 0.08), int(w * 0.3))
        while x < w + 20:
            for xi in range(x, min(w, x + length), 3):
                yv = yy + math.sin(xi * 0.05 + k) * amp
                put(buf, w, xi, int(yv), c, 0.35)
            x += length + rng.randint(int(w * 0.05), int(w * 0.18))


def m_waves(buf, w, h, rng, P, S, horizon):
    c = mix(P["accent"], (255, 255, 255), 0.4)
    dark = mix(P["ground"], P["ink"], 0.3)
    # большая волна-завиток
    cx = w * (0.3 + rng.random() * 0.4)
    r = h * 0.16
    for k in range(26):
        t = k / 25.0
        ang = math.pi * (0.15 + 1.1 * t)
        rad = r * (1 - 0.55 * t)
        x = cx + math.cos(ang) * rad * 1.4
        y = horizon - h * 0.05 - math.sin(ang) * rad
        col = mix(dark, c, t)
        ellipse(buf, w, h, x, y, r * 0.13 * (1 - 0.5 * t) + 2, r * 0.10 * (1 - 0.5 * t) + 2, col, 235)
    # пена
    for _ in range(int(40 + 60 * S["complexity"])):
        x = rng.randrange(w)
        y = horizon - h * 0.06 + rng.random() * h * 0.12
        ellipse(buf, w, h, x, y, 2.5, 2, c, 200)


def m_tree(buf, w, h, rng, P, S, horizon, silh, x=None, scale=1.0):
    """Дерево: сужающийся ствол с ветвями + плотная крона из мелких листьев."""
    x = x if x is not None else w * 0.5
    th = h * 0.46 * scale                 # высота дерева
    trunk_w = th * 0.055
    trunk = mix((46, 34, 24), P["ink"], 0.30)
    # листва зелёная всегда, но с оттенком палитры — иначе дерево «чужого» цвета
    leaf_base = mix((58, 104, 52), P["primary"], 0.22)
    leaf_dark = mix(leaf_base, (16, 34, 18), 0.55)
    leaf_hi = mix(leaf_base, P["accent"], 0.35)

    # --- ствол: трапеция с изгибом ---
    n = 10
    left, right = [], []
    for k in range(n + 1):
        t = k / n
        yy = horizon - th * 0.62 * t
        # ствол сужается кверху и чуть изгибается
        bend = math.sin(t * 2.2 + 0.4) * th * 0.02
        half = trunk_w * (1.0 - 0.72 * t)
        left.append((x + bend - half, yy))
        right.append((x + bend + half, yy))
    poly(buf, w, h, left + list(reversed(right)), trunk, 255)

    # --- ветви: от ствола к кроне ---
    def branch(bx, by, ang, ln, depth, wid):
        if depth <= 0 or ln < 3:
            return
        ex = bx + math.cos(ang) * ln
        ey = by + math.sin(ang) * ln
        line(buf, w, h, bx, by, ex, ey, trunk, max(1.0, wid), 255)
        branch(ex, ey, ang - 0.42 - rng.random() * 0.25, ln * 0.62, depth - 1, wid * 0.6)
        branch(ex, ey, ang + 0.42 + rng.random() * 0.25, ln * 0.62, depth - 1, wid * 0.6)
    top = horizon - th * 0.62
    branch(x, top, -math.pi / 2, th * 0.20, 3, trunk_w * 0.58)

    # --- крона: рваное облако из мелких мазков, а не ровные круги ---
    cx, cy = x, top - th * 0.16
    rx, ry = th * 0.40, th * 0.30
    leaves = int(520 + 420 * (0.5 + S["complexity"]))
    for _ in range(leaves):
        a = rng.uniform(0, math.pi * 2)
        rr = rng.random() ** 0.62           # плотнее к центру
        px = cx + math.cos(a) * rr * rx
        py = cy + math.sin(a) * rr * ry
        # край кроны рваный: за границей эллипса тоже есть листья
        if rng.random() > (1.0 - rr * 0.55):
            continue
        r = th * (0.008 + rng.random() * 0.016)
        # освещение: верх-лево светлее
        light = _cl_t(0.5 - (py - cy) / (ry * 2.0) - (px - cx) / (rx * 3.0))
        base = mix(leaf_dark, leaf_base, light)
        col = mix(base, leaf_hi, rng.random() * 0.30 * light)
        ellipse(buf, w, h, px, py, r * (0.7 + rng.random() * 0.7),
                r * (0.5 + rng.random() * 0.6), col, 245)


def _cl_t(v):
    return 0.0 if v < 0.0 else (1.0 if v > 1.0 else v)


def m_fir(buf, w, h, rng, P, S, horizon, silh, x=None, scale=1.0):
    """Ёлка/ель: конус из ярусов лап, ствол, снежные шапки при желании."""
    x = x if x is not None else w * 0.5
    fh = h * 0.52 * scale
    base_y = horizon
    trunk_col = (255, 255, 255)
    needle = (255, 255, 255)
    # ствол
    line(buf, w, h, x, base_y, x, base_y - fh * 0.30, trunk_col,
         max(3.0, fh * 0.030), 255)
    tiers = 7
    for k in range(tiers):
        t = k / (tiers - 1)                     # 0 — низ, 1 — верх
        y = base_y - fh * (0.08 + 0.86 * t)
        half = fh * (0.34 * (1.0 - t) + 0.035)
        # ярус — треугольник с рваными краями и «лапами»
        ytop = y - fh * 0.16
        poly(buf, w, h, [(x - half, y), (x + half, y), (x, ytop)], needle, 255)
        # лапы: множество коротких штрихов вниз-в стороны
        for i in range(int(10 + 14 * (1.0 - t))):
            u = rng.uniform(-1.0, 1.0)
            px = x + u * half * 0.95
            py = y - rng.uniform(0.0, 0.5) * fh * 0.14
            ln = fh * (0.05 + 0.05 * (1.0 - t)) * rng.uniform(0.6, 1.2)
            ang = math.pi * (0.62 + 0.26 * u)       # вниз-в стороны
            line(buf, w, h, px, py, px + math.cos(ang) * ln * 0.5,
                 py + math.sin(ang) * ln, needle, max(2.0, fh * 0.010), 255)
    # макушка
    ellipse(buf, w, h, x, base_y - fh * 0.99, fh * 0.035, fh * 0.05, needle, 255)


def m_flower(buf, w, h, rng, P, S, horizon, x=None, scale=1.0):
    x = x if x is not None else w * 0.5
    fh = h * 0.18 * scale
    green = mix(P["ground"], P["primary"], 0.3)
    line(buf, w, h, x, horizon, x + fh * 0.06, horizon - fh, green, max(1.5, fh * 0.035), 255)
    for s in (-1, 1):
        ellipse(buf, w, h, x + s * fh * 0.14, horizon - fh * 0.4,
                fh * 0.13, fh * 0.055, green, 240)
    cy = horizon - fh
    petals = rng.randint(6, 8)
    pr = fh * 0.30
    pc = mix(P["primary"], P["accent"], 0.35)
    for k in range(petals):
        a = k * 2 * math.pi / petals
        ellipse(buf, w, h, x + math.cos(a) * pr * 0.75, cy + math.sin(a) * pr * 0.75,
                pr * 0.62, pr * 0.42, pc, 250)
    ellipse(buf, w, h, x, cy, pr * 0.42, pr * 0.42, mix(P["accent"], P["secondary"], 0.35), 255)


def m_house(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    bw = h * 0.17 * scale
    bh = h * 0.12 * scale
    x = w * (0.3 + rng.random() * 0.4)
    y0 = horizon - bh
    wall = mix(P["primary"], (255, 255, 255), 0.3)
    roof = mix(P["secondary"], P["ink"], 0.25)
    rect(buf, w, h, x - bw / 2, y0, x + bw / 2, horizon + 2, wall, 255)
    poly(buf, w, h, [(x - bw * 0.62, y0 + 2), (x + bw * 0.62, y0 + 2),
                     (x, y0 - bh * 0.75)], roof, 255)
    # дверь и окна
    dw = bw * 0.2
    rect(buf, w, h, x - dw / 2, horizon - bh * 0.5, x + dw / 2, horizon + 2, mix(P["ink"], roof, 0.3), 255)
    lit = P["accent"]
    for sx in (-1, 1):
        wx = x + sx * bw * 0.28
        ellipse(buf, w, h, wx, y0 + bh * 0.38, bw * 0.11, bw * 0.11, lit, 255)
        glow_disc(buf, w, h, wx, y0 + bh * 0.38, bw * 0.3, P["glow"], 0.3 + 0.3 * S["glow"])
    # труба и дым
    if S["complexity"] > -0.1:
        chx = x + bw * 0.3
        rect(buf, w, h, chx - bw * 0.05, y0 - bh * 0.45, chx + bw * 0.05, y0 - bh * 0.05, roof, 255)
        for k in range(4):
            ellipse(buf, w, h, chx + k * 3, y0 - bh * 0.55 - k * bh * 0.28,
                    bw * (0.05 + k * 0.02), bw * (0.04 + k * 0.02), mix(wall, (255, 255, 255), 0.5), 140 - k * 25)


def m_castle(buf, w, h, rng, P, S, horizon, silh):
    col = mix(silh, P["ink"], 0.45)
    cx = w * (0.35 + rng.random() * 0.3)
    bw = h * 0.34
    bh = h * 0.16
    rect(buf, w, h, cx - bw / 2, horizon - bh, cx + bw / 2, horizon + 2, col, 255)
    # башни
    for sx in (-1, 1):
        tx = cx + sx * bw * 0.55
        tw = bw * 0.24
        th2 = bh * 1.7
        rect(buf, w, h, tx - tw / 2, horizon - th2, tx + tw / 2, horizon + 2, col, 255)
        poly(buf, w, h, [(tx - tw * 0.7, horizon - th2 + 2), (tx + tw * 0.7, horizon - th2 + 2),
                         (tx, horizon - th2 - bh * 0.6)], mix(col, P["secondary"], 0.4), 255)
        # флаг
        line(buf, w, h, tx, horizon - th2 - bh * 0.6, tx, horizon - th2 - bh * 0.95, col, 2, 255)
        poly(buf, w, h, [(tx, horizon - th2 - bh * 0.95), (tx + tw * 0.5, horizon - th2 - bh * 0.85),
                         (tx, horizon - th2 - bh * 0.75)], P["accent"], 255)
    # зубцы
    step = bw / 8
    x = cx - bw / 2
    while x < cx + bw / 2:
        rect(buf, w, h, x, horizon - bh - bh * 0.14, x + step * 0.5, horizon - bh + 2, col, 255)
        x += step
    # окна-бойницы
    for k in range(4):
        wx = cx - bw * 0.3 + k * bw * 0.2
        ellipse(buf, w, h, wx, horizon - bh * 0.5, bw * 0.03, bh * 0.1, P["glow"], 230)


def m_lighthouse(buf, w, h, rng, P, S, horizon, silh, sea=False):
    x = w * (0.62 + rng.random() * 0.2)
    th = h * 0.30
    bw = th * 0.30
    y0 = horizon - th
    col = mix((240, 240, 240), P["primary"], 0.3)
    # сужающаяся башня с полосами
    for k in range(6):
        t0 = k / 6
        t1 = (k + 1) / 6
        w0 = bw * (1 - 0.35 * t0)
        w1 = bw * (1 - 0.35 * t1)
        c = mix(col, P["secondary"], 0.75) if k % 2 else col
        yy0 = horizon - th * (1 - t0)
        yy1 = horizon - th * (1 - t1)
        poly(buf, w, h, [(x - w0 / 2, yy0), (x + w0 / 2, yy0),
                         (x + w1 / 2, yy1), (x - w1 / 2, yy1)], c, 255)
    # фонарь
    ellipse(buf, w, h, x, y0 - th * 0.05, bw * 0.42, th * 0.06, P["ink"], 255)
    ellipse(buf, w, h, x, y0 - th * 0.05, bw * 0.30, th * 0.045, P["accent"], 255)
    glow_disc(buf, w, h, x, y0 - th * 0.05, bw * 1.6, P["glow"], 0.5 + 0.4 * S["glow"])
    # луч
    poly(buf, w, h, [(x - bw * 0.2, y0 - th * 0.05), (x - w * 0.5, y0 + th * 0.35),
                     (x - w * 0.5, y0 + th * 0.6), (x - bw * 0.2, y0 + th * 0.08)],
         P["accent"], 60)


def m_ship(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    x = w * (0.3 + rng.random() * 0.4)
    sw = h * 0.26 * scale
    y0 = horizon + h * 0.03
    hull = mix(P["ink"], P["ground"], 0.25)
    # корпус
    poly(buf, w, h, [(x - sw * 0.55, y0 - sw * 0.16), (x + sw * 0.55, y0 - sw * 0.16),
                     (x + sw * 0.40, y0 + sw * 0.10), (x - sw * 0.42, y0 + sw * 0.10)],
         hull, 255)
    # мачта и паруса
    mast_h = sw * 0.95
    line(buf, w, h, x, y0 - sw * 0.16, x, y0 - sw * 0.16 - mast_h, hull, max(1.5, sw * 0.03), 255)
    sail = mix((250, 250, 245), P["primary"], 0.25)
    for k, (dy, size) in enumerate([(0.15, 0.42), (0.55, 0.34)]):
        top = y0 - sw * 0.16 - mast_h * (1 - dy * 0.2)
        poly(buf, w, h, [(x + sw * 0.03, top), (x + sw * 0.03, top + mast_h * size * 0.55),
                         (x + sw * (0.03 + 0.55 + 0.1 * k), top + mast_h * size * 0.42)],
             sail, 245)
        poly(buf, w, h, [(x - sw * 0.03, top + mast_h * 0.06), (x - sw * 0.03, top + mast_h * (0.06 + size * 0.5)),
                         (x - sw * (0.03 + 0.42), top + mast_h * (0.06 + size * 0.36))],
             mix(sail, P["secondary"], 0.2), 245)
    # флаг
    poly(buf, w, h, [(x, y0 - sw * 0.16 - mast_h), (x + sw * 0.18, y0 - sw * 0.16 - mast_h + sw * 0.05),
                     (x, y0 - sw * 0.16 - mast_h + sw * 0.1)], P["accent"], 255)


def m_car(buf, w, h, rng, P, S, horizon, silh):
    x = w * (0.25 + rng.random() * 0.5)
    cw = h * 0.24
    ch = cw * 0.34
    y0 = horizon - ch * 0.55
    body = mix(P["primary"], P["secondary"], 0.3)
    dark = mix(P["ink"], body, 0.2)
    # кузов
    ellipse(buf, w, h, x, y0 + ch * 0.35, cw * 0.5, ch * 0.42, body, 255)
    poly(buf, w, h, [(x - cw * 0.26, y0 + ch * 0.35), (x - cw * 0.14, y0 - ch * 0.25),
                     (x + cw * 0.20, y0 - ch * 0.25), (x + cw * 0.30, y0 + ch * 0.35)],
         body, 255)
    # окно
    poly(buf, w, h, [(x - cw * 0.10, y0 - ch * 0.18), (x + cw * 0.16, y0 - ch * 0.18),
                     (x + cw * 0.22, y0 + ch * 0.12), (x - cw * 0.16, y0 + ch * 0.12)],
         mix(P["accent"], P["ink"], 0.35), 255)
    # колёса
    for sx in (-1, 1):
        wx = x + sx * cw * 0.30
        ellipse(buf, w, h, wx, y0 + ch * 0.72, ch * 0.30, ch * 0.30, dark, 255)
        ellipse(buf, w, h, wx, y0 + ch * 0.72, ch * 0.13, ch * 0.13, P["accent"], 255)
    # фары и свечение
    glow_disc(buf, w, h, x + cw * 0.48, y0 + ch * 0.42, cw * 0.2, P["glow"], 0.5 + 0.4 * S["glow"])
    ellipse(buf, w, h, x + cw * 0.48, y0 + ch * 0.42, cw * 0.05, cw * 0.04, P["accent"], 255)
    # линии скорости
    if S["complexity"] > 0.15:
        for k in range(3):
            ly = y0 + ch * (0.1 + 0.3 * k)
            line(buf, w, h, x - cw * (0.6 + 0.15 * k), ly, x - cw * (0.95 + 0.2 * k), ly,
                 P["accent"], 2, 130)


def m_cactus(buf, w, h, rng, P, S, horizon, silh):
    x = w * (0.3 + rng.random() * 0.4)
    ch = h * 0.24
    cw = ch * 0.16
    col = mix(P["ground"], P["primary"], 0.45)
    ellipse(buf, w, h, x, horizon - ch * 0.5, cw, ch * 0.5, col, 255)
    ellipse(buf, w, h, x, horizon - ch, cw, cw, col, 255)
    # руки
    for sx in (-1, 1):
        if rng.random() < 0.85:
            ay = horizon - ch * (0.4 + 0.2 * rng.random())
            ax = x + sx * cw * 2.2
            line(buf, w, h, x + sx * cw, ay, ax, ay, col, cw * 1.1, 255)
            line(buf, w, h, ax, ay, ax, ay - ch * 0.28, col, cw * 1.1, 255)
            ellipse(buf, w, h, ax, ay - ch * 0.28, cw * 0.55, cw * 0.55, col, 255)
    # цветок
    ellipse(buf, w, h, x, horizon - ch - cw * 0.7, cw * 0.6, cw * 0.5, P["primary"], 255)


def m_palm(buf, w, h, rng, P, S, horizon, silh, x=None, scale=1.0):
    x = x if x is not None else w * (0.25 + rng.random() * 0.5)
    ph = h * 0.30 * scale
    trunk = mix(P["ink"], P["ground"], 0.35)
    bend = rng.uniform(-0.3, 0.3)
    pts = []
    for k in range(9):
        t = k / 8
        pts.append((x + bend * ph * t * t, horizon - ph * t))
    for k in range(8):
        wdt = ph * 0.045 * (1 - 0.45 * k / 8)
        line(buf, w, h, pts[k][0], pts[k][1], pts[k + 1][0], pts[k + 1][1], trunk,
             max(3.0, wdt * 2.4), 255)
    top = pts[-1]
    leaf = mix(P["ground"], P["primary"], 0.4)
    for k in range(7):
        a = -math.pi * (0.12 + 0.76 * k / 6) + rng.uniform(-0.08, 0.08)
        ln = ph * (0.36 + rng.random() * 0.16)
        ex = top[0] + math.cos(a) * ln
        ey = top[1] + math.sin(a) * ln * 0.8 + ph * 0.10
        mx = (top[0] + ex) / 2 + rng.uniform(-3, 3)
        my = (top[1] + ey) / 2 - ph * 0.10
        prev = top
        for s in range(1, 7):
            t = s / 6
            bx = (1 - t) ** 2 * top[0] + 2 * (1 - t) * t * mx + t * t * ex
            by = (1 - t) ** 2 * top[1] + 2 * (1 - t) * t * my + t * t * ey
            line(buf, w, h, prev[0], prev[1], bx, by, leaf, max(2, ph * 0.05 * (1 - t * 0.6)), 255)
            prev = (bx, by)
    for k in range(3):
        ellipse(buf, w, h, top[0] + rng.uniform(-4, 4), top[1] + ph * 0.04 + k * 2,
                ph * 0.03, ph * 0.03, mix(P["ink"], trunk, 0.5), 255)


def m_waterfall(buf, w, h, rng, P, S, horizon, silh):
    cx = w * (0.35 + rng.random() * 0.3)
    fw = h * 0.13
    top = horizon - h * 0.22
    rock = mix(silh, P["ink"], 0.4)
    poly(buf, w, h, [(cx - fw * 1.7, top - 4), (cx - fw * 0.5, top - 4),
                     (cx - fw * 0.6, horizon + 4), (cx - fw * 2.4, horizon + 4)], rock, 255)
    poly(buf, w, h, [(cx + fw * 0.5, top - 4), (cx + fw * 1.7, top - 4),
                     (cx + fw * 2.4, horizon + 4), (cx + fw * 0.6, horizon + 4)], rock, 255)
    water = mix((245, 250, 255), P["accent"], 0.35)
    rect(buf, w, h, cx - fw * 0.55, top, cx + fw * 0.55, horizon + h * 0.06, water, 225)
    for k in range(int(8 + 8 * S["complexity"])):
        sx = cx + rng.uniform(-fw * 0.5, fw * 0.5)
        line(buf, w, h, sx, top + rng.random() * h * 0.04, sx + rng.uniform(-3, 3),
             horizon + rng.random() * h * 0.05, (255, 255, 255), 2, 170)
    for k in range(6):
        ellipse(buf, w, h, cx + rng.uniform(-fw * 1.2, fw * 1.2), horizon + rng.random() * h * 0.04,
                fw * 0.3, fw * 0.12, mix(water, (255, 255, 255), 0.5), 130)


def m_island(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    """Остров: полоса песка на воде + пальмы, растущие из него."""
    x = w * (0.32 + rng.random() * 0.36)
    iw = h * 0.26 * scale
    sand = mix(P["ground"], P["accent"], 0.55)
    # песчаная линза с неровной кромкой
    for k in range(3):
        ellipse(buf, w, h, x + (k - 1) * iw * 0.45, horizon + h * 0.03,
                iw * (0.62 if k == 1 else 0.5), h * (0.045 if k == 1 else 0.03),
                sand, 255)
    m_palm(buf, w, h, rng, P, S, horizon + h * 0.025, silh,
           x=x, scale=0.95 * scale)
    m_palm(buf, w, h, rng, P, S, horizon + h * 0.028, silh,
           x=x + iw * 0.45, scale=0.7 * scale)


# --- существа ---------------------------------------------------------------

def m_quadruped(buf, w, h, rng, P, S, horizon, silh, species="cat", x=None, flip=False, scale=1.0):
    s = h * 0.24 * scale
    x = x if x is not None else w * (0.36 + rng.random() * 0.28)
    flip = -1 if flip else 1
    body = silh
    # параметры вида
    ear = "pointy"
    tail = "thin"
    mane = False
    legs_h = s * 0.42
    body_rx, body_ry = s * 0.52, s * 0.30
    neck = 0.0
    if species == "dog":
        ear = "flop"
        tail = "up"
    elif species == "wolf":
        body_rx, body_ry = s * 0.58, s * 0.32
        tail = "bushy"
    elif species == "fox":
        tail = "fluffy"
        body_rx, body_ry = s * 0.48, s * 0.26
    elif species == "lion":
        mane = True
        tail = "tuft"
    elif species == "horse":
        neck = 1.0
        legs_h = s * 0.62
        body_rx, body_ry = s * 0.55, s * 0.26

    cy = horizon - legs_h - body_ry + s * 0.10
    # ноги
    leg_w = max(2.0, s * 0.075)
    for lx in (-body_rx * 0.72, -body_rx * 0.30, body_rx * 0.34, body_rx * 0.74):
        line(buf, w, h, x + flip * lx, cy + body_ry * 0.5, x + flip * lx + flip * s * 0.02,
             horizon + s * 0.06, body, leg_w, 255)
    # тело
    ellipse(buf, w, h, x, cy, body_rx, body_ry, body, 255)
    # хвост
    tail_pts = []
    tx = x - flip * body_rx * 0.95
    ty = cy - body_ry * 0.2
    if tail == "up":
        tail_pts = [(tx, ty), (tx - flip * s * 0.10, ty - s * 0.22), (tx - flip * s * 0.04, ty - s * 0.38)]
        tw = leg_w * 1.1
    elif tail == "bushy" or tail == "fluffy":
        tail_pts = [(tx, ty), (tx - flip * s * 0.22, ty - s * 0.16), (tx - flip * s * 0.38, ty - s * 0.05)]
        tw = s * (0.16 if tail == "fluffy" else 0.12)
    elif tail == "tuft":
        tail_pts = [(tx, ty), (tx - flip * s * 0.20, ty - s * 0.26), (tx - flip * s * 0.16, ty - s * 0.40)]
        tw = leg_w
    else:
        tail_pts = [(tx, ty), (tx - flip * s * 0.20, ty + s * 0.06), (tx - flip * s * 0.34, ty - s * 0.12)]
        tw = leg_w * 0.9
    for k in range(len(tail_pts) - 1):
        wdt = tw * (1.0 - 0.25 * k)
        line(buf, w, h, tail_pts[k][0], tail_pts[k][1], tail_pts[k + 1][0], tail_pts[k + 1][1],
             body, max(2, wdt), 255)
    if tail in ("bushy", "fluffy"):
        ellipse(buf, w, h, tail_pts[-1][0], tail_pts[-1][1], tw * 0.8, tw * 0.8, body, 255)

    # шея/голова
    hx = x + flip * (body_rx * 0.95 + (s * 0.16 if neck else s * 0.10))
    hy = cy - body_ry * (0.75 if not neck else 1.15)
    if neck:
        line(buf, w, h, x + flip * body_rx * 0.55, cy - body_ry * 0.2, hx, hy, body, s * 0.16, 255)
    head_r = s * (0.20 if not neck else 0.14)
    ellipse(buf, w, h, hx, hy, head_r * 1.08, head_r, body, 255)
    if not neck:
        # мордочка
        ellipse(buf, w, h, hx + flip * head_r * 0.85, hy + head_r * 0.28,
                head_r * 0.5, head_r * 0.34, body, 255)
    # уши
    if ear == "pointy":
        for s2 in (-1, 1):
            ex = hx + s2 * head_r * 0.55
            poly(buf, w, h, [(ex - head_r * 0.30, hy - head_r * 0.72),
                             (ex + head_r * 0.30, hy - head_r * 0.72),
                             (ex + s2 * head_r * 0.10, hy - head_r * 1.65)], body, 255)
    elif ear == "flop":
        for s2 in (-1, 1):
            ellipse(buf, w, h, hx + s2 * head_r * 1.0, hy - head_r * 0.1,
                    head_r * 0.32, head_r * 0.62, body, 255)
    else:  # round
        for s2 in (-1, 1):
            ellipse(buf, w, h, hx + s2 * head_r * 0.7, hy - head_r * 0.75,
                    head_r * 0.30, head_r * 0.30, body, 255)
    if mane:
        for k in range(12):
            a = k * math.pi / 6
            ellipse(buf, w, h, hx + math.cos(a) * head_r * 1.05, hy + math.sin(a) * head_r * 1.05,
                    head_r * 0.42, head_r * 0.42, mix(body, P["accent"], 0.15), 255)
        ellipse(buf, w, h, hx, hy, head_r, head_r, body, 255)
    # глаз
    if luma(P["ground"]) < 60 or luma(P["ink"]) > 150:
        eye_c = P["accent"]
    else:
        eye_c = P["accent"] if rng.random() < 0.5 else P["glow"]
    ellipse(buf, w, h, hx + flip * head_r * 0.35, hy - head_r * 0.12,
            head_r * 0.16, head_r * 0.16, eye_c, 255)


def m_bird(buf, w, h, rng, P, S, horizon, silh, x=None, y=None, scale=1.0, flying=True,
           perched=False):
    s = h * (0.075 if perched else 0.13) * scale
    if perched:
        flying = False   # сидящая птица — не «крылья-галочка»
    x = x if x is not None else w * (0.2 + rng.random() * 0.6)
    y = y if y is not None else horizon * (0.25 + rng.random() * 0.45)
    body = silh
    ang = rng.uniform(-0.25, 0.1)
    if flying:
        # тело + раскрытые крылья (силуэт «M»)
        ellipse(buf, w, h, x, y, s * 0.5, s * 0.26, body, 255)
        for s2 in (-1, 1):
            pts = [(x, y - s * 0.05)]
            n = 8
            for k in range(1, n + 1):
                t = k / n
                wx = x + s2 * s * (0.5 + 1.45 * t)
                wy = y - s * (0.15 + math.sin(t * math.pi * 0.9) * 1.05) - t * s * 0.1
                pts.append((wx, wy))
            for k in range(1, n + 1):
                t = k / n
                wx = x + s2 * s * (0.5 + 1.45 * (1 - t))
                wy = y - s * (0.05 + math.sin((1 - t) * math.pi * 0.9) * 0.75)
                pts.append((wx, wy))
            poly(buf, w, h, pts, body, 255)
        # голова и клюв
        ellipse(buf, w, h, x + s * 0.5, y - s * 0.12, s * 0.24, s * 0.22, body, 255)
        poly(buf, w, h, [(x + s * 0.7, y - s * 0.16), (x + s * 1.05, y - s * 0.08),
                         (x + s * 0.7, y - s * 0.02)], mix(body, P["accent"], 0.3), 255)
        # хвост
        poly(buf, w, h, [(x - s * 0.4, y - s * 0.1), (x - s * 0.95, y - s * 0.28),
                         (x - s * 0.85, y), (x - s * 0.95, y + s * 0.24), (x - s * 0.4, y + s * 0.1)],
             body, 255)
    else:
        if perched:
            # птица на ветке: овальное тело, голова, глаз-блик
            ellipse(buf, w, h, x, y, s * 0.55, s * 0.75, body, 255)
            ellipse(buf, w, h, x + s * 0.12, y - s * 0.72, s * 0.40, s * 0.38, body, 255)
            poly(buf, w, h, [(x + s * 0.42, y - s * 0.74), (x + s * 0.86, y - s * 0.62),
                             (x + s * 0.42, y - s * 0.54)], P["accent"], 255)
            put(buf, w, x + s * 0.26, y - s * 0.80, mix(P["ink"], (255, 255, 255), 0.15), 0.9)
            put(buf, w, x + s * 0.30, y - s * 0.78, (255, 255, 255), 0.8)
            # крыло
            ellipse(buf, w, h, x - s * 0.10, y + s * 0.02, s * 0.30, s * 0.42,
                    mix(body, P["accent"], 0.25), 160)
            line(buf, w, h, x - s * 0.10, y + s * 0.55, x - s * 0.10, y + s * 0.95, body, 1.6, 255)
            line(buf, w, h, x + s * 0.14, y + s * 0.55, x + s * 0.14, y + s * 0.95, body, 1.6, 255)
            return
        ellipse(buf, w, h, x, y, s * 0.45, s * 0.6, body, 255)
        ellipse(buf, w, h, x, y - s * 0.6, s * 0.34, s * 0.32, body, 255)
        poly(buf, w, h, [(x + s * 0.28, y - s * 0.62), (x + s * 0.7, y - s * 0.5),
                         (x + s * 0.28, y - s * 0.44)], P["accent"], 255)
        line(buf, w, h, x - s * 0.1, y + s * 0.55, x - s * 0.1, y + s * 0.9, body, 1.5, 255)
        line(buf, w, h, x + s * 0.1, y + s * 0.55, x + s * 0.1, y + s * 0.9, body, 1.5, 255)


def m_fish(buf, w, h, rng, P, S, horizon, silh, x=None, y=None, scale=1.0):
    s = h * 0.14 * scale
    x = x if x is not None else w * (0.3 + rng.random() * 0.4)
    y = y if y is not None else horizon + h * 0.16
    flip = -1 if rng.random() < 0.5 else 1
    body = mix(P["primary"], P["accent"], 0.3)
    belly = mix(P["accent"], (255, 255, 255), 0.5)
    # хвост
    poly(buf, w, h, [(x - flip * s * 0.7, y), (x - flip * s * 1.3, y - s * 0.5),
                     (x - flip * s * 1.1, y), (x - flip * s * 1.3, y + s * 0.5)],
         mix(body, P["secondary"], 0.4), 255)
    # тело
    ellipse(buf, w, h, x, y, s * 0.8, s * 0.45, body, 255)
    ellipse(buf, w, h, x, y + s * 0.16, s * 0.6, s * 0.2, belly, 200)
    # плавник
    poly(buf, w, h, [(x - s * 0.1, y - s * 0.4), (x + s * 0.3, y - s * 0.75),
                     (x + s * 0.4, y - s * 0.35)], mix(body, P["secondary"], 0.5), 255)
    # глаз
    ellipse(buf, w, h, x + flip * s * 0.5, y - s * 0.08, s * 0.10, s * 0.10, (20, 20, 30), 255)
    ellipse(buf, w, h, x + flip * s * 0.52, y - s * 0.11, s * 0.035, s * 0.035, (255, 255, 255), 255)


def m_butterfly(buf, w, h, rng, P, S, horizon, silh, x=None, y=None, scale=1.0):
    s = h * 0.12 * scale
    x = x if x is not None else w * (0.3 + rng.random() * 0.4)
    y = y if y is not None else horizon * (0.4 + rng.random() * 0.35)
    wing = mix(P["primary"], P["secondary"], 0.3)
    wing2 = mix(P["accent"], P["primary"], 0.45)
    for s2 in (-1, 1):
        ellipse(buf, w, h, x + s2 * s * 0.55, y - s * 0.3, s * 0.55, s * 0.45, wing, 235)
        ellipse(buf, w, h, x + s2 * s * 0.45, y + s * 0.32, s * 0.4, s * 0.32, wing2, 235)
        ellipse(buf, w, h, x + s2 * s * 0.6, y - s * 0.3, s * 0.2, s * 0.2, P["accent"], 255)
    ellipse(buf, w, h, x, y, s * 0.10, s * 0.55, mix(P["ink"], P["primary"], 0.25), 255)
    for s2 in (-1, 1):
        line(buf, w, h, x, y - s * 0.5, x + s2 * s * 0.3, y - s * 0.95,
             mix(P["ink"], P["primary"], 0.25), 1.4, 255)


def m_dragon(buf, w, h, rng, P, S, horizon, silh, x=None, scale=1.0):
    """Дракон в профиль: змеиное тело волной, шея, голова с рогом, крыло, хвост."""
    s = h * 0.155 * scale
    x = x if x is not None else w * (0.34 + rng.random() * 0.3)
    ground = min(horizon, h * 0.98)
    body = mix(silh, P["secondary"], 0.28)
    belly = mix(body, P["primary"], 0.30)
    wing_c = mix(P["secondary"], P["ink"], 0.25)
    membrane = mix(P["accent"], P["secondary"], 0.45)
    accent = P["accent"]

    # --- хвост: уходящая влево волна из дисков ---
    body_pts = []
    n = 16
    for k in range(n):
        t = k / (n - 1)
        bx = x - s * 1.9 + t * s * 3.4
        by = ground - s * 1.25 + math.sin(t * 2.6 + 0.6) * s * 0.42
        body_pts.append((bx, by, s * (0.10 + 0.26 * math.sin(t * math.pi) ** 0.7)))
    for bx, by, r in body_pts:
        ellipse(buf, w, h, bx, by, r, r * 0.94, body, 255)
    # брюшные пластины
    for k in range(3, n - 4):
        bx, by, r = body_pts[k]
        ellipse(buf, w, h, bx, by + r * 0.45, r * 0.62, r * 0.30, belly, 150)

    # --- спинные шипы ---
    for k in range(4, n - 4, 2):
        bx, by, r = body_pts[k]
        poly(buf, w, h, [(bx - r * 0.45, by - r * 0.75), (bx + r * 0.15, by - r * 0.80),
                         (bx - r * 0.10, by - r * 2.0)], mix(body, accent, 0.35), 255)

    # --- шея и голова ---
    neck_x, neck_y = x + s * 1.35, ground - s * 2.55
    for k in range(7):
        t = k / 6
        nx = x + s * 1.28 + math.sin(t * 1.1) * s * 0.20 * t
        ny = (ground - s * 1.30) + (neck_y - (ground - s * 1.30)) * t
        r = s * (0.26 - 0.10 * t)
        ellipse(buf, w, h, nx, ny, r, r, body, 255)
    hx, hy = neck_x + s * 0.26, neck_y - s * 0.10
    # пасть
    poly(buf, w, h, [(hx + s * 0.30, hy + s * 0.02), (hx + s * 0.92, hy + s * 0.12),
                     (hx + s * 0.30, hy + s * 0.24)], body, 255)
    ellipse(buf, w, h, hx, hy, s * 0.32, s * 0.26, body, 255)
    line(buf, w, h, hx + s * 0.26, hy + s * 0.08, hx + s * 0.86, hy + s * 0.13, mix(body, P["ink"], 0.5), 1.4, 220)
    # рог
    poly(buf, w, h, [(hx - s * 0.02, hy - s * 0.20), (hx + s * 0.16, hy - s * 0.22),
                     (hx - s * 0.16, hy - s * 0.66)], mix(body, P["ink"], 0.25), 255)
    # глаз
    put(buf, w, int(hx + s * 0.12), int(hy - s * 0.04), accent, 0.95)
    put(buf, w, int(hx + s * 0.14), int(hy - s * 0.05), (255, 255, 255), 0.7)

    # --- крыло: мембрана из «пальцев» ---
    ax, ay = x + s * 0.10, ground - s * 1.62          # основание крыла на спине
    tips = [(ax - s * 1.15, ay - s * 0.62),           # дальний «палец» (назад)
            (ax - s * 0.62, ay - s * 1.16),           # средний
            (ax + s * 0.16, ay - s * 1.10)]           # ближний
    poly(buf, w, h, [(ax, ay)] + tips, wing_c, 245)
    for tx, ty in tips:
        line(buf, w, h, ax, ay, tx, ty, wing_c, max(1.4, s * 0.07), 250)
    # перепонки между «пальцами»: вогнутые дуги, полупрозрачные
    for i in range(len(tips) - 1):
        x1, y1 = tips[i]
        x2, y2 = tips[i + 1]
        arc = [(ax, ay)]
        for k in range(7):
            t = k / 6
            mx = x1 + (x2 - x1) * t
            my = y1 + (y2 - y1) * t
            sag = math.sin(t * math.pi) * s * 0.30
            arc.append((mx, my + sag))
        poly(buf, w, h, arc, membrane, 120)

    # --- лапы ---
    for off, fl in ((-0.35, -1), (0.55, 1)):
        lx = x + s * off
        line(buf, w, h, lx, ground - s * 1.05, lx + s * 0.10, ground - s * 0.10,
             body, max(2.0, s * 0.16), 255)
        line(buf, w, h, lx + s * 0.10, ground - s * 0.10, lx + s * 0.10 + s * 0.26 * fl,
             ground, body, max(1.8, s * 0.10), 255)

    # --- пламя из пасти (на «огонь»/«ember» палитрах) ---
    if S["glow"] > 0.05 or rng.random() < 0.35:
        for k in range(10):
            t = k / 9
            fx = hx + s * (0.60 + t * 0.75)
            fy = hy + s * (0.06 - t * 0.22 + (rng.random() - 0.5) * 0.10)
            if fx > w - 2:
                break
            r = s * (0.15 * (1 - 0.55 * t) + 0.03)
            ellipse(buf, w, h, fx, fy, r * 1.3, r * 0.85,
                    mix(accent, (255, 236, 170), 0.55 * t), 165)


def m_bust(buf, w, h, rng, P, S, horizon, silh, x=None, scale=1.0):
    s = h * 0.34 * scale
    x = x if x is not None else w * (0.42 + rng.random() * 0.16)
    base_y = horizon + h * 0.03
    skin = mix(P["primary"], (255, 235, 215), 0.55)
    hair_c = mix(P["ink"], P["secondary"], 0.3)
    # ореол позади
    glow_disc(buf, w, h, x, base_y - s * 0.9, s * 0.9, P["glow"], 0.30 + 0.35 * S["glow"])
    # плечи (пончо)
    poly(buf, w, h, [(x - s * 0.95, base_y + s * 0.15), (x - s * 0.62, base_y - s * 0.42),
                     (x - s * 0.2, base_y - s * 0.55), (x + s * 0.2, base_y - s * 0.55),
                     (x + s * 0.62, base_y - s * 0.42), (x + s * 0.95, base_y + s * 0.15)],
         mix(P["secondary"], P["ink"], 0.25), 255)
    # шея
    rect(buf, w, h, x - s * 0.16, base_y - s * 0.75, x + s * 0.16, base_y - s * 0.35, skin, 255)
    # голова
    hy = base_y - s * 0.95
    ellipse(buf, w, h, x, hy, s * 0.34, s * 0.42, skin, 255)
    # волосы
    style = rng.random()
    if style < 0.4:  # длинные
        ellipse(buf, w, h, x, hy - s * 0.1, s * 0.42, s * 0.44, hair_c, 255)
        ellipse(buf, w, h, x, hy + s * 0.12, s * 0.40, s * 0.40, hair_c, 255)
        ellipse(buf, w, h, x, hy + s * 0.02, s * 0.30, s * 0.36, skin, 255)
        for s2 in (-1, 1):
            ellipse(buf, w, h, x + s2 * s * 0.36, hy + s * 0.35, s * 0.14, s * 0.5, hair_c, 255)
    elif style < 0.75:  # короткие
        ellipse(buf, w, h, x, hy - s * 0.14, s * 0.38, s * 0.34, hair_c, 255)
        ellipse(buf, w, h, x, hy + s * 0.04, s * 0.31, s * 0.36, skin, 255)
    else:  # хвост/коса
        ellipse(buf, w, h, x, hy - s * 0.12, s * 0.40, s * 0.40, hair_c, 255)
        ellipse(buf, w, h, x, hy + s * 0.05, s * 0.30, s * 0.36, skin, 255)
        line(buf, w, h, x + s * 0.36, hy - s * 0.1, x + s * 0.55, hy + s * 0.75,
             hair_c, s * 0.14, 255)
    # лицо: глаза и улыбка
    for s2 in (-1, 1):
        ellipse(buf, w, h, x + s2 * s * 0.13, hy + s * 0.02, s * 0.045, s * 0.03,
                mix(P["ink"], hair_c, 0.3), 255)
    line(buf, w, h, x - s * 0.10, hy + s * 0.17, x + s * 0.10, hy + s * 0.17,
         mix(P["ink"], skin, 0.35), max(1.5, s * 0.02), 255)


def m_eye(buf, w, h, rng, P, S, horizon, silh, x=None, y=None, scale=1.0):
    s = h * 0.4 * scale
    x = x if x is not None else w * 0.5
    y = y if y is not None else horizon * 0.62
    white = mix((245, 245, 250), P["accent"], 0.2)
    # глазное яблоко (миндалевидное — два пересечённых эллипса)
    ellipse(buf, w, h, x, y, s * 0.62, s * 0.34, white, 255)
    # радика
    iris = mix(P["primary"], P["secondary"], 0.4)
    ellipse(buf, w, h, x, y, s * 0.30, s * 0.30, iris, 255)
    ellipse(buf, w, h, x, y, s * 0.13, s * 0.13, mix(P["ink"], P["secondary"], 0.2), 255)
    ellipse(buf, w, h, x - s * 0.09, y - s * 0.10, s * 0.06, s * 0.06, (255, 255, 255), 255)
    # веки
    up = []
    lo = []
    for k in range(21):
        t = k / 20
        ang = math.pi * t
        up.append((x - math.cos(ang) * s * 0.64, y - math.sin(ang) * s * 0.40))
        lo.append((x - math.cos(ang) * s * 0.64, y + math.sin(ang) * s * 0.36))
    for k in range(20):
        line(buf, w, h, up[k][0], up[k][1], up[k + 1][0], up[k + 1][1],
             mix(P["ink"], silh, 0.4), max(2, s * 0.05), 255)
        line(buf, w, h, lo[k][0], lo[k][1], lo[k + 1][0], lo[k + 1][1],
             mix(P["ink"], silh, 0.4), max(1.5, s * 0.03), 255)
    # ресницы
    for s2 in (-1, 1):
        for k in range(3):
            bx = x + s2 * s * (0.30 + k * 0.16)
            by = y - s * (0.30 - k * 0.05)
            line(buf, w, h, bx, by, bx + s2 * s * 0.12, by - s * 0.14,
                 mix(P["ink"], silh, 0.4), max(1.5, s * 0.03), 255)


def m_sword(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    s = h * 0.5 * scale
    x = w * (0.45 + rng.random() * 0.1)
    y = horizon - h * 0.06
    ang = rng.uniform(-0.5, 0.5)
    ca, sa = math.cos(ang), math.sin(ang)
    blade = mix(P["accent"], (255, 255, 255), 0.5)
    # клинок (повёрнутый ромб)
    def T(lx, ly):
        return (x + lx * ca - ly * sa, y + lx * sa + ly * ca)
    poly(buf, w, h, [T(-s * 0.045, 0), T(0, s * 0.06), T(s * 0.045, 0),
                     T(s * 0.03, -s * 0.72), T(0, -s * 0.80), T(-s * 0.03, -s * 0.72)],
         blade, 255)
    line(buf, w, h, *T(0, 0), *T(0, -s * 0.74), mix(P["secondary"], blade, 0.5), max(1.5, s * 0.012), 220)
    # гарда и рукоять
    poly(buf, w, h, [T(-s * 0.16, s * 0.02), T(s * 0.16, s * 0.02),
                     T(s * 0.13, s * 0.07), T(-s * 0.13, s * 0.07)],
         mix(P["desert" if False else "primary"], P["ink"], 0.35) if False else mix(P["primary"], P["ink"], 0.3), 255)
    poly(buf, w, h, [T(-s * 0.035, s * 0.07), T(s * 0.035, s * 0.07),
                     T(s * 0.03, s * 0.26), T(-s * 0.03, s * 0.26)],
         mix(P["ink"], P["secondary"], 0.3), 255)
    px_, py_ = T(0, s * 0.30)
    ellipse(buf, w, h, px_, py_, s * 0.05, s * 0.05, P["accent"], 255)
    glow_disc(buf, w, h, px_, py_, s * 0.16, P["glow"], 0.35 + 0.3 * S["glow"])


def m_crown(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    s = h * 0.30 * scale
    x = w * (0.44 + rng.random() * 0.12)
    y = horizon - h * 0.10
    gold = mix(P["accent"], P["primary"], 0.45)
    dark = mix(gold, P["ink"], 0.35)
    n = 5
    bw = s * 1.5
    pts = [(x - bw / 2, y)]
    step = bw / (n * 2)
    for k in range(1, n * 2 + 1):
        xx = x - bw / 2 + k * step
        yy = y - (s * 0.55 if k % 2 else 0)
        pts.append((xx, yy))
    pts.append((x + bw / 2, y))
    pts.append((x + bw / 2, y + s * 0.42))
    pts.append((x - bw / 2, y + s * 0.42))
    poly(buf, w, h, pts, gold, 255)
    rect(buf, w, h, x - bw / 2, y + s * 0.30, x + bw / 2, y + s * 0.48, dark, 255)
    for k in range(n):
        jx = x - bw / 2 + (k + 0.5) * bw / n
        col = P["primary"] if k % 2 else P["accent"]
        ellipse(buf, w, h, jx, y + s * 0.39, s * 0.07, s * 0.07, col, 255)
        glow_disc(buf, w, h, jx, y - (s * 0.55 if (k * 2 + 1) % 2 else 0), s * 0.12, col, 0.3)
    glow_disc(buf, w, h, x, y, s * 1.1, P["glow"], 0.3 + 0.3 * S["glow"])


def m_heart(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    s = h * 0.34 * scale
    x = w * (0.44 + rng.random() * 0.12)
    y = horizon - h * 0.16
    c = mix(P["primary"], (255, 60, 90), 0.45)
    r = s * 0.36
    ellipse(buf, w, h, x - r * 0.62, y, r, r, c, 255)
    ellipse(buf, w, h, x + r * 0.62, y, r, r, c, 255)
    poly(buf, w, h, [(x - r * 1.5, y + r * 0.35), (x + r * 1.5, y + r * 0.35),
                     (x, y + r * 2.1)], c, 255)
    ellipse(buf, w, h, x - r * 0.6, y - r * 0.3, r * 0.32, r * 0.24,
            mix(c, (255, 255, 255), 0.55), 220)
    glow_disc(buf, w, h, x, y + r * 0.4, s * 1.0, P["glow"], 0.30 + 0.35 * S["glow"])


def m_skull(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    s = h * 0.34 * scale
    x = w * (0.44 + rng.random() * 0.12)
    y = horizon - h * 0.14
    bone = mix((238, 235, 225), P["accent"], 0.3)
    dark = mix(P["ink"], P["secondary"], 0.15)
    ellipse(buf, w, h, x, y, s * 0.55, s * 0.52, bone, 255)
    rect(buf, w, h, x - s * 0.34, y + s * 0.25, x + s * 0.34, y + s * 0.62, bone, 255)
    for s2 in (-1, 1):
        ellipse(buf, w, h, x + s2 * s * 0.24, y - s * 0.03, s * 0.17, s * 0.20, dark, 255)
        glow_disc(buf, w, h, x + s2 * s * 0.24, y - s * 0.03, s * 0.24, P["glow"], 0.35 * S["glow"])
    poly(buf, w, h, [(x, y + s * 0.14), (x - s * 0.08, y + s * 0.30),
                     (x + s * 0.08, y + s * 0.30)], dark, 255)
    for k in range(5):
        tx = x - s * 0.26 + k * s * 0.13
        line(buf, w, h, tx, y + s * 0.30, tx, y + s * 0.60, dark, max(1.5, s * 0.02), 255)
    line(buf, w, h, x - s * 0.34, y + s * 0.44, x + s * 0.34, y + s * 0.44, dark, max(1.5, s * 0.02), 255)


def m_clock(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    s = h * 0.36 * scale
    x = w * (0.44 + rng.random() * 0.12)
    y = horizon - h * 0.16
    face = mix((250, 248, 240), P["accent"], 0.25)
    ring = mix(P["ink"], P["primary"], 0.35)
    glow_disc(buf, w, h, x, y, s * 1.25, P["glow"], 0.3 + 0.3 * S["glow"])
    ellipse(buf, w, h, x, y, s, s, ring, 255)
    ellipse(buf, w, h, x, y, s * 0.88, s * 0.88, face, 255)
    for k in range(12):
        a = k * math.pi / 6
        r0 = s * (0.72 if k % 3 else 0.64)
        line(buf, w, h, x + math.cos(a) * r0, y + math.sin(a) * r0,
             x + math.cos(a) * s * 0.82, y + math.sin(a) * s * 0.82,
             ring, max(1.5, s * (0.035 if k % 3 else 0.05)), 255)
    ha = rng.random() * math.pi * 2
    ma = ha + rng.random() * math.pi
    line(buf, w, h, x, y, x + math.cos(ha) * s * 0.45, y + math.sin(ha) * s * 0.45, ring, max(2, s * 0.06), 255)
    line(buf, w, h, x, y, x + math.cos(ma) * s * 0.68, y + math.sin(ma) * s * 0.68, mix(ring, P["primary"], 0.5), max(1.5, s * 0.04), 255)
    ellipse(buf, w, h, x, y, s * 0.06, s * 0.06, P["primary"], 255)


def m_book(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    s = h * 0.34 * scale
    x = w * (0.44 + rng.random() * 0.12)
    y = horizon - h * 0.06
    cover = mix(P["primary"], P["secondary"], 0.4)
    page = mix((252, 250, 240), P["accent"], 0.2)
    # раскрытая книга: две страницы-трапеции
    poly(buf, w, h, [(x - s * 1.1, y), (x - s * 0.06, y - s * 0.16),
                     (x - s * 0.06, y + s * 0.4), (x - s * 1.1, y + s * 0.30)], cover, 255)
    poly(buf, w, h, [(x + s * 1.1, y), (x + s * 0.06, y - s * 0.16),
                     (x + s * 0.06, y + s * 0.4), (x + s * 1.1, y + s * 0.30)], cover, 255)
    poly(buf, w, h, [(x - s * 1.0, y - s * 0.05), (x - s * 0.1, y - s * 0.19),
                     (x - s * 0.1, y + s * 0.33), (x - s * 1.0, y + s * 0.24)], page, 255)
    poly(buf, w, h, [(x + s * 1.0, y - s * 0.05), (x + s * 0.1, y - s * 0.19),
                     (x + s * 0.1, y + s * 0.33), (x + s * 1.0, y + s * 0.24)], page, 255)
    line(buf, w, h, x, y - s * 0.18, x, y + s * 0.37, mix(cover, P["ink"], 0.3), max(2, s * 0.03), 255)
    for k in range(4):
        ly = y - s * 0.02 + k * s * 0.075
        line(buf, w, h, x - s * 0.88, ly + s * 0.02, x - s * 0.18, ly, mix(page, P["ink"], 0.45), 1.4, 200)
        line(buf, w, h, x + s * 0.18, ly, x + s * 0.88, ly + s * 0.02, mix(page, P["ink"], 0.45), 1.4, 200)
    glow_disc(buf, w, h, x, y, s * 1.3, P["glow"], 0.25 + 0.3 * S["glow"])


def m_guitar(buf, w, h, rng, P, S, horizon, silh, scale=1.0):
    s = h * 0.44 * scale
    x = w * (0.44 + rng.random() * 0.12)
    y = horizon - h * 0.04
    ang = rng.uniform(-0.9, -0.4)
    ca, sa = math.cos(ang), math.sin(ang)

    def T(lx, ly):
        return (x + lx * ca - ly * sa, y + lx * sa + ly * ca)
    body = mix(P["primary"], P["secondary"], 0.35)
    dark = mix(P["ink"], body, 0.25)
    b1 = T(0, 0)
    b2 = T(0, s * 0.5)
    ellipse(buf, w, h, b1[0], b1[1], s * 0.34, s * 0.30, body, 255)
    ellipse(buf, w, h, b2[0], b2[1], s * 0.27, s * 0.24, body, 255)
    hole = T(0, s * 0.16)
    ellipse(buf, w, h, hole[0], hole[1], s * 0.11, s * 0.11, dark, 255)
    n1 = T(0, -s * 0.28)
    n2 = T(0, -s * 1.05)
    line(buf, w, h, n1[0], n1[1], n2[0], n2[1], dark, max(3, s * 0.075), 255)
    hd = T(0, -s * 1.12)
    ellipse(buf, w, h, hd[0], hd[1], s * 0.075, s * 0.10, dark, 255)
    for k in (-1, 0, 1):
        a1 = T(k * s * 0.03, -s * 0.24)
        a2 = T(k * s * 0.03, -s * 1.08)
        line(buf, w, h, a1[0], a1[1], a2[0], a2[1], P["accent"], 1.3, 220)
    glow_disc(buf, w, h, b1[0], b1[1], s * 0.9, P["glow"], 0.25 + 0.3 * S["glow"])


def m_abstract(buf, w, h, rng, P, S, horizon=None):
    """Абстрактная композиция, когда промпт не распознан или есть стиль abstract."""
    cx = w * 0.5
    cy = h * 0.5
    cols = [P["primary"], P["secondary"], P["accent"], P["glow"],
            mix(P["primary"], (255, 255, 255), 0.4), mix(P["secondary"], P["ink"], 0.3)]
    n_shapes = int(3 + 4 * (0.5 + S["complexity"]) + rng.random() * 2)
    for k in range(n_shapes):
        kind = rng.randrange(5)
        col = cols[k % len(cols)]
        a = rng.randint(170, 245)
        px = cx + rng.uniform(-w * 0.28, w * 0.28)
        py = cy + rng.uniform(-h * 0.28, h * 0.28)
        sz = h * (0.10 + rng.random() * 0.22)
        if kind == 0:
            ellipse(buf, w, h, px, py, sz, sz, col, a)
        elif kind == 1:
            poly(buf, w, h, [(px, py - sz), (px - sz * 0.9, py + sz * 0.75),
                             (px + sz * 0.9, py + sz * 0.75)], col, a)
        elif kind == 2:
            rect(buf, w, h, px - sz * 0.8, py - sz * 0.3, px + sz * 0.8, py + sz * 0.3, col, a)
        elif kind == 3:
            for t in range(28):
                ang = t / 28 * math.pi * 1.5
                ellipse(buf, w, h, px + math.cos(ang) * sz, py + math.sin(ang) * sz,
                        sz * 0.10, sz * 0.10, col, a)
        else:
            ellipse(buf, w, h, px, py, sz, sz * 0.35, col, a)
    # тонкие контуры
    for k in range(2):
        px = cx + rng.uniform(-w * 0.2, w * 0.2)
        py = cy + rng.uniform(-h * 0.2, h * 0.2)
        sz = h * (0.14 + rng.random() * 0.16)
        for t in range(40):
            ang = t / 40 * math.pi * 2
            put(buf, w, int(px + math.cos(ang) * sz), int(py + math.sin(ang) * sz), P["accent"], 0.8)


# --- эффекты ----------------------------------------------------------------

def fx_rain(buf, w, h, rng, P, S, horizon):
    c = mix(P["accent"], (220, 240, 255), 0.6)
    n = int(140 + 220 * (0.5 + S["complexity"]))
    ln = h * 0.055
    for _ in range(n):
        x = rng.randrange(-20, w + 20)
        y = rng.randrange(-10, h)
        line(buf, w, h, x, y, x - ln * 0.28, y + ln, c, 1.2, 130)


def fx_snow(buf, w, h, rng, P, S, horizon):
    c = (255, 255, 255)
    n = int(120 + 260 * (0.5 + S["complexity"]))
    for _ in range(n):
        x = rng.randrange(w)
        y = rng.randrange(h)
        r = 1.0 + rng.random() * 2.4
        drift = math.sin(y * 0.05 + x * 0.01) * 4
        ellipse(buf, w, h, x + drift, y, r, r, c, rng.randint(120, 235))
    # снежный покров
    for y in range(int(horizon), h, 3):
        t = (y - horizon) / max(1.0, h - horizon)
        a = int(70 * (1 - t * 0.5))
        if a > 6:
            rect(buf, w, h, 0, y, w, y + 3, (250, 252, 255), a)


def fx_lightning(buf, w, h, rng, P, S, horizon):
    x = rng.randrange(int(w * 0.2), int(w * 0.8))
    y = 0
    pts = [(x, y)]
    while y < horizon * 0.92:
        y += rng.randint(int(h * 0.03), int(h * 0.08))
        x += rng.randint(int(-w * 0.06), int(w * 0.06))
        pts.append((x, y))
    glow_c = mix(P["accent"], (255, 255, 255), 0.6)
    for k in range(len(pts) - 1):
        line(buf, w, h, pts[k][0], pts[k][1], pts[k + 1][0], pts[k + 1][1],
             glow_c, 7, 70)
        line(buf, w, h, pts[k][0], pts[k][1], pts[k + 1][0], pts[k + 1][1],
             (255, 255, 255), 2.2, 240)
        if rng.random() < 0.4:
            bx, by = pts[k + 1]
            ex = bx + rng.randint(int(-w * 0.12), int(w * 0.12))
            ey = by + rng.randint(int(h * 0.03), int(h * 0.10))
            line(buf, w, h, bx, by, ex, ey, glow_c, 3, 140)
    # вспышка неба
    rect(buf, w, h, 0, 0, w, int(horizon), (255, 255, 255), 26)


def fx_fire(buf, w, h, rng, P, S, horizon):
    cx = w * (0.35 + rng.random() * 0.3)
    fw = h * 0.16
    base_y = horizon + h * 0.02
    layers = [(mix(P["ink"], P["secondary"], 0.4), 1.0, 0.75),
              (P["secondary"], 0.78, 0.55),
              (P["primary"], 0.55, 0.38),
              (P["accent"], 0.34, 0.24)]
    for col, hs, ws in layers:
        n = int(7 + 6 * S["complexity"])
        for k in range(n):
            fx = cx + rng.uniform(-fw * 0.85, fw * 0.85)
            fh = h * 0.20 * hs * (0.6 + rng.random() * 0.7)
            wdt = fw * ws * 0.32 * (0.7 + rng.random() * 0.6)
            pts = [(fx - wdt, base_y)]
            steps = 7
            for s in range(1, steps + 1):
                t = s / steps
                sway = math.sin(t * 5 + rng.random() * 2) * wdt * 0.5 * t
                pts.append((fx + sway - wdt * (1 - t) * 0.8, base_y - fh * t))
            for s in range(steps, 0, -1):
                t = s / steps
                sway = math.sin(t * 5 + rng.random() * 2) * wdt * 0.5 * t
                pts.append((fx + sway + wdt * (1 - t) * 0.8, base_y - fh * t))
            poly(buf, w, h, pts, col, 225)
    # угли и искры
    for _ in range(int(30 + 50 * S["complexity"])):
        x = cx + rng.uniform(-fw, fw)
        y = base_y - rng.random() * h * 0.3
        ellipse(buf, w, h, x, y, 1.6, 1.6, P["accent"], rng.randint(140, 255))
    glow_disc(buf, w, h, cx, base_y - h * 0.1, fw * 2.2, P["glow"], 0.4 + 0.3 * S["glow"])


def fx_fog(buf, w, h, rng, P, S, horizon):
    c = mix(P["accent"], (255, 255, 255), 0.4)
    n = fbm(w, h, max(10, w // 12), 2, random.Random(rng.randrange(1 << 30)))
    top = horizon - h * 0.22
    bot = min(h - 1, horizon + h * 0.16)
    for y in range(int(top), int(bot)):
        env = math.sin((y - top) / max(1, bot - top) * math.pi)
        for x in range(0, w, 2):
            v = n[y * w + x]
            af = env * v * (0.30 + 0.30 * (0.5 + S["complexity"]))
            if af > 0.03:
                put(buf, w, x, y, c, min(0.75, af))
                if x + 1 < w:
                    put(buf, w, x + 1, y, c, min(0.75, af))


def fx_fireflies(buf, w, h, rng, P, S, horizon):
    c = P["accent"]
    n = int(18 + 34 * (0.5 + S["complexity"]))
    for _ in range(n):
        x = rng.randrange(w)
        y = rng.randrange(int(horizon * 0.25), max(int(horizon * 0.25) + 2, int(horizon + h * 0.05)))
        r = 1.2 + rng.random() * 1.8
        glow_disc(buf, w, h, x, y, r * 4, c, 0.5)
        ellipse(buf, w, h, x, y, r, r, (255, 255, 220), 255)


def fx_grid(buf, w, h, rng, P, S, horizon):
    c = P["secondary"]
    c2 = P["primary"]
    vp_x = w * 0.5
    # продольные
    for k in range(-14, 15):
        xb = vp_x + k * w * 0.13
        line(buf, w, h, xb, h, vp_x + k * 2, horizon, c, 1.6, 150)
    # поперечные (перспектива)
    n = 10
    for k in range(1, n + 1):
        t = (k / n) ** 2.1
        y = horizon + (h - horizon) * t
        line(buf, w, h, 0, y, w, y, c, 1.4 + t * 1.6, 130 + int(60 * t))
    # свечение горизонта
    glow_disc(buf, w, h, vp_x, horizon, w * 0.35, c2, 0.35 + 0.3 * S["glow"])
    rect(buf, w, h, 0, horizon - 2, w, horizon + 2, P["accent"], 200)


def fx_scanlines(buf, w, h, rng, P, S):
    for y in range(0, h, 3):
        off = (y * w) << 2
        for x in range(w):
            i = off + (x << 2)
            buf[i] = int(buf[i] * 0.80)
            buf[i + 1] = int(buf[i + 1] * 0.80)
            buf[i + 2] = int(buf[i + 2] * 0.80)


def fx_pixelate(buf, w, h, rng, P, S, block=5):
    for by in range(0, h, block):
        for bx in range(0, w, block):
            sr = sg = sb = cnt = 0
            y1 = min(h, by + block)
            x1 = min(w, bx + block)
            for y in range(by, y1):
                off = (y * w + bx) << 2
                for x in range(bx, x1):
                    sr += buf[off]
                    sg += buf[off + 1]
                    sb += buf[off + 2]
                    off += 4
                    cnt += 1
            if not cnt:
                continue
            r, g, b = sr // cnt, sg // cnt, sb // cnt
            for y in range(by, y1):
                off = (y * w + bx) << 2
                for x in range(bx, x1):
                    buf[off] = r
                    buf[off + 1] = g
                    buf[off + 2] = b
                    off += 4


# ---------------------------------------------------------------------------
# Постобработка: свечение, градация по θ, виньетка, зерно, замер признаков
# ---------------------------------------------------------------------------

def bloom(buf, w, h, strength=0.5):
    if strength <= 0.02:
        return
    k = 8
    lw = max(4, w // k)
    lh = max(4, h // k)
    low = [[0, 0, 0] for _ in range(lw * lh)]
    cnt = [0] * (lw * lh)
    for y in range(0, h, 2):
        ly = min(lh - 1, y // k)
        row = (y * w) << 2
        for x in range(0, w, 2):
            i = row + (x << 2)
            li = ly * lw + min(lw - 1, x // k)
            low[li][0] += buf[i]
            low[li][1] += buf[i + 1]
            low[li][2] += buf[i + 2]
            cnt[li] += 1
    for li in range(lw * lh):
        if cnt[li]:
            low[li][0] //= cnt[li]
            low[li][1] //= cnt[li]
            low[li][2] //= cnt[li]
    # блюр 3x3 (два прохода)
    for _ in range(2):
        nl = [[0, 0, 0] for _ in range(lw * lh)]
        for y in range(lh):
            for x in range(lw):
                sr = sg = sb = n = 0
                for dy in (-1, 0, 1):
                    yy = y + dy
                    if yy < 0 or yy >= lh:
                        continue
                    for dx in (-1, 0, 1):
                        xx = x + dx
                        if xx < 0 or xx >= lw:
                            continue
                        c = low[yy * lw + xx]
                        sr += c[0]
                        sg += c[1]
                        sb += c[2]
                        n += 1
                nl[y * lw + x] = [sr // n, sg // n, sb // n]
        low = nl
    # апсемпл и сложение
    st = strength * 0.85
    for y in range(h):
        fy = (y / k)
        y0 = min(lh - 1, int(fy))
        ty = min(1.0, fy - y0)
        row = (y * w) << 2
        for x in range(w):
            fx = (x / k)
            x0 = min(lw - 1, int(fx))
            tx = min(1.0, fx - x0)
            a = low[y0 * lw + x0]
            b = low[y0 * lw + min(lw - 1, x0 + 1)]
            c = low[min(lh - 1, y0 + 1) * lw + x0]
            d = low[min(lh - 1, y0 + 1) * lw + min(lw - 1, x0 + 1)]
            i = row + (x << 2)
            for ch in range(3):
                v = (a[ch] * (1 - tx) + b[ch] * tx) * (1 - ty) + \
                    (c[ch] * (1 - tx) + d[ch] * tx) * ty
                nv = int(buf[i + ch] + (v - 60) * st)
                buf[i + ch] = 0 if nv < 0 else (255 if nv > 255 else nv)


def grade(buf, w, h, theta):
    """Применяем θ: яркость, насыщенность, контраст, тепло, свечение."""
    bright = theta.get("bright", 0.0) * 90
    sat = 1.0 + theta.get("sat", 0.0)
    con = 1.0 + theta.get("contrast", 0.0)
    warm = theta.get("warmth", 0.0) * 26
    glow = max(0.0, theta.get("glow", 0.0))
    n = len(buf)
    i = 0
    while i < n:
        r = buf[i]
        g = buf[i + 1]
        b = buf[i + 2]
        # тепло
        if warm:
            r += warm
            b -= warm
            g += warm * 0.25
        # насыщенность
        if sat != 1.0:
            l = 0.299 * r + 0.587 * g + 0.114 * b
            r = l + (r - l) * sat
            g = l + (g - l) * sat
            b = l + (b - l) * sat
        # контраст
        if con != 1.0:
            r = (r - 128) * con + 128
            g = (g - 128) * con + 128
            b = (b - 128) * con + 128
        # яркость
        if bright:
            r += bright
            g += bright
            b += bright
        # мягкое свечение светлых зон
        if glow > 0.05:
            l = 0.299 * r + 0.587 * g + 0.114 * b
            if l > 170:
                k = (l - 170) / 85.0 * glow * 60
                r += k
                g += k
                b += k
        buf[i] = 0 if r < 0 else (255 if r > 255 else int(r))
        buf[i + 1] = 0 if g < 0 else (255 if g > 255 else int(g))
        buf[i + 2] = 0 if b < 0 else (255 if b > 255 else int(b))
        i += 4


def vignette(buf, w, h, amount=0.35):
    cx, cy = w / 2, h / 2
    maxd = math.hypot(cx, cy)
    for y in range(h):
        dy2 = ((y - cy) / cy) ** 2
        row = (y * w) << 2
        for x in range(w):
            dx2 = ((x - cx) / cx) ** 2
            d = math.sqrt(dx2 + dy2)
            f = 1.0 - amount * (d * d)
            if f >= 0.999:
                continue
            i = row + (x << 2)
            buf[i] = int(buf[i] * f)
            buf[i + 1] = int(buf[i + 1] * f)
            buf[i + 2] = int(buf[i + 2] * f)


def grain(buf, w, h, rng, amount=6):
    n = len(buf)
    i = 0
    while i < n:
        d = rng.randint(-amount, amount)
        r = buf[i] + d
        g = buf[i + 1] + d
        b = buf[i + 2] + d
        buf[i] = 0 if r < 0 else (255 if r > 255 else r)
        buf[i + 1] = 0 if g < 0 else (255 if g > 255 else g)
        buf[i + 2] = 0 if b < 0 else (255 if b > 255 else b)
        i += 4


def measure_phi(buf, w, h):
    """Признаки изображения для модели (яркость, насыщенность, контраст...)."""
    sb = ss = sq = sw = sg = se = 0.0
    hues = []
    n = 0
    prev_l = None
    stride = 4
    for y in range(0, h, stride):
        row = (y * w) << 2
        for x in range(0, w, stride):
            i = row + (x << 2)
            r, g, b = buf[i], buf[i + 1], buf[i + 2]
            l = 0.299 * r + 0.587 * g + 0.114 * b
            sb += l
            mx = max(r, g, b)
            mn = min(r, g, b)
            ss += 0 if mx == 0 else (mx - mn) / mx
            sq += (l - 128) ** 2
            sw += r - b
            if l > 210:
                sg += 1
            if prev_l is not None:
                se += abs(l - prev_l)
            prev_l = l
            if mx != mn and n % 7 == 0:
                if mx == r:
                    hh = ((g - b) / (mx - mn)) % 6
                elif mx == g:
                    hh = (b - r) / (mx - mn) + 2
                else:
                    hh = (r - g) / (mx - mn) + 4
                hues.append(hh * 60)
            n += 1
    if n == 0:
        n = 1
    bright = min(1.0, (sb / n) / 255.0)
    sat = min(1.0, ss / n)
    contrast = min(1.0, math.sqrt(sq / n) / 110.0)
    warmth = max(0.0, min(1.0, 0.5 + (sw / n) / 110.0))
    glow = min(1.0, sg / n * 3.0)
    edge = min(1.0, (se / n) / 48.0)
    if len(hues) > 2:
        mean_h = sum(hues) / len(hues)
        var = sum((x - mean_h) ** 2 for x in hues) / len(hues)
        huevar = min(1.0, math.sqrt(var) / 120.0)
    else:
        huevar = 0.3
    complexity = max(0.0, min(1.0, 0.55 * edge + 0.45 * (0.5 + 0.5 * (contrast - 0.4))))
    return dict(bright=bright, sat=sat, contrast=contrast, warmth=warmth,
                glow=glow, edge=edge, huevar=huevar,
                complexity=max(0.0, min(1.0, complexity)))


# ---------------------------------------------------------------------------
# Композитор сцены
# ---------------------------------------------------------------------------

def render_image(prompt, seed, size=512, theta=None, palette_name=None):
    """Главная функция: промпт + seed + θ + палитра → (buf, meta)."""
    rng = random.Random(seed)
    theta = theta or {k: 0.0 for k in ("bright", "sat", "contrast", "complexity", "warmth", "glow")}
    pal_name = palette_name or "sunset"
    w = h = int(size)
    concepts, styles, others = parse_prompt(prompt)
    # «осенний», «праздничный» и т.п. — подсказки палитры, они сильнее выбора модели
    for c in concepts:
        info = CONCEPTS[c]
        if info.get("layer") == "style_pal" and info.get("pal"):
            pal_name = info["pal"][0]
    if pal_name not in PALETTES:
        pal_name = "sunset"
    P = PALETTES[pal_name]

    S = dict(complexity=max(-0.6, min(0.6, theta.get("complexity", 0.0))),
             glow=max(-0.6, min(0.6, theta.get("glow", 0.0))))

    buf = bytearray(w * h * 4)
    # фон-градиент
    if "sunset" in concepts or pal_name in ("sunset", "dawn", "ember"):
        stops = list(P["sky"])
        fill_vgrad(buf, w, h, stops, xf=0.0)
        horizon = h * (0.62 + 0.08 * rng.random())
        cx = w * (0.38 + rng.random() * 0.24)
        m_sunset_glow(buf, w, h, rng, P, S, cx, horizon)
    else:
        stops = list(P["sky"])
        fill_vgrad(buf, w, h, stops, xf=0.0)
        horizon = h * (0.60 + 0.10 * rng.random())
        cx = w * (0.5 + rng.uniform(-0.08, 0.08))

    space = any(c in concepts for c in ("galaxy", "planet", "stars", "moon"))
    if space:
        horizon = h * 1.3  # земли нет — космос

    # силуэт по контрасту с фоном
    sky_mid = P["sky"][min(1, len(P["sky"]) - 1)][1]
    if luma(sky_mid) < 70:
        silh = mix(P["ink"], P["accent"], 0.55)
    else:
        silh = P["ink"]

    # --- небо ---
    if "aurora" in concepts:
        m_aurora(buf, w, h, rng, P, S, horizon)
    if "galaxy" in concepts:
        m_galaxy(buf, w, h, rng, P, S, w * 0.5, h * 0.42)
    want_stars = "stars" in concepts or space or "night" in concepts or \
        ("moon" in concepts and pal_name in ("night", "cosmic"))
    if want_stars:
        m_stars(buf, w, h, rng, P, S, density=1.4 if space else 1.0)
    if "moon" in concepts and "galaxy" not in concepts:
        mx = w * (0.22 + rng.random() * 0.56)
        m_moon(buf, w, h, rng, P, S, mx, h * (0.14 + rng.random() * 0.16), h * 0.075)
    if "sun" in concepts and "sunset" not in concepts:
        sx = w * (0.2 + rng.random() * 0.6)
        m_sun(buf, w, h, rng, P, S, sx, h * (0.14 + rng.random() * 0.18), h * 0.065)
    if "planet" in concepts:
        m_planet(buf, w, h, rng, P, S, w * (0.3 + rng.random() * 0.4),
                 h * (0.25 + rng.random() * 0.2), h * (0.10 + rng.random() * 0.07))
    if "rainbow" in concepts:
        m_rainbow(buf, w, h, rng, P, S, w * (0.4 + rng.random() * 0.2), horizon)
    want_clouds = "cloud" in concepts or (not space and rng.random() < 0.45
                                          and "fog" not in concepts)
    if want_clouds:
        m_clouds(buf, w, h, rng, P, S, horizon,
                 n_clouds=2 + int(3 * (0.5 + S["complexity"])))

    # --- земля / вода ---
    if not space:
        if "sea" in concepts:
            m_sea(buf, w, h, rng, P, S, horizon)
        else:
            ground_top = mix(P["ground"], P["secondary"], 0.35)
            ground_bot = mix(P["ground"], P["ink"], 0.45)
            for y in range(int(horizon), h):
                t = (y - horizon) / max(1.0, h - horizon)
                c = ic(mix(ground_top, ground_bot, t))
                off = (y * w) << 2
                buf[off:off + w * 4] = (bytes(c) + b"\xff") * w
            # трава/холмы по умолчанию, если задний план не задан
            back_given = any(c in concepts for c in ("mountain", "city", "forest", "desert", "castle"))
            if not back_given:
                for k in range(2):
                    col = mix(P["ground"], P["secondary"], 0.2 + 0.2 * k)
                    pts = []
                    step = max(6, w // 40)
                    ph = rng.random() * 6
                    amp = h * (0.03 + 0.03 * rng.random())
                    for x in range(0, w + step, step):
                        y = horizon + 2 + k * h * 0.05 + amp * math.sin(x / w * (1.5 + k) * math.pi * 2 + ph)
                        pts.append((x, y))
                    pts += [(w, h), (0, h)]
                    poly(buf, w, h, pts, col, 255)

    # --- задний план ---
    if "mountain" in concepts:
        m_mountains(buf, w, h, rng, P, S, horizon, silh)
    if "city" in concepts:
        m_city(buf, w, h, rng, P, S, horizon, silh)
    if "castle" in concepts:
        m_castle(buf, w, h, rng, P, S, horizon, silh)
    if "forest" in concepts:
        m_forest(buf, w, h, rng, P, S, horizon, silh)
    if "desert" in concepts:
        m_dunes(buf, w, h, rng, P, S, horizon, silh)

    # --- средний план ---
    if "wave" in concepts:
        m_waves(buf, w, h, rng, P, S, horizon)
    if "waterfall" in concepts:
        m_waterfall(buf, w, h, rng, P, S, horizon, silh)
    if "island" in concepts:
        m_island(buf, w, h, rng, P, S, horizon, silh)
    if "lighthouse" in concepts:
        m_lighthouse(buf, w, h, rng, P, S, horizon, silh, sea=("sea" in concepts))
    if "ship" in concepts:
        m_ship(buf, w, h, rng, P, S, horizon, silh)
    if "house" in concepts:
        m_house(buf, w, h, rng, P, S, horizon, silh)
    tree_x = tree_th = None
    if "tree" in concepts and "forest" not in concepts:
        tree_x = w * (0.24 + rng.random() * 0.52)
        tree_scale = 0.8 + 0.5 * rng.random()
        m_tree(buf, w, h, rng, P, S, horizon, silh, x=tree_x, scale=tree_scale)
        tree_th = h * 0.34 * tree_scale
    if "flower" in concepts:
        for k in range(2 + int(3 * (0.5 + S["complexity"]))):
            m_flower(buf, w, h, rng, P, S, horizon,
                     x=rng.random() * w, scale=0.7 + rng.random() * 0.8)
    if "cactus" in concepts:
        m_cactus(buf, w, h, rng, P, S, horizon, silh)
    if "palm" in concepts:
        m_palm(buf, w, h, rng, P, S, horizon, silh)
    if "car" in concepts:
        m_car(buf, w, h, rng, P, S, horizon, silh)

    # --- главный герой ---
    # для космоса земли нет: герой «парит» на высоте ground_h
    ground_h = horizon if horizon <= h else h * 0.66
    sky_h = min(horizon, h)
    subject_concepts = [c for c in concepts if CONCEPT_LAYER(c) == "subject"]
    positioned = ("quadruped", "bird", "fish", "butterfly", "dragon", "bust")
    placed = False
    for c in subject_concepts:
        motif = CONCEPT_MOTIF(c)
        x = w * (0.30 + rng.random() * 0.40)
        if motif == "quadruped":
            species = c if c in ("cat", "dog", "wolf", "fox", "lion", "horse") else "cat"
            m_quadruped(buf, w, h, rng, P, S, ground_h, silh, species=species, x=x,
                        flip=rng.random() < 0.5)
            placed = True
            continue
        elif motif == "bird":
            perched = tree_x is not None
            if perched:
                # сидит на макушке кроны — так силуэт не тонет в листве
                side = 1 if tree_x < w * 0.5 else -1
                px = min(w * 0.84, max(w * 0.16, tree_x + side * tree_th * 0.34))
                py = ground_h - tree_th * 1.16
                m_bird(buf, w, h, rng, P, S, ground_h,
                       mix(silh, P["ink"], 0.35),
                       x=px, y=py, scale=1.05, perched=True)
            else:
                m_bird(buf, w, h, rng, P, S, ground_h, silh, x=x,
                       y=sky_h * (0.3 + rng.random() * 0.35), flying=True)
            placed = True
            continue
        elif motif == "fish":
            yy = ground_h + h * 0.15 if "sea" in concepts else sky_h * (0.45 + rng.random() * 0.3)
            m_fish(buf, w, h, rng, P, S, ground_h, silh, x=x, y=yy)
            placed = True
            continue
        elif motif == "butterfly":
            m_butterfly(buf, w, h, rng, P, S, ground_h, silh, x=x,
                        y=sky_h * (0.35 + rng.random() * 0.35))
            placed = True
            continue
        elif motif == "dragon":
            m_dragon(buf, w, h, rng, P, S, ground_h, silh, x=x)
            placed = True
            continue
        elif motif == "bust":
            m_bust(buf, w, h, rng, P, S, ground_h, silh, x=w * (0.42 + rng.random() * 0.16))
            placed = True
            continue
        elif motif == "eye":
            m_eye(buf, w, h, rng, P, S, ground_h, silh, x=w * 0.5, y=h * 0.40)
            placed = True
            break
        elif motif == "sword":
            m_sword(buf, w, h, rng, P, S, ground_h, silh)
            placed = True
            break
        elif motif == "crown":
            m_crown(buf, w, h, rng, P, S, ground_h, silh)
            placed = True
            break
        elif motif == "heart":
            m_heart(buf, w, h, rng, P, S, ground_h, silh)
            placed = True
            break
        elif motif == "skull":
            m_skull(buf, w, h, rng, P, S, ground_h, silh)
            placed = True
            break
        elif motif == "clock":
            m_clock(buf, w, h, rng, P, S, ground_h, silh)
            placed = True
            break
        elif motif == "book":
            m_book(buf, w, h, rng, P, S, ground_h, silh)
            placed = True
            break
        elif motif == "guitar":
            m_guitar(buf, w, h, rng, P, S, ground_h, silh)
            placed = True
            break

    if not placed and not any(CONCEPT_LAYER(c) == "back" for c in concepts):
        # ничего не распознано или только стили — рисуем абстракцию
        if not concepts or all(CONCEPT_LAYER(c) in ("none", "fx", "sky", "style_pal") for c in concepts):
            if "sunset" not in concepts:
                m_abstract(buf, w, h, rng, P, S)

    # --- эффекты ---
    if "rain" in concepts:
        fx_rain(buf, w, h, rng, P, S, horizon)
    if "snow" in concepts:
        fx_snow(buf, w, h, rng, P, S, horizon)
    if "lightning" in concepts:
        fx_lightning(buf, w, h, rng, P, S, horizon)
    if "fire" in concepts:
        fx_fire(buf, w, h, rng, P, S, horizon)
    if "fog" in concepts:
        fx_fog(buf, w, h, rng, P, S, horizon)
    if _style_has(styles, "grid"):
        fx_grid(buf, w, h, rng, P, S, horizon)
    if ("night" in concepts or "forest" in concepts) and "rain" not in concepts and "snow" not in concepts:
        if rng.random() < 0.7:
            fx_fireflies(buf, w, h, rng, P, S, horizon)

    # --- постобработка ---
    bloom(buf, w, h, strength=0.35 + 0.5 * max(0.0, S["glow"]))
    grade(buf, w, h, theta)
    if _style_has(styles, "scanlines"):
        fx_scanlines(buf, w, h, rng, P, S)
    if _style_has(styles, "pixelate"):
        fx_pixelate(buf, w, h, rng, P, S, block=max(3, int(size / 140)))
    vignette(buf, w, h, amount=0.30 + 0.15 * max(0.0, -theta.get("bright", 0.0)) + 0.08 * S["complexity"])
    grain(buf, w, h, rng, amount=5)

    phi = measure_phi(buf, w, h)
    meta = dict(concepts=concepts, styles=styles, others=others,
                palette=pal_name, horizon=round(horizon, 1), phi=phi)
    return buf, meta


def CONCEPT_LAYER(name):
    return CONCEPTS[name]["layer"]


def CONCEPT_MOTIF(name):
    return CONCEPTS[name]["motif"]


def _style_has(styles, fx):
    for s in styles:
        if fx in STYLES[s].get("fx", []):
            return True
    return False
