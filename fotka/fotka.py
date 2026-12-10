#!/usr/bin/env python3
"""Фотка AI — твоя локальная утилита генерации картинок.

Возможности:
  * генерация картинок по промпту БЕЗ API-ключей (своя генеративная модель);
  * обучение на твоих оценках «да/нет» — модель реально меняется и запоминает;
  * предсказание «понравится/не понравится» до показа картинки;
  * веб-интерфейс для телефона (одна команда — и всё скачано и запущено).

Запуск:
  python fotka.py                  # интерактивное меню
  python fotka.py кот в космосе    # сразу сгенерировать
  python fotka.py gen "закат"      # то же самое
  python fotka.py serve            # веб-режим на телефоне
  python fotka.py stats            # статистика обучения
"""

import json
import os
import random
import shutil
import socket
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from fotkamodel import (DATA_DIR, HISTORY_PATH, IMAGES_DIR, Model, ensure_dirs,
                        featurize, full_retrain, load_history, parse_prompt,
                        top_words, PALETTE_NAMES, THETA_KEYS)
from fotkarender import render_image, write_png
import fotkamind
import fotkavec
import fotkaphoto
import fotkapix
import fotkarandom
import fotkatrain

PORT = int(os.environ.get("FOTKA_PORT", "8765"))
_lock = threading.Lock()
_model = None
_history = None


# ---------------------------------------------------------------------------
# Общее состояние
# ---------------------------------------------------------------------------

def ctx():
    global _model, _history
    if _model is None:
        ensure_dirs()
        _model = Model()
        _history = load_history()
        _model.sync_counters(_history)
    return _model, _history


def append_history(row):
    ensure_dirs()
    with open(HISTORY_PATH, "a", encoding="utf-8") as f:
        f.write(json.dumps(row, ensure_ascii=False) + "\n")


def gallery_dir():
    p = os.path.expanduser("~/storage/shared/Pictures/Fotka")
    try:
        if os.path.isdir(os.path.dirname(p)) and not os.path.isdir(p):
            os.makedirs(p, exist_ok=True)
        return p if os.path.isdir(p) else None
    except Exception:
        return None


def fmt_pct(v):
    return f"{round(v * 100)}%"


# ---------------------------------------------------------------------------
# Генерация
# ---------------------------------------------------------------------------

