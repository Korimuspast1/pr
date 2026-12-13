# KORIMUS CRYPT v2 — Rust, quantum-resistant

Rust-версия системы шифрования. Быстрее Python в ~100–1000 раз, без сборщика
мусора, с безопасностью памяти (нет buffer overflow, как в C).

## Почему Rust, а не Python

| | Python (прототип) | Rust (этот проект) |
|---|---|---|
| Скорость ChaCha20 на 1 МБ | ~0.5–2 МБ/с (чистый Python) | ~500+ МБ/с (крейт RustCrypto) |
| Память | GC, паузы, утечки возможны | Ownership, нет GC, нет use-after-free |
| Constant-time | сложно гарантировать | `subtle`, `zeroize` из коробки |
| Доверие | интерпретатор, GIL | компилятор, `cargo audit`, `clippy` |
| Для продакшна | нет | да (с аудитированными крейтами) |

Python-прототип (`../korimus_crypt.py`) оставлен как **референс и для тестов**:
формат пакета KCR1 одинаковый, файл из Python расшифровывается в Rust.

## Что внутри

- **ChaCha20-Poly1305 AEAD** (RFC 8439) — 256-битный ключ, 96-битный nonce.
  Быстрее AES-GCM без AES-NI, не боится timing-атак на S-box.
- **HKDF-SHA384 + PBKDF2-HMAC-SHA512 (600 000 итераций)** — пароль → ключ.
  Дорого для GPU/ASIC, брутфорс паролей невыгоден.
- **X25519** (RFC 7748) — обмен ключами, forward secrecy (эфемерный ключ).
- **PQ-подписи на хешах WOTS+/Merkle** (в духе SPHINCS+ FIPS 205 / LMS SP 800-208) —
  **замена ECDSA**. ECDSA ломается Шором (0 бит PQ), хеш-подпись — нет.
- **PQ-KEM на решётках Module-LWE** (учебный, в духе Kyber/ML-KEM FIPS 203) —
  **замена ECDH**. ECDH тоже ломается Шором, решётки — нет.

### ECDSA vs PQ-хеш (почему «лучше» — зависит от угрозы)

| | ECDSA P-256 | PQ-хеш (SHA-256, h=8) |
|---|---|---|
| Публичный ключ | 65 Б | 32 Б |
| Подпись | 64 Б | ~2.2 КБ |
| Классическая стойкость | ~128 бит | ~128 бит |
| Квантовая стойкость | **0 бит (Шор)** | **~128 бит (Гровер)** |
| Скорость | быстро | медленнее, но приемлемо |

ECDSA меньше и быстрее **сегодня**, но умрёт с квантовым компьютером.
PQ-хеш больше, но переживёт его. Для долгоживущих подписей (документы,
архивы, «собери сейчас — расшифруй потом») PQ — единственный вариант.

### X25519 vs PQ-KEM

| | X25519 (ECDH) | PQ-KEM (Module-LWE учебный) |
|---|---|---|
| Ключи | 32 Б | pk 288 Б, sk 320 Б (учебные n=64,k=2) |
| Шифротекст | 32 Б (эфемерный ключ) | 384 Б |
| Квантовая стойкость | 0 бит (Шор) | есть (учебные параметры — слабее ML-KEM-768!) |

⚠️ Учебный PQ-KEM здесь **не для реальных секретов** (n=64 вместо 256).
Для продакшна бери **ML-KEM-768** (FIPS 203) и **ML-DSA-65** (FIPS 204)
из RustCrypto: крейты `ml-kem` и `ml-dsa`. Интерфейс в этом проекте
(`kem_keygen/encaps/decaps`, `pq_sign/verify`) повторяет их API,
поэтому замена — одна функция.

## Сборка

Нужен Rust 1.70+ и интернет (для крейтов с crates.io).

```bash
cd korimus-crypt/rust
cargo build --release
./target/release/korimus-crypt demo
cargo test
```

В этой песочнице Rust не установлен и crates.io недоступен, поэтому
сборка идёт через **GitHub Actions** (`.github/workflows/korimus-rust.yml`):
push в ветку → Actions ставит Rust → `cargo test` → `demo` → артефакт-бинарь.

## Использование (CLI)

```bash
# Демо: шифрование + PQ-подпись + PQ-KEM + сравнение с ECDSA
./target/release/korimus-crypt demo

# Файл по паролю
./target/release/korimus-crypt encrypt secret.txt "мой-пароль" secret.kcr
./target/release/korimus-crypt decrypt secret.kcr "мой-пароль" secret.out

# PQ-подпись (замена ECDSA)
./target/release/korimus-crypt pq-keygen pq-secret.bin pq-public.bin
./target/release/korimus-crypt pq-sign doc.txt pq-secret.bin doc.sig pq-secret2.bin
./target/release/korimus-crypt pq-verify doc.txt pq-public.bin doc.sig
# ⚠️ pq-secret2.bin — НОВОЕ состояние, сохрани его! Старый секрет больше не использовать.

# PQ-KEM (замена ECDH)
./target/release/korimus-crypt kem-keygen kem-public.bin kem-secret.bin
./target/release/korimus-crypt kem-encaps kem-public.bin kem-ct.bin kem-ss.bin
./target/release/korimus-crypt kem-decaps kem-secret.bin kem-ct.bin kem-ss2.bin
```

## Кросс-тест с Python

```bash
# Python шифрует, Rust расшифровывает (и наоборот)
python3 ../korimus_crypt.py encrypt test.txt "пароль" test.kcr
./target/release/korimus-crypt decrypt test.kcr "пароль" test.out
diff test.txt test.out
```

## Честные ограничения

- Не аудитирована, не сертифицирована. Для денег/правовых документов — нет.
- PQ-подпись stateful: потеря нового состояния = повторное использование
  одноразового ключа = подделка. SPHINCS+ решает это stateless-конструкцией
  (FORS), здесь для простоты — stateful как в LMS.
- Учебный PQ-KEM слабее ML-KEM-768. Для продакшна — `ml-kem`/`ml-dsa` крейты.
- Никогда не переиспользуй nonce при одном ключе, не используй слабый пароль.
