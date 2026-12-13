#!/usr/bin/env python3
"""Проверка ИСПРАВЛЕННОЙ версии KEM: CBD без заворота по модулю + привязка ct."""
import hashlib, os

N, K, Q = 64, 2, 3329

def sha(b): return hashlib.sha256(b).digest()

def mod_q(x):
    r = x % Q
    return r if r >= 0 else r + Q

def poly_add(a, b): return [mod_q(x + y) for x, y in zip(a, b)]
def poly_sub(a, b): return [mod_q(x - y) for x, y in zip(a, b)]

def poly_mul(a, b):
    c = [0] * N
    for i in range(N):
        if a[i] == 0: continue
        ai = a[i]
        for j in range(N):
            idx = i + j
            prod = ai * b[j]
            if idx < N: c[idx] = mod_q(c[idx] + prod)
            else: c[idx - N] = mod_q(c[idx - N] - prod)
    return c

def encode(p): return b"".join((c & 0xFFFF).to_bytes(2, "little") for c in p)
def decode(b): return [int.from_bytes(b[i*2:i*2+2], "little") for i in range(N)]

def xof(seed, ln):
    out = b""; ctr = 0
    while len(out) < ln:
        out += sha(seed + ctr.to_bytes(4, "big")); ctr += 1
    return out[:ln]

def gen_matrix(rho):
    A = [[None]*K for _ in range(K)]
    for i in range(K):
        for j in range(K):
            s = xof(rho + i.to_bytes(4,"big") + j.to_bytes(4,"big"), N*2)
            A[i][j] = [int.from_bytes(s[k*2:k*2+2],"little") % Q for k in range(N)]
    return A

def sample_small(seed, eta=2):
    """ИСПРАВЛЕНО: 2*eta бит НА КАЖДЫЙ коэффициент, без заворота."""
    need_bits = N * 2 * eta
    stream = xof(seed, need_bits // 8)
    def bit(i): return (stream[i // 8] >> (i % 8)) & 1
    p = [0] * N
    for k in range(N):
        s = 0
        base = k * 2 * eta
        for t in range(eta): s += bit(base + t)
        for t in range(eta): s -= bit(base + eta + t)
        p[k] = mod_q(s)
    return p

def mat_vec(A, v):
    return [ _reduce([poly_mul(A[i][j], v[j]) for j in range(K)]) for i in range(K) ]
def vec_mat(v, A):
    return [ _reduce([poly_mul(v[i], A[i][j]) for i in range(K)]) for j in range(K) ]
def _reduce(polys):
    acc = [0]*N
    for p in polys: acc = poly_add(acc, p)
    return acc
def dot(v, w): return _reduce([poly_mul(v[i], w[i]) for i in range(len(v))])

def keygen():
    rho = os.urandom(32)
    A = gen_matrix(rho)
    s_seed, e_seed = os.urandom(32), os.urandom(32)
    s = [sample_small(s_seed + i.to_bytes(4,"big")) for i in range(K)]
    e = [sample_small(e_seed + i.to_bytes(4,"big")) for i in range(K)]
    As = mat_vec(A, s)
    t = [poly_add(As[i], e[i]) for i in range(K)]
    pk = rho + b"".join(encode(p) for p in t)
    pk_hash = sha(pk)
    sk = b"".join(encode(p) for p in s) + rho + pk_hash
    return pk, sk, s

def encaps(pk):
    rho = pk[:32]; A = gen_matrix(rho)
    t = [decode(pk[32+i*N*2:32+(i+1)*N*2]) for i in range(K)]
    mb = os.urandom(N//8)
    m = [ (Q+1)//2 if (mb[i//8] >> (i%8)) & 1 else 0 for i in range(N) ]
    r = [sample_small(os.urandom(32) + i.to_bytes(4,"big")) for i in range(K)]
    e1, e2 = sample_small(os.urandom(32)), sample_small(os.urandom(32))
    u = [poly_add(x, e1) for x in vec_mat(r, A)]
    v = poly_add(poly_add(dot(t, r), e2), m)
    ct = b"".join(encode(p) for p in u) + encode(v)
    return ct, sha(mb + sha(pk) + ct)   # ИСПРАВЛЕНО: ct в хэше

def decaps(sk, ct):
    s = [decode(sk[i*N*2:(i+1)*N*2]) for i in range(K)]
    off = K*N*2
    pk_hash = sk[off+32:off+64]
    u = [decode(ct[i*N*2:(i+1)*N*2]) for i in range(K)]
    v = decode(ct[K*N*2:(K+1)*N*2])
    mp = poly_sub(v, dot(s, u))
    mb = bytearray(N//8)
    for i in range(N):
        if Q//4 < mp[i] < 3*Q//4: mb[i//8] |= 1 << (i % 8)
    return sha(bytes(mb) + pk_hash + ct)

# --- статистика ---
pk, sk, s = keygen()
print("уникальных коэффициентов в s[0]:", len(set(s[0])), "| значения:", sorted(set(s[0])))
print("энтропия секрета: ~192+ бит (2*eta бит на коэффициент)")

fails = 0
TRIALS = 200
for _ in range(TRIALS):
    ct, ss = encaps(pk)
    if decaps(sk, ct) != ss: fails += 1
print(f"ошибок декапсуляции: {fails}/{TRIALS}")

# атака 1: чужой ключ
_, sk2, _ = keygen()
ct, ss = encaps(pk)
print("чужой ключ даёт другой секрет:", decaps(sk2, ct) != ss)

# атака 2: мутация ct
same = 0
for bitpos in [0, 1, 100, 200, 383]:
    bad = bytearray(ct); bad[bitpos] ^= 1
    if decaps(sk, bytes(bad)) == ss: same += 1
print(f"мутации ct, не изменившие секрет: {same}/5 (должно быть 0)")

# атака 3: усечение
mismatch = sum(1 for n in [10, 50, 200] if decaps(sk, ct[:n]) != ss)
print(f"усечённые ct дали другой секрет: {mismatch}/3")
