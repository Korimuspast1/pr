# -*- coding: utf-8 -*-
"""Клиент песочницы: играет роль пользователя и правит «мир» Telegram.

Возможности:
  * отправить сообщение / нажать inline-кнопку боту;
  * прочитать, что бот ответил;
  * пополнить звёзды (`/stars_topup 500`) — аналог покупки звёзд;
  * оплатить выставленный инвойс — прогоняет полный путь
    pre_checkout_query → successful_payment → refunded_payment.
"""

from __future__ import annotations

import os
import time
from typing import List, Optional


class SandboxClient:
    def __init__(self, port: int = 8081, user_id: Optional[int] = None,
                 username: Optional[str] = None):
        import requests  # локальный импорт: модуль нужен только в песочнице

        self.port = port
        self.base = f"http://127.0.0.1:{port}/bot"
        self.user_id = user_id or int(os.environ.get("SANDBOX_USER_ID", "7770001"))
        self.username = username or f"sandbox_{self.user_id}"
        self._offset: Optional[int] = None
        self._http = requests.Session()
        self._http.trust_env = False  # никаких прокси

    # ---------- низкоуровневый вызов «клиентского» API песочницы ----------
    def _ctl(self, method: str, **kw) -> dict:
        r = self._http.post(f"http://127.0.0.1:{self.port}/__sandbox__/{method}",
                            json=kw, timeout=15)
        return r.json()

    @staticmethod
    def _res(env: dict) -> dict:
        """Достаёт result из ответа песочницы (или сам ответ)."""
        res = env.get("result")
        return res if isinstance(res, dict) else env

    # ---------- действия пользователя ----------
    def send(self, text: str) -> dict:
        """Отправить сообщение. По умолчанию — как обычный юзер."""
        return self._ctl("send", user_id=self.user_id, username=self.username, text=text)

    def click(self, callback_data: str, message_id: int = 1) -> dict:
        return self._ctl("click", user_id=self.user_id, username=self.username,
                         data=callback_data, message_id=message_id)

    def stars(self) -> int:
        return int(self._res(self._ctl("stars", user_id=self.user_id)).get("stars", 0))

    def topup(self, amount: int) -> int:
        """«Купить» звёзды — то, что в тест-среде отключили, а тут есть."""
        return int(self._res(self._ctl("topup", user_id=self.user_id,
                                       amount=amount)).get("stars", 0))

    # ---------- работа с инвойсами ----------
    def invoices(self) -> List[dict]:
        return list(self._res(self._ctl("invoices", user_id=self.user_id)).get("invoices", []))

    def pay(self, payload: Optional[str] = None, provider_ok: bool = True) -> dict:
        """Оплатить счёт звёздами: pre_checkout → successful_payment."""
        return self._ctl("pay", user_id=self.user_id, payload=payload, ok=provider_ok,
                         bot_token=self._bot_token)

    def refund(self, charge_id: str) -> dict:
        """Вернуть оплату — как refundStarPayment на проде."""
        return self._ctl("refund", charge_id=charge_id, bot_token=self._bot_token)

    def redeliver(self, charge_id: str) -> dict:
        """Повторно доставить successful_payment (проверка идемпотентности)."""
        return self._ctl("redeliver", charge_id=charge_id)

    def transactions(self) -> List[dict]:
        return list(self._res(self._ctl("transactions")).get("transactions", []))

    _bot_token: str = ""

    def bind_bot(self, token: str) -> "SandboxClient":
        self._bot_token = token
        return self

    def wait_for(self, predicate, timeout: float = 10.0, interval: float = 0.2):
        """Ждёт, пока бот пришлёт что-то подходящее под predicate(text)."""
        deadline = time.time() + timeout
        while time.time() < deadline:
            for text in list(self._res(self._ctl("outbox", user_id=self.user_id)).get("outbox", [])):
                if predicate(text):
                    return text
            time.sleep(interval)
        return None


def sandbox_running(port: int = 8081) -> bool:
    import socket
    with socket.socket() as s:
        s.settimeout(0.2)
        return s.connect_ex(("127.0.0.1", port)) == 0


def use_sandbox(port: int = 8081, autostart: bool = True, token: Optional[str] = None) -> bool:
    """Перенаправляет telebot в песочницу. Вызывать ДО создания TeleBot.

    Возвращает True, если переключение удалось.
    """
    from .server import ensure

    if autostart and not sandbox_running(port):
        ensure(port)
    if not sandbox_running(port):
        return False
    import telebot.apihelper as apihelper
    apihelper.API_URL = f"http://127.0.0.1:{port}/bot{{0}}/{{1}}"
    apihelper.FILE_URL = f"http://127.0.0.1:{port}/file/bot{{0}}/{{1}}"
    # короткие таймауты, чтобы polling не висел по 60 секунд
    try:
        apihelper.CONNECT_TIMEOUT = 3
        apihelper.READ_TIMEOUT = 3
    except Exception:
        pass
    if token:
        os.environ.setdefault("SANDBOX_BOT_TOKEN", token)
    print(f"✅ telebot переключён на песочницу http://127.0.0.1:{port}")
    return True
