# -*- coding: utf-8 -*-
"""Эмулятор сервера Telegram Bot API с виртуальными звёздами.

HTTP-совместимость:
    GET|POST http://127.0.0.1:<port>/bot<TOKEN>/<method>
    ответ всегда JSON {"ok": true, "result": ...} либо {"ok": false, "error_code", "description"}

Что поддерживается: sendMessage, getMe, getUpdates (long polling), setWebhook-
заглушки, sendInvoice, answerPreCheckoutQuery, getMyStarBalance,
getStarTransactions, refundStarPayment, sendDice, editMessageText,
answerCallbackQuery и «всё остальное» — заглушкой с ok=true.

Звёзды: у каждого чата свой баланс. Он пополняется командой
`/stars_topup 500` (аналог «купить звёзды» в тест-среде) и тратится на
инвойсы `XTR`. Возврат (refundStarPayment) переводит звёзды обратно
пользователю из «кошелька бота».
"""

from __future__ import annotations

import argparse
import json
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Dict, List, Optional
from urllib.parse import parse_qsl, urlparse


def _now() -> int:
    return int(time.time())


class Chat:
    def __init__(self, chat_id: int, username: str = "", first_name: str = "Tester"):
        self.id = chat_id
        self.username = username
        self.first_name = first_name


class Sandbox:
    """Состояние песочницы: апдейты, сообщения, звёзды, инвойсы."""

    def __init__(self, bot_username: str = "sandbox_bot", start_stars: int = 500):
        self.bot_username = bot_username
        self.lock = threading.RLock()
        self.chats: Dict[int, Chat] = {}
        self.updates: List[dict] = []
        self.next_update_id = 1
        self.next_message_id = 1000
        self.stars: Dict[int, int] = {}          # chat_id -> баланс звёзд
        self.bot_stars: int = 0                   # «кошелёк» бота (для refund)
        self.invoice_counter: int = 0             # номер инвойса (для payload)
        self.invoices: Dict[str, dict] = {}       # payload -> invoice
        self.charges: Dict[str, dict] = {}        # charge_id -> payment
        self.outbox: Dict[int, List[str]] = {}    # chat_id -> что бот прислал
        self.start_stars = start_stars
        self.log: List[str] = []
        self._waiters: List[threading.Event] = []
        self._pay_pending: Dict[str, dict] = {}

    # ---------- утилиты ----------
    def note(self, text: str) -> None:
        self.log.append(f"[{time.strftime('%H:%M:%S')}] {text}")
        if len(self.log) > 500:
            del self.log[:250]

    def chat(self, chat_id: int, username: str = "", first_name: str = "Tester") -> Chat:
        with self.lock:
            c = self.chats.get(chat_id)
            if c is None:
                c = Chat(chat_id, username or f"user{chat_id}", first_name)
                self.chats[chat_id] = c
                self.stars.setdefault(chat_id, self.start_stars)
                self.note(f"чат {chat_id}: стартовый баланс {self.start_stars} ⭐")
            return c

    def balance(self, chat_id: int) -> int:
        with self.lock:
            self.chat(chat_id)  # новый чат получает start_stars
            return self.stars.get(chat_id, 0)

    def credit(self, chat_id: int, amount: int) -> int:
        with self.lock:
            self.stars[chat_id] = self.stars.get(chat_id, 0) + amount
            return self.stars[chat_id]

    # ---------- апдейты ----------
    def _outgoing_message(self, chat_id: int, text: str, **kw) -> dict:
        return self.bot_send(chat_id, text, **kw)

    def push_message(self, chat_id: int, text: str,
                     content_type: str = "text", extra: Optional[dict] = None) -> dict:
        c = self.chat(chat_id)
        with self.lock:
            msg_id = self.next_message_id
            self.next_message_id += 1
            msg = {
                "message_id": msg_id,
                "date": _now(),
                "chat": {"id": c.id, "type": "private",
                         "username": c.username, "first_name": c.first_name},
                "from": {"id": c.id, "is_bot": False,
                         "first_name": c.first_name, "username": c.username},
            }
            if content_type == "text":
                msg["text"] = text
            elif content_type == "invoice":
                msg["invoice"] = extra or {}
            elif content_type == "refunded_payment":
                msg["refunded_payment"] = extra or {}
            else:
                msg.update(extra or {})
            update = {"update_id": self.next_update_id, "message": msg}
            self.next_update_id += 1
            self.updates.append(update)
            self._wake()
        return update

    def push_callback(self, chat_id: int, data: str, message_id: int = 1) -> dict:
        c = self.chat(chat_id)
        with self.lock:
            update = {
                "update_id": self.next_update_id,
                "callback_query": {
                    "id": str(uuid.uuid4()).replace("-", ""),
                    "from": {"id": c.id, "is_bot": False,
                             "first_name": c.first_name, "username": c.username},
                    "chat_instance": str(c.id),
                    "data": data,
                    "message": {
                        "message_id": message_id,
                        "date": _now(),
                        "chat": {"id": c.id, "type": "private"},
                        "from": {"id": 0, "is_bot": True, "first_name": self.bot_username,
                                 "username": self.bot_username},
                        "text": "(кнопка)",
                    },
                },
            }
            self.next_update_id += 1
            self.updates.append(update)
            self._wake()
        return update

    def _wake(self) -> None:
        for ev in self._waiters:
            ev.set()
        self._waiters.clear()

    def get_updates(self, offset: Optional[int], timeout: float = 0.0,
                    allowed: Optional[List[str]] = None) -> List[dict]:
        deadline = time.time() + max(0.0, timeout)
        while True:
            with self.lock:
                if offset:
                    self.updates = [u for u in self.updates if u["update_id"] >= offset]
                pending = list(self.updates)
            if allowed:
                keys = set(allowed)
                pending = [u for u in pending if keys & set(u.keys())]
            if pending or time.time() >= deadline:
                return pending[:100]
            ev = threading.Event()
            with self.lock:
                self._waiters.append(ev)
            ev.wait(min(0.5, max(0.01, deadline - time.time())))

    # ---------- сообщения от бота ----------
    def take_outbox(self, chat_id: int) -> List[str]:
        with self.lock:
            items = self.outbox.pop(chat_id, [])
            return items

    def bot_send(self, chat_id: int, text: str, **kw) -> dict:
        with self.lock:
            msg_id = self.next_message_id
            self.next_message_id += 1
            self.outbox.setdefault(chat_id, []).append(text or "")
            self.note(f"бот → {chat_id}: {(text or '')[:120]}")
            msg = {
                "message_id": msg_id,
                "date": _now(),
                "chat": {"id": chat_id, "type": "private"},
                "from": {"id": 0, "is_bot": True,
                         "first_name": self.bot_username, "username": self.bot_username},
                "text": text or "",
                "reply_markup": kw.get("reply_markup"),
            }
            if "total_amount" in kw:  # это инвойс
                msg.pop("text", None)
                msg["invoice"] = {
                    "title": kw.get("title"),
                    "description": kw.get("description"),
                    "start_parameter": kw.get("start_parameter") or "sandbox",
                    "currency": kw.get("currency") or "XTR",
                    "total_amount": kw.get("total_amount"),
                }
            return msg

    # ---------- платежи ----------
    def pay_invoice(self, inv: dict, user_id: int, charge_id: str, ok: bool = True) -> dict:
        """Полный путь оплаты: pre_checkout_query → successful_payment.

        Возвращает результат pre_checkout; successful_payment отправляется
        боту асинхронно, через небольшую паузу (как в реальном Telegram).
        """
        with self.lock:
            query_id = f"pcq-{uuid.uuid4().hex[:10]}"
            upd = {"update_id": self.next_update_id, "pre_checkout_query": {
                "id": query_id,
                "from": {"id": user_id, "is_bot": False,
                         "first_name": f"user{user_id}", "username": f"user{user_id}"},
                "currency": inv["currency"],
                "total_amount": inv["amount"],
                "invoice_payload": inv["payload"],
            }}
            self.next_update_id += 1
            self.updates.append(upd)
            self.note(f"pre_checkout {query_id} ({inv['amount']} ⭐) ждёт ответа бота")
            self._pay_pending = getattr(self, "_pay_pending", {})
            self._pay_pending[query_id] = {
                "inv": inv, "user_id": user_id, "charge_id": charge_id, "ok": ok}
            self._wake()

        def finalize() -> None:
            time.sleep(0.4)  # даём боту время ответить на pre_checkout
            with self.lock:
                info = self._pay_pending.pop(query_id, None)
            if not info:
                return
            inv_, uid_, ch_ = info["inv"], info["user_id"], info["charge_id"]
            if not info["ok"]:
                return
            if self.balance(uid_) < inv_["amount"]:
                self.note(f"❌ не хватило звёзд для {inv_['payload']}")
                return
            with self.lock:
                self.stars[uid_] -= inv_["amount"]
                self.bot_stars += inv_["amount"]
                inv_["paid"] = True
                self.charges[ch_] = {
                    "charge_id": ch_, "user_id": uid_, "amount": inv_["amount"],
                    "date": _now(), "payload": inv_["payload"], "refunded": False}
                msg = {
                    "message_id": self.next_message_id,
                    "date": _now(),
                    "chat": {"id": uid_, "type": "private"},
                    "from": {"id": uid_, "is_bot": False,
                             "first_name": f"user{uid_}", "username": f"user{uid_}"},
                    "successful_payment": {
                        "currency": inv_["currency"],
                        "total_amount": inv_["amount"],
                        "invoice_payload": inv_["payload"],
                        "shipping_option_id": None,
                        "order_info": None,
                        "telegram_payment_charge_id": ch_,
                        "provider_payment_charge_id": f"prov-{ch_}",
                    },
                }
                self.next_message_id += 1
                self.updates.append({"update_id": self.next_update_id, "message": msg})
                self.next_update_id += 1
                self.note(f"✅ оплачено {inv_['amount']} ⭐ ({inv_['payload']}), "
                          f"charge={ch_}, у юзера осталось {self.stars[uid_]}")
                self._wake()

        threading.Thread(target=finalize, daemon=True).start()
        return {"ok": True, "pre_checkout_query_id": query_id}

    def refund_charge(self, charge_id: str) -> dict:
        pay = self.charges.get(charge_id)
        if not pay:
            return {"ok": False, "description": "CHARGE_NOT_FOUND"}
        if pay.get("refunded"):
            return {"ok": True, "description": "CHARGE_ALREADY_REFUNDED"}
        with self.lock:
            pay["refunded"] = True
            self.bot_stars = max(0, self.bot_stars - pay["amount"])
            self.credit(pay["user_id"], pay["amount"])
            uid = pay["user_id"]
            msg = {
                "message_id": self.next_message_id,
                "date": _now(),
                "chat": {"id": uid, "type": "private"},
                "from": {"id": uid, "is_bot": False,
                         "first_name": f"user{uid}", "username": f"user{uid}"},
                # минимально необходимые поля + текст-заглушка, чтобы клиент
                # точно определил тип сервисного сообщения
                "text": f"↩️ возврат {pay['amount']} ⭐",
                "refunded_payment": {
                    "currency": "XTR",
                    "total_amount": pay["amount"],
                    "invoice_payload": pay.get("payload") or "",
                    "telegram_payment_charge_id": charge_id,
                },
            }
            self.next_message_id += 1
            self.updates.append({"update_id": self.next_update_id, "message": msg})
            self.next_update_id += 1
            self.note(f"↩️ возврат {pay['amount']} ⭐ юзеру {uid}")
            self._wake()
        return {"ok": True, "refunded": pay["amount"]}

    def star_transactions(self) -> List[dict]:
        tx: List[dict] = []
        with self.lock:
            for charge_id, pay in self.charges.items():
                user = {"id": pay["user_id"], "is_bot": False,
                        "first_name": f"user{pay['user_id']}",
                        "username": f"user{pay['user_id']}"}
                tx.append({"id": charge_id, "amount": pay["amount"],
                           "date": pay["date"],
                           "source": {"type": "user", "user": user}})
                if pay.get("refunded"):
                    tx.append({"id": charge_id, "amount": -pay["amount"],
                               "date": _now(),
                               "receiver": {"type": "user", "user": user}})
        return tx[-100:]


