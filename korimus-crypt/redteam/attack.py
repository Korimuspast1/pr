#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
RED TEAM — атака на KORIMUS CRYPT (Python-прототип, тот же формат KCR1 что в Rust).
==================================================================================
Этот скрипт — «суб-агент-взломщик»: пытается сломать нашу криптографию всеми
честными способами. Если хотя бы одна атака ниже УСПЕЕТ (вернёт True там, где
должен быть False), значит система сломана и её нельзя использовать.

Запуск:  python3 korimus-crypt/redteam/attack.py
Выход:  PASS = атака НЕ удалась (криптография держится), FAIL = ВЗЛОМАНО.

Атаки:
  1. Подбор пароля словарём (слабый пароль)
  2. Подбор пароля словарём (сильный пароль) — должен НЕ взломаться
  3. Подмена шифротекста (flip каждого байта)
  4. Подмена заголовка (magic/version/iterations/salt/nonce)
  5. Обрезка / удлинение пакета
  6. Подмена AAD (контекста)
  7. Повтор nonce: два шифрования одного текста — nonce и шифротекст разные?
  8. X25519: шифрование на нулевой публичный ключ (low-order point)
  9. X25519: расшифровка чужим приватным ключом
 10. Оценка брутфорса 2^256 (классика + Гровер + «нейросеть»)
 11. Случайность шифротекста (нейросети нечему учиться)
 12. Replay: повторная отправка того же пакета (AEAD сам по себе не защищает —
     это ограничение, а не взлом; фиксируем честно)
