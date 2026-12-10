#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
pixelforge — генератор картинок по промту, который учится на твоих 👍/👎.

как это работает:
  • картинку рисует внешняя модель (по умолчанию pollinations/flux — без ключа и регистрации),
    либо любой OpenAI-совместимый сервис / HuggingFace, если вставишь свой ключ;
  • «обучение» — настоящее, но не про веса диффузии, а про твой вкус: у утилиты есть
    ~20 «стилевых рецептов» (кино, плёнка, неон, макро, аниме…), и она учится,
    какие из них подходят к каким промтам — на твоих лайках и дизлайках.
    внутри: контекстный бандит (Thompson sampling) + онлайн-логистическая регрессия
    на хэшированных словах промта + счётчики по словам и пропорциям кадра.
    всё это сохраняется в ~/.pixelforge/state.json и переживает перезапуск;
  • плюс она копит датасет (промт + параметры + оценка) в dataset.jsonl —
    на нём потом можно честно дообучить LoRA, если захочешь.

запуск:
  pixelforge serve --open      # веб-интерфейс под телефон (http://127.0.0.1:8765)
  pixelforge gen "кот в неоне" # без интерфейса, в терминале
  pixelforge like <id>         # поставить оценку из терминала
  pixelforge stats             # что выучил
  pixelforge selftest          # самопроверка без сети

