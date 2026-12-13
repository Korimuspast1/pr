# KORIMUS CRYPT v3 — Signal PQXDH + CNSA 2.0

Постквантовая гибридная криптосистема на Rust. **Не аудирована.** Для реальных
секретов используйте Signal / age / libsodium, пока этот код не пройдёт внешний аудит.

## Что внутри (всё — боевые крейты и боевая математика, без заглушек)

| Слой | Реализация | Статус |
|---|---|---|
| KEM | X25519 + ML-KEM-1024 (FIPS 203), общий секрет через BLAKE3-XOF | ✅ работает |
| AEAD | XChaCha20-Poly1305 (24-байтная nonce) | ✅ |
| Дерево ключей | BLAKE3 (KDF_RK / KDF_CK / вывод ключей) | ✅ |
| Подписи | Ed25519 + ML-DSA-87 (FIPS 204), проверяются обе | ✅ |
| Double Ratchet | X25519-DH + свежая ML-KEM-1024 инкапсуляция на каждый эпох | ✅ |
| Порог 3-из-5 | DKG без дилера (Pedersen) + Feldman VSS + Лагранж (Ristretto255) | ✅ |
| PIR | RLWE-шифрование вектора выбора, гомоморфное сложение на сервере | ✅ (трафик O(N)) |
| Хранилище ключей | Path ORAM (Z=4, переустановка листа на обращение) | ✅ (без рекурсии) |
| Защита памяти | `zeroize` на всех секретах, `subtle` для сравнений, `#![forbid(unsafe_code)]` | ✅ |

## Чего здесь НЕТ и почему (честно)

- **Пороговая подпись ML-DSA-87** — стандарта не существует; есть только research-схемы.
  Порог сделан для классической половины (Ed25519/X25519-совместимый слой), а PQ-подпись
  остаётся обычной ML-DSA-87. Это осознанный выбор, а не недоделка.
- **TFHE/CKKS целиком** — не влезает в лимиты CI и по объёму это отдельный проект.
  PIR реализован на «учебном» RLWE-слое: математика настоящая, но трафик O(N),
  а не O(√N) как в SealPIR.
- **Полностью `no_std` ядро** — PQ-крейты требуют `alloc`; ядро собрано как wasm32-модуль,
  но `no_std` без аллокатора для ML-KEM/ML-DSA невозможен.
- **«Доказательство» константного времени** — скрипт `scripts/check_ct.sh` это эвристика
  по `objdump`, а не доказательство. Настоящая проверка — dudect/ctgrind на железе.
- **WASM-изоляция** — собирается (`wasm32-unknown-unknown`), но полноценная песочница
  с квотами требует хост-рантайма (wasmtime/wasm-bindgen), которого в CI нет.

## CLI

```bash
cargo build --release
./target/release/korimus-crypt demo            # всё сразу
./target/release/korimus-crypt ratchet-demo    # Double Ratchet, 3 эпоха
./target/release/korimus-crypt threshold-demo  # DKG 3-из-5
./target/release/korimus-crypt pir-demo        # PIR по 32 записям
./target/release/korimus-crypt oram-demo       # Path ORAM
./target/release/korimus-crypt kem-keygen sk.bin pk.bin
./target/release/korimus-crypt kem-encrypt file pk.bin out.kcr3
./target/release/korimus-crypt kem-decrypt out.kcr3 sk.bin plain
./target/release/korimus-crypt sig-keygen sk.bin pk.bin
./target/release/korimus-crypt sign file sk.bin sig.bin
./target/release/korimus-crypt verify file pk.bin sig.bin
```

## CI (GitHub Actions)

Параллельные джобы с кэшем `Swatinem/rust-cache`:

1. `Rust build + test + demo` — сборка, `clippy::pedantic` с `-D`, тесты debug+release, все демо.
2. `Property tests (50k)` — `proptest` с `PROPTEST_CASES=50000`.
3. `cargo-audit` — RustSec-база; именно он нашёл RUSTSEC-2026-0620 в `curve25519-dalek 4.1.3`.
4. `Constant-time heuristic (objdump)` — подсчёт переходов в релизном бинарнике (эвристика).
5. `Benchmarks (criterion)` — PQXDH, подписи, ratchet, порог, PIR.
6. `MIRI` — проверка UB, advisory (`continue-on-error`): крипто-крейты под MIRI очень медленные.
7. `WASM (wasm32)` — сборка ядра под wasm32 с `getrandom` wasm_js-бэкендом.

## Известные ограничения (найдены красной командой)

- Учебный Module-LWE KEM из v2 был сломан (секрет 8 бит вместо 192) — **удалён**,
  заменён на ML-KEM-1024.
- PIR: ошибка знака в ключе и декодирование через `q/2` — пойманы тестами, исправлены.
- ORAM: блоки терялись при коллизии листа — исправлено (уходят в stash).
- Double Ratchet: PQ-блок относился только к первому сообщению эпоха, из-за чего
  доставка не по порядку ломала сессию — теперь PQ-блок часть всего эпоха
  (цена: +1568 Б на сообщение).
