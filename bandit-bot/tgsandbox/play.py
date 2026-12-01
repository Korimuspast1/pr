# -*- coding: utf-8 -*-
"""Интерактивная песочница: запускает бота и даёт «телефон» в терминале.

    python -m tgsandbox.play --bot bot.py

Команды в консоли (набирать в этот же терминал):
    /start                 — отправить боту текст (любой текст без «:»)
    :btn premium:buy:money — нажать inline-кнопку с callback_data
    :stars                 — сколько у тебя звёзд
    :topup 500             — пополнить звёзды (аналог покупки в тест-среде)
    :inv                   — список выставленных счетов
    :pay [payload]         — оплатить счёт (pre_checkout → successful_payment)
    :payfail               — попробовать оплатить, но бот отменит на pre_checkout
    :tx                    — история звёздных транзакций
    :log                   — журнал песочницы
    :quit                  — выход
"""

from __future__ import annotations

import argparse
import os
import runpy
import sys
import threading
import time
import warnings

warnings.filterwarnings("ignore", message=".*apihelper.API_URL.*")

HERE = os.path.dirname(os.path.abspath(__file__))
BOT_DIR = os.path.dirname(HERE)
sys.path.insert(0, BOT_DIR)

from .server import Sandbox, serve  # noqa: E402
from .client import SandboxClient  # noqa: E402


def _patch_telegram_url(port: int) -> None:
    import telebot.apihelper as apihelper
    apihelper.API_URL = f"http://127.0.0.1:{port}/bot{{0}}/{{1}}"
    apihelper.FILE_URL = f"http://127.0.0.1:{port}/file/bot{{0}}/{{1}}"
    apihelper.CONNECT_TIMEOUT = 3
    apihelper.READ_TIMEOUT = 3


def _run_bot(bot_path: str, port: int) -> None:
    """Запускает бота в фоне: подменяет polling на песочницу."""
    _patch_telegram_url(port)
    bot_path = os.path.abspath(bot_path)
    bot_dir = os.path.dirname(bot_path)
    if bot_dir not in sys.path:
        sys.path.insert(0, bot_dir)
    os.chdir(bot_dir)

    import telebot

    orig_polling = telebot.TeleBot.infinity_polling

    def sandbox_polling(self, *a, **kw):
        kw["timeout"] = 5
        kw["long_polling_timeout"] = 5
        kw["interval"] = 0.3
        kw["skip_pending"] = False
        kw["restart_on_change"] = False
        return orig_polling(self, *a, **kw)

    telebot.TeleBot.infinity_polling = sandbox_polling  # type: ignore[method-assign]
    os.environ.setdefault("SANDBOX", "1")
    runpy.run_path(bot_path, run_name="__main__")


def main() -> None:
    ap = argparse.ArgumentParser(description="Интерактивная Telegram-песочница")
    ap.add_argument("--bot", required=True, help="путь к bot.py")
    ap.add_argument("--port", type=int, default=8099)
    ap.add_argument("--token", default="1:sandbox-token",
                    help="фиктивный токен бота (реальный не нужен)")
    ap.add_argument("--user", type=int, default=7770001)
    ap.add_argument("--stars", type=int, default=500)
    args = ap.parse_args()

    # бот читает токен из env — подсовываем фиктивный
    os.environ.setdefault("BANDIT_TOKEN", args.token)
    os.environ.setdefault("YTDL_BOT_TOKEN", args.token)

    sb = Sandbox(start_stars=args.stars)
    httpd = serve(args.port, sandbox=sb, quiet=True)
    print(f"🧪 песочница: http://127.0.0.1:{args.port}  (звёзд на старте: {args.stars})")

    t = threading.Thread(target=_run_bot, args=(args.bot, args.port), daemon=True)
    t.start()
    time.sleep(2.0)  # ждём, пока бот прочитает getMe и начнёт polling

    cli = SandboxClient(port=args.port, user_id=args.user)
    print(f"👤 ты — user_id={args.user}, баланс {cli.stars()} ⭐")
    print("набери /help-подсказку: команды из шапки play.py. выход — :quit\n")

    while True:
        try:
            line = input("> ").strip()
        except (EOFError, KeyboardInterrupt):
            print()
            break
        if not line:
            continue
        if line in (":quit", ":q", "quit", "exit"):
            break

        try:
            if line.startswith(":topup"):
                parts = line.split()
                amount = int(parts[1]) if len(parts) > 1 else 100
                print(f"💰 баланс: {cli.topup(amount)} ⭐")
            elif line == ":stars":
                print(f"💰 {cli.stars()} ⭐")
            elif line == ":inv":
                invs = cli.invoices()
                if not invs:
                    print("счетов нет — сначала пусть бот выставит инвойс")
                for i in invs:
                    print(f"  {i['payload']}: {i['amount']} {i['currency']} "
                          f"paid={i['paid']} — {i['title']}")
            elif line.startswith(":pay"):
                parts = line.split(maxsplit=1)
                payload = parts[1] if len(parts) > 1 and not parts[1].startswith("fail") else None
                fail = line.startswith(":payfail")
                res = cli.pay(payload, provider_ok=not fail)
                print(("✅ " if res.get("ok") else "❌ ") +
                      str(res.get("description") or res.get("result")))
            elif line == ":tx":
                for tx in cli.transactions():
                    print(f"  {tx['amount']:+d} ⭐  {tx['id']}")
            elif line == ":log":
                for row in sb.log[-40:]:
                    print("  " + row)
            elif line.startswith(":btn"):
                data = line[len(":btn"):].strip()
                cli.click(data)
                print(f"👆 нажал {data}")
            else:
                cli.send(line)
            time.sleep(0.6)  # даём боту ответить
            for text in sb.take_outbox(args.user):
                print(f"🤖 {text}")
        except Exception as exc:  # noqa: BLE001
            print(f"ошибка песочницы: {exc}")

    httpd.shutdown()
    print("песочница остановлена")


if __name__ == "__main__":
    main()
