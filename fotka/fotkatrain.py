"""Фотка AI — обучение на настоящих фотографиях.

Модуль делает три вещи:

1. `build_dataset` читает папки `dataset/<концепт>/*.jpg|png`, приводит фото
   к 64x64 и считает по трём горизонтальным полосам (небо / середина / земля)
   статистику: средний цвет в Lab, разброс, гистограмму яркости, «занятость»
   (средний градиент). Это обучающая выборка.
2. `train` подгоняет параметры переноса: регрессию «концепты промпта → цветовые
   моменты» (ridge, закрытая форма) и глобальные коэффициенты переноса
   (покоординатный спуск по настоящему лоссу на фотографиях). Лосс печатается
   по эпохам — видно, как он падает.
3. `apply` берёт уже отрендеренный кадр и приводит его цвет/контраст/детальность
   к выученному фото-профилю. Структура кадра не меняется — меняется только
   материал: свет, тон, зерно.

Никакой магии: без numpy и без интернета, только stdlib + арифметика.
Веса лежат в `~/.fotka/train.json` и переживают перезапуск.
"""

import json
import math
import os
import random

IMAGE_EXT = (".jpg", ".jpeg", ".png", ".webp", ".bmp")

BANDS = ((0.00, 0.40), (0.40, 0.72), (0.72, 1.00))
BAND_NAMES = ("sky", "mid", "ground")
HIST_BINS = 16


# --------------------------------------------------------------------------
# цветовые пространства
# --------------------------------------------------------------------------
def _srgb_to_lin(c):
    c = c / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def rgb_to_lab(r, g, b):
    r, g, b = _srgb_to_lin(r), _srgb_to_lin(g), _srgb_to_lin(b)
    x = 0.4124 * r + 0.3576 * g + 0.1805 * b
    y = 0.2126 * r + 0.7152 * g + 0.0722 * b
    z = 0.0193 * r + 0.1192 * g + 0.9505 * b
    x, y, z = x / 0.95047, y, z / 1.08883

    def f(t):
        return t ** (1.0 / 3.0) if t > 0.008856 else (7.787 * t + 16.0 / 116.0)

    fx, fy, fz = f(x), f(y), f(z)
    return (116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))


def _lin_to_srgb(c):
    if c <= 0.0031308:
        return c * 12.92
    return 1.055 * (c ** (1.0 / 2.4)) - 0.055


def lab_to_rgb(L, a, b):
    fy = (L + 16.0) / 116.0
    fx = fy + a / 500.0
    fz = fy - b / 200.0

    def finv(t):
        return t ** 3 if t ** 3 > 0.008856 else (t - 16.0 / 116.0) / 7.787

    x = 0.95047 * finv(fx)
    y = 1.00000 * finv(fy)
    z = 1.08883 * finv(fz)
    r = 3.2406 * x - 1.5372 * y - 0.4986 * z
    g = -0.9689 * x + 1.8758 * y + 0.0415 * z
    bl = 0.0557 * x - 0.2040 * y + 1.0570 * z
    out = []
    for c in (r, g, bl):
        c = _lin_to_srgb(c)
        out.append(max(0.0, min(1.0, c)) * 255.0)
    return out


# --------------------------------------------------------------------------
# чтение фото: чистый stdlib (Pillow нужен только для сжатых jpeg)
# --------------------------------------------------------------------------
def _read_image(path, size):
    """→ список (r,g,b) float 0..255 длиной size*size или None."""
    if path.lower().endswith(".png"):
        got = _read_png_plain(path, size)
        if got:
            return got
    try:
        from PIL import Image
        im = Image.open(path).convert("RGB").resize((size, size), Image.BILINEAR)
        return list(im.getdata())
    except Exception:
        pass
    return _read_via_convert(path, size)


