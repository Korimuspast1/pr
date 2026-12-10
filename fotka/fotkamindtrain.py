#!/usr/bin/env python3
"""Обучение маленькой модели «мышления» (fotkamind).

Что происходит по шагам:
  1. берутся фразы-примеры (встроенные + настоящие промпты пользователя
     из истории генераций, если они есть);
  2. для каждой фразы самой моделью-учителем размечены темы, настроения и
     тип картинки (фото/пиксели/арт). Учитель — словари + морфология
     (см. fotkamind.py), поэтому разметка воспроизводима;
  3. обучается своя небольшая нейросеть: эмбеддинг слов → средний вектор →
     линейный слой + softmax; потеря кросс-энтропия; градиентный спуск
     (мини-батчи, Adam-подобный шаг). Видна потеря по эпохам;
  4. веса сохраняются в ~/.fotka/mind.npz (numpy). Работает без numpy
     (своя читалка), обучается быстрее с numpy, а без него — на чистом
     Python тем же кодом.

Запуск:
    python fotkamindtrain.py            # обучение и сохранение весов
    python fotkamindtrain.py --epochs 40
"""

import math
import os
import random
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import fotkamind as M


# ---------------------------------------------------------------------------
# Учебный материал: фразы на разные случаи жизни
# ---------------------------------------------------------------------------

PHRASES = [
    # животные
    "кот в космосе", "котик спит на подоконнике", "лисичка в зимнем лесу", "лисица в норе",
    "собака бежит по пляжу", "щенок в траве", "волк воет на луну", "медвежонок в лесу",
    "ёжик в тумане", "заяц на поляне", "олень в зимнем поле", "лошадь на рассвете",
    "тигр в джунглях", "лев в саванне", "панда ест бамбук", "сова в ночном лесу",
    "бабочка на цветке", "птица на ветке", "рыба в аквариуме", "кит в океане",
    "пингвин на льду", "черепаха на песке", "пчела на подсолнухе", "котёнок и клубок",
    "песок и море, собака", "кот в снегу", "кот на крыше ночью", "собака у костра",
    # растения и природа
    "цветы в поле днём", "роза в каплях росы", "ромашки на лугу", "тюльпаны весной",
    "осенний лес", "берёзовая роща", "ель в снегу", "дуб среди поля", "пальма на пляже",
    "кактус в пустыне", "гриб под листвой", "листопад в парке", "сирень у дома",
    # вода
    "море на закате", "волны на пляже", "озеро в горах утром", "река в лесу",
    "водопад в лесу", "маяк в шторм", "корабль в море", "лодка на озере ночью",
    "остров в океане", "дождь над городом", "шторм на море", "мост через реку",
    # горы и небо
    "горы и озеро на закате", "заснеженные вершины", "скалы у моря", "каньон в пустыне",
    "облака над полем", "рассвет над горами", "закат над озером", "луна ночью",
    "звёзды в горах", "млечный путь над степью", "радуга после дождя", "гроза в поле",
    "северное сияние", "солнце сквозь тучи", "планета в космосе", "космос и звёзды",
    # люди
    "портрет девушки", "лицо в тени", "силуэт человека на закате", "воин с мечом",
    "рыцарь в доспехах", "король на троне", "фея в лесу", "ангел в облаках",
    "ребёнок с котёнком", "бабушка у окна", "старик у моря", "девушка в снегу",
    "человек в городе ночью", "танцующая девушка", "портрет в тёплом свете",
    # город и техника
    "город ночью", "город в дождь", "улица с фонарями", "небоскрёбы на закате",
    "дом в поле", "избушка в лесу", "замок на горе", "маяк на скале",
    "старый мост в тумане", "поезд в горах", "машина на дороге", "мотоцикл в городе",
    "робот в мастерской", "космолёт в космосе", "ракета на старте", "механизм в дыму",
    "часы в мастерской", "книга на столе", "гитара у костра", "компьютер ночью",
    # магия и символы
    "дракон в небе", "дракон над замком", "единорог на радуге", "волшебник в башне",
    "призрак в старом доме", "меч в камне", "корона на песке", "сокровище в пещере",
    "сердце из света", "череп в пустыне", "сияющий кристалл", "портал в другую страну",
    "феникс в огне", "грифон в горах", "руны на камне", "амулет в руке",
    # абстракция и странное
    "абстракция в неоне", "странный сон", "хаос из линий", "спираль в пустоте",
    "непонятный шум", "видение в тумане", "сюрреализм с часами",
    # рандом-режим
    "светящийся кот в пустоте", "странный маяк на краю мира", "хрустальный дракон среди звёзд",
    "золотой цветок под водой", "ледяной замок в небе", "огненный кит на орбите",
    "полупрозрачный гриб в заброшенной комнате", "бесконечный мост за горизонтом",
    "мягкий робот среди тумана", "поющий кактус в пустыне ночью", "летящий остров на рассвете",
    "сонный призрак в стеклянном лесу", "дерзкий череп на дне океана",
    "хрустальная бабочка в снегопаде", "лёд и северное сияние, олень",
    # служебное / стили
    "фотореалистичный кадр гор", "пиксельный кот 8 бит", "арт с драконом, иллюстрация",
    "рисунок тушью, город", "живопись маслом, море", "яркий неон, улица ночью",
    "тёмный мрачный лес, туман", "тёплый уютный вечер, кот у камина",
]

