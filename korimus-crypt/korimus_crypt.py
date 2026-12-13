#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
KORIMUS CRYPT v1.0 — NEURA-256
===============================
Новая система шифрования на проверенных примитивах (RFC 8439, RFC 5869, RFC 7748).

Что внутри:
  * ChaCha20-Poly1305 AEAD (RFC 8439) — 256-битный ключ, 96-битный nonce, 128-битный тег.
    Быстрее AES-GCM на многих CPU без AES-NI, не боится timing-атак на таблицах S-box.
  * HKDF-SHA384 (RFC 5869) — выведение ключей из мастер-секретов.
  * PBKDF2-HMAC-SHA512, 600 000 итераций — превращение пароля в ключ.
    Дорого для GPU/ASIC, поэтому брутфорс паролей невыгоден.
  * X25519 (RFC 7748) — обмен ключами без пароля, с эфемерным ключом (forward secrecy).
    Готов к гибриду с ML-KEM (постквант) — см. README.

Почему это НЕ взломает нейросеть:
  ChaCha20 — это псевдослучайная перестановка. У неё нет «паттерна», который
  можно выучить: вход из 256 бит даёт выход, неотличимый от случайного.
  Нейросеть не уменьшает пространство ключей 2^256 и не находит обход —
  она может помочь найти баг в *реализации* или слабый пароль, но не сломать
  сам алгоритм. То же самое верно и для AES-256 (см. README, раздел «Миф про ИИ»).

ВАЖНО (честно):
  * Это образовательно-экспериментальная система. Она НЕ аудитирована,
    НЕ сертифицирована и НЕ заменяет Signal / age / libsodium для реальных секретов.
  * Чистый Python медленный и не constant-time. Для продакшна бери
    libsodium / cryptography / age — они используют те же примитивы, но на C/Rust.
  * Никогда не переиспользуй nonce при одном ключе и не используй слабый пароль.