def _read_via_convert(path, size):
    """Запасной путь без Python-зависимостей: ImageMagick → несжатый PPM."""
    import shutil
    import subprocess
    exe = shutil.which("convert") or shutil.which("magick")
    if not exe:
        return None
    try:
        out = subprocess.run(
            [exe, path + "[0]", "-resize", f"{size}x{size}!", "-depth", "8",
             "ppm:-"],
            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=60).stdout
    except Exception:
        return None
    if not out or not out.startswith(b"P6"):
        return None
    # заголовок P6: магия, ширина, высота, максимум — через произвольные пробелы
    fields = []
    pos = 2
    while len(fields) < 3 and pos < len(out):
        while pos < len(out) and out[pos:pos + 1].isspace():
            pos += 1
        if pos < len(out) and out[pos:pos + 1] == b"#":
            while pos < len(out) and out[pos:pos + 1] != b"\n":
                pos += 1
            continue
        st = pos
        while pos < len(out) and not out[pos:pos + 1].isspace():
            pos += 1
        fields.append(int(out[st:pos]))
    pos += 1
    w, h, _mx = fields
    body = out[pos:]
    if len(body) < w * h * 3:
        return None
    return [(float(body[i]), float(body[i + 1]), float(body[i + 2]))
            for i in range(0, w * h * 3, 3)]


def _read_png_plain(path, size):
    """Запасной путь: несжатый PNG читаем сами (без внешних библиотек)."""
    import struct
    import zlib
    try:
        with open(path, "rb") as f:
            data = f.read()
        if not data.startswith(b"\x89PNG\r\n\x1a\n"):
            return None
        pos = 8
        w = h = None
        idat = b""
        depth = ctype = None
        while pos < len(data):
            ln = struct.unpack(">I", data[pos:pos + 4])[0]
            typ = data[pos + 4:pos + 8]
            body = data[pos + 8:pos + 8 + ln]
            pos += 12 + ln
            if typ == b"IHDR":
                w, h, depth, ctype = struct.unpack(">IIBB", body[:10])
            elif typ == b"IDAT":
                idat += body
            elif typ == b"IEND":
                break
        if not w or depth != 8 or ctype not in (2, 6):
            return None
        raw = zlib.decompress(idat)
        bpp = 3 if ctype == 2 else 4
        stride = w * bpp
        img = []
        prev = bytearray(stride)
        p = 0
        for _ in range(h):
            ft = raw[p]
            p += 1
            line = bytearray(raw[p:p + stride])
            p += stride
            if ft == 1:
                for i in range(bpp, stride):
                    line[i] = (line[i] + line[i - bpp]) & 255
            elif ft == 2:
                for i in range(stride):
                    line[i] = (line[i] + prev[i]) & 255
            elif ft == 3:
                for i in range(stride):
                    left = line[i - bpp] if i >= bpp else 0
                    line[i] = (line[i] + ((left + prev[i]) >> 1)) & 255
            elif ft == 4:
                for i in range(stride):
                    a = line[i - bpp] if i >= bpp else 0
                    b = prev[i]
                    c = prev[i - bpp] if i >= bpp else 0
                    pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                    pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                    line[i] = (line[i] + pr) & 255
            img.append(bytes(line))
            prev = line
        cols = []
        step_x = w / float(size)
        step_y = h / float(size)
        for y in range(size):
            sy = min(h - 1, int(y * step_y))
            row = img[sy]
            for x in range(size):
                sx = min(w - 1, int(x * step_x))
                o = sx * bpp
                cols.append((float(row[o]), float(row[o + 1]), float(row[o + 2])))
        return cols
    except Exception:
        return None


# --------------------------------------------------------------------------
# признаки фотографии
# --------------------------------------------------------------------------
def _lin_rgb_to_lab(rgb):
    """sRGB уже разложен в векторе: принимаем линейные 0..1 → Lab."""
    r, g, b = rgb
    x = 0.4124 * r + 0.3576 * g + 0.1805 * b
    y = 0.2126 * r + 0.7152 * g + 0.0722 * b
    z = 0.0193 * r + 0.1192 * g + 0.9505 * b
    x, y, z = x / 0.95047, y, z / 1.08883

    def f(t):
        return t ** (1.0 / 3.0) if t > 0.008856 else (7.787 * t + 16.0 / 116.0)

    fx, fy, fz = f(x), f(y), f(z)
    return (116.0 * fy - 16.0, 500.0 * (fx - fy), 200.0 * (fy - fz))