def generate(prompt, size=512, seed=None, mode="photo"):
    """Рисует картинку и кладёт строку в историю (rating=None — ждёт оценки)."""
    model, history = ctx()
    prompt = prompt.strip()
    if not prompt and mode != "random":
        raise ValueError("Пустой промпт")
    seed = seed if seed is not None else random.randrange(1 << 30)
    rng_a = random.Random(seed ^ 0x9E3779B9)
    rng_b = random.Random(seed ^ 0x85EBCA6B)
    thought_text = ""
    dt0 = time.time()
    if mode == "random":
        # полностью случайный мир: ни датасета, ни промптов — только seed
        buf, meta = fotkarandom.render_random(seed, size=size)
        theta = theta_dev = {}
        palette = "случайная"
        meta["engine"] = "random"
        meta.setdefault("concepts", ["random"])
        meta.setdefault("styles", ["random"])
        # выученный на фото профиль (тон/зерно) работает и здесь, но мягко:
        # случайный мир не должен превращаться в «лесной» кадр
        try:
            prof = fotkatrain.load_default()
            if prof is not None and prof.ready():
                buf = fotkatrain.apply(buf, size, size, prof, ["random"], strength=0.35)
                meta["learned"] = True
            else:
                meta["learned"] = False
        except Exception:
            meta["learned"] = False
        # мышление описывает мир теми словами, что знает
        try:
            meta["thought"] = fotkamind.describe_world(meta)
            thought_text = meta["thought"]
        except Exception:
            pass
        if not prompt:
            prompt = fotkamind.random_prompt(seed)
        x = featurize(prompt, meta.get("phi", {}))
        pred = model.predict(x) if model.n_ratings else 0.5
        gid = time.strftime("%Y%m%d-%H%M%S") + "-" + format(random.randrange(65536), "04x")
        fname = gid + ".png"
        path = os.path.join(IMAGES_DIR, fname)
        write_png(path, size, size, buf)
        gdir = gallery_dir()
        if gdir:
            try:
                shutil.copy2(path, os.path.join(gdir, fname))
            except Exception:
                pass
        row = dict(id=gid, prompt=prompt, seed=seed, size=size,
                   concepts=meta["concepts"], styles=meta.get("styles", []),
                   palette=palette, mode=mode, engine="random",
                   understood=thought_text, guessed=meta.get("guessed", []),
                   theta={}, theta_dev={}, phi={}, pred=round(pred, 4),
                   rating=None, image=fname, thought=thought_text,
                   secs=round(time.time() - dt0, 2))
        append_history(row)
        history.append(row)
        return row, pred

    concepts, styles, _others = parse_prompt(prompt)
    # ---- мышление: маленькая обученная сеть добавляет то, что не нашёл словарь
    mind = None
    try:
        mind = fotkamind.think(prompt, known_concepts=concepts)
        extra = []
        have = set(concepts)
        if mind["tod"] and not (have & {"night", "sunset", "dawn", "day"}):
            if mind["tod"] != "day":
                extra.append(mind["tod"])
        if mind["weather"] and not (have & {"snow", "rain", "fog"}):
            extra.append(mind["weather"])
        if mind["place"] and not (have & {"sea", "mountain", "forest", "desert", "city"}):
            mapping = {"coast": "sea", "mountain": "mountain", "forest": "forest",
                       "desert": "desert", "city": "city"}
            if mind["place"] in mapping:
                extra.append(mapping[mind["place"]])
        for c in extra:
            if c not in have:
                concepts.append(c)
        # настоящая модель (navec): слова, которых нет в наших словарях,
        # приносят конкретный концепт («пушистый друг» → cat, «маяк» → lighthouse)
        for c in mind.get("semantic_concepts", [])[:2]:
            if c in have:
                continue
            try:
                from fotkamodel import CONCEPTS as _C
                if c in _C and _C[c].get("layer") in ("subject", "mid"):
                    concepts.append(c)
                    have.add(c)
            except Exception:
                pass
    except Exception:
        mind = None
    theta, theta_dev = model.sample_theta_dev(rng_a, styles)
    palette = model.sample_palette(rng_b, concepts, styles)
    t0 = time.time()
    # подсказка движкам: если модель нашла концепт, которого нет в буквах промпта,
    # добавляем его в текст, который парсят рендереры (у пиксельного свой парсер)
    render_prompt = prompt
    if mind and mind.get("semantic_concepts"):
        extra_words = {"cat": "кот", "dog": "собака", "fox": "лиса", "wolf": "волк",
                       "horse": "лошадь", "bird": "птица", "fish": "рыба",
                       "butterfly": "бабочка", "dragon": "дракон", "person": "человек",
                       "tree": "дерево", "fir": "ёлка", "flower": "цветок",
                       "cactus": "кактус", "palm": "пальма", "house": "дом",
                       "castle": "замок", "lighthouse": "маяк", "ship": "корабль",
                       "car": "машина", "mountain": "гора", "sea": "море",
                       "lake": "озеро", "forest": "лес", "desert": "пустыня",
                       "city": "город", "moon": "луна", "fog": "туман",
                       "snow": "снег", "rain": "дождь", "guitar": "гитара",
                       "book": "книга", "clock": "часы", "heart": "сердце",
                       "crown": "корона", "sword": "меч", "skull": "череп",
                       "eye": "глаз", "fire": "огонь", "cloud": "облако"}
        add = [extra_words[c] for c in mind["semantic_concepts"][:2] if c in extra_words]
        if add:
            render_prompt = prompt + " " + " ".join(add)
    if mode == "pixels":
        # пиксельный движок сам выбирает палитру по смыслу промпта
        # (иначе «ночь» может получить неоновую палитру из обучения)
        buf, meta = fotkapix.render_pixels(render_prompt, seed, size=size,
                                           palette_name=None)
        palette = meta.get("palette", palette)
    elif mode == "photo":
        buf, meta = fotkaphoto.render_photo(prompt, seed, size=size,
                                            theta=theta, palette_name=palette,
                                            extra_concepts=concepts)
    else:
        buf, meta = render_image(render_prompt, seed, size=size, theta=theta,
                                 palette_name=palette)
    meta.setdefault("engine", "art")
    # выученный на настоящих фото профиль: свет, тон, зерно
    try:
        prof = fotkatrain.load_default()
        if prof is not None and mode in ("photo", "pixels"):
            buf = fotkatrain.apply(buf, size, size, prof, meta.get("concepts", []))
            meta["learned"] = True
        else:
            meta["learned"] = False
    except Exception:
        meta["learned"] = False
    gid = time.strftime("%Y%m%d-%H%M%S") + "-" + format(random.randrange(65536), "04x")
    fname = gid + ".png"
    path = os.path.join(IMAGES_DIR, fname)
    write_png(path, size, size, buf)
    gdir = gallery_dir()
    if gdir:
        try:
            shutil.copy2(path, os.path.join(gdir, fname))
        except Exception:
            pass
    x = featurize(prompt, meta["phi"])
    pred = model.predict(x) if model.n_ratings else 0.5
    row = dict(id=gid, prompt=prompt, seed=seed, size=size,
               concepts=meta["concepts"], styles=meta["styles"],
               palette=palette, mode=mode, engine=meta.get("engine", "art"),
               understood=meta.get("understood_short", ""),
               thought=(fotkamind.describe(mind) if mind else ""),
               guessed=meta.get("guessed", []),
               theta={k: round(v, 4) for k, v in theta.items()},
               theta_dev={k: round(v, 4) for k, v in theta_dev.items()},
               phi={k: round(v, 4) for k, v in meta["phi"].items()},
               pred=round(pred, 4), rating=None, image=fname,
               secs=round(time.time() - t0, 2))
    append_history(row)
    history.append(row)
    return row, pred


def rate(row, rating, model=None, history=None):
    model, history = ctx()
    if row.get("rating") is not None:
        return None, "Эта картинка уже оценена"
    stats = model.apply_rating(row, bool(rating), history)
    return stats, None


def find_row(gid):
    _, history = ctx()
    for r in reversed(history):
        if r.get("id") == gid:
            return r
    # разрешаем короткий префикс
    matches = [r for r in history if str(r.get("id", "")).startswith(gid)]
    return matches[-1] if matches else None


def model_accuracy(model, history):
    rated = [r for r in history if r.get("rating") is not None]
    if not rated:
        return None
    from fotkamodel import sigmoid, dot
    ok = 0
    for r in rated:
        x = featurize(r["prompt"], r.get("phi", {}))
        p = sigmoid(dot(model.w, x))
        if (p >= 0.5) == bool(r.get("rating")):
            ok += 1
    return ok / len(rated)


# ---------------------------------------------------------------------------
# Команды CLI
# ---------------------------------------------------------------------------

def say(text=""):
    print(text)


