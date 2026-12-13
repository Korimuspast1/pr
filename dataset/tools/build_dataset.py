#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
build_dataset.py — сборка финального корпуса из реальных источников + синтетики.

Реальные источники (скачиваются заранее, см. dataset/README.md):
  * RusLit            — русская классика (public domain, сборка CC0)
  * NLTK gutenberg    — английская классика (public domain)
  * NLTK shakespeare  — пьесы Шекспира (public domain)
  * NLTK inaugural    — инаугурационные речи президентов США (public domain)
  * SQuAD 2.0         — вопрос-ответ по Википедии (CC BY-SA 4.0)
  * Stanford Alpaca   — инструкции-ответы (CC BY-NC 4.0)
  * RuBQ 2.0          — русские вопрос-ответ + абзацы Википедии (CC BY-SA 4.0)
Плюс синтетика из generate_dataset.py (CC0-1.0).

Пример:
  python3 build_dataset.py --corpora /tmp/corpora --out-dir dataset/data \
      --synthetic-en 15000000 --synthetic-ru 15000000
"""

import argparse
import ast
import gzip
import json
import random
import re
import sys
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import generate_dataset as gd  # noqa: E402

WORD_SPLIT = re.compile(r"\S+")


def wcount(text):
    return len(WORD_SPLIT.findall(text))


def chunk_words(text, target=1500):
    """Режет текст на куски по ~target слов на границах абзацев."""
    paras = [p.strip() for p in re.split(r"\n\s*\n", text) if p.strip()]
    chunks, cur, curw = [], [], 0
    for p in paras:
        w = len(p.split())
        if cur and curw + w > target:
            chunks.append("\n\n".join(cur))
            cur, curw = [], 0
        cur.append(p)
        curw += w
    if cur:
        chunks.append("\n\n".join(cur))
    return chunks


class CorpusWriter:
    """Пишет <lang>.jsonl.gz и собирает статистику."""

    FIELDS = ("title", "author", "question", "answer", "context", "turns",
              "instruction", "input", "output")

    def __init__(self, out_dir, langs):
        self.out_dir = Path(out_dir)
        self.out_dir.mkdir(parents=True, exist_ok=True)
        self.fhs = {l: gzip.open(self.out_dir / f"{l}.jsonl.gz", "wt", encoding="utf-8")
                    for l in langs}
        self.seq = {}
        self.stats = {}          # (lang, source, type) -> [records, words, chars]
        self.uniq = {l: set() for l in langs}
        self._uniq_budget = 40_000_000  # ограничение памяти на учёт уникальных слов

    def emit(self, lang, rtype, source, license_, text, **fields):
        key = (lang, source, rtype)
        st = self.stats.setdefault(key, [0, 0, 0])
        st[0] += 1
        st[1] += wcount(text)
        st[2] += len(text)
        n = self.seq.get(key, 0)
        self.seq[key] = n + 1
        rec = {"id": f"{lang}-{source}-{n:08d}", "lang": lang, "type": rtype,
               "source": source, "license": license_, "text": text}
        for f in self.FIELDS:
            if f in fields:
                rec[f] = fields[f]
        self.fhs[lang].write(json.dumps(rec, ensure_ascii=False) + "\n")
        if self._uniq_budget > 0:
            for tok in WORD_SPLIT.findall(text.lower()):
                self.uniq[lang].add(hash(tok))
                self._uniq_budget -= 1
                if self._uniq_budget <= 0:
                    break

    def close(self):
        for fh in self.fhs.values():
            fh.close()


# --------------------------------------------------------------------------
#  Реальные источники
# --------------------------------------------------------------------------

def build_ruslit(writer, root, max_words=0):
    total = 0
    for sub in ("prose", "poems", "publicism"):
        d = root / sub
        if not d.is_dir():
            continue
        for author_dir in sorted(p for p in d.iterdir() if p.is_dir()):
            for f in sorted(author_dir.glob("*.txt")):
                raw = f.read_text(encoding="utf-8-sig", errors="ignore")
                lines = raw.splitlines()
                idx = [i for i, l in enumerate(lines[:10]) if l.strip()]
                if len(idx) < 2:
                    continue
                author = lines[idx[0]].strip()
                title = lines[idx[1]].strip()
                body = "\n".join(lines[idx[1] + 1:])
                for ch in chunk_words(body, 1500):
                    writer.emit("ru", "prose", "ruslit",
                                "Public domain (compilation CC0)",
                                ch, title=f"{author} — {title}", author=author)
                    total += wcount(ch)
                    if max_words and total >= max_words:
                        return total
    return total


def build_nltk(writer, root, source, license_, ext="txt", strip_tags=False,
               max_words=0):
    total = 0
    for f in sorted(root.rglob(f"*.{ext}")):
        raw = f.read_text(encoding="utf-8-sig", errors="ignore")
        if strip_tags:
            raw = re.sub(r"<[^>]+>", " ", raw)
            raw = re.sub(r"[ \t]+", " ", raw)
        for ch in chunk_words(raw, 1500):
            writer.emit("en", "prose", source, license_, ch, title=f.stem)
            total += wcount(ch)
            if max_words and total >= max_words:
                return total
    return total


def build_squad(writer, root, max_qa=60_000):
    n = 0
    for fname in ("train-v2.0.json", "dev-v2.0.json"):
        data = json.loads((root / "dataset" / fname).read_text(encoding="utf-8"))
        for art in data["data"]:
            for para in art["paragraphs"]:
                ctx = para["context"]
                for qa in para["qas"]:
                    if qa.get("is_impossible") or not qa.get("answers"):
                        continue
                    q = qa["question"].strip()
                    a = qa["answers"][0]["text"].strip()
                    text = f"{ctx}\n\nQ: {q}\nA: {a}"
                    writer.emit("en", "qa", "squad", "CC BY-SA 4.0", text,
                                question=q, answer=a, context=ctx)
                    n += 1
                    if n >= max_qa:
                        return n
    return n


def build_alpaca(writer, path):
    data = json.loads(path.read_text(encoding="utf-8"))
    for r in data:
        instr = r["instruction"].strip()
        inp = (r.get("input") or "").strip()
        out = r["output"].strip()
        if inp:
            text = f"### Instruction:\n{instr}\n\n### Input:\n{inp}\n\n### Response:\n{out}"
        else:
            text = f"### Instruction:\n{instr}\n\n### Response:\n{out}"
        writer.emit("en", "instruct", "alpaca", "CC BY-NC 4.0 (Stanford Alpaca)",
                    text, instruction=instr, input=inp, output=out)
    return len(data)


def _parse_uids(val):
    if isinstance(val, dict):
        return val
    if isinstance(val, str):
        try:
            return ast.literal_eval(val)
        except (ValueError, SyntaxError):
            return {}
    return {}


def build_rubq(writer, root, paragraphs_max_words=3_000_000):
    base = root / "RuBQ_2.0"
    paras = json.loads((base / "RuBQ_2.0_paragraphs.json").read_text(encoding="utf-8"))
    by_uid = {p["uid"]: p["text"] for p in paras}

    n_qa = 0
    for fname in ("RuBQ_2.0_dev.json", "RuBQ_2.0_test.json"):
        for r in json.loads((base / fname).read_text(encoding="utf-8")):
            q = (r.get("question_text") or "").strip()
            a = (r.get("answer_text") or "").strip()
            if not q or not a:
                continue
            uids = _parse_uids(r.get("paragraphs_uids"))
            ids = uids.get("with_answer") or uids.get("all_related") or []
            ctx = by_uid.get(ids[0], "") if ids else ""
            if isinstance(ctx, list):
                ctx = ctx[0] if ctx else ""
            text = (f"Контекст: {ctx}\n\nВопрос: {q}\nОтвет: {a}" if ctx
                    else f"Вопрос: {q}\nОтвет: {a}")
            writer.emit("ru", "qa", "rubq", "CC BY-SA 4.0", text,
                        question=q, answer=a, context=ctx)
            n_qa += 1

    total, buf, bufw = 0, [], 0
    for p in paras:
        t = (p.get("text") or "").strip()
        if not t:
            continue
        buf.append(t)
        bufw += len(t.split())
        if bufw >= 1200:
            chunk = "\n\n".join(buf)
            writer.emit("ru", "prose", "rubq_wiki",
                        "CC BY-SA 4.0 (Wikipedia excerpts)", chunk,
                        title="Википедия")
            total += wcount(chunk)
            buf, bufw = [], 0
            if paragraphs_max_words and total >= paragraphs_max_words:
                break
    return n_qa, total


def build_synthetic(writer, lang, words, seed):
    rng = random.Random(seed)
    n = 0
    for rec, _done in gd.iter_words(words, lang, ["prose", "qa", "dialog", "instruct"], rng):
        writer.emit(lang, rec["type"], "synthetic", "CC0-1.0", rec["text"],
                    **{k: v for k, v in rec.items() if k in CorpusWriter.FIELDS})
        n += 1
    return n


# --------------------------------------------------------------------------
#  Итоги
# --------------------------------------------------------------------------

def write_samples(out_dir, langs):
    for lang in langs:
        parts, size = [], 0
        with gzip.open(Path(out_dir) / f"{lang}.jsonl.gz", "rt", encoding="utf-8") as fh:
            for line in fh:
                rec = json.loads(line)
                parts.append(rec["text"])
                size += len(rec["text"])
                if size > 15_000:
                    break
        (Path(out_dir) / f"sample_{lang}.txt").write_text(
            "\n\n--------------------\n\n".join(parts), encoding="utf-8")


def write_stats(out_dir, writer, counts):
    by_lang, by_source, by_type = {}, {}, {}
    for (lang, source, rtype), (recs, words, chars) in sorted(writer.stats.items()):
        for bucket, key in ((by_lang, lang), (by_source, source), (by_type, rtype)):
            acc = bucket.setdefault(key, {"records": 0, "words": 0, "chars": 0})
            acc["records"] += recs
            acc["words"] += words
            acc["chars"] += chars
    total_words = sum(v["words"] for v in by_lang.values())
    total_recs = sum(v["records"] for v in by_lang.values())
    out = {
        "generated_at": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "total": {"records": total_recs, "words": total_words,
                  "chars": sum(v["chars"] for v in by_lang.values())},
        "by_lang": by_lang,
        "by_source": by_source,
        "by_type": by_type,
        "unique_tokens_approx": {l: len(s) for l, s in writer.uniq.items()},
        "build_counts": counts,
        "files": {},
    }
    for f in sorted(Path(out_dir).glob("*")):
        out["files"][f.name] = f.stat().st_size
    (Path(out_dir) / "stats.json").write_text(
        json.dumps(out, ensure_ascii=False, indent=2), encoding="utf-8")
    return out


def main():
    ap = argparse.ArgumentParser(description="Build the final EN+RU corpus")
    ap.add_argument("--corpora", default="/tmp/corpora")
    ap.add_argument("--out-dir", default="dataset/data")
    ap.add_argument("--synthetic-en", type=int, default=15_000_000)
    ap.add_argument("--synthetic-ru", type=int, default=15_000_000)
    ap.add_argument("--squad-max", type=int, default=60_000)
    ap.add_argument("--rubq-paragraphs-words", type=int, default=3_000_000)
    ap.add_argument("--ruslit-max-words", type=int, default=0, help="0 = без ограничения")
    ap.add_argument("--seed", type=int, default=42)
    ap.add_argument("--skip-synthetic", action="store_true")
    args = ap.parse_args()

    c = Path(args.corpora)
    writer = CorpusWriter(args.out_dir, ["en", "ru"])
    counts = {}

    def step(name, fn, *a, **kw):
        t0 = datetime.now()
        res = fn(*a, **kw)
        counts[name] = res if not isinstance(res, tuple) else list(res)
        dt = (datetime.now() - t0).total_seconds()
        print(f"[ok] {name}: {counts[name]} ({dt:.1f} c)")

    step("ruslit_records_words", build_ruslit, writer,
         c / "RusLit", args.ruslit_max_words)
    step("nltk_gutenberg_words", build_nltk, writer,
         c / "nltk" / "gutenberg", "gutenberg", "Public domain")
    step("nltk_shakespeare_words", build_nltk, writer,
         c / "nltk" / "shakespeare" / "shakespeare", "shakespeare",
         "Public domain", ext="xml", strip_tags=True)
    # nltk webtext сознательно исключён: у исходных файлов неясная лицензия
    step("nltk_inaugural_words", build_nltk, writer,
         c / "nltk" / "inaugural", "inaugural", "Public domain")
    step("squad_qa", build_squad, writer,
         c / "SQuAD-explorer", args.squad_max)
    step("alpaca_records", build_alpaca, writer,
         c / "stanford_alpaca" / "alpaca_data.json")
    step("rubq_qa_paragraph_words", build_rubq, writer,
         c / "RuBQ", args.rubq_paragraphs_words)

    if not args.skip_synthetic:
        step("synthetic_en_records", build_synthetic, writer,
             "en", args.synthetic_en, args.seed + 1)
        step("synthetic_ru_records", build_synthetic, writer,
             "ru", args.synthetic_ru, args.seed + 2)

    writer.close()
    write_samples(args.out_dir, ["en", "ru"])
    stats = write_stats(args.out_dir, writer, counts)

    print()
    print("=== ИТОГ ===")
    print(f"Записей: {stats['total']['records']:,}")
    print(f"Слов:    {stats['total']['words']:,}")
    for lang, v in stats["by_lang"].items():
        print(f"  {lang}: {v['words']:,} слов, {v['records']:,} записей")
    print(f"Уникальных токенов (прибл.): {stats['unique_tokens_approx']}")
    for name, size in stats["files"].items():
        if name.endswith(".gz"):
            print(f"  {name}: {size / 1e6:.1f} МБ")


if __name__ == "__main__":
    main()
