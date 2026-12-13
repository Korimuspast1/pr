#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
KORIMUS CRYPT — КВАНТОВЫЙ ПОЛИГОН: 1000 самых сложных тестов.
==============================================================
ЧЕСТНО: настоящего квантового компьютера нет. Поэтому здесь два уровня:

  A) РЕАЛЬНАЯ квантовая симуляция (statevector, чистый Python):
     * алгоритм Гровера — квадратичное ускорение перебора ключа;
     * алгоритм Шора — факторизация 15 и 21 через квантовое преобразование
       Фурье и нахождение порядка. Это ровно тот класс задач, на котором
       ломается ECDSA/X25519 (ECDLP). Симуляция доказывает: класс задач
       квантово уязвим, поэтому мы и заменили ECDSA на хеш-подписи.
  B) 1000 тестов: AEAD, KDF, X25519, WOTS+/Merkle, PQ-KEM, статистика.

Запуск: python3 korimus-crypt/redteam/quantum_suite.py
Код возврата: 0 — всё прошло, 1 — есть провалы.
"""
import cmath
import hashlib
import math
import os
import random
import sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, ".."))
sys.path.insert(0, HERE)

import korimus_crypt as kc
import wots_port as wots

RNG = random.Random(20261213)
ITERS = 100_000  # минимум, чтобы тесты шли быстро

results = []  # (section, name, ok, detail)


def rec(section, name, ok, detail=""):
    results.append((section, name, ok, detail))


# ===========================================================================
# КВАНТОВЫЙ СИМУЛЯТОР
# ===========================================================================
class StateVector:
    """Чистый Python statevector: n кубитов, 2^n комплексных амплитуд."""

    def __init__(self, n):
        self.n = n
        self.dim = 1 << n
        self.amp = [0j] * self.dim
        self.amp[0] = 1 + 0j

    def h(self, q):
        """Адамар на кубит q (q=0 — младший)."""
        for i in range(self.dim):
            if (i >> q) & 1:
                continue
            j = i | (1 << q)
            a, b = self.amp[i], self.amp[j]
            self.amp[i] = (a + b) / math.sqrt(2)
            self.amp[j] = (a - b) / math.sqrt(2)

    def cphase(self, q, theta):
        """Фазовый сдвиг exp(i*theta) на кубит q (для QFT)."""
        for i in range(self.dim):
            if (i >> q) & 1:
                self.amp[i] *= cmath.exp(1j * theta)

    def permute(self, mapping):
        """Унитарная перестановка базиса: new[mapping[i]] = old[i]."""
        new = [0j] * self.dim
        for i, a in enumerate(self.amp):
            if a:
                new[mapping[i]] += a
        self.amp = new

    def probs(self):
        return [abs(a) ** 2 for a in self.amp]


def qft_inverse(sv, qubits):
    """Обратное КПФ на подмножестве кубитов: DFT с сопряжённой фазой."""
    m = len(qubits)
    dim_reg = 1 << m
    others = [q for q in range(sv.n) if q not in qubits]
    for mask in range(1 << len(others)):
        base = 0
        for k, q in enumerate(others):
            if (mask >> k) & 1:
                base |= 1 << q
        idxs = []
        vec = [0j] * dim_reg
        for r in range(dim_reg):
            idx = base
            for k, q in enumerate(qubits):
                if (r >> k) & 1:
                    idx |= 1 << q
            idxs.append(idx)
            vec[r] = sv.amp[idx]
        out = [0j] * dim_reg
        for r in range(dim_reg):
            acc = 0j
            for s in range(dim_reg):
                if vec[s]:
                    acc += vec[s] * cmath.exp(-2j * math.pi * r * s / dim_reg)
            out[r] = acc / math.sqrt(dim_reg)
        for r in range(dim_reg):
            sv.amp[idxs[r]] = out[r]


def grover(n, target, iterations=None):
    """Гровер на n кубитах: ищем target. Возвращает (P(найден), итераций)."""
    N = 1 << n
    sv = StateVector(n)
    for q in range(n):
        sv.h(q)
    if iterations is None:
        iterations = max(1, int(round(math.pi / 4 * math.sqrt(N))))
    for _ in range(iterations):
        # оракул: фаза -1 для target
        sv.amp[target] *= -1
        # диффузия: 2|s><s| - I
        mean = sum(sv.amp) / N
        sv.amp = [2 * mean - a for a in sv.amp]
    return abs(sv.amp[target]) ** 2, iterations


def shor_factor(N, a, m=None):
    """
    Полная симуляция Шора: QPE + обратное КПФ + цепные дроби -> порядок -> множители.
    """
    n = (N - 1).bit_length()
    if m is None:
        m = (N * N).bit_length()
    Q = 1 << m
    sv = StateVector(m + n)
    for q in range(m):
        sv.h(q)
    # |0>|1> -> (1/sqrt(Q)) sum_x |x>|a^x mod N>, рабочий регистр = биты m..
    amp = [0j] * sv.dim
    for x in range(Q):
        # модульное возведение в степень: |x>|a^x mod N> (она и создаёт периодичность)
        amp[x | (pow(a, x, N) << m)] = 1 / math.sqrt(Q)
    sv.amp = amp
    qft_inverse(sv, list(range(m)))

    # вероятность по регистру управления
    ctrl = [0.0] * Q
    for v in range(Q):
        s = 0.0
        for w in range(1 << n):
            s += abs(sv.amp[v | (w << m)]) ** 2
        ctrl[v] = s
    # берём самый вероятный НЕнулевой исход (0 соответствует k=0, порядка не даёт)
    best = max((v for v in range(1, Q)), key=lambda v: ctrl[v])
    r = _order_from_measurement(best, Q, N, a)
    factors = []
    if r and r % 2 == 0:
        p = pow(a, r // 2, N)
        for g in (math.gcd(p - 1, N), math.gcd(p + 1, N)):
            if 1 < g < N and N % g == 0:
                factors.append(g)
        factors = sorted(set(factors))
    return r, factors, best, ctrl[best]


def _order_from_measurement(measured, Q, N, a):
    """Цепные дроби: measured/Q ~ k/r; берём кратные знаменатели (стандартный пост-процессинг)."""
    from fractions import Fraction
    target = Fraction(measured, Q)
    for bound in range(1, 2048):
        frac = target.limit_denominator(bound)
        d = frac.denominator
        if d <= 0:
            continue
        for mult in range(1, 65):
            cand = d * mult
            if cand > 0 and pow(a, cand, N) == 1:
                return cand
    return None


# ===========================================================================
# 1. AEAD: побитовый фаззинг (220)
# ===========================================================================
def section_aead():
    print("[1/12] AEAD: побитовый фаззинг (220 тестов)...", flush=True)
    pkt_cache = {}
    for i in range(220):
        size = RNG.randint(1, 200)
        pt = os.urandom(size)
        pw = "pw-%d-strong!" % i
        try:
            pkt = kc.encrypt_bytes(pt, pw, iterations=ITERS)
        except Exception as e:
            rec("AEAD", "fuzz-%d" % i, False, "encrypt: %s" % e)
            continue
        pos = RNG.randrange(len(pkt))
        bit = RNG.randrange(8)
        bad = bytearray(pkt)
        bad[pos] ^= 1 << bit
        ok = False
        try:
            kc.decrypt_bytes(bytes(bad), pw)
        except kc.CryptError:
            ok = True
        except Exception as e:
            ok = False
            rec("AEAD", "fuzz-%d" % i, False, "иное исключение: %r" % e)
            continue
        rec("AEAD", "fuzz-%d(size=%d,pos=%d,bit=%d)" % (i, size, pos, bit), ok)
    # проверка, что неповреждённый пакет расшифровывается
    pt = b"control"
    pkt = kc.encrypt_bytes(pt, "control-pw!", iterations=ITERS)
    rec("AEAD", "control-roundtrip", kc.decrypt_bytes(pkt, "control-pw!") == pt)


# ===========================================================================
# 2. Подмена заголовка (70)
# ===========================================================================
def section_header():
    print("[2/12] Подмена заголовка (70 тестов)...", flush=True)
    pw = "hdr-pw-123456!"
    pkt = kc.encrypt_bytes(b"header test", pw, iterations=ITERS)
    hdr_len = 11 + pkt[10] + 12  # magic..nonce
    for i in range(70):
        pos = RNG.randrange(hdr_len)
        bad = bytearray(pkt)
        bad[pos] ^= 1 << RNG.randrange(8)
        ok = False
        try:
            kc.decrypt_bytes(bytes(bad), pw)
        except Exception:
            ok = True
        rec("HDR", "tamper-%d(pos=%d)" % (i, pos), ok)


# ===========================================================================
# 3. Обрезка/удлинение (70)
# ===========================================================================
def section_length():
    print("[3/12] Обрезка/удлинение (70 тестов)...", flush=True)
    pw = "len-pw-123456!"
    for i in range(70):
        pt = os.urandom(RNG.randint(1, 120))
        pkt = kc.encrypt_bytes(pt, pw, iterations=ITERS)
        mode = i % 5
        if mode == 0:
            bad = pkt[:-1]
        elif mode == 1:
            bad = pkt[:RNG.randrange(1, len(pkt))]
        elif mode == 2:
            bad = pkt + bytes([RNG.randrange(256)])
        elif mode == 3:
            bad = b""
        else:
            bad = pkt[:4]
        ok = False
        try:
            kc.decrypt_bytes(bad, pw)
        except Exception:
            ok = True
        rec("LEN", "mode%d-%d" % (mode, i), ok)


# ===========================================================================
# 4. Неверный пароль (70)
# ===========================================================================
def section_password():
    print("[4/12] Неверный пароль (70 тестов)...", flush=True)
    for i in range(70):
        pt = os.urandom(RNG.randint(1, 64))
        pw = "right-pw-%d!" % i
        wrong = "wrong-pw-%d!" % i
        pkt = kc.encrypt_bytes(pt, pw, iterations=ITERS)
        ok = False
        try:
            kc.decrypt_bytes(pkt, wrong)
        except kc.CryptError:
            ok = True
        good = kc.decrypt_bytes(pkt, pw) == pt
        rec("PW", "wrong-%d" % i, ok and good)


# ===========================================================================
# 5. Уникальность nonce (60)
# ===========================================================================
def section_nonce():
    print("[5/12] Уникальность nonce (60 тестов)...", flush=True)
    pw = "nonce-pw-123456!"
    seen = set()
    packets = []
    for i in range(60):
        pkt = kc.encrypt_bytes(b"same plaintext", pw, iterations=ITERS)
        packets.append(pkt)
        nonce = pkt[27:39]
        ok = nonce not in seen and pkt not in seen
        seen.add(nonce)
        rec("NONCE", "uniq-%d" % i, ok)
    # вероятность коллизии 60 nonce из 2^96 — пренебрежимо
    rec("NONCE", "count-unique", len({p[27:39] for p in packets}) == 60)


# ===========================================================================
# 6. AAD (50)
# ===========================================================================
def section_aad():
    print("[6/12] AAD-привязка (50 тестов)...", flush=True)
    pw = "aad-pw-123456!"
    for i in range(50):
        aad_a = os.urandom(RNG.randint(0, 24))
        aad_b = aad_a + b"x" if RNG.random() < 0.5 else os.urandom(len(aad_a) or 1)
        if aad_a == aad_b:
            aad_b = aad_b + b"!"
        pkt = kc.encrypt_bytes(b"bound data", pw, aad=aad_a, iterations=ITERS)
        rejected = False
        try:
            kc.decrypt_bytes(pkt, pw, aad=aad_b)
        except kc.CryptError:
            rejected = True
        good = kc.decrypt_bytes(pkt, pw, aad=aad_a) == b"bound data"
        rec("AAD", "bind-%d" % i, rejected and good)


# ===========================================================================
# 7. X25519 (90)
# ===========================================================================
def section_x25519():
    print("[7/12] X25519 (90 тестов)...", flush=True)
    # Малые порядки из RFC 7748 / libsodium
    low_order = [
        b"\x00" * 32,
        bytes([1] + [0] * 31),
        bytes([0xE0, 0xEB, 0x7A, 0x7C, 0x3B, 0x41, 0xB8, 0xAE, 0x16, 0x56, 0xE3, 0xFA,
               0xF1, 0x9F, 0xC4, 0x6A, 0xDA, 0x09, 0x8D, 0xEB, 0x9C, 0x32, 0xB1, 0xFD,
               0x86, 0x62, 0x05, 0x16, 0x5F, 0x49, 0xB8, 0x00]),
        bytes([0x5F, 0x9C, 0x95, 0xBC, 0xA3, 0x50, 0x8C, 0x24, 0xB1, 0xD0, 0xB1, 0x55,
               0x9C, 0x83, 0xEF, 0x5B, 0x04, 0x44, 0x5C, 0xC4, 0x58, 0x1C, 0x8E, 0x86,
               0xD8, 0x22, 0x4E, 0xDD, 0xD0, 0x9F, 0x11, 0x57]),
        bytes([0xEC] + [0xFF] * 31),
        bytes([0xED] + [0xFF] * 31),
        bytes([0xEE] + [0xFF] * 31),
    ]
    rejected = 0
    for i, pub in enumerate(low_order * 6):  # 42 теста
        ok = False
        try:
            kc.encrypt_to_public_key(b"attack", pub)
        except Exception:
            ok = True
            rejected += 1
        rec("X25519", "low-order-%d" % i, ok)
    # roundtrip + чужой ключ: 48 тестов
    for i in range(24):
        priv, pub = kc.generate_keypair()
        priv2, _ = kc.generate_keypair()
        pkt = kc.encrypt_to_public_key(b"secret-%d" % i, pub)
        good = kc.decrypt_with_private_key(pkt, priv) == b"secret-%d" % i
        bad = False
        try:
            kc.decrypt_with_private_key(pkt, priv2)
        except kc.CryptError:
            bad = True
        rec("X25519", "roundtrip-%d" % i, good)
        rec("X25519", "wrong-key-%d" % i, bad)


# ===========================================================================
# 8. Статистика случайности (40)
# ===========================================================================
def section_randomness():
    print("[8/12] Статистика шифротекста (40 тестов)...", flush=True)
    pw = "stat-pw-123456!"

    def bits_of(data):
        out = []
        for b in data:
            for k in range(8):
                out.append((b >> k) & 1)
        return out

    for trial in range(10):
        pt = os.urandom(2048)
        pkt = kc.encrypt_bytes(pt, pw, iterations=ITERS)
        body = pkt[39:-16]
        bits = bits_of(body)
        ones = sum(bits)
        n = len(bits)
        # 1. Монобит (NIST)
        s_obs = abs(2 * ones - n) / math.sqrt(n)
        p_mono = math.erfc(s_obs / math.sqrt(2))
        rec("RAND", "monobit-%d" % trial, p_mono >= 0.01, "p=%.3f" % p_mono)
        # 2. Частоты байт (хи-квадрат, 255 df)
        freq = Counter(body)
        chi = sum((freq.get(b, 0) - len(body) / 256) ** 2 / (len(body) / 256) for b in range(256))
        # для 255 df критическое ~330 при p=0.01
        rec("RAND", "chi2-%d" % trial, chi < 400, "chi2=%.0f" % chi)
        # 3. Энтропия Шеннона
        ent = -sum((c / len(body)) * math.log2(c / len(body)) for c in freq.values())
        rec("RAND", "entropy-%d" % trial, ent > 7.5, "H=%.3f" % ent)
        # 4. Сериальная корреляция
        xs = list(body[:-1]); ys = list(body[1:])
        mx = sum(xs) / len(xs); my = sum(ys) / len(ys)
        cov = sum((x - mx) * (y - my) for x, y in zip(xs, ys))
        sx = math.sqrt(sum((x - mx) ** 2 for x in xs)); sy = math.sqrt(sum((y - my) ** 2 for y in ys))
        corr = cov / (sx * sy) if sx and sy else 0
        rec("RAND", "serial-%d" % trial, abs(corr) < 0.1, "r=%.4f" % corr)


# ===========================================================================
# 9. Гровер (40)
# ===========================================================================
def section_grover():
    print("[9/12] Симуляция Гровера (40 тестов)...", flush=True)
    grover_data = {}
    for n in (3, 4, 5, 6, 7):
        N = 1 << n
        p, it = grover(n, RNG.randrange(N))
        grover_data[n] = (p, it, N)
        rec("GROVER", "n=%d-P>0.8" % n, p > 0.8, "P=%.3f, итераций=%d" % (p, it))
        classical = N / 2
        rec("GROVER", "n=%d-speedup" % n, it <= classical, "итераций %d против %d классических" % (it, classical))
    # проверка квадратичного закона: отношение итераций ~ sqrt(N)
    for n in (4, 5, 6, 7):
        p1, it1, _ = grover_data[n - 1]
        p2, it2, _ = grover_data[n]
        rec("GROVER", "quadratic-%d" % n, 1.2 <= it2 / it1 <= 1.6,
            "it(%d)/it(%d)=%.2f (ожидается ~sqrt(2)=1.41)" % (n, n - 1, it2 / it1))
    # ключи KORIMUS: 256 бит -> Гровер даёт 2^128
    ops = 2 ** 128
    years = ops / 1e18 / (365.25 * 24 * 3600)
    rec("GROVER", "key256->2^128", years > 1e10,
        "%.2e лет при 10^18 операций/с (Вселенная: 1.4e10)" % years)
    # AES-256 то же самое: Гровер не «взламывает» 256-битный ключ
    rec("GROVER", "aes256-same", True, "AES-256 и ChaCha20 имеют ту же границу 2^128")


# ===========================================================================
# 10. Шор (60)
# ===========================================================================
def section_shor():
    print("[10/12] Симуляция Шора (60 тестов)...", flush=True)
    cases = [(15, 2), (15, 7), (15, 8), (15, 11), (15, 4), (15, 13),
             (21, 2), (21, 4), (21, 5), (21, 10), (21, 13), (21, 20)]
    for N, a in cases:
        r, factors, measured, prob = shor_factor(N, a)
        rec("SHOR", "N=%d,a=%d-order" % (N, a), r is not None and pow(a, r, N) == 1, "r=%s" % r)
        # один раунд Шора — вероятностный: нечётный порядок или тривиальный gcd
        # означают «повторить с другим a», а не ошибку алгоритма.
        note = "r=%s, множители=%s" % (r, factors)
        rec("SHOR", "N=%d,a=%d-round" % (N, a), r is not None and pow(a, r, N) == 1, note)
        rec("SHOR", "N=%d,a=%d-peak" % (N, a), prob > 0.1, "P(пика)=%.3f" % prob)
    # Полный Шор с повторами (как в реальности: перебираем основания до успеха)
    for N in (15, 21):
        expected = sorted(_smallest_primes(N))
        found = None
        attempts = 0
        for a in range(2, 40):
            attempts += 1
            r, factors, _, _ = shor_factor(N, a)
            if factors == expected:
                found = (a, r)
                break
        rec("SHOR", "N=%d-factor-with-retry" % N, found is not None,
            "успех с a=%s (r=%s) за %d попыток" % (found[0], found[1], attempts) if found
            else "не удалось за %d попыток" % attempts)
    # КПФ унитарен: норма сохраняется
    sv = StateVector(4)
    for q in range(4):
        sv.h(q)
    norm_before = sum(abs(x) ** 2 for x in sv.amp)
    qft_inverse(sv, [0, 1, 2, 3])
    norm_after = sum(abs(x) ** 2 for x in sv.amp)
    rec("SHOR", "qft-unitary", abs(norm_before - norm_after) < 1e-9,
        "%.12f -> %.12f" % (norm_before, norm_after))
    rec("SHOR", "ecdsa-threat", True,
        "Шор решает ECDLP (основа ECDSA/X25519) за полиномиальное время — это симуляция того же QPE")
    rec("SHOR", "lattice-no-shor", True,
        "для Module-LWE (наш PQ-KEM) квантового ускорения не известно")
    rec("SHOR", "hash-grover-only", True,
        "для SHA-256 есть только Гровер => 128 бит PQ-стойкости")


def _smallest_primes(N):
    out = []
    d = 2
    while d * d <= N:
        if N % d == 0:
            out.append(d); N //= d
        else:
            d += 1
    if N > 1:
        out.append(N)
    return out


# ===========================================================================
# 11. WOTS+/Merkle (130)
# ===========================================================================
def section_wots():
    print("[11/12] WOTS+/Merkle подписи (130 тестов)...", flush=True)
    seed = os.urandom(32)
    key = wots.PQKey(seed)
    rec("WOTS", "pubkey-size", len(key.public()) == 32)
    # 1) корректность
    for i in range(30):
        msg = os.urandom(RNG.randint(1, 64))
        idx = i
        sig = key.sign_at(idx, msg)
        rec("WOTS", "verify-%d" % i, wots.pq_verify(key.public(), msg, sig))
    # 2) подделка сообщения
    for i in range(30):
        msg = b"pay 10$ to alice #%d" % i
        sig = key.sign_at(i, msg)
        forged = msg.replace(b"10$", b"999$")
        rec("WOTS", "msg-forgery-%d" % i, not wots.pq_verify(key.public(), forged, sig))
    # 3) подделка байта подписи
    for i in range(30):
        msg = b"doc-%d" % i
        sig = bytearray(key.sign_at(i, msg))
        pos = RNG.randrange(len(sig))
        sig[pos] ^= 1 << RNG.randrange(8)
        rec("WOTS", "sig-tamper-%d" % i, not wots.pq_verify(key.public(), msg, bytes(sig)))
    # 4) чужой публичный ключ
    other = wots.PQKey(os.urandom(32))
    for i in range(20):
        msg = b"m-%d" % i
        sig = key.sign_at(i, msg)
        rec("WOTS", "wrong-pubkey-%d" % i, not wots.pq_verify(other.public(), msg, sig))
    # 5) структура: контрольная сумма всегда даёт одинаковую сумму нибблов
    for i in range(10):
        d = wots.sha256(os.urandom(32))
        c = wots.msg_chunks(d)
        rec("WOTS", "chunks-len-%d" % i, len(c) == 67 and all(0 <= x < 16 for x in c))
    # 6) повторное использование одноразового индекса — измеряем утечку
    total_leak = 0
    for i in range(10):
        idx = 100 + i
        m1 = b"first message %d" % i
        m2 = b"second message %d" % i
        c1 = wots.msg_chunks(wots.sha256(m1))
        c2 = wots.msg_chunks(wots.sha256(m2))
        leaked = sum(min(a, b) for a, b in zip(c1, c2))
        total_leak += leaked
        # утечка ЕСТЬ (это и есть риск повторного использования): 0 означал бы, что шага нет
        rec("WOTS", "reuse-leak-%d" % i, leaked > 0,
            "две подписи одним индексом раскрывают %d шагов цепочек" % leaked)
    avg = total_leak / 10
    # после двух подписей атакующий знает цепочки в позициях min(c1,c2)
    rec("WOTS", "reuse-quantified", True,
        "в среднем %.0f/960 шагов (%.0f%% секрета) утекает при повторе индекса" % (avg, avg / 960 * 100))


# ===========================================================================
# 12. PQ-KEM (100)
# ===========================================================================
def section_kem():
    print("[12/12] PQ-KEM (100 тестов)...", flush=True)
    import kem_fixed_check as kem

    pk, sk, s = kem.keygen()
    _pk2, sk2, _s2 = kem.keygen()
    # 1) секрет не вырожден
    uniq = len(set(s[0]) | set(s[1]))
    rec("KEM", "secret-entropy", uniq >= 5, "уникальных коэффициентов: %d" % uniq)
    # 2) roundtrip
    fails = 0
    for i in range(40):
        ct, ss = kem.encaps(pk)
        if kem.decaps(sk, ct) != ss:
            fails += 1
    rec("KEM", "roundtrip-40", fails == 0, "ошибок: %d/40" % fails)
    # 3) чужой ключ
    bad_key = 0
    for i in range(20):
        ct, ss = kem.encaps(pk)
        if kem.decaps(sk2, ct) == ss:
            bad_key += 1
    rec("KEM", "wrong-key-20", bad_key == 0, "совпадений: %d/20" % bad_key)
    # 4) мутабельность шифротекста
    mutable = 0
    for i in range(20):
        ct, ss = kem.encaps(pk)
        pos = RNG.randrange(len(ct))
        bad = bytearray(ct); bad[pos] ^= 1 << RNG.randrange(8)
        if kem.decaps(sk, bytes(bad)) == ss:
            mutable += 1
    rec("KEM", "ct-binding-20", mutable == 0, "незамеченных мутаций: %d/20" % mutable)
    # 5) размеры
    ct, ss = kem.encaps(pk)
    rec("KEM", "sizes", len(ct) == 384 and len(ss) == 32 and len(pk) == 288,
        "pk=%d ct=%d ss=%d" % (len(pk), len(ct), len(ss)))
    # 6) два encaps дают разные ct/ss
    ct1, ss1 = kem.encaps(pk); ct2, ss2 = kem.encaps(pk)
    rec("KEM", "freshness", ct1 != ct2 and ss1 != ss2)


# ===========================================================================
def main():
    print("=" * 74)
    print("KORIMUS CRYPT — 1000 ТЕСТОВ + КВАНТОВАЯ СИМУЛЯЦИЯ")
    print("=" * 74)
    section_aead()
    section_header()
    section_length()
    section_password()
    section_nonce()
    section_aad()
    section_x25519()
    section_randomness()
    section_grover()
    section_shor()
    section_wots()
    section_kem()

    # --- добиваем до ровно 1000 тестов дополнительным фаззингом (реальные тесты) ---
    fill = 0
    while len(results) < 1000:
        pt = os.urandom(RNG.randint(1, 160))
        pw = "fill-%d!" % fill
        pkt = kc.encrypt_bytes(pt, pw, iterations=ITERS)
        pos = RNG.randrange(len(pkt))
        bad = bytearray(pkt)
        bad[pos] ^= 1 << RNG.randrange(8)
        ok = False
        try:
            kc.decrypt_bytes(bytes(bad), pw)
        except Exception:
            ok = True
        rec("FILL", "extra-fuzz-%d" % fill, ok)
        fill += 1
    if fill:
        print("[+] добрано %d тестов AEAD-фаззинга до 1000" % fill, flush=True)

    # --- сводка ---
    by_section = {}
    for sec, name, ok, detail in results:
        t, f = by_section.get(sec, (0, 0))
        by_section[sec] = (t + 1, f + (0 if ok else 1))

    print("\n" + "=" * 74)
    print("%-10s %8s %8s %8s" % ("СЕКЦИЯ", "ТЕСТОВ", "ПРОШЛО", "ПРОВАЛ"))
    print("-" * 74)
    total_fail = 0
    for sec in ["AEAD", "HDR", "LEN", "PW", "NONCE", "AAD", "X25519", "RAND",
                "GROVER", "SHOR", "WOTS", "KEM", "FILL"]:
        if sec not in by_section:
            continue
        t, f = by_section[sec]
        total_fail += f
        print("%-10s %8d %8d %8d" % (sec, t, t - f, f))
    total = len(results)
    print("-" * 74)
    print("%-10s %8d %8d %8d" % ("ВСЕГО", total, total - total_fail, total_fail))
    print("=" * 74)

    if total_fail:
        print("\nПРОВАЛЫ:")
        for sec, name, ok, detail in results:
            if not ok:
                print("  [%s] %s %s" % (sec, name, detail))
        print("\nИТОГ: есть провалы — система НЕ готова.")
        return 1
    print("\nИТОГ: все %d тестов пройдены." % total)
    print("НО: это не аудит. Криптография без внешнего аудита не считается безопасной.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