class _Handler(BaseHTTPRequestHandler):
    server_version = "TGSandbox/1.0"
    protocol_version = "HTTP/1.1"

    # noinspection PyUnusedLocal
    def log_message(self, fmt: str, *args: Any) -> None:  # тишина в консоли
        pass

    def _send(self, payload: dict, code: int = 200) -> None:
        body = json.dumps(payload).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_params(self) -> Dict[str, Any]:
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length) if length else b""
        params: Dict[str, Any] = dict(parse_qsl(urlparse(self.path).query))
        ctype = (self.headers.get("Content-Type") or "").lower()
        if raw:
            if "application/json" in ctype:
                try:
                    data = json.loads(raw.decode("utf-8") or "{}")
                    if isinstance(data, dict):
                        params.update(data)
                except json.JSONDecodeError:
                    pass
            else:
                try:
                    params.update(dict(parse_qsl(raw.decode("utf-8"))))
                except UnicodeDecodeError:
                    pass
        return params

    def do_GET(self) -> None:  # noqa: N802
        self._dispatch()

    def do_POST(self) -> None:  # noqa: N802
        self._dispatch()

    def _dispatch(self) -> None:
        sb: Sandbox = self.server.sandbox  # type: ignore[attr-defined]
        path = urlparse(self.path).path
        parts = [p for p in path.split("/") if p]
        if len(parts) >= 2 and parts[0] == "__sandbox__":
            self._control(sb, parts[1], self._read_params())
            return
        if len(parts) < 2 or not parts[0].startswith("bot"):
            self._send({"ok": False, "error_code": 404,
                        "description": "Not Found: expected /bot<token>/<method>"}, 404)
            return
        method = parts[-1]
        params = self._read_params()

        def obj(key: str, default=None):
            raw = params.get(key, default)
            if isinstance(raw, (dict, list)):
                return raw
            if isinstance(raw, str) and raw[:1] in "[{":
                try:
                    return json.loads(raw)
                except json.JSONDecodeError:
                    return raw
            return raw

        try:
            result = self._handle(sb, method, params, obj)
        except Exception as exc:  # pragma: no cover — эмулятор не должен падать
            self._send({"ok": False, "error_code": 400, "description": str(exc)}, 200)
            return
        if result is _LONG_POLL:
            return
        self._send({"ok": True, "result": result})

    # ---------- управляющие ручки песочницы ----------
    def _control(self, sb: Sandbox, action: str, p: Dict[str, Any]) -> None:
        uid = int(p.get("user_id") or 0)

        if action == "send":
            upd = sb.push_message(uid, str(p.get("text") or ""))
            sb.note(f"юзер {uid} → бот: {str(p.get('text'))[:100]}")
            self._send({"ok": True, "result": upd})

        elif action == "click":
            upd = sb.push_callback(uid, str(p.get("data") or ""),
                                   int(p.get("message_id") or 1))
            sb.note(f"юзер {uid} нажал кнопку: {p.get('data')}")
            self._send({"ok": True, "result": upd})

        elif action == "stars":
            self._send({"ok": True, "result": {"stars": sb.balance(uid)}})

        elif action == "topup":
            amount = int(p.get("amount") or 100)
            bal = sb.credit(uid, amount)
            sb.note(f"💰 юзер {uid} пополнил {amount} ⭐ → {bal}")
            self._send({"ok": True, "result": {"stars": bal, "added": amount}})

        elif action == "invoices":
            items = []
            for inv in sb.invoices.values():
                if uid and inv.get("chat_id") not in (None, uid):
                    continue
                items.append({k: inv.get(k) for k in
                              ("payload", "currency", "amount", "title", "paid")})
            self._send({"ok": True, "result": {"invoices": items}})

        elif action == "pay":
            payload = p.get("payload")
            inv = sb.invoices.get(str(payload)) if payload else None
            if inv is None:  # последний неоплаченный
                unpaid = [i for i in sb.invoices.values()
                          if not i.get("paid") and i.get("chat_id") in (None, uid)]
                inv = unpaid[-1] if unpaid else None
            if inv is None:
                self._send({"ok": False, "error_code": 404,
                            "description": "нет выставленных инвойсов"})
                return
            if inv["currency"] != "XTR":
                self._send({"ok": False, "error_code": 400,
                            "description": "в песочнице оплата только звёздами (XTR)"})
                return
            if sb.balance(uid) < inv["amount"]:
                self._send({"ok": False, "error_code": 400,
                            "description": f"не хватает звёзд: есть {sb.balance(uid)}, "
                                           f"надо {inv['amount']}"})
                return
            if len([i for i in sb.invoices.values() if i.get("paid")]) >= 1 and \
                    getattr(sb, "_strict_single", False):
                self._send({"ok": False, "error_code": 400,
                            "description": "инвойс уже оплачен"})
                return
            charge_id = f"sandbox-charge-{uuid.uuid4().hex[:12]}"
            paid = sb.pay_invoice(inv, uid, charge_id, bool(p.get("ok", True)))
            self._send({"ok": bool(paid.get("ok", True)), "result": paid,
                        "description": paid.get("description")})

        elif action == "refund":
            charge_id = str(p.get("charge_id") or "")
            res = sb.refund_charge(charge_id)
            self._send({"ok": bool(res.get("ok")), "result": res,
                        "description": res.get("description")})

        elif action == "transactions":
            self._send({"ok": True, "result": {"transactions": sb.star_transactions()}})

        elif action == "redeliver":
            # Telegram иногда доставляет successful_payment повторно — проверяем идемпотентность
            pay = sb.charges.get(str(p.get("charge_id") or ""))
            if not pay:
                self._send({"ok": False, "description": "charge not found"})
                return
            with sb.lock:
                msg = {
                    "message_id": sb.next_message_id, "date": _now(),
                    "chat": {"id": pay["user_id"], "type": "private"},
                    "from": {"id": pay["user_id"], "is_bot": False,
                             "first_name": f"user{pay['user_id']}",
                             "username": f"user{pay['user_id']}"},
                    "successful_payment": {
                        "currency": "XTR", "total_amount": pay["amount"],
                        "invoice_payload": pay["payload"],
                        "telegram_payment_charge_id": pay["charge_id"],
                        "provider_payment_charge_id": f"prov-{pay['charge_id']}",
                    },
                }
                sb.next_message_id += 1
                sb.updates.append({"update_id": sb.next_update_id, "message": msg})
                sb.next_update_id += 1
                sb.note(f"♻️ повторная доставка successful_payment {pay['charge_id']}")
                sb._wake()
            self._send({"ok": True, "result": {"redelivered": pay["charge_id"]}})

        elif action == "outbox":
            self._send({"ok": True, "result": {"outbox": sb.take_outbox(uid)}})

        elif action == "log":
            log = sb.log[-int(p.get("limit") or 100):]
            self._send({"ok": True, "result": {"log": log}})

        else:
            self._send({"ok": False, "error_code": 404, "description": action}, 404)

    def _handle(self, sb: Sandbox, method: str, params: Dict[str, Any], obj) -> Any:
        chat_id = params.get("chat_id")
        chat_id = int(chat_id) if str(chat_id).lstrip("-").isdigit() else None

        if method == "getMe":
            return {"id": 1, "is_bot": True, "first_name": sb.bot_username,
                    "username": sb.bot_username, "can_join_groups": True,
                    "can_read_all_group_messages": False, "supports_inline_queries": False}

        if method == "getUpdates":
            offset = params.get("offset")
            timeout = float(params.get("timeout") or 0)
            allowed = obj("allowed_updates")
            updates = sb.get_updates(int(offset) if offset else None, timeout, allowed)
            self._send({"ok": True, "result": updates})
            return _LONG_POLL

        if method == "sendInvoice":
            sb.invoice_counter += 1
            payload = str(params.get("payload") or params.get("invoice_payload")
                          or f"sandbox:{sb.invoice_counter}")
            currency = str(params.get("currency") or "XTR")
            prices = obj("prices") or []
            amount = sum(int(p.get("amount", 0)) for p in prices if isinstance(p, dict))
            sb.invoices[payload] = {
                "payload": payload, "currency": currency, "amount": amount,
                "chat_id": chat_id, "title": params.get("title"),
                "provider_token": params.get("provider_token"),
                "prices": prices, "created": _now(), "paid": False,
            }
            sb.note(f"инвойс {payload}: {amount} {currency} для {chat_id}")
            # возвращаем Message (бот видит результат своего вызова)
            return sb._outgoing_message(
                chat_id or 0,
                f"[инвойс] {params.get('title')} — {amount} {currency}",
                title=params.get("title"),
                description=params.get("description"),
                currency=currency,
                total_amount=amount,
            )

        if method == "answerPreCheckoutQuery":
            qid = params.get("pre_checkout_query_id")
            ok = str(params.get("ok")).lower() in ("true", "1", "yes")
            sb.note(f"pre_checkout {qid}: {'OK' if ok else 'FAIL'} "
                    f"{params.get('error_message') or ''}")
            return True

        if method == "getMyStarBalance":
            return {"amount": sb.bot_stars, "nanostar_amount": 0}

        if method == "getStarTransactions":
            return {"transactions": sb.star_transactions()}

        if method == "refundStarPayment":
            res = sb.refund_charge(str(params.get("telegram_payment_charge_id") or ""))
            if not res.get("ok"):
                return {"ok": False, "error_code": 400, "description": res.get("description")}
            return True

        if method in ("editMessageText", "editMessageReplyMarkup"):
            return {"message_id": int(params.get("message_id") or 1), "date": _now(),
                    "chat": {"id": chat_id or 0, "type": "private"},
                    "from": {"id": 0, "is_bot": True, "first_name": sb.bot_username,
                             "username": sb.bot_username},
                    "text": params.get("text") or ""}

        if method == "sendDice":
            import random
            emoji = params.get("emoji") or "🎲"
            value = {"🎲": random.randint(1, 6), "🎯": random.randint(1, 6),
                     "🏀": random.randint(1, 5), "⚽": random.randint(1, 5),
                     "🎰": random.randint(1, 64)}.get(emoji, random.randint(1, 6))
            msg = sb.bot_send(chat_id or 0, emoji)
            msg["dice"] = {"emoji": emoji, "value": value}
            return msg

        # --- всё остальное: заглушка, чтобы бот не падал ---
        text = params.get("text") or params.get("caption")
        if method in ("sendMessage", "sendPhoto", "sendVideo", "sendDocument",
                      "sendAnimation", "editMessageCaption"):
            return sb.bot_send(chat_id or 0, text or "", reply_markup=obj("reply_markup"))
        if method == "getFile":
            return {"file_id": params.get("file_id"), "file_unique_id": "sandbox",
                    "file_size": 0, "file_path": "sandbox/file.bin"}
        return True


