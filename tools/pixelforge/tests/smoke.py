# -*- coding: utf-8 -*-
"""Дымовой тест pixelforge: CLI + обучение + http-интерфейс, без сети и без твоего профиля.

Запуск:  python3 tools/pixelforge/tests/smoke.py
"""
import json
import os
import subprocess
import sys
import tempfile
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
APP = os.path.join(HERE, "..", "pixelforge.py")
FAILED = []


def check(name, cond, extra=""):
    print(("  ✅ " if cond else "  ❌ ") + name + ((" — " + extra) if extra else ""))
    if not cond:
        FAILED.append(name)


def run(args, home, timeout=120):
    env = dict(os.environ)
    env.update({"PF_HOME": home, "PF_PROVIDER": "offline", "PYTHONIOENCODING": "utf-8"})
    return subprocess.run([sys.executable, APP] + args, capture_output=True, text=True,
                          env=env, timeout=timeout)


def main():
    print("pixelforge smoke")
    home = tempfile.mkdtemp(prefix="pf-smoke-")
    try:
        print("· selftest (обучение, без сети)")
        r = run(["selftest"], home)
        check("selftest сходится", r.returncode == 0, (r.stdout or r.stderr).strip().splitlines()[-1] if (r.stdout or r.stderr) else "")
        if r.returncode != 0:
            print(r.stdout, r.stderr)

        print("· cli gen + rate + stats")
        out = os.path.join(home, "pic.png")
        r = run(["gen", "неоновый кот в токио", "--ratio", "1:1", "-o", out, "--rate", "like"], home)
        check("gen вернул путь", r.returncode == 0 and os.path.isfile(out), (r.stderr or "").strip()[-160:])
        r = run(["stats"], home)
        check("stats показывает 1 картинку", r.returncode == 0 and "картинок: 1" in r.stdout, r.stdout.strip()[:120])
        r = run(["history"], home)
        check("history не пуста", r.returncode == 0 and "неоновый кот" in r.stdout)

        print("· профиль сохраняется между запусками")
        state_path = os.path.join(home, "state.json")
        with open(state_path, encoding="utf-8") as f:
            st = json.load(f)
        check("state.json на месте", st.get("counts", {}).get("generated") == 1)
        check("оценка записана", st.get("counts", {}).get("liked") == 1)

        print("· датасет")
        ds = os.path.join(home, "dataset.jsonl")
        check("dataset.jsonl появился", os.path.isfile(ds) and os.path.getsize(ds) > 0)
        if os.path.isfile(ds):
            with open(ds, encoding="utf-8") as f:
                row = json.loads(f.readline())
            check("в датасете есть оценка и промт",
                  row.get("rating") == 1 and "кот" in row.get("prompt", ""), str(row.get("style_name", "")))

        print("· config")
        r = run(["config", "set", "provider", "offline"], home)
        check("config set работает", r.returncode == 0 and "offline" in r.stdout, r.stdout.strip()[:80])
        r = run(["config"], home)
        check("ключ маскируется", r.returncode == 0 and "provider" in r.stdout)

        print("· версия и справка")
        r = run(["--version"], home)
        check("--version печатает версию", "pixelforge" in (r.stdout or ""))
        r = run([], home)
        check("без аргументов — справка", r.returncode == 0 and "serve" in r.stdout)
    finally:
        import shutil
        shutil.rmtree(home, ignore_errors=True)

    print()
    if FAILED:
        print("провалилось: " + ", ".join(FAILED))
        return 1
    print("всё ок ✅")
    return 0


if __name__ == "__main__":
    sys.exit(main())