def features(pixels, size, renderer_space=False):
    """Пиксели 64x64 → статистика по трём полосам."""
    out = []
    if renderer_space:
        lab = [_lin_rgb_to_lab((px[0] / 255.0, px[1] / 255.0, px[2] / 255.0))
               for px in pixels]
    else:
        lab = [rgb_to_lab(*px) for px in pixels]
    for b0, b1 in BANDS:
        y0 = int(b0 * size)
        y1 = max(y0 + 1, int(b1 * size))
        acc = [0.0, 0.0, 0.0]
        acc2 = [0.0, 0.0, 0.0]
        n = 0
        hist = [0] * HIST_BINS
        grad = 0.0
        for y in range(y0, y1):
            row = y * size
            for x in range(size):
                L, a, b = lab[row + x]
                acc[0] += L
                acc[1] += a
                acc[2] += b
                acc2[0] += L * L
                acc2[1] += a * a
                acc2[2] += b * b
                n += 1
                hist[min(HIST_BINS - 1, max(0, int(L / 100.0 * HIST_BINS)))] += 1
                if x + 1 < size:
                    grad += abs(L - lab[row + x + 1][0])
                if y + 1 < y1:
                    grad += abs(L - lab[row + size + x][0])
        mean = [acc[i] / n for i in range(3)]
        std = [math.sqrt(max(0.0, acc2[i] / n - mean[i] ** 2)) for i in range(3)]
        out.append({
            "mean": mean,
            "std": std,
            "hist": [c / float(n) for c in hist],
            "edge": grad / float(n),
        })
    return out


# --------------------------------------------------------------------------
# набор данных
# --------------------------------------------------------------------------
class Dataset:
    def __init__(self):
        self.items = []          # (концепт, features)
        self.counts = {}         # концепт → сколько фото
        self.skipped = 0

    def add_dir(self, root, size=64, limit=0):
        if not os.path.isdir(root):
            return self
        for name in sorted(os.listdir(root)):
            d = os.path.join(root, name)
            if not os.path.isdir(d):
                continue
            concept = name.lower().strip()
            n = 0
            for fn in sorted(os.listdir(d)):
                if not fn.lower().endswith(IMAGE_EXT):
                    continue
                if limit and n >= limit:
                    break
                pix = _read_image(os.path.join(d, fn), size)
                if not pix:
                    self.skipped += 1
                    continue
                self.items.append((concept, features(pix, size)))
                n += 1
            if n:
                self.counts[concept] = self.counts.get(concept, 0) + n
        return self

    def concepts(self):
        return sorted(self.counts)


# --------------------------------------------------------------------------
# модель
# --------------------------------------------------------------------------
DEFAULTS = {
    "strength_color": 0.55,   # насколько сильно тянем цвет к фото
    "strength_hist": 0.45,    # насколько выравниваем контраст
    "detail": 0.18,           # добавка локальной резкости
    "grain": 0.008,           # зерно плёнки
    "lift": 0.0,              # общий подъём тени
}


class PhotoProfile:
    """Выученный «как выглядит фото этого концепта»."""

    def __init__(self, path=None):
        self.path = path or os.path.join(
            os.environ.get("FOTKA_HOME", os.path.expanduser("~/.fotka")), "train.json")
        self.global_stats = None
        self.per_concept = {}
        self.w_concept = {}          # концепт → вектор моментов (ridge)
        self.params = dict(DEFAULTS)
        self.loss_curve = []
        self.n_images = 0
        self.size = 64

    # ---- сериализация ----------------------------------------------------
    def save(self):
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        tmp = self.path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump({
                "version": 2,
                "global_stats": self.global_stats,
                "per_concept": self.per_concept,
                "params": self.params,
                "loss_curve": self.loss_curve[-60:],
                "n_images": self.n_images,
                "size": self.size,
            }, f, ensure_ascii=False)
        os.replace(tmp, self.path)

    def load(self):
        if not os.path.exists(self.path):
            return False
        try:
            with open(self.path, encoding="utf-8") as f:
                d = json.load(f)
        except Exception:
            return False
        self.global_stats = d.get("global_stats")
        self.per_concept = d.get("per_concept", {})
        self.params.update({k: float(v) for k, v in (d.get("params") or {}).items()
                            if k in DEFAULTS})
        self.loss_curve = d.get("loss_curve", [])
        self.n_images = int(d.get("n_images", 0))
        self.size = int(d.get("size", 64))
        return bool(self.global_stats)

    def ready(self):
        return bool(self.global_stats)

    # ---- профиль для промпта --------------------------------------------
    # свет и погода важнее предмета: снег должен осветлить кадр,
    # ночь — затемнить, закат — согреть
    WEATHER_WEIGHT = {"snow": 2.2, "night": 2.2, "sunset": 2.0, "fog": 1.8,
                      "rain": 1.8, "stars": 2.0, "moon": 1.6, "autumn": 1.4,
                      "desert": 1.4, "city": 1.3, "sea": 1.2, "forest": 1.2}

    def profile_for(self, concepts):
        """Смешиваем профили концептов промпта; неизвестное — общий профиль."""
        if not self.global_stats:
            return None
        picks = [(c, self.WEATHER_WEIGHT.get(c, 1.0))
                 for c in concepts if c in self.per_concept]
        if not picks:
            return self.global_stats
        tot = sum(w for _c, w in picks) + 1.6     # общий фото-вид как страховка
        acc = []
        for band in range(3):
            base = self.global_stats[band]
            mean = [v / tot for v in base["mean"]]
            std = [v / tot for v in base["std"]]
            hist = [v / tot for v in base["hist"]]
            edge = base["edge"] / tot
            for c, w in picks:
                src = self.per_concept[c][band]
                for i in range(3):
                    mean[i] += src["mean"][i] * w / tot
                    std[i] += src["std"][i] * w / tot
                for i in range(len(hist)):
                    hist[i] += src["hist"][i] * w / tot
                edge += src["edge"] * w / tot
            acc.append({"mean": mean, "std": std, "hist": hist, "edge": edge})
        return acc