_LONG_POLL = object()


def serve(port: int = 8081, host: str = "127.0.0.1", sandbox: Optional[Sandbox] = None,
          quiet: bool = False) -> ThreadingHTTPServer:
    """Поднимает сервер в отдельном потоке и возвращает его (для stop())."""
    sb = sandbox or Sandbox()
    httpd = ThreadingHTTPServer((host, port), _Handler)
    httpd.daemon_threads = True
    httpd.sandbox = sb  # type: ignore[attr-defined]
    thread = threading.Thread(target=httpd.serve_forever, daemon=True, name="tgsandbox")
    thread.start()
    if not quiet:
        print(f"🧪 песочница поднята: http://{host}:{port}/bot<TOKEN>/<method>")
        print(f"   виртуальных звёзд у нового чата: {sb.start_stars}")
    return httpd


def ensure(port: int = 8081) -> Sandbox:
    """Поднимает песочницу, если порт ещё не слушается. Возвращает состояние."""
    import socket
    with socket.socket() as s:
        s.settimeout(0.2)
        if s.connect_ex(("127.0.0.1", port)) == 0:
            httpd = None
        else:
            httpd = serve(port, quiet=True)
    if httpd is None:
        # уже кем-то запущена — состояние недоступно в этом процессе
        return Sandbox()
    return httpd.sandbox  # type: ignore[attr-defined]


def main() -> None:
    ap = argparse.ArgumentParser(description="Локальная песочница Telegram Bot API")
    ap.add_argument("--port", type=int, default=8081)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--stars", type=int, default=500, help="стартовый баланс звёзд")
    args = ap.parse_args()
    sb = Sandbox(start_stars=args.stars)
    httpd = serve(args.port, args.host, sandbox=sb)
    print("Ctrl+C — остановить")
    try:
        while True:
            time.sleep(1)
            while sb.log:
                print(" ", sb.log.pop(0))
    except KeyboardInterrupt:
        print("\nпесочница остановлена")
        httpd.shutdown()


if __name__ == "__main__":
    main()