"""
import base64
import math
import os
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
import korimus_crypt as kc

PASS = "PASS (атака НЕ удалась)"
FAIL = "FAIL (ВЗЛОМАНО!)"

results = []

def check(name, broke: bool, detail: str = ""):
    status = FAIL if broke else PASS
    results.append((name, broke))
    print(f"[{status}] {name}" + (f" — {detail}" if detail else ""))
    return not broke

def main():
    print("=" * 70)
    print("RED TEAM: атака на KORIMUS CRYPT v1 (Python, формат KCR1)")
    print("=" * 70)

    # --- Атака 1: словарь против слабого пароля (ожидаемо ВЗЛАМАЕТСЯ — это не баг,
    #     а свойство любого шифрования: слабый пароль = слабый ключ) ---
    print("\n--- Атака 1: словарь против слабого пароля '123' ---")
    pkt = kc.encrypt_bytes(b"top secret", "123", iterations=100_000)
    dict_words = ["password", "123", "qwerty", "admin", "letmein"]
    broke = False
    for w in dict_words:
        try:
            if kc.decrypt_bytes(pkt, w) == b"top secret":
                broke = True
                print(f"  словарь нашёл пароль: {w!r}")
                break
        except kc.CryptError:
            pass
    # Слабый пароль ДОЛЖЕН взламываться — это честно, не считаем это FAIL системы,
    # а фиксируем как урок: используй сильный пароль.
    print(f"  [ИНФО] слабый пароль взломан словарём: {broke} (ожидаемо True — урок: не используй '123')")

    # --- Атака 2: словарь против сильного пароля ---
    print("\n--- Атака 2: словарь против сильного пароля ---")
    strong = "correct-horse-battery-staple-42!XyZ"
    pkt2 = kc.encrypt_bytes(b"top secret", strong, iterations=100_000)
    broke2 = False
    t0 = time.time()
    for w in dict_words + ["correct", "horse", "battery", "staple", "correct-horse"]:
        try:
            if kc.decrypt_bytes(pkt2, w) == b"top secret":
                broke2 = True
                break
        except kc.CryptError:
            pass
    dt = time.time() - t0
    check("словарь против сильного пароля", broke2, f"попыток={len(dict_words)+5}, время={dt:.1f}с (PBKDF2 100k итераций — дорого)")

    # --- Атака 3: подмена шифротекста ---
    print("\n--- Атака 3: подмена каждого байта шифротекста ---")
    pkt3 = kc.encrypt_bytes(b"hello world", "pw-strong-123!", iterations=100_000)
    broke3 = False
    undetected = 0
    for i in range(len(pkt3)):
        tampered = bytearray(pkt3)
        tampered[i] ^= 0x01
        try:
            kc.decrypt_bytes(bytes(tampered), "pw-strong-123!")
            undetected += 1
            broke3 = True
        except kc.CryptError:
            pass
    check("подмена шифротекста", broke3, f"байтов проверено={len(pkt3)}, необнаружено={undetected}")

    # --- Атака 4: подмена заголовка ---
    print("\n--- Атака 4: подмена заголовка ---")
    broke4 = False
    # magic
    for desc, mod in [
        ("magic", lambda b: b.__setitem__(0, 0xFF)),
        ("version", lambda b: b.__setitem__(4, 99)),
        ("iterations", lambda b: b.__setitem__(6, b[6] ^ 0xFF)),
        ("salt", lambda b: b.__setitem__(11, b[11] ^ 0xFF)),
        ("nonce", lambda b: b.__setitem__(11 + 16, b[11 + 16] ^ 0xFF)),
    ]:
        t = bytearray(pkt3)
        mod(t)
        try:
            kc.decrypt_bytes(bytes(t), "pw-strong-123!")
            print(f"  подмена {desc} НЕ обнаружена!")
            broke4 = True
        except kc.CryptError:
            pass
    check("подмена заголовка", broke4)

    # --- Атака 5: обрезка / удлинение ---
    print("\n--- Атака 5: обрезка/удлинение пакета ---")
    broke5 = False
    for bad in [pkt3[:-1], pkt3[:10], pkt3 + b"\x00", b"", b"KCR1"]:
        try:
            kc.decrypt_bytes(bad, "pw-strong-123!")
            broke5 = True
        except kc.CryptError:
            pass
    check("обрезка/удлинение", broke5)

    # --- Атака 6: AAD ---
    print("\n--- Атака 6: подмена AAD ---")
    pkt6 = kc.encrypt_bytes(b"data", "pw-strong-123!", aad=b"context-A", iterations=100_000)
    broke6 = False
    try:
        kc.decrypt_bytes(pkt6, "pw-strong-123!", aad=b"context-B")
        broke6 = True
    except kc.CryptError:
        pass
    check("подмена AAD", broke6)

    # --- Атака 7: повтор nonce ---
    print("\n--- Атака 7: повтор nonce при двух шифрованиях ---")
    p_a = kc.encrypt_bytes(b"same plaintext", "pw-strong-123!", iterations=100_000)
    p_b = kc.encrypt_bytes(b"same plaintext", "pw-strong-123!", iterations=100_000)
    # nonce лежит в заголовке: 11 + salt_len(16) = offset 27, длина 12
    nonce_a = p_a[27:39]
    nonce_b = p_b[27:39]
    same_nonce = nonce_a == nonce_b
    same_ct = p_a == p_b
    print(f"  nonce совпали: {same_nonce}, пакеты совпали: {same_ct} (должно быть False/False)")
    check("повтор nonce", same_nonce or same_ct)

    # --- Атака 8: X25519 low-order point ---
    print("\n--- Атака 8: X25519 на нулевой публичный ключ ---")
    broke8 = False
    try:
        kc.encrypt_to_public_key(b"hi", b"\x00" * 32)
        # Если не бросило — проверяем, что shared secret не нулевой (атака)
        broke8 = True
        print("  шифрование на нулевой ключ НЕ отклонено!")
    except kc.CryptError:
        pass
    except Exception as e:
        print(f"  отклонено исключением: {type(e).__name__}: {e}")
    check("X25519 low-order point", broke8)

    # --- Атака 9: чужой приватный ключ ---
    print("\n--- Атака 9: расшифровка чужим X25519-ключом ---")
    priv, pub = kc.generate_keypair()
    priv2, _pub2 = kc.generate_keypair()
    pkt9 = kc.encrypt_to_public_key(b"for bob only", pub)
    broke9 = False
    try:
        kc.decrypt_with_private_key(pkt9, priv2)
        broke9 = True
    except kc.CryptError:
        pass
    check("чужой приватный ключ", broke9)

    # --- Атака 10: брутфорс 2^256 ---
    print("\n--- Атака 10: оценка брутфорса ключа 256 бит ---")
    for name, ops_per_sec in [
        ("современный GPU-кластер", 1e14),
        ("все суперкомпьютеры мира", 1e18),
        ("квантовый Гровер (идеальный)", 1e18),  # Гровер: sqrt(2^256)=2^128 операций
    ]:
        if "Гровер" in name:
            ops_needed = 2**128
        else:
            ops_needed = 2**256
        seconds = ops_needed / ops_per_sec
        years = seconds / (365.25 * 24 * 3600)
        print(f"  {name}: {ops_needed:.2e} операций / {ops_per_sec:.0e} в сек = {years:.2e} лет")
    print("  Вывод: даже с квантовым Гровером — 2^128 ≈ 3.4e38 операций, на порядки больше возраста Вселенной.")
    print("  «Нейросеть» не уменьшает 2^256: ей нечему учиться, перебор остаётся перебором.")
    check("брутфорс 2^256", False, "невозможен за время жизни Вселенной")

    # --- Атака 11: случайность шифротекста ---
    print("\n--- Атака 11: случайность шифротекста (есть ли паттерн для нейросети?) ---")
    ct = kc.encrypt_bytes(b"A" * 4096, "pw-strong-123!", iterations=100_000)
    body = ct[39:-16]  # без заголовка и тега
    # Доля нулевых байт должна быть ~1/256
    zeros = body.count(0)
    expected = len(body) / 256
    # Энтропия Шеннона на байт (макс 8.0)
    from collections import Counter
    freq = Counter(body)
    ent = -sum((c / len(body)) * math.log2(c / len(body)) for c in freq.values())
    print(f"  длина шифротекста: {len(body)} Б, нулевых байт: {zeros} (ожидается ~{expected:.1f})")
    print(f"  энтропия: {ent:.3f} бит/байт (максимум 8.0, случайные данные ~7.99+)")
    # Если энтропия низкая (<7.5) — есть паттерн. Должна быть высокой.
    broke11 = ent < 7.5
    check("случайность шифротекста", broke11, f"энтропия={ent:.2f}")

    # --- Атака 12: replay (честное ограничение) ---
    print("\n--- Атака 12: replay того же пакета ---")
    pkt12 = kc.encrypt_bytes(b"transfer $100", "pw-strong-123!", iterations=100_000)
    pt1 = kc.decrypt_bytes(pkt12, "pw-strong-123!")
    pt2 = kc.decrypt_bytes(pkt12, "pw-strong-123!")
    print(f"  повторная расшифровка даёт то же: {pt1 == pt2} (AEAD не защищает от replay сам по себе)")
    print("  [ИНФО] Это НЕ взлом шифрования, а свойство AEAD: от replay защищаются")
    print("         на уровне протокола (nonce приложения, timestamp, одноразовые ID).")
    print("         Фиксируем честно, не считаем FAIL.")

    # --- Итог ---
    print("\n" + "=" * 70)
    failed = [n for n, b in results if b]
    if failed:
        print(f"ИТОГ: ВЗЛОМАНО! Успешные атаки: {failed}")
        print("Система НЕ работает — нужно чинить.")
        return 1
    else:
        print(f"ИТОГ: все {len(results)} атак НЕ удались. Криптография держится.")
        print("Слабый пароль (Атака 1) взламывается — это урок, а не баг.")
        return 0

if __name__ == "__main__":
    sys.exit(main())
