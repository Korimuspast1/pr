# -*- coding: utf-8 -*-
"""E2E: покупка премиума в «боте бандите» за звёзды — целиком в песочнице.

Запуск:  python tests/sandbox_bandit_stars.py
Никаких токенов, интернета и денег не нужно.
"""
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
BOT_DIR = os.path.dirname(HERE)
sys.path.insert(0, BOT_DIR)

PORT = 8093
os.environ["BANDIT_SANDBOX"] = "1"
os.environ["BANDIT_SANDBOX_PORT"] = str(PORT)
os.environ["BANDIT_TOKEN"] = "1:sandbox-token"
os.environ["BANDIT_DB"] = "/tmp/sandbox_bandit_e2e.db"
os.environ["BANDIT_STARS_PREMIUM"] = "50"
for suf in ("", "-wal", "-shm"):
    try:
        os.remove("/tmp/sandbox_bandit_e2e.db" + suf)
    except FileNotFoundError:
        pass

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


# 1) поднимаем песочницу
from tgsandbox.server import Sandbox, serve     # noqa: E402
from tgsandbox.client import SandboxClient     # noqa: E402

sb = Sandbox(start_stars=500)
httpd = serve(PORT, sandbox=sb, quiet=True)
print(f"🧪 песочница на :{PORT}")

# 2) запускаем настоящего бота (bot.py сам подключится к песочнице)
import bot as B                                 # noqa: E402
import db                                       # noqa: E402

db.connect()

# поднимаем polling так же, как это делает bot.main()
import threading                                 # noqa: E402
threading.Thread(
    target=lambda: B.bot.infinity_polling(skip_pending=False, timeout=2,
                                          long_polling_timeout=2, interval=0.2,
                                          restart_on_change=False),
    daemon=True).start()
time.sleep(1.2)

USER = 7770001
cli = SandboxClient(port=PORT, user_id=USER)
print(f"👤 тестовый игрок {USER}, звёзд: {cli.stars()}")

print("\n1) игрок запускает бота и открывает премиум")
cli.send("/start")
check("бот поздоровался", wait(lambda: any("бандит" in t.lower()
                                          for t in sb.take_outbox(USER))))

cli.send("/премиум")
check("бот показал премиум", wait(lambda: any("премиум" in t.lower()
                                              for t in sb.take_outbox(USER))))

print("\n2) кнопка «купить за звёзды» выставляет счёт")
cli.click("premium:buy:stars")
check("счёт выставлен на 50 ⭐",
      wait(lambda: [i for i in cli.invoices() if i["currency"] == "XTR"
                    and i["amount"] == 50]))

print("\n3) оплата звёздами (pre_checkout → successful_payment)")
stars_before = cli.stars()
res = cli.pay()
time.sleep(1.0)  # бот уже получил successful_payment
check("оплата прошла", res.get("ok") is True, str(res.get("description")))
check("списано 50 звёзд", stars_before - sb.balance(USER) == 50,
      f"было {stars_before}, сейчас {sb.balance(USER)}, у бота {sb.bot_stars}")
check("премиум выдан",
      wait(lambda: db.is_premium(db.get_player(USER) or {"premium_until": 0})))
p = db.get_player(USER)
check("премиум на 30 дней", p["premium_until"] - int(time.time()) > 29 * 86400,
      f"осталось {(p['premium_until'] - int(time.time())) // 86400} дн.")
pay = db.fetchone("SELECT * FROM payments WHERE user_id = ?", (USER,))
check("платёж записан", pay is not None and pay["status"] == "paid")

print("\n4) повторная доставка того же апдейта не выдаёт премиум дважды")
until_once = db.get_player(USER)["premium_until"]
cli.redeliver(pay["charge_id"])
time.sleep(1.2)
check("идемпотентность: срок не вырос",
      db.get_player(USER)["premium_until"] == until_once)

print("\n5) возврат звёзд (refund) снимает премиум")
charge = pay["charge_id"] if pay else ""
# важно: сначала забираем исходящие, иначе в них останется старое сообщение
sb.take_outbox(USER)
res = cli.refund(charge)
check("возврат прошёл", bool(res.get("ok")))
check("звёзды вернулись", sb.balance(USER) == stars_before, f"{sb.balance(USER)}")
time.sleep(1.0)  # бот обрабатывает refunded_payment
check("премиум снят",
      wait(lambda: not db.is_premium(db.get_player(USER))))
check("статус платежа refunded",
      wait(lambda: db.get_payment(charge)["status"] == "refunded"))
check("бот уведомил игрока о возврате",
      wait(lambda: any("возвращ" in t.lower() for t in sb.take_outbox(USER))))

print("\n6) нехватка звёзд — оплата не проходит")
db.create_player(USER + 1, "poor", "poor", 0)
poor = SandboxClient(port=PORT, user_id=USER + 1)
sb.stars[USER + 1] = 10  # меньше 50
poor.send("/start")
time.sleep(0.8)
sb.take_outbox(USER + 1)
poor.click("premium:buy:stars")
check("счёт выставлен", wait(lambda: any(i["amount"] == 50 for i in poor.invoices())))
res = poor.pay()
check("оплата отклонена из-за нехватки звёзд", res.get("ok") is False,
      str(res.get("description")))
check("премиум не выдан", not db.is_premium(db.get_player(USER + 1)))

print()
if failures:
    print(f"❌ провалено: {len(failures)} — {failures}")
    httpd.shutdown()
    sys.exit(1)
print("✅ E2E пройден: премиум за звёзды покупается, выдаётся и откатывается")
httpd.shutdown()