# --------------------------------------------------------------------------
# обучение
# --------------------------------------------------------------------------
def _avg_stats(sets):
    """Усредняем признаки по списку фотографий (полосы независимы)."""
    bands = []
    n = float(len(sets))
    for b in range(3):
        mean = [sum(s[b]["mean"][i] for s in sets) / n for i in range(3)]
        std = [sum(s[b]["std"][i] for s in sets) / n for i in range(3)]
        hist = [sum(s[b]["hist"][i] for s in sets) / n for i in range(HIST_BINS)]
        tot = sum(hist) or 1.0
        hist = [h / tot for h in hist]
        edge = sum(s[b]["edge"] for s in sets) / n
        bands.append({"mean": mean, "std": std, "hist": hist, "edge": edge})
    return bands


def _hist_lut(src_hist, dst_hist):
    """Монотонная таблица: квартили одной гистограммы → другой."""
    lut = []
    acc_s = acc_d = 0.0
    j = 0
    cs = [0.0]
    for v in src_hist:
        acc_s += v
        cs.append(acc_s)
    cd = [0.0]
    for v in dst_hist:
        acc_d += v
        cd.append(acc_d)
    for i in range(len(cs)):
        target = cs[i]
        while j < len(cd) - 1 and cd[j + 1] < target:
            j += 1
        lut.append(j / float(len(cd) - 1))
    return lut


def _transfer_band(L_vals, prof, strength_color, strength_hist, lift):
    """Тянем яркость/цвет одной полосы к профилю фото."""
    n = len(L_vals) or 1
    m_l = sum(v[0] for v in L_vals) / n
    m_a = sum(v[1] for v in L_vals) / n
    m_b = sum(v[2] for v in L_vals) / n
    s_l = math.sqrt(max(1e-6, sum((v[0] - m_l) ** 2 for v in L_vals) / n))
    s_a = math.sqrt(max(1e-6, sum((v[1] - m_a) ** 2 for v in L_vals) / n))
    s_b = math.sqrt(max(1e-6, sum((v[2] - m_b) ** 2 for v in L_vals) / n))
    tgt = prof
    d_l = (tgt["mean"][0] - m_l) * strength_color + lift
    d_a = (tgt["mean"][1] - m_a) * strength_color
    d_b = (tgt["mean"][2] - m_b) * strength_color
    k_l = 1.0 + (max(0.35, min(2.5, tgt["std"][0] / s_l)) - 1.0) * strength_color
    k_a = 1.0 + (max(0.35, min(2.5, tgt["std"][1] / s_a)) - 1.0) * strength_color
    k_b = 1.0 + (max(0.35, min(2.5, tgt["std"][2] / s_b)) - 1.0) * strength_color
    hist = [0] * HIST_BINS
    for v in L_vals:
        hist[min(HIST_BINS - 1, max(0, int(v[0] / 100.0 * HIST_BINS)))] += 1
    hist = [h / float(n) for h in hist]
    lut = _hist_lut(hist, tgt["hist"])
    out = []
    for L, a, b in L_vals:
        L2 = (L - m_l) * k_l + m_l + d_l
        if strength_hist > 0.0:
            idx = min(HIST_BINS - 1, max(0, int(L2 / 100.0 * HIST_BINS)))
            L2 = L2 + (lut[idx] * 100.0 - L2) * strength_hist
        out.append((max(0.0, min(100.0, L2)),
                    a * k_a + d_a,
                    b * k_b + d_b))
    return out