PIXEL_HINTS = ("пиксел", "8 бит", "8бит", "ретро", "игр", "спрайт")
ART_HINTS = ("арт", "рисунок", "иллюстрац", "живопись", "маслом", "тушью", "график")
PHOTO_HINTS = ("фото", "реалистичн", "кадр", "снимок", "фотограф")


def label_phrase(phrase):
    """Разметка учителем: темы/настроения/движок (словари + морфология)."""
    from fotkanlu import tokenize
    words = [M.lemma(w) for w in tokenize(phrase)]
    content = [w for w in words if len(w) > 1]
    topics = M.lexicon_topics(content)
    topic_labels = sorted(M.TOPICS)
    topic_vec = [round(min(1.0, topics.get(t, 0.0) * 1.6), 3) for t in topic_labels]
    if not any(topic_vec):
        topic_vec = [0.0] * len(topic_labels)      # непонятная фраза — учим «ничего»
    moods = M.lexicon_moods(content)
    mood_vec = [round(min(1.0, moods.get(m, 0.0) * 1.6), 3) for m in M.MOODS]
    low = phrase.lower()
    if any(h in low for h in PIXEL_HINTS):
        eng = "pixels"
    elif any(h in low for h in ART_HINTS):
        eng = "art"
    else:
        eng = "photo"
    eng_vec = [1.0 if e == eng else 0.0 for e in M.ENGINES]
    return content, topic_vec, mood_vec, eng_vec


def _split_word(w, mod=5):
    """Стабильное деление слов на обучение/проверку (не зависит от запуска)."""
    return sum(w.encode("utf-8")) % mod == 0


def word_dataset():
    """Слово → целевые темы (по слову, а не по теме: «снег» живёт в 4 темах).

    Одно слово = один пример со всеми своими темами. Иначе сеть получает
    противоречивые метки и не учится ничему.
    """
    topic_labels = sorted(M.TOPICS)
    merged = {}
    for t, ws in M.TOPICS.items():
        for w in ws:
            st = M.stem(w)
            vec = merged.setdefault(st, [0.0] * len(topic_labels))
            vec[topic_labels.index(t)] = 1.0
    rows = []
    for st, vec in merged.items():
        # мягкие метки: второстепенные темы — 0.5, главная (первая) — 1.0
        rows.append(([st], vec, topic_labels[max(range(len(vec)), key=lambda i: vec[i])]))
    return rows


def mood_word_dataset():
    """Настроения: по слову — все его настроения (а не по одному на класс)."""
    merged = {}
    for m, ws in M.MOOD_WORDS.items():
        for w in ws:
            st = M.stem(w)
            vec = merged.setdefault(st, [0.0] * len(M.MOODS))
            vec[M.MOODS.index(m)] = 1.0
    return [([st], vec) for st, vec in merged.items()]


def build_dataset(extra_phrases=()):
    rows = []
    seen = set()
    for ph in list(PHRASES) + list(extra_phrases):
        ph = ph.strip()
        if not ph or ph in seen:
            continue
        seen.add(ph)
        rows.append(label_phrase(ph))
    return rows