зависимостей нет: только стандартная библиотека python 3.8+.
"""

import argparse
import base64
import hashlib
import http.server
import json
import math
import mimetypes
import os
import random
import re
import secrets
import shutil
import socketserver
import struct
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import webbrowser
import zlib

VERSION = "1.0.0"
UA = "pixelforge/%s (+https://github.com/Korimuspast1/pr)" % VERSION

# ---------------------------------------------------------------- пути / константы

ROOT = os.environ.get("PF_HOME") or os.path.join(os.path.expanduser("~"), ".pixelforge")
IMAGES_DIR = os.path.join(ROOT, "images")
STATE_PATH = os.path.join(ROOT, "state.json")
CONFIG_PATH = os.path.join(ROOT, "config.json")
DATASET_PATH = os.path.join(ROOT, "dataset.jsonl")

RATIOS = {
    "1:1": (1024, 1024),
    "3:4": (896, 1152),
    "4:3": (1152, 896),
    "9:16": (832, 1216),
    "16:9": (1216, 832),
}
RATIO_ORDER = list(RATIOS.keys())
DEFAULT_RATIO = "1:1"

CTX_DIM = 48          # размер хэшированного вектора слов промта
DIM = CTX_DIM + len(RATIO_ORDER) + 1  # + one-hot пропорции + bias
HISTORY_MAX = 400     # сколько записей держим в state.json
FEEDBACK_VALUES = {1: 1.0, -1: 0.0, 0: 0.5}  # лайк / дизлайк / нейтрально

# «стилевые рецепты» — руки бандита. suffix дописывается к промту.
STYLES = [
    {"id": "photo-natural", "name": "естественное фото",
     "suffix": "photorealistic, natural lighting, 50mm lens, sharp focus, fine detail"},
    {"id": "cinematic", "name": "кино",
     "suffix": "cinematic still, anamorphic lens, teal and orange grade, dramatic rim light, subtle film grain"},
    {"id": "portrait-studio", "name": "студийный портрет",
     "suffix": "studio portrait, softbox lighting, 85mm f/1.4, creamy bokeh, skin detail"},
    {"id": "golden-hour", "name": "золотой час",
     "suffix": "golden hour sunlight, warm glow, sun flare, 35mm, backlit"},
    {"id": "analog-film", "name": "плёнка",
     "suffix": "shot on Kodak Portra 400, analog film grain, slight halation, vintage color"},
    {"id": "noir-bw", "name": "ч/б нуар",
     "suffix": "black and white photography, high contrast chiaroscuro, noir mood, hard shadows"},
    {"id": "editorial-fashion", "name": "фэшн-съёмка",
     "suffix": "editorial fashion photography, vogue style, bold styling, strobe light, seamless backdrop"},
    {"id": "product", "name": "предметное фото",
     "suffix": "product photography, seamless studio backdrop, soft gradient light, ultra sharp, macro detail"},
    {"id": "street", "name": "стрит-фото",
     "suffix": "candid street photography, 28mm, overcast daylight, documentary realism"},
    {"id": "dreamy-soft", "name": "мягкая дымка",
     "suffix": "dreamy soft focus, pastel palette, ethereal haze, glowing highlights"},
    {"id": "neon-cyber", "name": "неон / киберпанк",
     "suffix": "neon cyberpunk lighting, wet asphalt reflections, magenta and cyan, night city"},
    {"id": "painterly", "name": "живопись",
     "suffix": "oil painting texture, expressive brush strokes, rich impasto, gallery lighting"},
    {"id": "anime", "name": "аниме",
     "suffix": "anime illustration, clean lineart, cel shading, vibrant colors"},
    {"id": "3d-render", "name": "3D-рендер",
     "suffix": "3d render, octane style, subsurface scattering, soft global illumination, high detail"},
    {"id": "minimal", "name": "минимализм",
     "suffix": "minimalist composition, large negative space, single subject, muted palette, soft daylight"},
    {"id": "macro", "name": "макро",
     "suffix": "extreme macro photography, very shallow depth of field, dew details, ring light"},
    {"id": "aerial", "name": "с высоты",
     "suffix": "aerial drone shot, top-down view, wide landscape, crisp atmosphere"},
    {"id": "vintage-polaroid", "name": "полароид",
     "suffix": "polaroid instant photo, faded colors, light leak, retro seventies vibe"},
    {"id": "hdr-landscape", "name": "пейзаж HDR",
     "suffix": "epic landscape photography, hdr, wide angle 16mm, dramatic clouds, long exposure"},
]
STYLE_BY_ID = {s["id"]: s for s in STYLES}


class GenError(Exception):
    """картинку не получилось достать — текст ошибки покажем пользователю."""


# ---------------------------------------------------------------- мелкие утилиты

def now():
    return time.time()


def new_id():
    return time.strftime("%Y%m%d-%H%M%S") + "-" + secrets.token_hex(3)


def ensure_dirs():
    os.makedirs(IMAGES_DIR, exist_ok=True)


def atomic_write(path, data):
    """чтобы не потерять профиль обучения при отключении телефона на середине записи."""
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, path)


def load_json(path, default=None):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except (FileNotFoundError, ValueError):
        return default


def save_json(path, obj):
    ensure_dirs()
    atomic_write(path, json.dumps(obj, ensure_ascii=False, indent=1, sort_keys=False))


def clamp(x, lo, hi):
    return lo if x < lo else (hi if x > hi else x)


def sigmoid(z):
    z = clamp(z, -30.0, 30.0)
    return 1.0 / (1.0 + math.exp(-z))


WORD_RE = re.compile(r"[a-zа-яё0-9]+", re.IGNORECASE)


def prompt_tokens(prompt):
    seen, out = set(), []
    for t in WORD_RE.findall((prompt or "").lower()):
        if len(t) >= 3 and t not in seen:
            seen.add(t)
            out.append(t)
    return out


def ctx_features(prompt, ratio):
    """вектор контекста: подписанное хэширование слов + one-hot пропорции + bias."""
    vec = [0.0] * DIM
    for tok in prompt_tokens(prompt):
        h = int(hashlib.blake2b(tok.encode("utf-8"), digest_size=4).hexdigest(), 16)
        idx = h % CTX_DIM
        vec[idx] += 1.0 if (h >> 9) & 1 else -1.0
    norm = math.sqrt(sum(v * v for v in vec[:CTX_DIM]))
    if norm > 0:
        for i in range(CTX_DIM):
            vec[i] /= norm
    if ratio in RATIO_ORDER:
        vec[CTX_DIM + RATIO_ORDER.index(ratio)] = 1.0
    vec[-1] = 1.0
    return vec


def style_name(style_id):
    s = STYLE_BY_ID.get(style_id)
    return s["name"] if s else style_id


# ---------------------------------------------------------------- мозг (обучение)

class Brain:
    """контекстный бандит + онлайн-логистическая регрессия. всё в одном json."""

    def __init__(self, path=STATE_PATH):
        self.path = path
        self.lock = threading.RLock()
        data = load_json(path, None)
        self.d = data if isinstance(data, dict) and data.get("version") == 1 else self._fresh()

    # --- структура состояния

    @staticmethod
    def _fresh():
        return {
            "version": 1,
            "created": now(),
            "updated": now(),
            # постeриоры на руку: [alpha, beta]
            "arms": {s["id"]: [1.0, 1.0] for s in STYLES},
            # веса линейной модели: arm -> {индекс признака: вес}
            "W": {s["id"]: {} for s in STYLES},
            # статистика по словам промта и пропорциям кадра
            "tokens": {},
            "ratios": {},
            "counts": {"generated": 0, "rated": 0, "liked": 0, "disliked": 0, "neutral": 0},
            "history": [],
            "hp": {"lr": 0.09, "l2": 0.0007, "explore": 1.0, "prior": 4.0},
        }

    def save(self):
        with self.lock:
            self.d["updated"] = now()
            save_json(self.path, self.d)

    # --- выбор стиля

    def choose(self, prompt, ratio, exclude=None, rng=None):
        rng = rng or random
        x = ctx_features(prompt, ratio)
        hp = self.d["hp"]
        best = None
        for st in STYLES:
            sid = st["id"]
            if sid == exclude:
                continue
            a, b = self.d["arms"].get(sid, [1.0, 1.0])
            w = self.d["W"].get(sid, {})
            z = 0.0
            for i, v in enumerate(x):
                if v:
                    z += w.get(str(i), 0.0) * v
            p_lin = sigmoid(z)
            n = a + b - 2.0
            p_glob = a / (a + b)
            p = (n * p_glob + hp["prior"] * p_lin) / (n + hp["prior"])
            sigma = math.sqrt(max(1e-6, p * (1.0 - p)) / (n + 2.0)) * hp["explore"]
            sample = p + rng.gauss(0.0, sigma) if hp["explore"] > 0 else p
            if best is None or sample > best[0]:
                best = (sample, st, p_lin, p)
        if best is None:  # осталась ровно одна рука и её исключили
            st = STYLES[0]
            return st, {"p_lin": 0.5, "p": 0.5}, x
        return best[1], {"p_lin": best[2], "p": best[3]}, x

    # --- обучение по оценке

    def observe(self, entry, rating, prev_rating=None):
        """rating: 1 лайк, -1 дизлайк, 0 нейтрально. возвращает человекочитаемый вывод."""
        with self.lock:
            d = self.d
            hp = d["hp"]
            y = FEEDBACK_VALUES.get(rating, 0.5)
            y_prev = FEEDBACK_VALUES.get(prev_rating, None) if prev_rating is not None else None

            sid = entry.get("arm")
            if sid in d["arms"]:
                a, b = d["arms"][sid]
                if y_prev is None:
                    a += y
                    b += 1.0 - y
                else:
                    a += y - y_prev
                    b += (1.0 - y) - (1.0 - y_prev)
                d["arms"][sid] = [max(0.2, a), max(0.2, b)]

            # онлайн-градиент: логистическая регрессия на (контекст ловит «какой промт»)
            x = ctx_features(entry.get("prompt", ""), entry.get("ratio", DEFAULT_RATIO))
            w = d["W"].setdefault(sid, {})
            z = sum(w.get(str(i), 0.0) * v for i, v in enumerate(x) if v)
            p = sigmoid(z)
            lr = hp["lr"] / math.sqrt(1.0 + d["counts"]["rated"] / 25.0)
            g = p - y
            for i, v in enumerate(x):
                if v:
                    k = str(i)
                    w[k] = w.get(k, 0.0) - lr * (g * v + hp["l2"] * w.get(k, 0.0))
            d["W"][sid] = {k: round(val, 6) for k, val in w.items() if abs(val) > 1e-4}

            # что за слова были в промте — учим и их
            for tok in prompt_tokens(entry.get("prompt", "")):
                rec = d["tokens"].setdefault(tok, [0.0, 0.0])
                if y_prev is None:
                    rec[0] += y
                    rec[1] += 1.0
                else:
                    rec[0] += y - y_prev  # передумал — переносим голос, не удваиваем
                d["tokens"][tok] = [round(rec[0], 3), round(rec[1], 3)]

            if y_prev is None:
                rr = d["ratios"].setdefault(entry.get("ratio", DEFAULT_RATIO), [0.0, 0.0])
                rr[0] += y
                rr[1] += 1.0

            c = d["counts"]
            if y_prev is None:
                c["rated"] += 1
                if rating == 1:
                    c["liked"] += 1
                elif rating == -1:
                    c["disliked"] += 1
                else:
                    c["neutral"] += 1
            else:
                if prev_rating == 1:
                    c["liked"] -= 1
                elif prev_rating == -1:
                    c["disliked"] -= 1
                else:
                    c["neutral"] -= 1
                if rating == 1:
                    c["liked"] += 1
                elif rating == -1:
                    c["disliked"] += 1
                else:
                    c["neutral"] += 1
            c["liked"] = max(0, c["liked"])
            c["disliked"] = max(0, c["disliked"])
            c["neutral"] = max(0, c["neutral"])

            self.save()
            return self._note(sid, rating, prev_rating)

    def _note(self, sid, rating, prev_rating):
        words = {1: "запомнил: «%s» заходит", -1: "запомнил: «%s» не заходит", 0: "нейтрально по «%s»"}
        try:
            return words.get(rating, "нейтрально по «%s»") % style_name(sid)
        except TypeError:  # pragma: no cover
            return "учёл"

    # --- что показать как «выученное»

    def stats(self):
        with self.lock:
            d = self.d
            arms = []
            for st in STYLES:
                a, b = d["arms"].get(st["id"], [1.0, 1.0])
                n = a + b - 2.0
                arms.append({
                    "id": st["id"],
                    "name": st["name"],
                    "rate": round(a / (a + b), 3),
                    "n": int(round(n)),
                    "likes": int(round(a - 1.0)),
                })
            known = [a for a in arms if a["n"] > 0]
            known.sort(key=lambda a: (-a["rate"], -a["n"]))

            def tok_list(bad=True):
                rows = []
                for tok, (likes, n) in d["tokens"].items():
                    if n >= 2:
                        rate = (likes + 1.0) / (n + 2.0)
                        rows.append((tok, rate, int(n)))
                rows.sort(key=lambda r: r[1] if bad else -r[1])
                picked = [r for r in rows if (r[1] < 0.42 if bad else r[1] > 0.62)]
                return [{"token": t, "rate": round(r, 2), "n": n} for t, r, n in picked[:12]]

            c = d["counts"]
            rated = c["liked"] + c["disliked"]
            ratios = []
            for r, (s, n) in d["ratios"].items():
                if n > 0:
                    ratios.append({"ratio": r, "rate": round((s + 1.0) / (n + 2.0), 3), "n": int(n)})
            ratios.sort(key=lambda r: -r["rate"])

            dataset_lines = 0
            try:
                with open(DATASET_PATH, "r", encoding="utf-8") as f:
                    dataset_lines = sum(1 for _ in f)
            except FileNotFoundError:
                pass

            return {
                "version": VERSION,
                "generated": c["generated"],
                "rated": c["rated"],
                "liked": c["liked"],
                "disliked": c["disliked"],
                "neutral": c["neutral"],
                "approval": round(c["liked"] / rated, 3) if rated else None,
                "dataset": dataset_lines,
                "explore": d["hp"]["explore"],
                "styles": arms,
                "known_styles": known[:8],
                "best_style": known[0] if known else None,
                "best_ratio": ratios[0]["ratio"] if ratios else None,
                "tokens_good": tok_list(bad=False),
                "tokens_bad": tok_list(bad=True),
                "history": list(reversed(d["history"][-HISTORY_MAX:])),
            }

    # --- история

    def add_entry(self, entry):
        with self.lock:
            self.d["history"].append(entry)
            if len(self.d["history"]) > HISTORY_MAX:
                self.d["history"] = self.d["history"][-HISTORY_MAX:]
            self.d["counts"]["generated"] += 1
            self.save()

    def find(self, entry_id):
        with self.lock:
            for e in reversed(self.d["history"]):
                if e.get("id") == entry_id:
                    return e
        return None

    def best_ratio(self):
        with self.lock:
            best, best_rate = None, 0.5
            for r, (s, n) in self.d["ratios"].items():
                if n >= 2:
                    rate = (s + 1.0) / (n + 2.0)
                    if rate > best_rate:
                        best, best_rate = r, rate
            return best


def append_dataset(entry):
    ensure_dirs()
    line = {k: entry.get(k) for k in
            ("id", "ts", "prompt", "full_prompt", "arm", "style_name", "ratio", "seed", "rating", "file")}
    with open(DATASET_PATH, "a", encoding="utf-8") as f:
        f.write(json.dumps(line, ensure_ascii=False) + "\n")


# ---------------------------------------------------------------- конфиг

DEF_CONFIG = {
    "provider": "pollinations",   # pollinations | openai | huggingface | offline
    "model": "flux",
    "base_url": "",
    "api_key": "",
    "timeout": 180,
}


def load_config():
    cfg = dict(DEF_CONFIG)
    cfg.update(load_json(CONFIG_PATH, {}) or {})
    env = os.environ
    if env.get("PF_PROVIDER"):
        cfg["provider"] = env["PF_PROVIDER"]
    if env.get("PF_MODEL"):
        cfg["model"] = env["PF_MODEL"]
    if env.get("PF_BASE_URL"):
        cfg["base_url"] = env["PF_BASE_URL"]
    if env.get("PF_API_KEY"):
        cfg["api_key"] = env["PF_API_KEY"]
    if not cfg.get("api_key"):
        cfg["api_key"] = env.get("OPENAI_API_KEY") or env.get("HF_TOKEN") or ""
    try:
        cfg["timeout"] = int(env.get("PF_TIMEOUT") or cfg.get("timeout") or 180)
    except (TypeError, ValueError):
        cfg["timeout"] = 180
    return cfg


def save_config(cfg):
    keep = {k: cfg.get(k) for k in DEF_CONFIG}
    save_json(CONFIG_PATH, keep)


def masked_config(cfg):
    out = dict(cfg)
    if out.get("api_key"):
        k = out["api_key"]
        out["api_key"] = k[:4] + "…" + k[-4:] if len(k) > 10 else "…"
    return out


# ---------------------------------------------------------------- картинки: оффлайн-заглушка

def _png_chunk(tag, data):
    return (struct.pack(">I", len(data)) + tag + data +
            struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF))


def synth_png(prompt, w, h, seed):
    """детерминированная картинка на stdlib — нужна для тестов и режима offline."""
    rnd = random.Random(int(seed) ^ int(hashlib.blake2b(prompt.encode("utf-8"), digest_size=4).hexdigest(), 16))
    w, h = min(w, 320), min(h, 320)
    hue = rnd.random()
    hue2 = (hue + 0.35 + rnd.random() * 0.3) % 1.0
    blobs = [(rnd.random(), rnd.random(), 0.12 + rnd.random() * 0.25, rnd.random(), rnd.random()) for _ in range(4)]

    def mix(c1, c2, t):
        return int(c1 + (c2 - c1) * t)

    def hsv(hh, ss, vv):
        i = int(hh * 6) % 6
        f = hh * 6 - int(hh * 6)
        p, q, t = vv * (1 - ss), vv * (1 - ss * f), vv * (1 - ss * (1 - f))
        r, g, b = [(vv, t, p), (q, vv, p), (p, vv, t), (p, q, vv), (t, p, vv), (vv, p, q)][i]
        return int(r * 255), int(g * 255), int(b * 255)

    rows = []
    for y in range(h):
        row = bytearray()
        for x in range(w):
            fx, fy = x / max(1, w - 1), y / max(1, h - 1)
            base = hsv(hue, 0.55, 0.25 + 0.6 * (1 - fy))
            acc = [0.0, 0.0, 0.0]
            for bx, by, br, bcol, _ in blobs:
                d = math.hypot(fx - bx, fy - by)
                if d < br:
                    k = (1 - d / br) ** 2
                    c = hsv((hue2 + bcol * 0.2) % 1.0, 0.7, 0.95)
                    acc = [acc[0] + c[0] * k, acc[1] + c[1] * k, acc[2] + c[2] * k]
            row += bytes((
                clamp(int(base[0] + acc[0] * 0.8), 0, 255),
                clamp(int(base[1] + acc[1] * 0.8), 0, 255),
                clamp(int(base[2] + acc[2] * 0.8), 0, 255),
            ))
        rows.append(bytes(row))
    raw = b"".join(b"\x00" + r for r in rows)
    return (b"\x89PNG\r\n\x1a\n"
            + _png_chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
            + _png_chunk(b"IDAT", zlib.compress(raw, 6))
            + _png_chunk(b"IEND", b""))


# ---------------------------------------------------------------- картинки: провайдеры

def _http(url, data=None, headers=None, timeout=180, method=None):
    hdrs = {"User-Agent": UA}
    if headers:
        hdrs.update(headers)
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read(), dict(r.headers), r.status


def _looks_like_image(body, ctype=""):
    if not body or len(body) < 512:
        return False
    if body[:8] == b"\x89PNG\r\n\x1a\n" or body[:3] == b"\xff\xd8\xff" or body[:4] == b"RIFF" or body[:4] == b"GIF8":
        return True
    return ctype.lower().startswith("image/")


def _gen_pollinations(prompt, w, h, seed, cfg):
    """бесплатно и без ключа. если один модель-эндпоинт лежит — пробуем следующий."""
    models = [cfg.get("model") or "flux"]
    for m in ("flux", "turbo"):
        if m not in models:
            models.append(m)
    last = "неизвестная ошибка"
    for model in models:
        for attempt in range(2):
            q = urllib.parse.urlencode({
                "width": w, "height": h, "seed": int(seed), "model": model,
                "nologo": "true", "private": "true", "enhance": "false",
            })
            url = "https://image.pollinations.ai/prompt/" + urllib.parse.quote(prompt, safe="") + "?" + q
            try:
                body, hdrs, _ = _http(url, headers={"Accept": "image/*"}, timeout=cfg["timeout"])
                if _looks_like_image(body, hdrs.get("Content-Type", "")):
                    return body
                last = "сервис вернул не картинку (перегруз?)"
            except urllib.error.HTTPError as e:
                last = "HTTP %s от %s" % (e.code, model)
                if e.code in (401, 403):
                    raise GenError("pollinations просит токен — впиши свой ключ в настройках "
                                   "(или PF_PROVIDER=openai / huggingface)")
            except urllib.error.URLError as e:
                last = "нет связи: %s" % getattr(e, "reason", e)
            except Exception as e:  # таймаут и прочее — повторяем
                last = str(e) or e.__class__.__name__
            time.sleep(1.2 + attempt * 1.8)
    raise GenError("не получил картинку: %s. попробуй ещё раз или смени провайдера (pixelforge config)" % last)


def _gen_openai(prompt, w, h, seed, cfg):
    base = (cfg.get("base_url") or "https://api.openai.com").rstrip("/")
    if base.endswith("/v1"):
        url = base + "/images/generations"
    else:
        url = base + "/v1/images/generations"
    if not cfg.get("api_key"):
        raise GenError("для provider=openai нужен ключ: pixelforge config set api_key ...")
    size = "1024x1024"
    if cfg.get("model", "").startswith("dall-e"):
        size = {(1, 1): "1024x1024", (3, 4): "1024x1792", (4, 3): "1792x1024",
                (9, 16): "1024x1792", (16, 9): "1792x1024"}.get((w, h), "1024x1024")
        if (w, h) not in ((1, 1), (3, 4), (4, 3), (9, 16), (16, 9)):
            size = "1024x1024"
    payload = {"model": cfg.get("model") or "gpt-image-1", "prompt": prompt, "n": 1, "size": size}
    body, _, _ = _http(url, data=json.dumps(payload).encode("utf-8"),
                       headers={"Content-Type": "application/json",
                                "Authorization": "Bearer %s" % cfg["api_key"]},
                       timeout=cfg["timeout"], method="POST")
    try:
        js = json.loads(body.decode("utf-8", "replace"))
    except ValueError:
        raise GenError("сервис вернул не json — проверь base_url")
    items = js.get("data") or []
    if not items:
        raise GenError("пустой ответ: %s" % json.dumps(js)[:200])
    it = items[0]
    if it.get("b64_json"):
        return base64.b64decode(it["b64_json"])
    if it.get("url"):
        raw, hdrs, _ = _http(it["url"], timeout=cfg["timeout"])
        if _looks_like_image(raw, hdrs.get("Content-Type", "")):
            return raw
    raise GenError("в ответе нет картинки")


def _gen_huggingface(prompt, w, h, seed, cfg):
    if not cfg.get("api_key"):
        raise GenError("для provider=huggingface нужен токен: pixelforge config set api_key hf_...")
    url = cfg.get("base_url") or \
        "https://router.huggingface.co/hf-inference/models/black-forest-labs/FLUX.1-schnell"
    payload = {"inputs": prompt, "parameters": {"width": w, "height": h, "seed": int(seed)}}
    body, hdrs, _ = _http(url, data=json.dumps(payload).encode("utf-8"),
                          headers={"Content-Type": "application/json",
                                   "Authorization": "Bearer %s" % cfg["api_key"]},
                          timeout=cfg["timeout"], method="POST")
    if _looks_like_image(body, hdrs.get("Content-Type", "")):
        return body
    raise GenError("huggingface ответил не картинкой: %s" % body[:200].decode("utf-8", "replace"))


def _gen_offline(prompt, w, h, seed, cfg):
    return synth_png(prompt, w, h, seed)


PROVIDERS = {
    "pollinations": _gen_pollinations,
    "openai": _gen_openai,
    "compatible": _gen_openai,
    "huggingface": _gen_huggingface,
    "hf": _gen_huggingface,
    "offline": _gen_offline,
}


def generate_bytes(prompt, ratio, seed, cfg):
    fn = PROVIDERS.get((cfg.get("provider") or "pollinations").lower())
    if not fn:
        raise GenError("неизвестный провайдер %r (есть: %s)"
                       % (cfg.get("provider"), ", ".join(sorted(PROVIDERS))))
    w, h = RATIOS.get(ratio, RATIOS[DEFAULT_RATIO])
    return fn(prompt, w, h, seed, cfg)


def save_image_bytes(entry_id, body):
    ensure_dirs()
    ext = ".png" if body[:8] == b"\x89PNG\r\n\x1a\n" else ".jpg"
    fname = entry_id + ext
    with open(os.path.join(IMAGES_DIR, fname), "wb") as f:
        f.write(body)
    return fname


# ---------------------------------------------------------------- генерация (общий путь)

GENERATION_SLOTS = threading.Semaphore(3)


def do_generate(brain, cfg, prompt, ratio=None, style=None, exclude=None, out=None, rng=None):
    prompt = (prompt or "").strip()
    if not prompt:
        raise GenError("напиши, что нарисовать")
    ratio = ratio if ratio in RATIOS else (brain.best_ratio() or DEFAULT_RATIO)
    if style and style not in ("auto", ""):
        st = STYLE_BY_ID.get(style)
        if not st:
            for s in STYLES:
                if s["name"] == style:
                    st = s
                    break
        if not st:
            raise GenError("нет такого стиля: %s" % style)
        meta = {"p_lin": None, "p": None}
    else:
        st, meta, _ = brain.choose(prompt, ratio, exclude=exclude, rng=rng)
    full_prompt = prompt.rstrip(" .,") + ", " + st["suffix"]
    seed = random.randint(1, 2 ** 31 - 1)
    with GENERATION_SLOTS:
        body = generate_bytes(full_prompt, ratio, seed, cfg)
    entry_id = new_id()
    fname = save_image_bytes(entry_id, body) if out is None else _save_out(out, body, entry_id)
    entry = {
        "id": entry_id,
        "ts": now(),
        "prompt": prompt,
        "full_prompt": full_prompt,
        "arm": st["id"],
        "style_name": st["name"],
        "ratio": ratio,
        "seed": seed,
        "p_model": None if meta.get("p") is None else round(meta["p"], 4),
        "file": fname,
        "rating": None,
    }
    brain.add_entry(entry)
    return entry


def _save_out(out, body, entry_id):
    ext = ".png" if body[:8] == b"\x89PNG\r\n\x1a\n" else ".jpg"
    if not out.lower().endswith((".png", ".jpg", ".jpeg")):
        out = out + ext
    d = os.path.dirname(os.path.abspath(out))
    if d:
        os.makedirs(d, exist_ok=True)
    with open(out, "wb") as f:
        f.write(body)
    return os.path.abspath(out)


def rate_entry(brain, entry_id, rating):
    entry = brain.find(entry_id)
    if not entry:
        raise GenError("нет картинки с id %s" % entry_id)
    prev = entry.get("rating")
    if prev == rating:
        return entry
    note = brain.observe(entry, rating, prev)
    entry["rating"] = rating
    entry["note"] = note
    brain.save()
    if prev is None:
        append_dataset(entry)
    return entry


# ---------------------------------------------------------------- веб-интерфейс

HTML = r"""<!doctype html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<meta name="theme-color" content="#0b0d12">
<meta name="apple-mobile-web-app-capable" content="yes">
<link rel="manifest" href="/manifest.webmanifest">
<title>pixelforge</title>
<style>
  :root{
    --bg:#0b0d12; --card:#151923; --card2:#1c2230; --line:#2a3242;
    --tx:#eef2f8; --dim:#8e9aae; --acc:#7c5cff; --acc2:#22d3a5; --bad:#ff5d6c;
  }
  *{box-sizing:border-box; -webkit-tap-highlight-color:transparent}
  body{
    margin:0; background:radial-gradient(120% 80% at 50% 0%, #1a1f2e 0%, var(--bg) 55%);
    color:var(--tx); font:16px/1.45 -apple-system,"Segoe UI",Roboto,"Noto Sans",sans-serif;
    padding:14px 12px calc(28px + env(safe-area-inset-bottom));
    max-width:720px; margin-inline:auto;
  }
  header{display:flex; align-items:center; gap:10px; margin:4px 2px 14px}
  header h1{font-size:19px; margin:0; letter-spacing:.2px}
  header .sub{font-size:12px; color:var(--dim)}
  .spacer{flex:1}
  .chip{font-size:12px; color:var(--dim); background:var(--card2); border:1px solid var(--line);
        border-radius:999px; padding:3px 9px; white-space:nowrap}
  .card{background:var(--card); border:1px solid var(--line); border-radius:16px;
        padding:14px; margin-bottom:12px}
  label{display:block; font-size:13px; color:var(--dim); margin-bottom:6px}
  textarea{
    width:100%; resize:vertical; min-height:78px; background:var(--card2); color:var(--tx);
    border:1px solid var(--line); border-radius:12px; padding:11px 12px;
    font:inherit; font-size:16px; outline:none;
  }
  textarea:focus{border-color:var(--acc)}
  .row{display:flex; gap:8px; align-items:center; flex-wrap:wrap; margin-top:10px}
  .row.between{justify-content:space-between; margin-top:0}
  button{
    font:inherit; font-size:15px; color:var(--tx); background:var(--card2);
    border:1px solid var(--line); border-radius:12px; padding:10px 14px; cursor:pointer;
  }
  button:active{transform:scale(.98)}
  button.primary{background:linear-gradient(135deg,var(--acc),#4f7dff); border:0;
                 width:100%; margin-top:12px; font-weight:600; padding:14px}
  button.ghost{background:transparent}
  button.danger{color:var(--bad)}
  button.on{background:var(--acc); border-color:var(--acc); color:#fff}
  button[disabled]{opacity:.5}
  select{font:inherit; font-size:15px; color:var(--tx); background:var(--card2);
         border:1px solid var(--line); border-radius:12px; padding:10px; flex:1; min-width:0}
  .pill{padding:7px 11px; font-size:13px; border-radius:999px}
  .imgwrap{position:relative; border-radius:14px; overflow:hidden; background:#0f1219;
           display:flex; align-items:center; justify-content:center; min-height:120px}
  .imgwrap img{width:100%; height:auto; display:block}
  .spinner{position:absolute; inset:0; display:flex; flex-direction:column; gap:10px;
           align-items:center; justify-content:center; background:rgba(11,13,18,.82); color:var(--dim)}
  .spin{width:34px; height:34px; border-radius:50%; border:3px solid var(--line);
        border-top-color:var(--acc); animation:sp .8s linear infinite}
  @keyframes sp{to{transform:rotate(360deg)}}
  .meta{font-size:12px; color:var(--dim); margin-top:9px; word-break:break-word}
  .meta b{color:var(--tx); font-weight:600}
  .actions button{flex:1; min-width:96px}
  .hint{font-size:12.6px; color:var(--acc2); margin-top:9px; min-height:1px}
  details summary{cursor:pointer; font-size:15px; outline:none}
  .bars{margin-top:10px; display:flex; flex-direction:column; gap:7px}
  .bar{display:grid; grid-template-columns:92px 1fr 44px; gap:8px; align-items:center; font-size:12.6px}
  .track{height:8px; background:var(--card2); border-radius:99px; overflow:hidden}
  .fill{height:100%; background:linear-gradient(90deg,var(--acc),var(--acc2)); border-radius:99px}
  .tagrow{display:flex; gap:6px; flex-wrap:wrap; margin-top:8px}
  .tag{font-size:12px; padding:4px 9px; border-radius:999px; border:1px solid var(--line); color:var(--dim)}
  .tag.bad{border-color:#43222a; color:#ff8b96; background:#241318}
  .tag.good{border-color:#1f4a3d; color:#6fe3bd; background:#10241e}
  .grid{display:grid; grid-template-columns:repeat(4,1fr); gap:7px; margin-top:10px}
  .thumb{position:relative; border-radius:10px; overflow:hidden; aspect-ratio:1;
         background:var(--card2); cursor:pointer; border:1px solid transparent}
  .thumb img{width:100%; height:100%; object-fit:cover; display:block}
  .thumb .badge{position:absolute; right:3px; bottom:3px; font-size:11px; background:rgba(0,0,0,.6);
                border-radius:6px; padding:1px 4px}
  .thumb.sel{border-color:var(--acc)}
  .toast{position:fixed; left:50%; bottom:22px; transform:translate(-50%,20px);
         background:#232a3a; border:1px solid var(--line); color:var(--tx); padding:11px 16px;
         border-radius:12px; font-size:14px; opacity:0; pointer-events:none; transition:.22s;
         max-width:90vw; box-shadow:0 10px 30px rgba(0,0,0,.45); z-index:9}
  .toast.show{opacity:1; transform:translate(-50%,0)}
  .toast.err{border-color:#5a2531; color:#ffb3bb}
  .hidden{display:none !important}
  .muted{color:var(--dim); font-size:12.6px}
</style>
</head>
<body>
<header>
  <div>
    <h1>⚡ pixelforge</h1>
    <div class="sub">рисует и учится на твоих оценках</div>
  </div>
  <div class="spacer"></div>
  <span class="chip" id="accChip">…</span>
</header>

<section class="card">
  <label for="prompt">что нарисовать</label>
  <textarea id="prompt" placeholder="например: кот-космонавт в неоновом Токио"></textarea>
  <div class="row" id="ratios"></div>
  <div class="row">
    <select id="style" title="стиль">
      <option value="auto">стиль: авто (выбирает обучение)</option>
    </select>
  </div>
  <button class="primary" id="go">Сгенерировать</button>
</section>

<section class="card hidden" id="resultCard">
  <div class="imgwrap">
    <img id="img" alt="">
    <div class="spinner hidden" id="spinner"><div class="spin"></div><div id="spinText">рисую…</div></div>
  </div>
  <div class="meta" id="meta"></div>
  <div class="row actions">
    <button id="like">👍 Хорошо</button>
    <button id="dislike">👎 Не то</button>
    <button id="reroll">🔁 Ещё</button>
  </div>
  <div class="hint" id="learnHint"></div>
</section>

<section class="card">
  <details id="learnBox">
    <summary>🧠 что он выучил <span class="chip" id="learnCount">0</span></summary>
    <div class="muted" id="learnHead" style="margin-top:10px">пока ничего — поставь пару оценок</div>
    <div class="bars" id="bars"></div>
    <div id="tagsWrap"></div>
    <div class="row">
      <button class="ghost" id="exportBtn">⬇ датасет</button>
      <button class="ghost danger" id="resetBtn">сбросить обучение</button>
    </div>
    <div class="muted" id="providerLine" style="margin-top:8px"></div>
  </details>
</section>

<section class="card">
  <div class="row between"><b style="font-size:15px">история</b><span class="chip" id="histCount">0</span></div>
  <div class="grid" id="history"></div>
</section>

<div class="toast" id="toast"></div>

<script>
const $ = s => document.querySelector(s);
const RATIOS = ["1:1","3:4","4:3","9:16","16:9"];
let ratio = localStorage.getItem("pf.ratio") || "1:1";
let cur = null, busy = false, timer = null, stats = null;

function toast(msg, isErr){
  const t = $("#toast");
  t.textContent = msg;
  t.className = "toast show" + (isErr ? " err" : "");
  clearTimeout(t._h);
  t._h = setTimeout(() => { t.className = "toast"; }, 3200);
}
async function api(path, body){
  const opt = body ? {method:"POST", headers:{"Content-Type":"application/json"}, body:JSON.stringify(body)} : {};
  const r = await fetch(path, opt);
  let js = {};
  try { js = await r.json(); } catch(e){}
  if(!r.ok) throw new Error(js.error || ("HTTP " + r.status));
  return js;
}
function setBusy(on){
  busy = on;
  $("#go").disabled = on;
  $("#spinner").classList.toggle("hidden", !on);
  if(on){
    const t0 = Date.now();
    $("#spinText").textContent = "рисую… 0 с";
    clearInterval(timer);
    timer = setInterval(()=>{ $("#spinText").textContent = "рисую… " + Math.round((Date.now()-t0)/1000) + " с"; }, 1000);
  } else { clearInterval(timer); }
}
function renderRatios(){
  const box = $("#ratios");
  box.innerHTML = "";
  RATIOS.forEach(r => {
    const b = document.createElement("button");
    b.className = "pill" + (r === ratio ? " on" : "");
    b.textContent = r;
    b.onclick = () => { ratio = r; localStorage.setItem("pf.ratio", r); renderRatios(); };
    box.appendChild(b);
  });
}
function showItem(it){
  cur = it;
  $("#resultCard").classList.remove("hidden");
  const img = $("#img");
  img.src = "/img/" + it.file + "?v=" + it.id;
  $("#meta").innerHTML = "<b>" + it.style_name + "</b> · " + it.ratio +
      " · seed " + it.seed + "<br>" + escapeHtml(it.full_prompt);
  paintRating(it.rating);
  document.querySelectorAll(".thumb").forEach(t => t.classList.toggle("sel", t.dataset.id === it.id));
}
function paintRating(r){
  $("#like").classList.toggle("on", r === 1);
  $("#dislike").classList.toggle("on", r === -1);
}
function escapeHtml(s){ return (s||"").replace(/[&<>"]/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;"}[c])); }

async function generate(opts = {}){
  if(busy) return;
  const prompt = ($("#prompt").value || "").trim();
  if(!prompt){ toast("сначала напиши промт", true); return; }
  localStorage.setItem("pf.prompt", prompt);
  setBusy(true);
  try{
    const res = await api("/api/generate", {
      prompt: prompt, ratio: ratio, style: $("#style").value, exclude: opts.exclude || null
    });
    showItem(res.item);
    $("#learnHint").textContent = "стиль выбран обучением: " + res.item.style_name;
    toast("готово");
    refreshStats(); refreshHistory();
  }catch(e){
    toast("не вышло: " + e.message, true);
  }finally{ setBusy(false); }
}
async function feedback(rating){
  if(!cur) return;
  try{
    const res = await api("/api/feedback", {id: cur.id, rating: rating});
    cur.rating = rating;
    paintRating(rating);
    $("#learnHint").textContent = res.note + (res.approval != null ? " · одобрение " + Math.round(res.approval*100) + "%" : "");
    toast(res.note);
    refreshStats(); refreshHistory();
  }catch(e){ toast("ошибка: " + e.message, true); }
}

function renderStats(s){
  stats = s;
  $("#accChip").textContent = s.approval == null ? "нет оценок" : Math.round(s.approval*100) + "% 👍";
  $("#learnCount").textContent = s.rated + " оценок";
  $("#histCount").textContent = s.generated + " картинок";
  const head = [];
  if(s.best_style) head.push("лучше всего заходит «" + s.best_style.name + "» (" + Math.round(s.best_style.rate*100) + "%)");
  if(s.best_ratio) head.push("пропорция " + s.best_ratio);
  head.push("в датасете " + s.dataset + " строк");
  $("#learnHead").textContent = head.join(" · ");

  const bars = $("#bars");
  bars.innerHTML = "";
  s.known_styles.slice(0, 8).forEach(a => {
    const d = document.createElement("div");
    d.className = "bar";
    d.innerHTML = '<span>' + escapeHtml(a.name) + '</span>' +
      '<span class="track"><span class="fill" style="width:' + Math.max(3, Math.round(a.rate*100)) + '%"></span></span>' +
      '<span class="muted">' + (a.n ? Math.round(a.rate*100) + "%" : "—") + '</span>';
    bars.appendChild(d);
  });
  if(!s.known_styles.length) bars.innerHTML = '<div class="muted">пока пусто</div>';

  const tw = $("#tagsWrap");
  tw.innerHTML = "";
  if(s.tokens_bad.length){
    tw.innerHTML += '<div class="muted" style="margin-top:10px">слова, которые не заходят</div>';
    const row = document.createElement("div"); row.className = "tagrow";
    s.tokens_bad.forEach(t => { const el = document.createElement("span"); el.className = "tag bad"; el.textContent = t.token; row.appendChild(el); });
    tw.appendChild(row);
  }
  if(s.tokens_good.length){
    tw.innerHTML += '<div class="muted" style="margin-top:10px">а эти слова работают</div>';
    const row = document.createElement("div"); row.className = "tagrow";
    s.tokens_good.forEach(t => { const el = document.createElement("span"); el.className = "tag good"; el.textContent = t.token; row.appendChild(el); });
    tw.appendChild(row);
  }

  const sel = $("#style");
  const keep = sel.value;
  sel.innerHTML = '<option value="auto">стиль: авто (выбирает обучение)</option>';
  s.styles.forEach(a => {
    const o = document.createElement("option");
    o.value = a.id;
    o.textContent = "стиль: " + a.name + (a.n ? " · " + Math.round(a.rate*100) + "%" : "");
    sel.appendChild(o);
  });
  sel.value = keep || "auto";
}
function renderHistory(items){
  const box = $("#history");
  box.innerHTML = "";
  items.forEach(it => {
    const d = document.createElement("div");
    d.className = "thumb" + (cur && cur.id === it.id ? " sel" : "");
    d.dataset.id = it.id;
    const badge = it.rating === 1 ? "👍" : (it.rating === -1 ? "👎" : "·");
    d.innerHTML = '<img loading="lazy" src="/img/' + it.file + '" alt=""><span class="badge">' + badge + '</span>';
    d.onclick = () => { $("#prompt").value = it.prompt; showItem(it); window.scrollTo({top:0, behavior:"smooth"}); };
    box.appendChild(d);
  });
  if(!items.length) box.innerHTML = '<div class="muted">пусто — сгенерируй первую</div>';
}
async function refreshStats(){
  try{
    const s = await api("/api/stats");
    renderStats(s);
    renderHistory(s.history.slice(0, 12));
    $("#providerLine").textContent = "рисует: " + s.provider + (s.model ? " / " + s.model : "") +
      " · файлы в " + s.home;
  }catch(e){}
}
async function refreshHistory(){
  try{ const s = await api("/api/stats"); renderHistory(s.history.slice(0, 12)); } catch(e){}
}

$("#go").onclick = () => generate();
$("#like").onclick = () => feedback(1);
$("#dislike").onclick = () => feedback(-1);
$("#reroll").onclick = () => { if(cur) generate({exclude: cur.arm}); };
$("#exportBtn").onclick = () => window.open("/api/dataset.jsonl", "_blank");
$("#resetBtn").onclick = async () => {
  if(!confirm("стереть всё обучение и историю? картинки тоже удалятся.")) return;
  try{ await api("/api/reset", {confirm: true}); toast("обучение сброшено"); refreshStats(); }
  catch(e){ toast("ошибка: " + e.message, true); }
};
$("#prompt").value = localStorage.getItem("pf.prompt") || "";
renderRatios();
refreshStats();
setInterval(() => { if(!busy && document.visibilityState === "visible" && !stats) refreshStats(); }, 4000);
</script>
</body>
</html>
"""

MANIFEST = {
    "name": "pixelforge",
    "short_name": "pixelforge",
    "start_url": "/",
    "display": "standalone",
    "background_color": "#0b0d12",
    "theme_color": "#0b0d12",
    "icons": [{"src": "/icon.svg", "sizes": "any", "type": "image/svg+xml"}],
}

ICON_SVG = """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 192 192">
<rect width="192" height="192" rx="42" fill="#0b0d12"/>
<circle cx="96" cy="96" r="52" fill="none" stroke="#7c5cff" stroke-width="10"/>
<circle cx="96" cy="96" r="20" fill="#22d3a5"/>
<path d="M96 30v18M96 144v18M30 96h18M144 96h18" stroke="#7c5cff" stroke-width="10" stroke-linecap="round"/>
</svg>"""


class PixelforgeHandler(http.server.BaseHTTPRequestHandler):
    server_version = "pixelforge/" + VERSION
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        if os.environ.get("PF_DEBUG"):
            sys.stderr.write("%s - %s\n" % (self.address_string(), fmt % args))

    # --- helpers

    def _send(self, code, body, ctype="application/json; charset=utf-8", extra=None):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        extras = dict(extra or {})
        if "Cache-Control" not in extras:
            self.send_header("Cache-Control", "no-store")
        for k, v in extras.items():
            self.send_header(k, v)
        self.end_headers()
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError):
            pass

    def _json(self, obj, code=200):
        self._send(code, json.dumps(obj, ensure_ascii=False))

    def _err(self, msg, code=400):
        self._json({"error": msg}, code)

    def _body(self):
        try:
            n = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            n = 0
        if n <= 0 or n > 2 * 1024 * 1024:
            return {}
        raw = self.rfile.read(n)
        try:
            js = json.loads(raw.decode("utf-8"))
            return js if isinstance(js, dict) else {}
        except (ValueError, UnicodeDecodeError):
            return {}

    # --- routes

    def do_GET(self):
        path = urllib.parse.urlparse(self.path).path
        if path in ("/", "/index.html"):
            return self._send(200, HTML.replace("__VERSION__", VERSION), "text/html; charset=utf-8")
        if path == "/manifest.webmanifest":
            return self._send(200, json.dumps(MANIFEST), "application/manifest+json; charset=utf-8")
        if path == "/icon.svg":
            return self._send(200, ICON_SVG, "image/svg+xml; charset=utf-8")
        if path == "/api/stats":
            s = BRAIN.stats()
            s["provider"] = CONFIG.get("provider")
            s["model"] = CONFIG.get("model")
            s["home"] = ROOT
            s["styles_order"] = [st["id"] for st in STYLES]
            return self._json(s)
        if path == "/api/config":
            return self._json(masked_config(CONFIG))
        if path == "/api/dataset.jsonl":
            try:
                with open(DATASET_PATH, "rb") as f:
                    data = f.read()
            except FileNotFoundError:
                data = b""
            return self._send(200, data, "application/x-ndjson",
                              {"Content-Disposition": 'attachment; filename="pixelforge-dataset.jsonl"'})
        if path.startswith("/img/"):
            return self._send_image(path[5:])
        if path == "/health":
            return self._json({"ok": True, "version": VERSION})
        return self._err("нет такой страницы", 404)

    def _send_image(self, name):
        name = urllib.parse.unquote(name)
        safe = os.path.basename(name)
        full = os.path.join(IMAGES_DIR, safe)
        if not safe or not os.path.isfile(full):
            return self._err("нет картинки", 404)
        ctype = mimetypes.guess_type(full)[0] or "image/jpeg"
        with open(full, "rb") as f:
            data = f.read()
        self._send(200, data, ctype, {"Cache-Control": "public, max-age=31536000, immutable"})

    def do_HEAD(self):
        path = urllib.parse.urlparse(self.path).path
        if path.startswith("/img/"):
            safe = os.path.basename(urllib.parse.unquote(path[5:]))
            full = os.path.join(IMAGES_DIR, safe)
            if safe and os.path.isfile(full):
                size = os.path.getsize(full)
                self.send_response(200)
                self.send_header("Content-Type", mimetypes.guess_type(full)[0] or "image/jpeg")
                self.send_header("Content-Length", str(size))
                self.end_headers()
                return
            return self._err("нет картинки", 404)
        self._send(200, HTML.replace("__VERSION__", VERSION), "text/html; charset=utf-8")

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
        body = self._body()
        if path == "/api/generate":
            return self._api_generate(body)
        if path == "/api/feedback":
            return self._api_feedback(body)
        if path == "/api/config":
            return self._api_config(body)
        if path == "/api/reset":
            return self._api_reset(body)
        return self._err("нет такого метода", 404)

    def _api_generate(self, body):
        prompt = str(body.get("prompt") or "").strip()[:2000]
        if not prompt:
            return self._err("пустой промт")
        try:
            item = do_generate(BRAIN, CONFIG, prompt,
                               ratio=str(body.get("ratio") or ""),
                               style=str(body.get("style") or "auto"),
                               exclude=str(body.get("exclude") or "") or None)
        except GenError as e:
            return self._err(str(e), 502)
        except Exception as e:  # не падаем на неожиданном
            if os.environ.get("PF_DEBUG"):
                raise
            return self._err("внутренняя ошибка: %s" % e, 500)
        return self._json({"item": item})

    def _api_feedback(self, body):
        entry_id = str(body.get("id") or "")
        try:
            rating = int(body.get("rating"))
        except (TypeError, ValueError):
            return self._err("rating должен быть 1, 0 или -1")
        if rating not in (1, 0, -1):
            return self._err("rating должен быть 1, 0 или -1")
        try:
            entry = rate_entry(BRAIN, entry_id, rating)
        except GenError as e:
            return self._err(str(e), 404)
        st = BRAIN.stats()
        return self._json({"ok": True, "note": entry.get("note", "учёл"), "approval": st["approval"],
                           "item": entry})

    def _api_config(self, body):
        prov = str(body.get("provider") or "").strip()
        if prov:
            if prov not in PROVIDERS:
                return self._err("провайдеры: " + ", ".join(sorted(PROVIDERS)))
            CONFIG["provider"] = prov
        for k in ("model", "base_url"):
            if k in body:
                CONFIG[k] = str(body.get(k) or "")
        if body.get("api_key"):
            CONFIG["api_key"] = str(body["api_key"])
        if body.get("clear_key"):
            CONFIG["api_key"] = ""
        save_config(CONFIG)
        return self._json({"ok": True, "config": masked_config(CONFIG)})

    def _api_reset(self, body):
        if not body.get("confirm"):
            return self._err("нужно confirm: true")
        BRAIN.d = Brain._fresh()
        BRAIN.save()
        for name in os.listdir(IMAGES_DIR) if os.path.isdir(IMAGES_DIR) else []:
            try:
                os.remove(os.path.join(IMAGES_DIR, name))
            except OSError:
                pass
        try:
            os.remove(DATASET_PATH)
        except FileNotFoundError:
            pass
        return self._json({"ok": True})


class PixelforgeServer(socketserver.ThreadingMixIn, http.server.HTTPServer):
    daemon_threads = True
    allow_reuse_address = True


def serve(port=8765, host="127.0.0.1", open_browser=False):
    ensure_dirs()
    for cand in range(port, port + 12):
        try:
            srv = PixelforgeServer((host, cand), PixelforgeHandler)
        except OSError:
            continue
        url_host = "127.0.0.1" if host in ("0.0.0.0", "", "::") else host
        url = "http://%s:%d/" % (url_host, cand)
        banner = (
            "\n  ⚡ pixelforge v%s\n"
            "  ─────────────────────────────────────\n"
            "  интерфейс:  %s\n"
            "  провайдер:  %s%s\n"
            "  профиль:    %s\n"
            "  стоп:       Ctrl+C\n\n"
        ) % (VERSION, url, CONFIG.get("provider"), " / " + CONFIG["model"] if CONFIG.get("model") else "", ROOT)
        print(banner, flush=True)
        if open_browser:
            open_url(url)
        try:
            srv.serve_forever()
        except KeyboardInterrupt:
            print("\n  пока 👋", flush=True)
        finally:
            srv.server_close()
        return
    raise SystemExit("не смог занять порт %d-%d" % (port, port + 11))


def open_url(url):
    if shutil.which("termux-open-url"):
        try:
            subprocess.run(["termux-open-url", url], check=False)
            return
        except Exception:
            pass
    try:
        webbrowser.open(url)
    except Exception:
        pass


# ---------------------------------------------------------------- CLI

def cmd_gen(args):
    entry = do_generate(BRAIN, CONFIG, args.prompt, ratio=args.ratio, style=args.style,
                        out=args.out)
    path = entry["file"] if args.out is None else entry["file"]
    if args.out is None:
        path = os.path.join(IMAGES_DIR, entry["file"])
    print(path)
    print("id: %s · стиль: %s · ratio: %s" % (entry["id"], entry["style_name"], entry["ratio"]), file=sys.stderr)
    if args.rate:
        r = {"like": 1, "dislike": -1, "meh": 0}[args.rate]
        rate_entry(BRAIN, entry["id"], r)
        print("оценка сохранена (%s)" % args.rate, file=sys.stderr)
    return 0


def cmd_rate(args):
    rating = {"like": 1, "dislike": -1, "meh": 0}.get(args.rating)
    if rating is None:
        rating = {"1": 1, "-1": -1, "0": 0}.get(str(args.rating))
    if rating is None:
        raise SystemExit("оценка: like | dislike | meh | 1 | -1 | 0")
    entry = rate_entry(BRAIN, args.id, rating)
    print("%s → %s (%s)" % (entry["id"], args.rating, entry.get("note", "")))
    return 0


def cmd_stats(args):
    s = BRAIN.stats()
    rated = (s["liked"] + s["disliked"])
    print("картинок: %d · оценок: %d · 👍 %d / 👎 %d" % (s["generated"], s["rated"], s["liked"], s["disliked"]))
    if rated:
        print("одобрение: %.0f%%" % (100.0 * s["liked"] / rated))
    print("датасет: %d строк (%s)" % (s["dataset"], DATASET_PATH))
    if s["known_styles"]:
        print("\nстили (чем выше, тем чаще заходит):")
        for a in s["known_styles"]:
            print("  %-22s %3.0f%%  n=%d" % (a["name"], a["rate"] * 100, a["n"]))
    if s["tokens_good"]:
        print("\nработают слова: " + ", ".join(t["token"] for t in s["tokens_good"]))
    if s["tokens_bad"]:
        print("не заходят слова: " + ", ".join(t["token"] for t in s["tokens_bad"]))
    if s["history"]:
        print("\nпоследние картинки:")
        for it in s["history"][:10]:
            mark = {1: "👍", -1: "👎", 0: "·"}.get(it.get("rating"), " ")
            print("  %s %s  %-18s %s" % (mark, it["id"], it["style_name"], it["prompt"][:52]))
    return 0


def cmd_history(args):
    for it in reversed(BRAIN.d["history"][-args.limit:]):
        mark = {1: "👍", -1: "👎", 0: "·"}.get(it.get("rating"), " ")
        print("%s %s  %-18s %-8s %s" % (mark, it["id"], it["style_name"], it["ratio"], it["prompt"][:60]))
    return 0


def cmd_config(args):
    if args.action == "show" or args.action is None:
        print(json.dumps(masked_config(CONFIG), ensure_ascii=False, indent=2))
        print("\nконфиг: " + CONFIG_PATH)
        return 0
    if args.action == "set":
        if not args.key:
            raise SystemExit("что менять? например: pixelforge config set provider openai")
        if args.key == "provider" and args.value not in PROVIDERS:
            raise SystemExit("провайдеры: " + ", ".join(sorted(PROVIDERS)))
        CONFIG[args.key] = args.value or ""
        save_config(CONFIG)
        print("ок: %s = %s" % (args.key, masked_config(CONFIG).get(args.key)))
        return 0
    raise SystemExit("config show | config set <ключ> <значение>")


def cmd_export(args):
    out = args.out or os.path.join(os.getcwd(), "pixelforge-dataset.jsonl")
    try:
        shutil.copyfile(DATASET_PATH, out)
    except FileNotFoundError:
        raise SystemExit("датасета ещё нет — сгенерируй и оцени хотя бы одну картинку")
    print(out)
    return 0


def cmd_reset(args):
    if not args.yes:
        raise SystemExit("это сотрёт обучение. повтори с --yes")
    BRAIN.d = Brain._fresh()
    BRAIN.save()
    if os.path.isdir(IMAGES_DIR):
        for name in os.listdir(IMAGES_DIR):
            try:
                os.remove(os.path.join(IMAGES_DIR, name))
            except OSError:
                pass
    try:
        os.remove(DATASET_PATH)
    except FileNotFoundError:
        pass
    print("сброшено")
    return 0


def cmd_serve(args):
    serve(port=args.port, host=args.host, open_browser=args.open)
    return 0


def cmd_selftest(args):
    return 0 if selftest() else 1


# ---------------------------------------------------------------- самопроверка

def selftest(verbose=True):
    """гоняет обучение без сети и проверяет, что оно реально учится."""
    ok = True

    def check(name, cond, extra=""):
        nonlocal ok
        if not cond:
            ok = False
        if verbose:
            print(("  ✅ " if cond else "  ❌ ") + name + ((" — " + extra) if extra else ""))

    tmp = os.path.join("/tmp" if os.name != "nt" else os.environ.get("TEMP", "."),
                       "pf-selftest-%d" % os.getpid())
    shutil.rmtree(tmp, ignore_errors=True)
    os.makedirs(tmp, exist_ok=True)
    global ROOT, IMAGES_DIR, STATE_PATH, CONFIG_PATH, DATASET_PATH
    saved = (ROOT, IMAGES_DIR, STATE_PATH, CONFIG_PATH, DATASET_PATH)
    ROOT = tmp
    IMAGES_DIR = os.path.join(tmp, "images")
    STATE_PATH = os.path.join(tmp, "state.json")
    CONFIG_PATH = os.path.join(tmp, "config.json")
    DATASET_PATH = os.path.join(tmp, "dataset.jsonl")
    random.seed(7)
    try:
        if verbose:
            print("pixelforge selftest v" + VERSION)
        b = Brain(STATE_PATH)
        cfg = dict(DEF_CONFIG, provider="offline")

        if verbose:
            print("· оффлайн-генерация")
        e = do_generate(b, cfg, "неоновый кот в токио", ratio="1:1")
        p = os.path.join(IMAGES_DIR, e["file"])
        check("картинка создана", os.path.isfile(p) and os.path.getsize(p) > 500)
        with open(p, "rb") as f:
            check("это валидный png", f.read(8) == b"\x89PNG\r\n\x1a\n")

        if verbose:
            print("· обучение на 120 синтетических оценках")
        liked = {"cinematic", "neon-cyber", "analog-film", "noir-bw"}
        first, last = [], []
        for i in range(120):
            prompt = "портрет человека в городе" if i % 2 else "неоновый кот в токио ночью"
            it, _, _ = b.choose(prompt, "1:1")
            good = it["id"] in liked
            first.append(good) if i < 20 else last.append(good)
            entry = {"id": "t%d" % i, "prompt": prompt, "ratio": "1:1", "arm": it["id"], "rating": None}
            b.observe(entry, 1 if good else -1, None)
        acc_first = sum(first) / len(first)
        acc_last = sum(last) / len(last)
        check("доля «заходящих» стилей растёт", acc_last > acc_first + 0.2,
              "%.2f → %.2f" % (acc_first, acc_last))

        st = b.stats()
        top = {a["id"] for a in st["known_styles"][:5]}
        check("выученные любимчики в топе", len(top & liked) >= 3, ", ".join(sorted(top)))

        if verbose:
            print("· сохранение и загрузка профиля")
        b2 = Brain(STATE_PATH)
        check("состояние пережило перезапуск", b2.stats()["rated"] == 120)
        check("веса на месте", any(v for v in b2.d["W"].values()))

        if verbose:
            print("· повторная оценка не удваивает счётчики")
        entry = {"id": "t0", "prompt": "неоновый кот в токио ночью", "ratio": "1:1", "arm": "cinematic"}
        before = b2.stats()["liked"]
        b2.observe(entry, 1, None)
        b2.observe(entry, -1, 1)
        after = b2.stats()
        check("лайк → дизлайк переносит голос", after["liked"] == before and after["disliked"] >= 1,
              "liked %d → %d, disliked %d" % (before, after["liked"], after["disliked"]))

        if verbose:
            print("· http-интерфейс")
        global BRAIN, CONFIG
        BRAIN, CONFIG = b2, cfg
        import socket
        s = socket.socket()
        s.bind(("127.0.0.1", 0))
        port = s.getsockname()[1]
        s.close()
        srv = PixelforgeServer(("127.0.0.1", port), PixelforgeHandler)
        th = threading.Thread(target=srv.serve_forever, daemon=True)
        th.start()
        try:
            base = "http://127.0.0.1:%d" % port

            def get(path):
                with urllib.request.urlopen(base + path, timeout=15) as r:
                    return r.status, r.read()

            code, page = get("/")
            check("страница отдаётся", code == 200 and b"pixelforge" in page)
            code, raw = get("/api/stats")
            check("/api/stats отвечает json", code == 200 and b"styles" in raw)

            req = urllib.request.Request(base + "/api/generate",
                                         data=json.dumps({"prompt": "робот-садовник", "ratio": "3:4"}).encode(),
                                         headers={"Content-Type": "application/json"})
            with urllib.request.urlopen(req, timeout=30) as r:
                js = json.loads(r.read())
            item = js["item"]
            check("генерация через api", bool(item.get("file")), item.get("style_name", ""))
            code, blob = get("/img/" + item["file"])
            check("картинка отдаётся по http", code == 200 and len(blob) > 500)

            req = urllib.request.Request(base + "/api/feedback",
                                         data=json.dumps({"id": item["id"], "rating": 1}).encode(),
                                         headers={"Content-Type": "application/json"})
            with urllib.request.urlopen(req, timeout=15) as r:
                js = json.loads(r.read())
            check("оценка через api", js.get("ok") and "note" in js, js.get("note", ""))
            check("датасет вырос", os.path.getsize(DATASET_PATH) > 0)

            req = urllib.request.Request(base + "/api/generate", data=b"{}",
                                         headers={"Content-Type": "application/json"})
            try:
                urllib.request.urlopen(req, timeout=10)
                check("пустой промт → 400", False)
            except urllib.error.HTTPError as ex:
                check("пустой промт → 400", ex.code == 400)
        finally:
            srv.shutdown()
            srv.server_close()
    finally:
        ROOT, IMAGES_DIR, STATE_PATH, CONFIG_PATH, DATASET_PATH = saved
        shutil.rmtree(tmp, ignore_errors=True)

    if verbose:
        print("\n" + ("всё ок ✅" if ok else "есть проблемы ❌"))
    return ok


# ---------------------------------------------------------------- точка входа

def build_parser():
    ap = argparse.ArgumentParser(
        prog="pixelforge",
        description="генератор картинок по промту, который учится на твоих 👍/👎",
    )
    ap.add_argument("--version", action="version", version="pixelforge " + VERSION)
    sub = ap.add_subparsers(dest="cmd")

    p = sub.add_parser("serve", help="веб-интерфейс (для телефона)")
    p.add_argument("--port", type=int, default=int(os.environ.get("PF_PORT") or 8765))
    p.add_argument("--host", default=os.environ.get("PF_HOST") or "127.0.0.1")
    p.add_argument("--open", action="store_true", help="открыть браузер")
    p.set_defaults(func=cmd_serve)

    p = sub.add_parser("gen", help="сгенерировать картинку из терминала")
    p.add_argument("prompt")
    p.add_argument("--ratio", default=None, choices=sorted(RATIOS))
    p.add_argument("--style", default=None, help="id или название стиля, 'auto' — по обучению")
    p.add_argument("-o", "--out", default=None, help="куда сохранить файл")
    p.add_argument("--rate", default=None, choices=["like", "dislike", "meh"], help="сразу поставить оценку")
    p.set_defaults(func=cmd_gen)

    p = sub.add_parser("rate", help="оценить картинку по id")
    p.add_argument("id")
    p.add_argument("rating")
    p.set_defaults(func=cmd_rate)

    p = sub.add_parser("stats", help="показать, что выучено")
    p.set_defaults(func=cmd_stats)

    p = sub.add_parser("history", help="последние картинки")
    p.add_argument("--limit", type=int, default=20)
    p.set_defaults(func=cmd_history)

    p = sub.add_parser("config", help="настройки провайдера")
    p.add_argument("action", nargs="?", default="show", choices=["show", "set"])
    p.add_argument("key", nargs="?", default=None)
    p.add_argument("value", nargs="?", default=None)
    p.set_defaults(func=cmd_config)

    p = sub.add_parser("export", help="выгрузить датасет (промт+оценка)")
    p.add_argument("-o", "--out", default=None)
    p.set_defaults(func=cmd_export)

    p = sub.add_parser("reset", help="стереть обучение")
    p.add_argument("--yes", action="store_true")
    p.set_defaults(func=cmd_reset)

    p = sub.add_parser("selftest", help="самопроверка без сети")
    p.set_defaults(func=cmd_selftest)

    return ap


BRAIN = None
CONFIG = None


def main(argv=None):
    global BRAIN, CONFIG
    ap = build_parser()
    args = ap.parse_args(argv)
    if not getattr(args, "func", None):
        ap.print_help()
        return 0
    if args.cmd == "selftest":
        return args.func(args)
    ensure_dirs()
    CONFIG = load_config()
    BRAIN = Brain(STATE_PATH)
    try:
        return args.func(args) or 0
    except GenError as e:
        print("ошибка: %s" % e, file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        return 130


if __name__ == "__main__":
    sys.exit(main())