def cmd_gen(prompt, size=512, seed=None, ask_rate=True, show=True, mode="photo"):
    model, history = ctx()
    row, pred = generate(prompt, size=size, seed=seed, mode=mode)
    if show:
        say()
        say(f"  🖼  {os.path.join(IMAGES_DIR, row['image'])}")
        concepts = ", ".join(row["concepts"]) if row["concepts"] else "абстракция"
        say(f"  понял: {concepts} · палитра: {row['palette']}")
        if row.get("guessed"):
            say("  угадал по корню/звучанию: " + ", ".join(row["guessed"]))
        if model.n_ratings:
            say(f"  прогноз модели: понравится на {fmt_pct(pred)} "
                f"(обучена на {model.n_ratings} оценках)")
        else:
            say("  модель ещё не обучена — оцени картинку, и она начнёт учиться")
        if row.get("thought"):
            say(f"  🧠 думала так: {row['thought']}")
        eng = {"photo": "📷 фото", "pixels": "🧠 пиксели", "art": "🎨 арт",
               "random": "🎲 случайный мир"}.get(row.get("mode"), "🎨 арт")
        say(f"  {row['secs']} сек · seed {row['seed']} · {eng}")
    if ask_rate:
        ans = input("  Понравилась? [д/н, Enter — пропустить]: ").strip().lower()
        if ans in ("д", "да", "y", "yes", "1", "+"):
            st, err = rate(row, True)
            _after_rate(st, err)
        elif ans in ("н", "нет", "n", "no", "0", "-"):
            st, err = rate(row, False)
            _after_rate(st, err)
        else:
            say("  Оценка не записана. Позже можно: fotka.py rate <id> д|н")
    return row


def _after_rate(st, err):
    if err:
        say(f"  ⚠ {err}")
        return
    acc = fmt_pct(st["accuracy"]) if st["accuracy"] is not None else "—"
    say(f"  ✅ модель дообучилась: {st['n']} оценок ({st['n_pos']} «да»), "
        f"точность на истории {acc}")


def cmd_rate(gid, value):
    row = find_row(gid)
    if not row:
        say(f"  не нашёл картинку {gid}. Посмотри fotka.py history")
        return 1
    st, err = rate(row, value)
    if err:
        say(f"  ⚠ {err}")
        return 1
    say(f"  ✅ {row['prompt']!r} → {'да' if value else 'нет'}")
    _after_rate(st, None)
    return 0


def cmd_stats():
    model, history = ctx()
    rated = [r for r in history if r.get("rating") is not None]
    say()
    say("  📊 Модель Фотка")
    say(f"  оценок: {model.n_ratings} («да»: {model.n_pos}, "
        f"«нет»: {model.n_ratings - model.n_pos})")
    acc = model_accuracy(model, history)
    say(f"  точность на истории: {fmt_pct(acc) if acc is not None else '— (нет оценок)'}")
    th = model.theta
    say("  стиль θ: " + ", ".join(
        f"{k} {v:+.2f}" for k, v in th.items()))
    tops = top_words(model, history, k=6)
    if tops:
        say("  влияние слов: " + ", ".join(f"{c} {v:+.2f}" for c, v in tops))
    gp = sorted(model.global_pal.items(), key=lambda kv: -kv[1])[:4]
    say("  любимые палитры: " + ", ".join(f"{p} {w:.1f}" for p, w in gp))
    pend = sum(1 for r in history if r.get("rating") is None)
    if pend:
        say(f"  без оценки: {pend} (fotka.py rate <id> д|н)")
    say()


def cmd_train(epochs=300):
    model, history = ctx()
    rated = [r for r in history if r.get("rating") is not None]
    if not rated:
        say("  пока нечего дообучать: нет оценок. Сгенерируй и оцени картинки.")
        return
    say(f"  обучаю на {len(rated)} оценках ({epochs} эпох)…")
    res = full_retrain(model, history, epochs=epochs)
    say(f"  train: {fmt_pct(res['train_acc'])} · holdout: "
        f"{fmt_pct(res['test_acc']) if res.get('test_acc') is not None else '—'}")
    _after_rate(dict(n=model.n_ratings, n_pos=model.n_pos,
                     accuracy=res["train_acc"]), None)


DATASET_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "dataset")


def cmd_learn(epochs=6, data_dir=None, quiet=False):
    """Обучить модель на настоящих фотографиях из папок-концептов."""
    root = data_dir or DATASET_DIR
    if not os.path.isdir(root):
        say(f"  нет папки с фото: {root}")
        say("  разложи фото по папкам: dataset/кот/*.jpg, dataset/море/*.jpg")
        return 1
    say(f"  читаю фото из {root}…")
    ds = fotkatrain.Dataset().add_dir(root, size=64)
    if not ds.items:
        say("  в папках нет картинок (.jpg/.png/.webp)")
        return 1
    say(f"  фото: {len(ds.items)} в {len(ds.counts)} концептах"
        + (f", битых {ds.skipped}" if ds.skipped else ""))
    prof = fotkatrain.PhotoProfile()
    old = None
    if prof.load():
        old = prof.loss_curve[-1] if prof.loss_curve else None
    t0 = time.time()
    fotkatrain.train(ds, epochs=epochs, log=(None if quiet else say), profile=prof)
    prof.save()
    p = prof.params
    say(f"  ✅ обучено за {time.time() - t0:.1f} с")
    say(f"  потеря: {prof.loss_curve[-1]['train']:.4f} "
        f"(контроль {prof.loss_curve[-1]['val']:.4f})"
        + (f" · было {old['train']:.4f}" if old else ""))
    say(f"  коэффициенты: свет {p['strength_color']:.2f} · контраст "
        f"{p['strength_hist']:.2f} · деталь {p['detail']:.2f} · зерно {p['grain']:.3f}")
    say(f"  концепты с фото: {', '.join(sorted(prof.per_concept))}")
    say(f"  профиль: {prof.path}")
    return 0