def token_weights(rows):
    """Какие слова чаще встречаются в размеченных фразах (для эмбеддинга)."""
    counts = {}
    for content, _, _, _ in rows:
        for w in content:
            counts[w] = counts.get(w, 0) + 1
    return counts


AUG_SUFFIXES = ("ик", "ка", "ок", "ный", "ая", "ов", "истый", "онок", "ушка",
                "ень", "ость", "ение", "ами", "ого", "ей", "ую")


def forms_of(word, n_aug=5):
    """Слово + типичные окончания: сеть видит слово в разных формах."""
    out = [word]
    for suf in AUG_SUFFIXES[:n_aug]:
        out.append(word + suf)
    return out


def vec_of(content, dim, counts=None):
    """Вектор фразы: среднее векторов слов (символьные n-граммы)."""
    return M.embed_words(content, dim)


# ---------------------------------------------------------------------------
# Обучение: линейный softmax-слой поверх эмбеддинга (чистый Python / numpy)
# ---------------------------------------------------------------------------

def _softmax(xs):
    mx = max(xs)
    es = [math.exp(x - mx) for x in xs]
    s = sum(es) or 1.0
    return [e / s for e in es]


def _sigmoid(v):
    if v >= 0:
        z = math.exp(-v)
        return 1.0 / (1.0 + z)
    z = math.exp(v)
    return z / (1.0 + z)


