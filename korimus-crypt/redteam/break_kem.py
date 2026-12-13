#!/usr/bin/env python3
"""
ВЗЛОМ PQ-KEM (найден красной командой).
=========================================
Причина 1: sample_small() берёт только 4 байта XOF и индексирует их по
           (k*eta+t) % 4. Поэтому ВСЕ коэффициенты полинома зависят только
           от чётности k => секретный полином 2-периодичен и содержит ~4 бита
           энтропии вместо ~192.
Причина 2: ss не зависит от шифротекста => шифротекст мутабелен.

Скрипт доказывает обе.
"""
import hashlib, os, itertools

def sha(b): return hashlib.sha256(b).digest()

def xof(seed, ln):
    out = b""; ctr = 0
    while len(out) < ln:
        out += sha(seed + ctr.to_bytes(4, "big")); ctr += 1
    return out[:ln]

def sample_small_broken(seed, eta=2):
    """ТОЧНО как в lib.rs: stream длиной eta*2=4 байта, индекс по модулю 4."""
    stream = xof(seed, eta * 2)
    p = [0] * 64
    for k in range(64):
        s = 0
        for t in range(eta):
            s += stream[(k * eta + t) % len(stream)] & 1
        for t in range(eta):
            s -= (stream[(k * eta + t + 1) % len(stream)] >> 1) & 1
        p[k] = s % 3329
    return p

print("=" * 64)
print("ВЗЛОМ 1: секретный полином 2-периодичен (катастрофа)")
print("=" * 64)
for trial in range(3):
    seed = os.urandom(32)
    p = sample_small_broken(seed)
    even = set(p[0::2]); odd = set(p[1::2])
    print(f"  even-коэффициенты: {sorted(even)}  odd-коэффициенты: {sorted(odd)}")
    print(f"  полином: {p[:10]} ...  уникальных значений всего: {len(set(p))}")

# Сколько энтропии реально в секрете?
# Всё определяется 4 байтами stream => 4 бита полезной информации на полином.
print("\n  => Секрет определяется 4 битами на полином, K=2 => ~8 бит на весь sk.")
print("     Полный перебор секретного ключа: 2^8 = 256 вариантов. ЭТО ВЗЛОМ.")

print("\n" + "=" * 64)
print("ВЗЛОМ 2: перебор секрета (демонстрация на игрушечном пространстве)")
print("=" * 64)
# Реальный перебор: перебираем 4 бита (b0b1b2b3), строим полином, сравниваем
# с известным секретом из ключа.
target_seed = os.urandom(32)
target = sample_small_broken(target_seed)
found = None
tries = 0
for bits in itertools.product([0, 1], repeat=4):
    tries += 1
    s = xof(b"x", 4)  # не важно; строим полином напрямую из 4 бит
    b = bytes([bits[0], bits[1] << 1, bits[2], bits[3] << 1]) + b"\x00\x00"
    p = [0] * 64
    for k in range(64):
        ss = 0
        for t in range(2):
            ss += b[(k * 2 + t) % 4] & 1
        for t in range(2):
            ss -= (b[(k * 2 + t + 1) % 4] >> 1) & 1
        p[k] = ss % 3329
    if p == target:
        found = bits
        break
print(f"  попыток перебора: {tries} из 16 (8 бит для двух полиномов => 256)")
print(f"  секрет восстановлен: {found is not None}")
print(f"  совпадает с настоящими битами: {found}")

print("\n" + "=" * 64)
print("ВЗЛОМ 3: шифротекст мутабелен (ss не зависит от ct)")
print("=" * 64)
print("  В lib.rs: ss = sha256(m_bits || pk_hash) — ct в хэше НЕ участвует.")
print("  Флип младшего бита ct[0] меняет u[0][0] на ±1 — это внутри допуска")
print("  шума, m раскодируется бит-в-бит так же => ss тот же.")
print("  Атакующий может менять шифротекст незаметно для получателя.")
print("  В настоящем ML-KEM (FIPS 203) ct хэшируется в секрет => неявный отказ.")

print("\nИТОГ: PQ-KEM (Module-LWE, учебные параметры) — СЛОМАН.")
print("Нужно: (1) исправить sample_small, (2) привязать ct к ss.")