def cmd_dataset(data_dir=None):
    """Что лежит в обучающем наборе и что выучено."""
    root = data_dir or DATASET_DIR
    say()
    if os.path.isdir(root):
        total = 0
        for c in sorted(os.listdir(root)):
            d = os.path.join(root, c)
            if not os.path.isdir(d):
                continue
            n = len([f for f in os.listdir(d)
                     if f.lower().endswith(fotkatrain.IMAGE_EXT)])
            total += n
            say(f"  {c:<12} {n:>3} фото")
        say(f"  всего: {total}")
    else:
        say(f"  нет папки с фото: {root}")
    prof = fotkatrain.PhotoProfile()
    if prof.load():
        say()
        for line in fotkatrain.summary(prof).splitlines():
            say("  " + line)
    else:
        say("  модель на фото ещё не обучалась: fotka learn")
    say()


def cmd_mind(prompt=None, epochs=10):
    """Показать, как модель думает; без промпта — обучить мышление."""
    if prompt:
        res = fotkamind.think(prompt)
        say()
        say(f"  🧠 «{prompt}»")
        say(f"  слова → основы: {', '.join(res['words'])}")
        if res.get("model"):
            sem_items = sorted((res.get("semantic") or {}).items(), key=lambda kv: -kv[1])
            said = [k.split(":", 1)[1] if ":" in k else k for k, v in sem_items[:3]]
            say("  настоящая модель navec: " + (", ".join(said) if said else "близких слов нет"))
        if res.get("topics"):
            say("  темы:     " + ", ".join(f"{k} {v:.0%}" for k, v in res["topics"].items()))
        if res.get("moods"):
            say("  настрой:  " + ", ".join(f"{k} {v:.0%}" for k, v in res["moods"].items()))
        plan = []
        if res.get("tod"):
            plan.append({"night": "ночь", "sunset": "закат", "dawn": "рассвет",
                         "day": "день"}[res["tod"]])
        if res.get("place"):
            plan.append({"coast": "берег", "mountain": "горы", "forest": "лес",
                         "desert": "пустыня", "city": "город"}[res["place"]])
        if res.get("weather"):
            plan.append({"snow": "снег", "rain": "дождь", "fog": "туман"}[res["weather"]])
        if plan:
            say("  план кадра: " + ", ".join(plan))
        if res.get("engine"):
            say("  движок:   " + res["engine"])
        say(f"  морфология: {'есть (pymorphy3)' if res.get('morphology') else 'простая'}"
            f" · сеть: {'обучена' if res.get('trained') else 'не обучена'}")
        return 0
    import fotkamindtrain
    say("  🧠 обучаю мышление: слова → темы, настроения, движок")
    rep = fotkamindtrain.train(epochs=epochs)
    say(f"  ✅ готово: {rep['n']} примеров, потеря {rep['loss']:.4f}")
    return 0


def cmd_model(download=False):
    """Показать настоящую модель (navec) или скачать её."""
    if download:
        try:
            p = fotkavec.download(log=lambda m, end="\n": print(m, end=end, flush=True))
        except Exception as e:
            say(f"  ⚠ {e}")
            say("  можно положить файл вручную: ~/.fotka/navec.tar")
            return 1
        say(f"  ✅ модель: {p}")
    inf = fotkavec.info()
    say()
    if not inf["ok"]:
        say("  ⚠ настоящей модели нет — работаем на хэш-векторах")
        say("  скачать: fotka model --download   (26 МБ, один раз)")
        return 1
    say(f"  🧠 модель: navec {inf['name']}")
    say(f"     слов: {inf['words']} · вектор: {inf['dim']} · файл: {inf['path']} "
        f"({inf['size'] / 1e6:.1f} МБ)")
    say("     обучена на 1 млрд слов русского · открытая (MIT)")
    try:
        import fotkamind as _md
        say("  живая проверка смысла (слова нет в наших словарях — модель его знает):")
        for w, ru in (("пушистый", "мягкий, шерсть"), ("хрустальный", "стекло, блеск"),
                      ("звёздный", "космос"), ("туманный", "погода")):
            sc = _md.semantic_scores([w])
            best = sorted(sc.items(), key=lambda kv: -kv[1])[:2]
            top = ", ".join(k.split(":")[-1] for k, _v in best) or "—"
            say(f"     «{w}» → {top}")
    except Exception as e:
        say(f"     (проверка смысла не удалась: {e})")
    return 0


def cmd_history(limit=12):
    _, history = ctx()
    rows = [r for r in history if r.get("rating") is not None][-limit:]
    pending = [r for r in history if r.get("rating") is None][-limit:]
    say()
    if rows:
        say("  последние оценки:")
        for r in rows:
            mark = "👍" if r["rating"] else "👎"
            say(f"   {mark} {r['id']}  {r['prompt']!r}")
    if pending:
        say("  ждут оценки:")
        for r in pending:
            say(f"   ⏳ {r['id']}  {r['prompt']!r}")
    if not rows and not pending:
        say("  история пуста")
    say()


# ---------------------------------------------------------------------------
# Веб-режим (интерфейс в браузере телефона)
# ---------------------------------------------------------------------------

