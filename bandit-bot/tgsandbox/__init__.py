# -*- coding: utf-8 -*-
"""tgsandbox — локальная песочница Telegram: эмулятор Bot API + фейковый клиент.

Зачем: в тест-среде Telegram (Test DC) с осени 2025 отключили бесплатное
пополнение звёзд, а карты 4242 и т.п. в проде не работают. Этот модуль даёт
«как раньше»: полностью локальный сервер, который ведёт себя как
api.telegram.org, но с виртуальными звёздами, инвойсами, pre_checkout,
successful_payment и refundStarPayment.

Запуск сервера (Telegram Bot API совместимый, путь /bot<token>/<method>):

    python -m tgsandbox.server --port 8081

Подключение существующего бота:

    from tgsandbox import use_sandbox
    use_sandbox(8081)          # ДО создания telebot.TeleBot(...)

Интерактивная песочница (клиент + бот в одном терминале):

    python -m tgsandbox.play --bot ../bandit-bot/bot.py
"""
from .client import SandboxClient, use_sandbox, sandbox_running  # noqa: F401

__all__ = ["SandboxClient", "use_sandbox", "sandbox_running"]
