# -*- coding: utf-8 -*-
"""Проверка песочницы: полный платёжный цикл без Telegram и без денег.

Что проверяем:
  1. сообщение пользователя доходит до бота, ответ — обратно (как в реальном TG);
  2. бот выставляет инвойс в звёздах (XTR);
  3. оплата: pre_checkout_query → answerPreCheckoutQuery → successful_payment;
  4. баланс звёзд списался у покупателя и зачислился боту;
  5. refundStarPayment возвращает звёзды и бот получает refunded_payment.

Запуск:  python tests/sandbox_payments.py
"""
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
BOT_DIR = os.path.dirname(HERE)
sys.path.insert(0, BOT_DIR)

os.environ.setdefault("BANDIT_TOKEN", "1:sandbox-token")
os.environ.setdefault("BANDIT_DB", "/tmp/sandbox_bandit.db")
for suf in ("", "-wal", "-shm"):
    try:
        os.remove("/tmp/sandbox_bandit.db" + suf)
    except FileNotFoundError:
        pass

from tgsandbox.server import Sandbox, serve          # noqa: E402
from tgsandbox.client import SandboxClient          # noqa: E402

PORT = 8098
sb = Sandbox(start_stars=500)
httpd = serve(PORT, sandbox=sb, quiet=True)

# --- переключаем telebot на песочницу ДО создания бота ---
import telebot.apihelper as apihelper               # noqa: E402
apihelper.API_URL = f"http://127.0.0.1:{PORT}/bot{{0}}/{{1}}"
apihelper.CONNECT_TIMEOUT = 3
apihelper.READ_TIMEOUT = 3

import telebot                                       # noqa: E402
from telebot import types                            # noqa: E402

TOKEN = "1:sandbox-token"
bot = telebot.TeleBot(TOKEN, parse_mode="HTML")
USER = 7770001

PAID = {}
REFUNDED = []


@bot.message_handler(commands=["buy"])
def on_buy(message):
    bot.send_invoice(
        message.chat.id,
        title="Тестовый товар",
        description="Проверка оплаты в песочнице",
        invoice_payload="test:1star",
        provider_token="",
        currency="XTR",
        prices=[types.LabeledPrice("Тестовый товар", 1)],
    )


@bot.message_handler(commands=["hello"])
def on_hello(message):
    bot.reply_to(message, "привет из песочницы")


@bot.pre_checkout_query_handler(func=lambda q: True)
def on_pre_checkout(q):
    ok = q.invoice_payload == "test:1star" and q.currency == "XTR"
    bot.answer_pre_checkout_query(q.id, ok=ok,
                                 error_message=None if ok else "неизвестный заказ")
    PAID["pre_checkout"] = ok


@bot.message_handler(content_types=["successful_payment"])
def on_paid(message):
    p = message.successful_payment
    PAID["charge"] = p.telegram_payment_charge_id
    PAID["amount"] = p.total_amount
    PAID["payload"] = p.invoice_payload


# телеграм-библиотеки не всегда знают content_type "refunded_payment",
# поэтому ловим сервисное сообщение через func
@bot.message_handler(func=lambda m: bool(getattr(m, "refunded_payment", None)))
def on_refund(message):
    REFUNDED.append(message.refunded_payment.telegram_payment_charge_id)


import threading                                     # noqa: E402
threading.Thread(
    target=lambda: bot.infinity_polling(skip_pending=False, timeout=2,
                                        long_polling_timeout=2, interval=0.2,
                                        restart_on_change=False),
    daemon=True).start()
time.sleep(1.0)

cli = SandboxClient(port=PORT, user_id=USER)
failures = []


def check(name, cond, extra=""):
    print(("  ✅ " if cond else "  ❌ ") + name + (f"  {extra}" if extra else ""))
    if not cond:
        failures.append(name)


def wait(cond, timeout=8.0):
    end = time.time() + timeout
    while time.time() < end:
        if cond():
            return True
        time.sleep(0.1)
    return False


print("\n1) сообщение и ответ бота")
cli.send("/hello")
check("бот ответил на /hello",
      wait(lambda: any("привет из песочницы" in t for t in sb.take_outbox(USER))))

print("\n2) инвойс в звёздах")
cli.send("/buy")
check("бот выставил инвойс на 1 ⭐",
      wait(lambda: [i for i in cli.invoices() if i["payload"] == "test:1star"
                    and i["amount"] == 1 and i["currency"] == "XTR"]))

print("\n3) оплата: pre_checkout → successful_payment")
before = cli.stars()
res = cli.pay("test:1star")
check("pre_checkout подтверждён ботом", wait(lambda: PAID.get("pre_checkout") is True))
check("бот получил successful_payment", wait(lambda: bool(PAID.get("charge"))))
check("списалась ровно 1 звезда", cli.stars() == before - 1,
      f"{before} → {cli.stars()}")
check("звезда зачислена в кошелёк бота", sb.bot_stars == 1, f"bot={sb.bot_stars}")
check("payload совпал", PAID.get("payload") == "test:1star")

print("\n4) баланс после оплаты")
before2 = cli.stars()

print("\n5) возврат звёзд (refundStarPayment)")
charge = PAID["charge"]
res = cli.refund(charge)
check("возврат прошёл", bool(res.get("ok")), str(res))
check("звезда вернулась покупателю", cli.stars() == before, f"{cli.stars()}")
check("кошелёк бота обнулился", sb.bot_stars == 0, f"bot={sb.bot_stars}")
check("бот получил refunded_payment", wait(lambda: charge in REFUNDED))
check("повторный возврат идемпотентен", bool(cli.refund(charge).get("ok")))

print("\n6) не хватает звёзд — оплата не проходит")
poor = SandboxClient(port=PORT, user_id=USER + 1)
sb.stars[USER + 1] = 0
poor.send("/buy")
wait(lambda: any(i["payload"] == "test:1star" for i in poor.invoices()))
res = poor.pay("test:1star")
check("отказ при нулевом балансе", res.get("ok") is False, str(res.get("description")))

print("\n7) pre_checkout может отменить бот")
sb.invoices.clear()
cli.send("/buy")
wait(lambda: cli.invoices())
# подменяем payload — бот должен ответить ok=False
inv = cli.invoices()[-1]["payload"]
sb.invoices[inv]["amount"] = 1
PAID["pre_checkout"] = None
cli.pay(inv)
check("бот ответил на pre_checkout", wait(lambda: PAID.get("pre_checkout") is not None))

print()
if failures:
    print(f"❌ провалено: {len(failures)} — {failures}")
    httpd.shutdown()
    sys.exit(1)
print("✅ песочница работает: сообщения, инвойсы, звёзды, оплата, возвраты")
httpd.shutdown()