HTML = r"""<!doctype html>
<html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>Фотка AI</title>
<style>
:root{--bg:#0b0d18;--card:#151a2e;--line:#242b4d;--acc:#7c5cff;--acc2:#00e0d0;--txt:#eef0ff}
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
body{margin:0;background:radial-gradient(1200px 600px at 80% -10%,#1d1640 0%,#0b0d18 55%);color:var(--txt);font-family:system-ui,-apple-system,"Segoe UI",sans-serif;min-height:100vh}
.wrap{max-width:560px;margin:0 auto;padding:18px 14px 40px}
h1{font-size:24px;margin:6px 0 2px}
h1 span{background:linear-gradient(90deg,var(--acc),var(--acc2));-webkit-background-clip:text;background-clip:text;color:transparent}
.sub{opacity:.6;font-size:13px;margin-bottom:14px}
.row{display:flex;gap:8px}
input[type=text]{flex:1;min-width:0;padding:15px 14px;border-radius:15px;border:1px solid var(--line);background:#10142a;color:var(--txt);font-size:16px;outline:none}
input[type=text]:focus{border-color:var(--acc)}
button{cursor:pointer;border:0;border-radius:15px;padding:15px 20px;font-size:16px;font-weight:700;color:#fff;background:linear-gradient(90deg,var(--acc),#5a8bff);transition:.15s}
button:active{transform:scale(.97)}
button:disabled{opacity:.45}
.card{background:var(--card);border:1px solid var(--line);border-radius:20px;padding:14px;margin-top:14px}
.pred{font-size:14px;opacity:.85;margin:2px 0 10px;min-height:18px}
#imgbox{display:flex;align-items:center;justify-content:center;min-height:100px}
#imgbox img{width:100%;border-radius:15px;display:block;box-shadow:0 8px 30px #0008}
.modes{display:flex;gap:8px;margin-top:10px}
.mode{flex:1;padding:11px 8px;font-size:14px;font-weight:600;border-radius:13px;
 background:#10142a;border:1px solid var(--line);color:#9aa3c7}
.mode.on{background:linear-gradient(90deg,var(--acc),#5a8bff);color:#fff;border-color:transparent}
.rate{display:flex;gap:10px;margin-top:12px}
.rate button{flex:1;font-size:17px}
.yes{background:linear-gradient(90deg,#00c853,#00e676);color:#05230f}
.no{background:linear-gradient(90deg,#ff3d5e,#ff7043)}
.stats{display:flex;gap:8px;flex-wrap:wrap;font-size:13px}
.chip{background:#10142a;border:1px solid var(--line);padding:7px 11px;border-radius:999px}
.ttl{font-size:13px;opacity:.7;margin-bottom:9px}
#hist{display:grid;grid-template-columns:repeat(4,1fr);gap:8px}
#hist img{width:100%;aspect-ratio:1;object-fit:cover;border-radius:11px;display:block}
#hist .ph{aspect-ratio:1;border-radius:11px;background:#10142a;border:1px dashed var(--line)}
.toast{position:fixed;left:50%;bottom:26px;transform:translateX(-50%);background:#1d2444;border:1px solid #384070;padding:13px 20px;border-radius:14px;font-size:14px;opacity:0;transition:.3s;pointer-events:none;max-width:90vw;text-align:center;z-index:9}
.toast.on{opacity:1}
.spin{width:30px;height:30px;border:3px solid var(--line);border-top-color:var(--acc2);border-radius:50%;animation:sp .8s linear infinite}
@keyframes sp{to{transform:rotate(360deg)}}
.hint{font-size:12px;opacity:.5;margin-top:10px}
</style></head><body><div class="wrap">
<h1>🎨 Фотка <span>AI</span></h1>
<div class="sub">Наша локальная модель · учится на твоих оценках «да/нет» · без API-ключей</div>
<div class="row">
 <input id="p" type="text" placeholder="Промпт: горы и озеро на закате…" autocomplete="off">
 <button id="go">✨</button>
</div>
<div class="modes">
 <button class="mode on" id="m-photo" data-mode="photo">📷 Фото</button>
 <button class="mode" id="m-pix" data-mode="pixels">🧠 Пиксели</button>
 <button class="mode" id="m-art" data-mode="art">🎨 Арт</button>
 <button class="mode" id="m-rnd" data-mode="random">🎲 Рандом</button>
</div>
<div class="card">
 <div class="pred" id="pred">Введи промпт и нажми ✨</div>
 <div id="imgbox"></div>
 <div class="rate" id="ratebox" hidden>
   <button class="yes" id="yes">👍 Да</button>
   <button class="no" id="no">👎 Нет</button>
 </div>
 <div class="hint" id="hint" hidden>Оценка сразу дообучает модель — прогноз и веса меняются</div>
</div>
<div class="card"><div class="stats" id="stats">загружаю…</div></div>
<div class="card"><div class="ttl">История</div><div id="hist"></div></div>
</div>
<div class="toast" id="toast"></div>
<script>
const $=id=>document.getElementById(id);let cur=null,busy=false,mode="photo";
async function j(u,b){const r=await fetch(u,b?{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(b)}:undefined);return r.json()}
function toast(m){const t=$("toast");t.textContent=m;t.classList.add("on");clearTimeout(t._h);t._h=setTimeout(()=>t.classList.remove("on"),3000)}
async function stats(){try{const s=await j("/api/stats");
 $("stats").innerHTML=`<span class="chip">📝 оценок: ${s.n}</span><span class="chip">👍 ${s.n_pos}</span><span class="chip">🎯 точность: ${s.acc}</span><span class="chip">🧠 ${s.top||"нет данных"}</span>`}catch(e){}}
async function hist(){try{const h=await j("/api/history");
 $("hist").innerHTML=(h.items&&h.items.length)?h.items.map(i=>`<img loading="lazy" src="${i.url}" title="${(i.prompt||"").replace(/"/g,"")}">`).join(""):'<div class="ph"></div><div class="ph"></div><div class="ph"></div><div class="ph"></div>'}catch(e){}}
async function go(){if(busy)return;let p=$("p").value.trim();
 if(!p && mode!=="random"){toast("Введи промпт");return}
 busy=true;$("go").disabled=true;$("imgbox").innerHTML='<div class="spin"></div>';
 $("pred").textContent = mode==="random" ? "Собираю мир, которого нет в наборе…"
   : mode==="photo" ? "Считаю свет и оптику…" : "Рисую нашей моделью…";
 $("ratebox").hidden=true;$("hint").hidden=true;
 try{const d=await j("/api/gen",{prompt:p,mode:mode});
  if(d.error){$("pred").textContent="⚠ "+d.error;return}
  cur=d.id;$("imgbox").innerHTML=`<img src="${d.url}">`;
  $("pred").textContent=d.pred_txt;
  $("ratebox").hidden=false;$("hint").hidden=false;
  stats();hist();
 }catch(e){$("pred").textContent="Ошибка: "+e}
 finally{busy=false;$("go").disabled=false}}
async function rate(v){if(!cur)return;const id=cur;cur=null;$("ratebox").hidden=true;
 const d=await j("/api/rate",{id,rating:v});
 if(d.ok)toast(`✅ ${d.msg}`);else toast("⚠ "+(d.error||"ошибка"));
 stats();hist()}
$("go").onclick=go;$("yes").onclick=()=>rate(1);$("no").onclick=()=>rate(0);
document.querySelectorAll(".mode").forEach(b=>b.onclick=()=>{
  mode=b.dataset.mode;
  document.querySelectorAll(".mode").forEach(x=>x.classList.toggle("on",x===b));
  $("p").placeholder = mode==="random" ? "🎲 можно оставить пустым — мир придёт сам…"
    : mode==="photo" ? "Промпт: горы и озеро на закате…"
    : mode==="pixels" ? "Промпт: рождественская ёлка ночью…" : "Промпт: кот в космосе…";
});
$("p").addEventListener("keydown",e=>{if(e.key==="Enter")go()});
stats();hist();
</script></body></html>"""


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def _send(self, code, body, ctype="application/json; charset=utf-8"):
        data = body if isinstance(body, bytes) else json.dumps(body, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        path = self.path.split("?")[0]
        if path in ("/", "/index.html"):
            self._send(200, HTML.encode("utf-8"), "text/html; charset=utf-8")
            return
        if path.startswith("/img/"):
            name = os.path.basename(path)
            fpath = os.path.join(IMAGES_DIR, name)
            if not name.endswith(".png") or not os.path.isfile(fpath):
                self._send(404, {"error": "not found"})
                return
            with open(fpath, "rb") as f:
                self._send(200, f.read(), "image/png")
            return
        if path == "/api/stats":
            model, history = ctx()
            acc = model_accuracy(model, history)
            tops = top_words(model, history, k=3)
            top = ", ".join(f"{c} {v:+.2f}" for c, v in tops) if tops else ""
            self._send(200, dict(n=model.n_ratings, n_pos=model.n_pos,
                                 acc=fmt_pct(acc) if acc is not None else "—",
                                 top=top))
            return
        if path == "/api/history":
            _, history = ctx()
            items = [r for r in history if r.get("rating") is not None][-12:]
            items = list(reversed(items))
            self._send(200, dict(items=[
                dict(url="/img/" + r.get("image", ""), prompt=r.get("prompt", ""),
                     rating=r.get("rating")) for r in items]))
            return
        self._send(404, {"error": "not found"})

    def do_POST(self):
        path = self.path.split("?")[0]
        try:
            ln = int(self.headers.get("Content-Length") or 0)
            payload = json.loads(self.rfile.read(ln) or b"{}")
        except Exception:
            self._send(400, {"error": "bad json"})
            return
        if path == "/api/gen":
            prompt = str(payload.get("prompt", ""))
            mv = str(payload.get("mode", "photo")).lower()
            if mv in ("random", "rand", "рандом", "случайный"):
                mode = "random"
            elif mv in ("pixels", "pix", "пиксели", "nn"):
                mode = "pixels"
            elif mv in ("photo", "фото"):
                mode = "photo"
            else:
                mode = "art"
            size = int(payload.get("size") or 512)
            if size not in (256, 384, 512, 640, 768):
                size = 512
            with _lock:
                try:
                    row, pred = generate(prompt, size=size, mode=mode)
                except Exception as e:
                    self._send(200, dict(error=str(e)))
                    return
            model, _ = ctx()
            if model.n_ratings:
                pred_txt = (f"Прогноз: понравится на {fmt_pct(pred)} · "
                            f"понял: {', '.join(row['concepts']) or 'абстракция'} · "
                            f"палитра {row['palette']}"
                            + ((" · угадал: " + ", ".join(row["guessed"]))
                               if row.get("guessed") else ""))
            else:
                pred_txt = (f"Модель ещё не обучена — оцени 👍/👎 · "
                            f"понял: {', '.join(row['concepts']) or 'абстракция'} · "
                            f"палитра {row['palette']}"
                            + ((" · угадал: " + ", ".join(row["guessed"]))
                               if row.get("guessed") else ""))
            if row.get("thought"):
                pred_txt = row["thought"] + " · " + pred_txt
            self._send(200, dict(id=row["id"], url="/img/" + row["image"],
                                 pred=row["pred"], pred_txt=pred_txt,
                                 concepts=row["concepts"], palette=row["palette"],
                                 thought=row.get("thought", "")))
            return
        if path == "/api/rate":
            gid = str(payload.get("id", ""))
            rating = bool(payload.get("rating"))
            with _lock:
                row = find_row(gid)
                if not row:
                    self._send(200, dict(ok=False, error="картинка не найдена"))
                    return
                st, err = rate(row, rating)
            if err:
                self._send(200, dict(ok=False, error=err))
                return
            acc = fmt_pct(st["accuracy"]) if st["accuracy"] is not None else "—"
            msg = (f"модель дообучилась: {st['n']} оценок "
                   f"({st['n_pos']} «да»), точность {acc}")
            self._send(200, dict(ok=True, msg=msg, n=st["n"], n_pos=st["n_pos"],
                                 acc=acc))
            return
        self._send(404, {"error": "not found"})


def lan_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("8.8.8.8", 80))
        return s.getsockname()[0]
    except Exception:
        return "127.0.0.1"
    finally:
        s.close()