def _band_slices(size, b0, b1):
    y0 = int(b0 * size)
    y1 = max(y0 + 1, int(b1 * size))
    return y0, y1


def _row_weights(size):
    """Плавные веса трёх профилей по строкам: без швов на границах полос."""
    centers = [(b0 + b1) * 0.5 for b0, b1 in BANDS]
    span = 0.24
    rows = []
    for y in range(size):
        f = (y + 0.5) / size
        d = [abs(f - c) for c in centers]
        w = [max(0.0, 1.0 - x / span) for x in d]
        tot = sum(w)
        if tot <= 1e-6:
            i = d.index(min(d))
            w = [0.0, 0.0, 0.0]
            w[i] = 1.0
        else:
            w = [x / tot for x in w]
        rows.append(w)
    return rows


def _smoothstep(t):
    t = max(0.0, min(1.0, t))
    return t * t * (3.0 - 2.0 * t)


def _sample_pixels(pix, size, b0, b1, stride=6):
    """Разреженная выборка пикселей полосы — для обучения хватает."""
    y0 = int(b0 * size)
    y1 = max(y0 + 1, int(b1 * size))
    out = []
    for y in range(y0, y1, stride):
        for x in range(0, size, stride):
            out.append(pix[y * size + x])
    return out


def _prepare_samples(dataset, log=None):
    """Готовим обучающие пары: статистика настоящего фото ⇄ пиксели нашего рендера."""
    import fotkaphoto
    by_c = {}
    for c, feats in dataset.items:
        by_c.setdefault(c, []).append(feats)
    samples = []
    for concept in sorted(by_c):
        target = _avg_stats(by_c[concept])
        try:
            buf, meta = fotkaphoto.render_photo(concept, 3, size=64)
        except Exception:
            continue
        # 8-битный кадр рендера → Lab приведён к тому же sRGB, что у фото
        pix = []
        for i in range(64 * 64):
            k = i * 4
            pix.append((buf[k] / 255.0, buf[k + 1] / 255.0, buf[k + 2] / 255.0))
        lab = [_lin_rgb_to_lab(v) for v in pix]
        for b, (b0, b1) in enumerate(BANDS):
            vals = _sample_pixels(lab, 64, b0, b1, stride=6)
            if vals:
                samples.append((concept, b, vals, target[b]))
    if log:
        log(f"  обучающих пар: {len(samples)} (концептов {len(by_c)})")
    return samples


def _loss_for(samples, params):
    """Настоящий лосс: насколько наш кадр после переноса далёк от фото."""
    total = 0.0
    n = 0
    sc = params["strength_color"]
    sh = params["strength_hist"]
    lift = params["lift"]
    for _concept, _b, vals, tgt in samples:
        got = _transfer_band(vals, tgt, sc, sh, lift)
        m = len(got)
        gm_l = sum(v[0] for v in got) / m
        gm_a = sum(v[1] for v in got) / m
        gm_b = sum(v[2] for v in got) / m
        gl = math.sqrt(max(1e-6, sum((v[0] - gm_l) ** 2 for v in got) / m))
        total += (abs(gm_l - tgt["mean"][0]) / 100.0
                  + abs(gm_a - tgt["mean"][1]) / 120.0
                  + abs(gm_b - tgt["mean"][2]) / 120.0
                  + abs(gl - tgt["std"][0]) / 100.0)
        n += 1
    return total / max(1, n)