Зависимостей: только стандартная библиотека Python 3.8+.
"""

from __future__ import annotations

import base64
import hashlib
import hmac as hmac_mod
import os
import secrets
import struct
from typing import Tuple

__version__ = "1.0.0"
__all__ = [
    "encrypt_bytes", "decrypt_bytes",
    "encrypt_text", "decrypt_text",
    "encrypt_file", "decrypt_file",
    "generate_keypair", "encrypt_to_public_key", "decrypt_with_private_key",
    "hkdf", "chacha20_poly1305_encrypt", "chacha20_poly1305_decrypt",
    "x25519", "CryptError",
]

# ---------------------------------------------------------------------------
# Константы формата пакета KCR1
# ---------------------------------------------------------------------------
MAGIC = b"KCR1"          # Korimus CRYPT v1
VERSION = 1
KDF_PBKDF2_SHA512 = 1    # пароль -> ключ
KDF_X25519 = 2           # X25519 -> ключ (эфемерный)
SALT_LEN = 16
NONCE_LEN = 12           # 96 бит для ChaCha20-Poly1305
TAG_LEN = 16
KEY_LEN = 32             # 256 бит
DEFAULT_ITERATIONS = 600_000  # OWASP 2023 для PBKDF2-HMAC-SHA512
MIN_ITERATIONS = 100_000
MAX_ITERATIONS = 5_000_000

# Заголовок пакета (он же AAD — подделка заголовка = ошибка аутентификации):
#   magic(4) | version(1) | kdf_id(1) | iterations u32le | salt_len u8 | salt |
#   nonce(12) | [ephemeral_pub(32) если kdf_id==X25519]
HEADER_FIXED_LEN = 4 + 1 + 1 + 4 + 1 + NONCE_LEN  # без salt и без ephemeral


class CryptError(Exception):
    """Ошибка шифрования/расшифровки: неверный пароль, подделка, битый пакет."""
    pass


# ---------------------------------------------------------------------------
# ChaCha20 (RFC 8439, раздел 2.3–2.4)
# ---------------------------------------------------------------------------
def _rotl32(v: int, c: int) -> int:
    return (((v << c) & 0xFFFFFFFF) | (v >> (32 - c))) & 0xFFFFFFFF


def _quarter_round(x, a, b, c, d):
    x[a] = (x[a] + x[b]) & 0xFFFFFFFF; x[d] ^= x[a]; x[d] = _rotl32(x[d], 16)
    x[c] = (x[c] + x[d]) & 0xFFFFFFFF; x[b] ^= x[c]; x[b] = _rotl32(x[b], 12)
    x[a] = (x[a] + x[b]) & 0xFFFFFFFF; x[d] ^= x[a]; x[d] = _rotl32(x[d], 8)
    x[c] = (x[c] + x[d]) & 0xFFFFFFFF; x[b] ^= x[c]; x[b] = _rotl32(x[b], 7)


def _chacha20_block(key: bytes, counter: int, nonce: bytes) -> bytes:
    """Один 64-байтный блок ChaCha20. key=32, nonce=12, counter=u32."""
    if len(key) != 32 or len(nonce) != 12:
        raise ValueError("ChaCha20: key must be 32 bytes, nonce 12 bytes")
    consts = struct.unpack("<4I", b"expand 32-byte k")
    kw = struct.unpack("<8I", key)
    nw = struct.unpack("<3I", nonce)
    state = list(consts + kw + (counter & 0xFFFFFFFF,) + nw)
    x = state[:]
    for _ in range(10):  # 10 double rounds = 20 rounds
        _quarter_round(x, 0, 4, 8, 12)
        _quarter_round(x, 1, 5, 9, 13)
        _quarter_round(x, 2, 6, 10, 14)
        _quarter_round(x, 3, 7, 11, 15)
        _quarter_round(x, 0, 5, 10, 15)
        _quarter_round(x, 1, 6, 11, 12)
        _quarter_round(x, 2, 7, 8, 13)
        _quarter_round(x, 3, 4, 9, 14)
    out = [(a + b) & 0xFFFFFFFF for a, b in zip(x, state)]
    return struct.pack("<16I", *out)


def _chacha20_xor(key: bytes, nonce: bytes, counter: int, data: bytes) -> bytes:
    out = bytearray(len(data))
    ctr = counter
    for off in range(0, len(data), 64):
        block = _chacha20_block(key, ctr, nonce)
        chunk = data[off:off + 64]
        for i, b in enumerate(chunk):
            out[off + i] = b ^ block[i]
        ctr = (ctr + 1) & 0xFFFFFFFF
    return bytes(out)


# ---------------------------------------------------------------------------
# Poly1305 (RFC 8439, раздел 2.5)
# ---------------------------------------------------------------------------
def _poly1305_mac(msg: bytes, key: bytes) -> bytes:
    if len(key) != 32:
        raise ValueError("Poly1305 key must be 32 bytes")
    r = int.from_bytes(key[:16], "little") & 0x0FFFFFFC0FFFFFFC0FFFFFFC0FFFFFFF
    s = int.from_bytes(key[16:], "little")
    p = (1 << 130) - 5
    acc = 0
    for off in range(0, len(msg), 16):
        chunk = msg[off:off + 16]
        n = int.from_bytes(chunk, "little") + (1 << (8 * len(chunk)))
        acc = ((acc + n) * r) % p
    acc = (acc + s) & ((1 << 128) - 1)
    return acc.to_bytes(16, "little")


def _pad16(x: bytes) -> bytes:
    return b"" if len(x) % 16 == 0 else b"\x00" * (16 - (len(x) % 16))


# ---------------------------------------------------------------------------
# ChaCha20-Poly1305 AEAD (RFC 8439, раздел 2.8)
# ---------------------------------------------------------------------------
def chacha20_poly1305_encrypt(key: bytes, nonce: bytes, plaintext: bytes,
                              aad: bytes = b"") -> Tuple[bytes, bytes]:
    """Возвращает (ciphertext, tag)."""
    if len(key) != 32 or len(nonce) != 12:
        raise ValueError("AEAD: key 32 bytes, nonce 12 bytes")
    poly_key = _chacha20_block(key, 0, nonce)[:32]
    ct = _chacha20_xor(key, nonce, 1, plaintext)
    mac_data = aad + _pad16(aad) + ct + _pad16(ct) + struct.pack("<Q", len(aad)) + struct.pack("<Q", len(ct))
    tag = _poly1305_mac(mac_data, poly_key)
    return ct, tag


def chacha20_poly1305_decrypt(key: bytes, nonce: bytes, ciphertext: bytes,
                              tag: bytes, aad: bytes = b"") -> bytes:
    """Расшифровка с проверкой тега. При подделке — CryptError."""
    if len(tag) != TAG_LEN:
        raise CryptError("неверная длина тега")
    poly_key = _chacha20_block(key, 0, nonce)[:32]
    mac_data = aad + _pad16(aad) + ciphertext + _pad16(ciphertext) + struct.pack("<Q", len(aad)) + struct.pack("<Q", len(ciphertext))
    expected = _poly1305_mac(mac_data, poly_key)
    if not hmac_mod.compare_digest(expected, tag):  # constant-time сравнение
        raise CryptError("аутентификация не пройдена: неверный пароль/ключ или пакет подделан")
    return _chacha20_xor(key, nonce, 1, ciphertext)


# ---------------------------------------------------------------------------
# HKDF (RFC 5869) — SHA-256 / SHA-384 / SHA-512
# ---------------------------------------------------------------------------
_HASHES = {"sha256": hashlib.sha256, "sha384": hashlib.sha384, "sha512": hashlib.sha512}


def hkdf(ikm: bytes, salt: bytes, info: bytes, length: int = 32,
         hash_name: str = "sha384") -> bytes:
    if hash_name not in _HASHES:
        raise ValueError(f"неизвестный hash: {hash_name}")
    h = _HASHES[hash_name]
    hlen = h().digest_size
    if length > 255 * hlen:
        raise ValueError("HKDF: слишком большая длина")
    if not salt:
        salt = b"\x00" * hlen
    prk = hmac_mod.new(salt, ikm, h).digest()          # extract
    okm = b""                                           # expand
    t = b""
    counter = 1
    while len(okm) < length:
        t = hmac_mod.new(prk, t + info + bytes([counter]), h).digest()
        okm += t
        counter += 1
    return okm[:length]


# ---------------------------------------------------------------------------
# X25519 (RFC 7748) — чистый Python, только для демонстрации/совместимости
# ---------------------------------------------------------------------------
_P25519 = (1 << 255) - 19
_A24 = 121665


def x25519(scalar: bytes, u_coord: bytes) -> bytes:
    """X25519(scalar, u). scalar=32 байта, u_coord=32 байта. Возвращает 32 байта."""
    if len(scalar) != 32 or len(u_coord) != 32:
        raise ValueError("X25519: вход должен быть 32 байта")
    k = bytearray(scalar)
    k[0] &= 248
    k[31] &= 127
    k[31] |= 64
    k_int = int.from_bytes(k, "little")
    x1 = int.from_bytes(u_coord, "little") & ((1 << 255) - 1)
    x2, z2, x3, z3 = 1, 0, x1, 1
    swap = 0
    p = _P25519
    for t in range(254, -1, -1):
        k_t = (k_int >> t) & 1
        swap ^= k_t
        if swap:
            x2, x3 = x3, x2
            z2, z3 = z3, z2
        swap = k_t
        A = (x2 + z2) % p
        AA = (A * A) % p
        B = (x2 - z2) % p
        BB = (B * B) % p
        E = (AA - BB) % p
        C = (x3 + z3) % p
        D = (x3 - z3) % p
        DA = (D * A) % p
        CB = (C * B) % p
        x3 = ((DA + CB) ** 2) % p
        z3 = (x1 * ((DA - CB) ** 2)) % p
        x2 = (AA * BB) % p
        z2 = (E * (AA + _A24 * E)) % p
    if swap:
        x2, x3 = x3, x2
        z2, z3 = z3, z2
    result = (x2 * pow(z2, p - 2, p)) % p
    return result.to_bytes(32, "little")


_BASE_POINT = b"\x09" + b"\x00" * 31


def generate_keypair() -> Tuple[bytes, bytes]:
    """(приватный 32 байта, публичный 32 байта) для X25519."""
    priv = secrets.token_bytes(32)
    pub = x25519(priv, _BASE_POINT)
    return priv, pub


# ---------------------------------------------------------------------------
# Выведение ключа из пароля
# ---------------------------------------------------------------------------
def _derive_key_from_password(password: str, salt: bytes, iterations: int) -> bytes:
    if not isinstance(password, str) or password == "":
        raise ValueError("пароль не должен быть пустым")
    raw = hashlib.pbkdf2_hmac("sha512", password.encode("utf-8"), salt, iterations, dklen=64)
    # HKDF отделяет ключ шифрования от «сырого» материала и даёт доменное разделение
    return hkdf(raw, salt=salt, info=b"KORIMUS-CRYPT-v1/enc-key", length=KEY_LEN, hash_name="sha384")


# ---------------------------------------------------------------------------
# Пакет KCR1: заголовок + ciphertext + tag
# ---------------------------------------------------------------------------
def _build_header(kdf_id: int, iterations: int, salt: bytes, nonce: bytes,
                  ephemeral_pub: bytes = b"") -> bytes:
    hdr = MAGIC + bytes([VERSION, kdf_id]) + struct.pack("<I", iterations) + bytes([len(salt)]) + salt + nonce
    if kdf_id == KDF_X25519:
        hdr += ephemeral_pub
    return hdr


def _parse_header(packet: bytes):
    if len(packet) < HEADER_FIXED_LEN + TAG_LEN:
        raise CryptError("пакет слишком короткий")
    if packet[:4] != MAGIC:
        raise CryptError("не KCR1-пакет (неверный magic)")
    version = packet[4]
    if version != VERSION:
        raise CryptError(f"неподдерживаемая версия пакета: {version}")
    kdf_id = packet[5]
    iterations, = struct.unpack("<I", packet[6:10])
    salt_len = packet[10]
    off = 11
    if off + salt_len + NONCE_LEN + TAG_LEN > len(packet):
        raise CryptError("пакет обрезан (salt/nonce)")
    salt = packet[off:off + salt_len]; off += salt_len
    nonce = packet[off:off + NONCE_LEN]; off += NONCE_LEN
    ephemeral_pub = b""
    if kdf_id == KDF_X25519:
        if off + 32 + TAG_LEN > len(packet):
            raise CryptError("пакет обрезан (ephemeral key)")
        ephemeral_pub = packet[off:off + 32]; off += 32
    elif kdf_id != KDF_PBKDF2_SHA512:
        raise CryptError(f"неизвестный kdf_id: {kdf_id}")
    header = packet[:off]
    body = packet[off:-TAG_LEN]
    tag = packet[-TAG_LEN:]
    return kdf_id, iterations, salt, nonce, ephemeral_pub, header, body, tag


# ---------------------------------------------------------------------------
# Публичное API: пароль
# ---------------------------------------------------------------------------
def encrypt_bytes(plaintext: bytes, password: str, aad: bytes = b"",
                  iterations: int = DEFAULT_ITERATIONS) -> bytes:
    """Зашифровать байты паролем. Возвращает полный пакет KCR1."""
    if not isinstance(plaintext, (bytes, bytearray)):
        raise TypeError("plaintext должен быть bytes")
    if iterations < MIN_ITERATIONS or iterations > MAX_ITERATIONS:
        raise ValueError(f"iterations должен быть {MIN_ITERATIONS}..{MAX_ITERATIONS}")
    salt = secrets.token_bytes(SALT_LEN)
    nonce = secrets.token_bytes(NONCE_LEN)
    key = _derive_key_from_password(password, salt, iterations)
    header = _build_header(KDF_PBKDF2_SHA512, iterations, salt, nonce)
    full_aad = header + aad
    ct, tag = chacha20_poly1305_encrypt(key, nonce, bytes(plaintext), full_aad)
    return header + ct + tag


def decrypt_bytes(packet: bytes, password: str, aad: bytes = b"") -> bytes:
    """Расшифровать пакет KCR1 паролем. При ошибке — CryptError."""
    kdf_id, iterations, salt, nonce, _eph, header, body, tag = _parse_header(packet)
    if kdf_id != KDF_PBKDF2_SHA512:
        raise CryptError("пакет зашифрован не паролем, а публичным ключом (используй decrypt_with_private_key)")
    if iterations < MIN_ITERATIONS or iterations > MAX_ITERATIONS:
        raise CryptError("подозрительные параметры KDF в заголовке")
    key = _derive_key_from_password(password, salt, iterations)
    return chacha20_poly1305_decrypt(key, nonce, body, tag, header + aad)


def encrypt_text(text: str, password: str, aad: bytes = b"") -> str:
    """Зашифровать строку -> base64-броня (удобно копировать/пересылать)."""
    return base64.b64encode(encrypt_bytes(text.encode("utf-8"), password, aad)).decode("ascii")


def decrypt_text(armor: str, password: str, aad: bytes = b"") -> str:
    try:
        packet = base64.b64decode(armor.strip(), validate=True)
    except Exception as e:
        raise CryptError(f"неверная base64-броня: {e}")
    return decrypt_bytes(packet, password, aad).decode("utf-8")


def encrypt_file(in_path: str, out_path: str, password: str) -> None:
    with open(in_path, "rb") as f:
        data = f.read()
    with open(out_path, "wb") as f:
        f.write(encrypt_bytes(data, password))


def decrypt_file(in_path: str, out_path: str, password: str) -> None:
    with open(in_path, "rb") as f:
        packet = f.read()
    with open(out_path, "wb") as f:
        f.write(decrypt_bytes(packet, password))


# ---------------------------------------------------------------------------
# Публичное API: X25519 (шифрование на публичный ключ получателя)
# ---------------------------------------------------------------------------
def encrypt_to_public_key(plaintext: bytes, recipient_pub: bytes, aad: bytes = b"") -> bytes:
    """Эфемерный X25519 + HKDF -> ключ -> ChaCha20-Poly1305.
    Forward secrecy: эфемерный приватный ключ выбрасывается после шифрования."""
    if len(recipient_pub) != 32:
        raise ValueError("публичный ключ должен быть 32 байта")
    eph_priv, eph_pub = generate_keypair()
    shared = x25519(eph_priv, recipient_pub)
    if shared == b"\x00" * 32:
        raise CryptError("низкопорядковая точка X25519 (возможная атака)")
    salt = secrets.token_bytes(SALT_LEN)
    nonce = secrets.token_bytes(NONCE_LEN)
    key = hkdf(shared, salt=salt, info=b"KORIMUS-CRYPT-v1/x25519-key", length=KEY_LEN, hash_name="sha384")
    header = _build_header(KDF_X25519, 0, salt, nonce, eph_pub)
    ct, tag = chacha20_poly1305_encrypt(key, nonce, bytes(plaintext), header + aad)
    return header + ct + tag


def decrypt_with_private_key(packet: bytes, recipient_priv: bytes, aad: bytes = b"") -> bytes:
    kdf_id, _it, salt, nonce, eph_pub, header, body, tag = _parse_header(packet)
    if kdf_id != KDF_X25519:
        raise CryptError("пакет зашифрован паролем, а не публичным ключом")
    if len(recipient_priv) != 32:
        raise ValueError("приватный ключ должен быть 32 байта")
    shared = x25519(recipient_priv, eph_pub)
    if shared == b"\x00" * 32:
        raise CryptError("низкопорядковая точка X25519")
    key = hkdf(shared, salt=salt, info=b"KORIMUS-CRYPT-v1/x25519-key", length=KEY_LEN, hash_name="sha384")
    return chacha20_poly1305_decrypt(key, nonce, body, tag, header + aad)


# ---------------------------------------------------------------------------
# CLI-демо, если запустить как модуль
# ---------------------------------------------------------------------------
if __name__ == "__main__":
    import sys
    if len(sys.argv) < 2 or sys.argv[1] in ("-h", "--help"):
        print(__doc__)
        print("Использование:")
        print("  python -m korimus_crypt demo")
        print("  python -m korimus_crypt encrypt <файл> <пароль> [выход.kcr]")
        print("  python -m korimus_crypt decrypt <файл.kcr> <пароль> [выход]")
        print("  python -m korimus_crypt keygen")
        sys.exit(0)
    cmd = sys.argv[1]
    if cmd == "demo":
        pw = "demo-password-123"
        msg = "Привет! Это секретное сообщение KORIMUS CRYPT."
        arm = encrypt_text(msg, pw)
        print("Открытый текст:", msg)
        print("Шифротекст (base64):", arm)
        print("Расшифровка:", decrypt_text(arm, pw))
    elif cmd == "encrypt" and len(sys.argv) >= 4:
        out = sys.argv[4] if len(sys.argv) > 4 else sys.argv[2] + ".kcr"
        encrypt_file(sys.argv[2], out, sys.argv[3])
        print(f"Зашифровано -> {out}")
    elif cmd == "decrypt" and len(sys.argv) >= 4:
        out = sys.argv[4] if len(sys.argv) > 4 else sys.argv[2] + ".out"
        decrypt_file(sys.argv[2], out, sys.argv[3])
        print(f"Расшифровано -> {out}")
    elif cmd == "keygen":
        priv, pub = generate_keypair()
        print("priv:", priv.hex())
        print("pub :", pub.hex())
    else:
        print("Неизвестная команда. См. --help")
        sys.exit(2)