def cmd_random(size=512, seed=None, n=1, ask_rate=True):
    """Полностью случайные миры, которых нет в датасете."""
    for i in range(n):
        row, pred = generate("", size=size, seed=seed, mode="random")
        say()
        say(f"  🎲 {os.path.join(IMAGES_DIR, row['image'])}")
        say(f"  🧠 {row['prompt']}")
        if row.get("thought"):
            say(f"  мир: {row['thought']}")
        say(f"  {row['secs']} сек · seed {row['seed']} · случайный мир")
        if ask_rate and n == 1:
            ans = input("  Понравилась? [д/н, Enter — пропустить]: ").strip().lower()
            if ans in ("д", "да", "y", "1"):
                st, err = rate(row, True); _after_rate(st, err)
            elif ans in ("н", "нет", "n", "0"):
                st, err = rate(row, False); _after_rate(st, err)
    return 0


def cmd_serve(port=PORT):
    ctx()
    server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    urls = [f"http://127.0.0.1:{port}"]
    ip = lan_ip()
    if not ip.startswith("127."):
        urls.append(f"http://{ip}:{port}")
    say()
    say("  🌐 Веб-режим Фотка AI запущен:")
    for u in urls:
        say(f"     {u}")
    say("  (на телефоне открой этот адрес в браузере; Ctrl+C — стоп)")
    say()
    opener = shutil.which("termux-open-url") or shutil.which("xdg-open")
    if opener:
        try:
            subprocess.Popen([opener, urls[0]],
                             stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        except Exception:
            pass
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        say("  остановлено")
    return 0


# ---------------------------------------------------------------------------
# Интерактивное меню
# ---------------------------------------------------------------------------

def interactive():
    say()
    say("  🎨 Фотка AI — локальная модель генерации и обучения")
    say("  данные:", DATA_DIR)
    while True:
        say()
        say("  1) сгенерировать картинку")
        say("  2) оценить прошлую")
        say("  3) статистика модели")
        say("  4) дообучить на всей истории")
        say("  5) веб-режим (интерфейс в браузере)")
        say("  6) история")
        say("  7) 🎲 случайный мир (ничего из датасета)")
        say("  8) 🧠 о чём думает модель (по промпту)")
        say("  9) 🧠 обучить мышление")
        say(" 10) 🧠 настоящая модель navec (что знает / скачать)")
        say("  0) выход")
        try:
            c = input("  → ").strip()
        except (EOFError, KeyboardInterrupt):
            say()
            return 0
        if c == "1":
            p = input("  промпт: ").strip()
            if p:
                try:
                    cmd_gen(p)
                except Exception as e:
                    say(f"  ⚠ {e}")
        elif c == "2":
            _, hist = ctx()
            pend = [r for r in hist if r.get("rating") is None]
            if not pend:
                say("  нет картинок без оценки")
                continue
            r = pend[-1]
            say(f"  {r['id']}  {r['prompt']!r}")
            ans = input("  понравилась? [д/н]: ").strip().lower()
            if ans in ("д", "да", "y", "1"):
                st, err = rate(r, True)
                _after_rate(st, err)
            elif ans in ("н", "нет", "n", "0"):
                st, err = rate(r, False)
                _after_rate(st, err)
        elif c == "3":
            cmd_stats()
        elif c == "4":
            try:
                cmd_train()
            except Exception as e:
                say(f"  ⚠ {e}")
        elif c == "5":
            cmd_serve()
        elif c == "6":
            cmd_history()
        elif c == "7":
            try:
                cmd_random(size=512, n=1)
            except Exception as e:
                say(f"  ⚠ {e}")
        elif c == "8":
            p = input("  промпт: ").strip()
            if p:
                cmd_mind(p)
        elif c == "9":
            try:
                cmd_mind(None, epochs=10)
            except Exception as e:
                say(f"  ⚠ {e}")
        elif c == "10":
            try:
                cmd_model(download=not fotkavec.available())
            except Exception as e:
                say(f"  ⚠ {e}")
        elif c in ("0", "q", "exit", "выход"):
            return 0


# ---------------------------------------------------------------------------
# Точка входа
# ---------------------------------------------------------------------------

USAGE = """Команды:
  fotka.py                      интерактивное меню
  fotka.py <промпт>             сгенерировать сразу (фото; --art для графики)
  fotka.py gen "промпт" [--size 512] [--seed 7] [--pixels|--photo|--art|--random] [--no-rate]
  fotka.py rate <id> д|н        оценить картинку
  fotka.py stats                что модель про тебя запомнила
  fotka.py train                дообучить стиль на твоих оценках
  fotka.py learn [--epochs 6]   обучить на настоящих фото из fotka/dataset
  fotka.py dataset              что в наборе и что уже выучено
  fotka.py random [--count 3]   полностью случайные миры (ничего из датасета)
  fotka.py mind "промпт"        как модель думает о промпте (темы/план/движок)
  fotka.py mind --epochs 10     обучить мышление (маленькая своя сеть)
  fotka.py model                настоящая модель navec: что она знает
  fotka.py model --download     скачать её (26 МБ, один раз)
  fotka.py history              последние картинки
  fotka.py serve [--port 8765]  веб-интерфейс в браузере
"""


def parse_after(cmd, args):
    opts = dict(size=512, seed=None, rate=True, port=PORT, mode="photo",
                epochs=6, data=None, n=1)
    rest = []
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--size" and i + 1 < len(args):
            opts["size"] = int(args[i + 1]); i += 2
        elif a.startswith("--size="):
            opts["size"] = int(a.split("=", 1)[1]); i += 1
        elif a == "--seed" and i + 1 < len(args):
            opts["seed"] = int(args[i + 1]); i += 2
        elif a.startswith("--seed="):
            opts["seed"] = int(a.split("=", 1)[1]); i += 1
        elif a == "--port" and i + 1 < len(args):
            opts["port"] = int(args[i + 1]); i += 2
        elif a.startswith("--port="):
            opts["port"] = int(a.split("=", 1)[1]); i += 1
        elif a == "--epochs" and i + 1 < len(args):
            opts["epochs"] = int(args[i + 1]); i += 2
        elif a.startswith("--epochs="):
            opts["epochs"] = int(a.split("=", 1)[1]); i += 1
        elif a in ("--count", "-n") and i + 1 < len(args):
            opts["n"] = max(1, min(20, int(args[i + 1]))); i += 2
        elif a.startswith("--count="):
            opts["n"] = max(1, min(20, int(a.split("=", 1)[1]))); i += 1
        elif a == "--data" and i + 1 < len(args):
            opts["data"] = args[i + 1]; i += 2
        elif a.startswith("--data="):
            opts["data"] = a.split("=", 1)[1]; i += 1
        elif a == "--no-rate":
            opts["rate"] = False; i += 1
        elif a == "--download":
            opts["download"] = True; i += 1
        elif a in ("--random", "--rand", "--рандом"):
            opts["mode"] = "random"; i += 1
        elif a in ("--photo", "--foto", "-p"):
            opts["mode"] = "photo"; i += 1
        elif a in ("--pixels", "--pix", "--nn"):
            opts["mode"] = "pixels"; i += 1
        elif a in ("--art",):
            opts["mode"] = "art"; i += 1
        elif a == "--mode" and i + 1 < len(args):
            v = args[i + 1].lower()
            opts["mode"] = "pixels" if v in ("pixels", "pix", "пиксели") else (
                "photo" if v in ("photo", "фото") else "art")
            i += 2
        elif a.startswith("--mode="):
            v = a.split("=", 1)[1].lower()
            opts["mode"] = "photo" if v in ("photo", "фото") else "art"
            i += 1
        elif a in ("-h", "--help"):
            print(USAGE); raise SystemExit(0)
        else:
            rest.append(a); i += 1
    return opts, rest


def main(argv):
    if not argv:
        return interactive()
    cmd = argv[0]
    if cmd in ("-h", "--help", "help"):
        print(USAGE)
        return 0
    opts, rest = parse_after(cmd, argv[1:])
    try:
        if cmd == "gen":
            if not rest:
                print("  укажи промпт: fotka.py gen \"кот в космосе\"")
                return 1
            cmd_gen(" ".join(rest), size=opts["size"], seed=opts["seed"],
                    ask_rate=opts["rate"], mode=opts["mode"])
            return 0
        if cmd == "rate":
            if len(rest) < 2:
                print("  пример: fotka.py rate 20261210-120000-ab12 д")
                return 1
            val = rest[1].lower() in ("д", "да", "y", "yes", "1", "+")
            return cmd_rate(rest[0], val)
        if cmd == "stats":
            cmd_stats(); return 0
        if cmd == "train":
            cmd_train(); return 0
        if cmd == "learn":
            cmd_learn(epochs=opts["epochs"], data_dir=opts["data"], quiet=False)
            return 0
        if cmd == "dataset":
            cmd_dataset(data_dir=opts["data"]); return 0
        if cmd == "history":
            cmd_history(); return 0
        if cmd == "random":
            return cmd_random(size=opts["size"], seed=opts["seed"], n=opts["n"],
                              ask_rate=opts["rate"])
        if cmd == "model":
            return cmd_model(download=opts.get("download", False))
        if cmd in ("mind", "think"):
            return cmd_mind(" ".join(rest) if rest else None, epochs=opts["epochs"])
        if cmd == "serve":
            return cmd_serve(port=opts["port"])
        # не команда — значит это промпт
        cmd_gen(" ".join(argv), size=opts["size"], seed=opts["seed"],
                ask_rate=opts["rate"], mode=opts["mode"])
        return 0
    except SystemExit:
        raise
    except KeyboardInterrupt:
        print()
        return 130
    except Exception as e:
        print(f"  ⚠ ошибка: {e}")
        return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