def train(dataset, epochs=4, log=print, profile=None, seed=7):
    """Обучаем профиль: сначала статистика фото, потом коэффициенты переноса."""
    prof = profile or PhotoProfile()
    items = dataset.items
    if not items:
        raise ValueError("нет данных для обучения")
    # ---- 1. статистика по концептам (с усадкой к общему профилю) ----------
    by_c = {}
    for concept, feats in items:
        by_c.setdefault(concept, []).append(feats)
    global_stats = _avg_stats([f for _, f in items])
    per_concept = {}
    for c, sets in by_c.items():
        own = _avg_stats(sets)
        w = len(sets) / (len(sets) + 3.0)     # мало фото → ближе к общему виду
        blended = []
        for b in range(3):
            blended.append({
                "mean": [own[b]["mean"][i] * w + global_stats[b]["mean"][i] * (1 - w)
                         for i in range(3)],
                "std": [own[b]["std"][i] * w + global_stats[b]["std"][i] * (1 - w)
                        for i in range(3)],
                "hist": [own[b]["hist"][i] * w + global_stats[b]["hist"][i] * (1 - w)
                         for i in range(HIST_BINS)],
                "edge": own[b]["edge"] * w + global_stats[b]["edge"] * (1 - w),
            })
        per_concept[c] = blended
    prof.global_stats = global_stats
    prof.per_concept = per_concept
    prof.n_images = len(items)
    prof.size = getattr(dataset, "size", 64)

    # ---- 2. обучающие пары «наш рендер → настоящее фото» -----------------
    samples = _prepare_samples(dataset, log=log)
    if not samples:
        raise ValueError("не удалось подготовить пары")
    rng = random.Random(seed)
    shuffled = samples[:]
    rng.shuffle(shuffled)
    cut = max(1, int(len(shuffled) * 0.8))
    tr, va = shuffled[:cut], shuffled[cut:] or shuffled[:cut]

    # ---- 3. спуск по коэффициентам (шаг сужается) ------------------------
    params = dict(DEFAULTS)
    curve = []
    best = _loss_for(tr, params)
    for ep in range(epochs):
        step = max(0.04, 0.45 * (0.55 ** ep))
        for _ in range(2):
            for key, lo, hi in (("strength_color", 0.0, 1.0),
                                ("strength_hist", 0.0, 1.0),
                                ("lift", -6.0, 6.0)):
                for delta in (-step, step):
                    trial = dict(params)
                    trial[key] = max(lo, min(hi, params[key] + delta))
                    l = _loss_for(tr, trial)
                    if l < best - 1e-7:
                        best, params = l, trial
        target_edge = sum(b["edge"] for b in global_stats) / 3.0
        params["detail"] = max(0.0, min(0.30, (target_edge - 12.0) / 260.0 + 0.05))
        params["grain"] = max(0.002, min(0.020, 0.016 - target_edge / 1200.0))
        tr_loss = _loss_for(tr, params)
        va_loss = _loss_for(va, params)
        curve.append({"epoch": ep + 1, "train": round(tr_loss, 4),
                      "val": round(va_loss, 4)})
        if log:
            log(f"  эпоха {ep + 1}/{epochs}: потеря {tr_loss:.4f} "
                f"(контроль {va_loss:.4f})")
    prof.params = params
    prof.loss_curve = curve
    return prof


# --------------------------------------------------------------------------
# применение к готовому кадру
# --------------------------------------------------------------------------
LAYER_CACHE = {}


def _percentiles(hist, qs):
    """Квантили из нормированной гистограммы яркости (0..100)."""
    out = []
    acc = 0.0
    i = 0
    n = len(hist)
    for q in qs:
        while i < n - 1 and acc + hist[i] < q:
            acc += hist[i]
            i += 1
        out.append((i + 0.5) / n * 100.0)
    return out


def _tone_curve(src_p, dst_p, limit=18.0):
    """Кусочно-линейная кривая по опорным точкам, со ограничением сдвига."""
    anchors = [(0.0, 0.0)]
    for a, b in zip(src_p, dst_p):
        d = max(-limit, min(limit, b - a))
        anchors.append((a, a + d))
    anchors.append((100.0, 100.0))
    return anchors


def _apply_curve(L, anchors):
    for i in range(len(anchors) - 1):
        x0, y0 = anchors[i]
        x1, y1 = anchors[i + 1]
        if L <= x1 or i == len(anchors) - 2:
            if x1 <= x0:
                return y1
            t = (L - x0) / (x1 - x0)
            t = max(0.0, min(1.0, t))
            return y0 + (y1 - y0) * t
    return L