def _train_head(X, Y, dim, n_out, epochs, lr, log, rng, name, Xv=None, Yv=None,
                l2=1e-4):
    """Adam по BCE с мягкими метками (тема может быть одна, а может — несколько).

    Y[i] — список весов по классам (0..1). Возвращает (W, b, loss).
    """
    W = [[rng.uniform(-0.01, 0.01) for _ in range(dim)] for _ in range(n_out)]
    b = [0.0] * n_out
    mW = [[0.0] * dim for _ in range(n_out)]
    vW = [[0.0] * dim for _ in range(n_out)]
    mb = [0.0] * n_out
    vb = [0.0] * n_out
    beta1, beta2, eps = 0.9, 0.999, 1e-8
    t = 0
    loss = 0.0
    idx = list(range(len(X)))
    best = None
    for ep in range(1, epochs + 1):
        rng.shuffle(idx)
        total = 0.0
        for i in idx:
            x = X[i]
            y = Y[i]
            t += 1
            for k in range(n_out):
                z = sum(wi * xi for wi, xi in zip(W[k], x)) + b[k]
                p = _sigmoid(z)
                yk = y[k]
                total += -(yk * math.log(max(1e-9, p)) + (1 - yk) * math.log(max(1e-9, 1 - p)))
                g = p - yk
                if abs(g) < 1e-6:
                    continue
                for d in range(dim):
                    gk = g * x[d]
                    mW[k][d] = beta1 * mW[k][d] + (1 - beta1) * gk
                    vW[k][d] = beta2 * vW[k][d] + (1 - beta2) * gk * gk
                    mh = mW[k][d] / (1 - beta1 ** t)
                    vh = vW[k][d] / (1 - beta2 ** t)
                    W[k][d] -= lr * (mh / (math.sqrt(vh) + eps) + l2 * W[k][d])
                mb[k] = beta1 * mb[k] + (1 - beta1) * g
                vb[k] = beta2 * vb[k] + (1 - beta2) * g * g
                b[k] -= lr * (mb[k] / (1 - beta1 ** t)) / (
                    math.sqrt(vb[k] / (1 - beta2 ** t)) + eps)
        loss = total / max(1, len(X) * n_out)
        if Xv:
            vl = _loss_of(W, b, Xv, Yv)
            if best is None or vl < best[0]:
                best = (vl, [row[:] for row in W], b[:])
        if log and (ep == 1 or ep == epochs or ep % max(1, epochs // 4) == 0):
            extra = f"  проверка {best[0]:.4f}" if Xv else ""
            log(f"  {name:<8} эпоха {ep:>3}/{epochs}  потеря {loss:.4f}{extra}")
    if best is not None:
        return best[1], best[2], best[0]
    return W, b, loss


def _loss_of(W, b, X, Y):
    if not X:
        return 0.0
    total = 0.0
    for x, y in zip(X, Y):
        for k in range(len(b)):
            p = _sigmoid(sum(wi * xi for wi, xi in zip(W[k], x)) + b[k])
            yk = y[k]
            total += -(yk * math.log(max(1e-9, p)) + (1 - yk) * math.log(max(1e-9, 1 - p)))
    return total / max(1, len(X) * len(b))


def save_npz(path, arrays):
    """Пишет .npz без numpy (zip + .npy float32)."""
    import struct
    import zipfile

    def npy(name, data):
        if data and isinstance(data[0], list):
            shape = (len(data), len(data[0]))
            flat = [x for row in data for x in row]
        elif data and isinstance(data[0], str):
            raw = "|".join(data).encode("utf-8")
            header = "{'descr': '<f4', 'fortran_order': False, 'shape': (%d,), }" % len(raw)
            return name + ".npy", raw, header
        else:
            shape = (len(data),)
            flat = list(data)
        header = "{'descr': '<f4', 'fortran_order': False, 'shape': %s, }" % (shape,)
        return name + ".npy", struct.pack("<" + "f" * len(flat), *flat), header

    os.makedirs(os.path.dirname(path), exist_ok=True)
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as z:
        for name, data in arrays.items():
            fname, body, header = npy(name, data)
            h = header.encode("latin1")
            pad = 64 - ((10 + len(h) + 1) % 64)
            h = h + b" " * pad + b"\n"
            z.writestr(fname, b"\x93NUMPY\x01\x00" + struct.pack("<H", len(h)) + h + body)


def train(epochs=10, dim=None, log=None, extra_phrases=(), seed=7):
    """Обучает «мышление» и сохраняет веса. Возвращает отчёт."""
    log = log or (lambda s: print(s, flush=True))
    rng = random.Random(seed)
    dim = dim or 64
    topic_labels = sorted(M.TOPICS)

    # --- данные: слова словаря (главный объём) + фразы ---
    words = word_dataset()
    mood_words = mood_word_dataset()
    phrases = build_dataset(extra_phrases)

    # проверка — на словах и фразах, которых нет в обучении
    w_tr = [(c, y) for c, y, _ in words if not _split_word(c[0])]
    w_va = [(c, y) for c, y, _ in words if _split_word(c[0])]
    m_tr = [r for r in mood_words if not _split_word(r[0][0])]
    m_va = [r for r in mood_words if _split_word(r[0][0])]
    p_tr = [r for r in phrases if not _split_word(r[0][0] if r[0] else "")]
    p_va = [r for r in phrases if _split_word(r[0][0] if r[0] else "")]

    def expand(rows, aug=0):
        """Строки (контент, цель) → (векторы, цели); aug добавляет словоформы."""
        X, Y = [], []
        for content, target in rows:
            variants = [content]
            if aug:
                w = content[0]
                variants = [[f] for f in forms_of(w, aug)]
            for v in variants:
                X.append(vec_of(v, dim))
                Y.append(target)
        return X, Y

    Xt, Yt = expand(w_tr, aug=3)
    Xtv, Ytv = expand(w_va)
    # фразы тоже идут в обучение тем (они важнее слов: там связи между словами)
    Xp = [vec_of(r[0], dim) for r in p_tr for _ in (0, 1)]   # фразы важнее — двойной вес
    Yp = [r[1] for r in p_tr for _ in (0, 1)]
    Xpv = [vec_of(r[0], dim) for r in p_va]
    Ypv = [r[1] for r in p_va]
    for x, y in zip(Xp, Yp):
        Xt.append(x); Yt.append(y)
    if Xpv:
        Xtv.extend(Xpv); Ytv.extend(Ypv)

    Xm, Ym = expand(m_tr, aug=3)
    Xmv, Ymv = expand(m_va)

    # движок: фразы + примеры на слова-подсказки
    Xe = [vec_of(r[0], dim) for r in p_tr]
    Ye = [r[3] for r in p_tr]
    Xev = [vec_of(r[0], dim) for r in p_va]
    Yev = [r[3] for r in p_va]
    for word, eng in (("пиксельный", "pixels"), ("пиксель", "pixels"), ("арт", "art"),
                      ("рисунок", "art"), ("фото", "photo"), ("кадр", "photo"),
                      ("реалистичный", "photo"), ("иллюстрация", "art")):
        vec = M.embed_words([M.stem(word)], dim)
        Xe.append(vec)
        Ye.append([1.0 if e == eng else 0.0 for e in M.ENGINES])

    log(f"  данных: слова {len(w_tr)}/{len(w_va)} · фразы {len(p_tr)}/{len(p_va)} "
        f"· вектор {dim}")
    Wt, bt, lt = _train_head(Xt, Yt, dim, len(topic_labels), epochs, 0.05, log, rng,
                             "темы", Xtv, Ytv)
    Wm, bm, lm = _train_head(Xm, Ym, dim, len(M.MOODS), epochs, 0.05, log, rng,
                             "настрой", Xmv, Ymv)
    We, be, le = _train_head(Xe, Ye, dim, len(M.ENGINES), epochs, 0.05, log, rng,
                             "движок", Xev, Yev)

    def acc(W, b, XX, Y):
        """Доля случаев, где главный класс угадан так же, как в разметке."""
        ok = 0
        for x, y in zip(XX, Y):
            if max(y) <= 0:
                continue
            p = [_sigmoid(sum(wi * xi for wi, xi in zip(W[k], x)) + b[k])
                 for k in range(len(b))]
            if max(range(len(p)), key=lambda k: p[k]) == max(range(len(y)), key=lambda k: y[k]):
                ok += 1
        return ok / max(1, len(Y))

    at, am, ae = acc(Wt, bt, Xt, Yt), acc(Wm, bm, Xm, Ym), acc(We, be, Xe, Ye)
    vt, vm, ve = acc(Wt, bt, Xtv, Ytv), acc(Wm, bm, Xmv, Ymv), acc(We, be, Xev, Yev)
    total_loss = (lt + lm + le) / 3.0
    path = M.mind_path()
    save_npz(path, dict(topics_W=Wt, topics_b=bt, moods_W=Wm, moods_b=bm,
                        eng_W=We, eng_b=be))
    # подписи и метрики — рядом, в обычном json
    import json
    meta_path = path[:-4] + ".json"
    n_all = len(w_tr) + len(w_va) + len(p_tr) + len(p_va)
    with open(meta_path, "w", encoding="utf-8") as f:
        json.dump(dict(topics_labels=topic_labels, moods_labels=M.MOODS,
                       eng_labels=M.ENGINES, loss=total_loss, n=n_all,
                       acc_topics=at, acc_moods=am, acc_engine=ae,
                       val_topics=vt, val_moods=vm, val_engine=ve,
                       n_train=len(Xt), n_val=len(Xtv), dim=dim,
                       epochs=epochs), f, ensure_ascii=False, indent=1)
    M._WEIGHTS = None
    M._WEIGHTS_MTIME = None
    log(f"  точность обучение:  темы {at:.0%} · настрой {am:.0%} · движок {ae:.0%}")
    log(f"  точность проверка:  темы {vt:.0%} · настрой {vm:.0%} · движок {ve:.0%}")
    log(f"  потеря {total_loss:.4f} · веса сохранены в {path}")
    return dict(n=n_all, n_train=len(Xt), n_val=len(Xtv), dim=dim,
                loss=total_loss, acc_topics=at, acc_moods=am, acc_engine=ae,
                val_topics=vt, val_moods=vm, val_engine=ve, path=path)


def main(argv):
    epochs = 30
    extra = []
    i = 0
    while i < len(argv):
        a = argv[i]
        if a in ("--epochs", "-e") and i + 1 < len(argv):
            epochs = int(argv[i + 1]); i += 2
        elif a.startswith("--epochs="):
            epochs = int(a.split("=", 1)[1]); i += 1
        elif a == "--phrase" and i + 1 < len(argv):
            extra.append(argv[i + 1]); i += 2
        else:
            i += 1
    # настоящие промпты пользователя тоже идут в обучение
    try:
        from fotkamodel import load_history
        hist = load_history()
        extra += [r.get("prompt", "") for r in hist[-300:]]
    except Exception:
        pass
    print("  🧠 обучаю мышление Фотки…")
    rep = train(epochs=epochs, extra_phrases=extra)
    return 0 if rep else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
