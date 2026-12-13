# Датасет EN+RU для обучения ИИ — 53 млн слов

Мультиязычный корпус английского и русского текста для обучения языковых моделей:
**53 116 123 слова**, 300 144 записи, 4 типа данных (prose / qa / dialog / instruct),
реальные источники + синтетическая часть. Формат — сжатый JSONL (по файлу на язык).

| Файл | Размер | Что внутри |
|---|---|---|
| `data/en.jsonl.gz` | 36,6 МБ | английский корпус: 28 687 588 слов, 191 356 записей |
| `data/ru.jsonl.gz` | 50,9 МБ | русский корпус: 24 428 535 слов, 108 788 записей |
| `data/stats.json` | — | полная статистика по источникам, типам, языкам |
| `data/sample_en.txt`, `data/sample_ru.txt` | — | живые примеры из корпуса |
| `tools/generate_dataset.py` | — | генератор синтетики (масштабируется до 1+ млрд слов) |
| `tools/build_dataset.py` | — | сборка корпуса из реальных источников + синтетики |

## Схема записи (JSONL, одна JSON-запись = одна строка)

```json
{
  "id": "en-squad-00000042",
  "lang": "en",                  // "en" | "ru"
  "type": "qa",                  // "prose" | "qa" | "dialog" | "instruct"
  "source": "squad",             // откуда данные (см. таблицу ниже)
  "license": "CC BY-SA 4.0",
  "text": "…",                   // готовый текст: можно обучать LM прямо на этом поле
  "question": "…", "answer": "…", "context": "…"
}
```

Дополнительные поля по типам:
* `prose` → `title` (и `author` для русской классики);
* `qa` → `question`, `answer`, `context`;
* `instruct` → `instruction`, `input`, `output`;
* `dialog` → `turns` (список реплик).

Поле `text` заполнено у всех записей — для предобучения просто конкатенируйте его.

## Источники и лицензии

| Источник | Язык | Тип | Слов | Лицензия |
|---|---|---|---|---|
| RusLit (Толстой, Достоевский, Чехов, Гоголь…) | ru | prose | 6 212 875 | Public domain (сборка CC0) |
| RuBQ 2.0 — абзацы Википедии | ru | prose | 3 000 673 | CC BY-SA 4.0 |
| RuBQ 2.0 — вопросы-ответы | ru | qa | 214 772 | CC BY-SA 4.0 |
| NLTK gutenberg (Остин, Шекспир, Милтон, Кэрролл…) | en | prose | 2 135 242 | Public domain |
| NLTK shakespeare | en | prose | 191 252 | Public domain |
| NLTK inaugural (речи президентов США) | en | prose | 140 987 | Public domain |
| SQuAD 2.0 (train+dev, отобрано 60k QA) | en | qa | 7 945 053 | CC BY-SA 4.0 |
| Stanford Alpaca (52k инструкций) | en | instruct | 3 274 953 | **CC BY-NC 4.0** (только некоммерчески!) |
| Synthetic (`tools/generate_dataset.py`) | en+ru | все | 30 000 316 | CC0-1.0 |

Реальных слов в корпусе — **23,1 млн**, синтетических — **30,0 млн** (у каждой записи
указан `source`, так что синтетику всегда можно отфильтровать: `rec["source"] != "synthetic"`).

Сознательно исключён корпус `nltk webtext` — у его файлов неясная лицензия
(включая транскрипты фильмов). Добавить можно одной строкой в `build_dataset.py`.

## Статистика

* Всего: 53 116 123 слов / 348 млн символов / 300 144 записей
* EN: 28 687 588 слов · RU: 24 428 535 слов
* По типам: prose — 39,5 млн слов · qa — 8,7 млн · instruct — 4,5 млн · dialog — 0,7 млн
* Уникальных токенов (прибл.): EN 302k, RU 851k
* Детали: `data/stats.json`

## Как использовать

```python
import gzip, json

# записи (для fine-tuning / фильтрации)
with gzip.open("data/ru.jsonl.gz", "rt", encoding="utf-8") as fh:
    for line in fh:
        rec = json.loads(line)
        if rec["type"] == "instruct" and rec["source"] == "synthetic":
            ...  # instruction / input / output

# плоский текст (для предобучения LM)
with gzip.open("data/en.jsonl.gz", "rt", encoding="utf-8") as fh, open("en.txt", "w") as out:
    for line in fh:
        out.write(json.loads(line)["text"] + "\n\n")
```

## Как получить 1 миллиард слов и больше

Генератор в `tools/generate_dataset.py` масштабируется линейно и работает на
чистой стандартной библиотеке Python (~4 млн слов/сек):

```bash
# 1 миллиард слов пополам EN/RU, JSONL со сжатием (~250–350 МБ .gz, ~6–7 ГБ без сжатия)
python3 dataset/tools/generate_dataset.py --words 1000000000 --lang both \
    --format jsonl --gz --out /big/data_1b --seed 42

# только русские диалоги и инструкции, плоский текст
python3 dataset/tools/generate_dataset.py --words 50000000 --lang ru \
    --types dialog,instruct --format txt --out /big/ru_extra
```

⚠️ Честно про масштаб:
1. **Такой файл не влезет в git** (лимит GitHub — 100 МБ на файл). Для гигабайтных
   версий используйте Git LFS, S3/Drive или разбивку на части (`split -b 90M`).
2. **Синтетика ≠ реальный текст.** Для серьёзного pretraining нужны настоящие
   корпуса: C4 / mC4, OSCAR, SlimPajama, The Pile, RuParaphraser, лента новостей и т.д.
   (скачиваются с HuggingFace). Синтетическая часть хороша для отладки пайплайнов,
   разогрева, аугментации и словарного запаса, но не заменяет живой язык.

## Пересборка с нуля

```bash
git clone --depth 1 https://github.com/d0rj/RusLit.git
git clone --depth 1 https://github.com/rajpurkar/SQuAD-explorer.git
git clone --depth 1 https://github.com/tatsu-lab/stanford_alpaca.git
git clone --depth 1 https://github.com/vladislavneon/RuBQ.git
# nltk: gutenberg.zip, shakespeare.zip, inaugural.zip из github.com/nltk/nltk_data
#        (packages/corpora/*.zip, ветка gh-pages), распаковать в nltk/<имя>/

python3 dataset/tools/build_dataset.py --corpora /path/to/corpora \
    --out-dir dataset/data --synthetic-en 15000000 --synthetic-ru 15000000
```

Параметры сборки: `--squad-max` (сколько QA из SQuAD), `--rubq-paragraphs-words`,
`--ruslit-max-words`, `--seed`. Сид делает синтетику воспроизводимой.

## Ограничения

* Синтетическая часть шаблонная (шаблоны со словарями в `generate_dataset.py`);
  помечена `source: "synthetic"`.
* Stanford Alpaca — некоммерческая лицензия CC BY-NC 4.0.
* Русская реальная часть — преимущественно классика XIX века (стилистически узко);
  пополнить можно через те же скрипты.
* Часть QA-записей SQuAD/RuBQ содержит повторяющиеся контексты (так устроен исходный формат).