def apply(buf, w, h, profile, concepts, strength=1.0):
    """buf — RGBA bytearray. Тянем свет и тон к фото, форму не трогаем."""
    if profile is None or not profile.ready():
        return buf
    prof = profile.profile_for(list(concepts))
    if prof is None:
        return buf
    p = profile.params
    sc = min(1.0, p["strength_color"] * strength)
    det = p["detail"] * strength
    grain = p["grain"]
    lift = p["lift"]
    if sc <= 0.001 and det <= 0.001:
        return buf

    n = w * h
    lab = [None] * n
    for i in range(n):
        k = i * 4
        lab[i] = rgb_to_lab(buf[k], buf[k + 1], buf[k + 2])

    # цель по кадру: три полосы, взвешенные по высоте
    rows_w = LAYER_CACHE.get((w, h))
    if rows_w is None:
        rows_w = _row_weights(h)
        LAYER_CACHE[(w, h)] = rows_w
    tm = [0.0, 0.0, 0.0]
    th = [0.0] * HIST_BINS
    for y in range(h):
        ws = rows_w[y]
        for b in range(3):
            if ws[b] <= 0.0:
                continue
            for i in range(3):
                tm[i] += prof[b]["mean"][i] * ws[b] / h
            for i in range(HIST_BINS):
                th[i] += prof[b]["hist"][i] * ws[b] / h

    # текущая яркость кадра
    hist = [0] * HIST_BINS
    m_l = 0.0
    for L, _a, _b in lab:
        m_l += L
        hist[min(HIST_BINS - 1, max(0, int(L / 100.0 * HIST_BINS)))] += 1
    m_l /= n
    hist = [c / float(n) for c in hist]

    tot = sum(th) or 1.0
    th = [c / tot for c in th]
    # цель смягчаем к текущей: не ломаем задуманную экспозицию кадра.
    # для случайных миров склон ещё ближе к кадру (иначе небо уходит в хмарь)
    w_target = 0.35 + 0.30 * min(1.0, strength)
    th = [th[i] * w_target + hist[i] * (1.0 - w_target) for i in range(HIST_BINS)]

    qs = (0.06, 0.50, 0.94)
    src_p = _percentiles(hist, qs)
    dst_p = _percentiles(th, qs)
    anchors = _tone_curve(src_p, dst_p, limit=18.0)

    # оттенок: очень мягкая поправка (сцену красит движок)
    d_a = max(-4.0, min(4.0, (tm[1] - sum(v[1] for v in lab) / n) * sc * 0.12))
    d_b = max(-4.0, min(4.0, (tm[2] - sum(v[2] for v in lab) / n) * sc * 0.12))

    out = [None] * n
    for i in range(n):
        L, a, b = lab[i]
        L2 = L + (_apply_curve(L, anchors) - L) * sc + lift * 0.4
        out[i] = (max(0.0, min(100.0, L2)), a + d_a, b + d_b)

    # мягкая деталь: unsharp с порогом, чтобы не раздувать шум в плоских зонах
    if det > 0.001:
        src = [v[0] for v in out]
        for y in range(h):
            for x in range(w):
                i = y * w + x
                acc = 0.0
                c = 0
                if x + 1 < w:
                    acc += src[i + 1]
                    c += 1
                if x > 0:
                    acc += src[i - 1]
                    c += 1
                if y + 1 < h:
                    acc += src[i + w]
                    c += 1
                if y > 0:
                    acc += src[i - w]
                    c += 1
                e = src[i] - acc / c
                if abs(e) > 1.2:
                    L = out[i]
                    out[i] = (max(0.0, min(100.0, src[i] + e * det)), L[1], L[2])

    res = bytearray(buf)
    gn = random.Random(12345)
    for i in range(n):
        L, a, b = out[i]
        r, g, bl = lab_to_rgb(L, a, b)
        if grain > 0.0:
            nz = (gn.random() - 0.5) * 255.0 * grain
            r += nz
            g += nz
            bl += nz
        k = i * 4
        res[k] = int(max(0, min(255, r)))
        res[k + 1] = int(max(0, min(255, g)))
        res[k + 2] = int(max(0, min(255, bl)))
        res[k + 3] = 255
    return res


def load_default():
    prof = PhotoProfile()
    return prof if prof.load() else None


def summary(profile):
    if not profile or not profile.ready():
        return "модель ещё не обучалась"
    lines = [f"фото в обучении: {profile.n_images}",
             f"концептов с фото: {len(profile.per_concept)}"]
    p = profile.params
    lines.append(f"коэффициенты: цвет {p['strength_color']:.2f}, "
                 f"контраст {p['strength_hist']:.2f}, "
                 f"деталь {p['detail']:.2f}, зерно {p['grain']:.3f}")
    if profile.loss_curve:
        last = profile.loss_curve[-1]
        lines.append(f"потеря: {last['train']:.4f} (контроль {last['val']:.4f})")
    lines.append("концепты: " + ", ".join(
        f"{c}({len(c)})" for c in []) if False else
        "концепты: " + ", ".join(sorted(profile.per_concept)))
    return "\n".join(lines)
