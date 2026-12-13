#!/usr/bin/env python3
"""Точная копия Rust KEM для отладки атаки «чужой ключ»."""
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
        for j in range(N):
            idx = i + j
            prod = a[i] * b[j]
            if idx < N: c[idx] = mod_q(c[idx] + prod)
            else: c[idx - N] = mod_q(c[idx - N] - prod)
    return c

def encode(p):
    out = b""
    for c in p: out += (c & 0xFFFF).to_bytes(2, "little")
    return out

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
    stream = xof(seed, eta*2)
    p = [0]*N
    for k in range(N):
        s = 0
        for t in range(eta):
            s += stream[(k*eta+t) % len(stream)] & 1
        for t in range(eta):
            s -= (stream[(k*eta+t+1) % len(stream)] >> 1) & 1
        p[k] = mod_q(s)
    return p

def mat_vec(A, v):
    out = []
    for i in range(K):
        acc = [0]*N
        for j in range(K): acc = poly_add(acc, poly_mul(A[i][j], v[j]))
        out.append(acc)
    return out

def vec_mat(v, A):
    out = []
    for j in range(K):
        acc = [0]*N
        for i in range(K): acc = poly_add(acc, poly_mul(v[i], A[i][j]))
        out.append(acc)
    return out

def dot(v, w):
    acc = [0]*N
    for i in range(len(v)): acc = poly_add(acc, poly_mul(v[i], w[i]))
    return acc

def keygen():
    rho = os.urandom(32)
    A = gen_matrix(rho)
    s_seed, e_seed = os.urandom(32), os.urandom(32)
    s, e = [], []
    for i in range(K):
        s.append(sample_small(s_seed + i.to_bytes(4,"big")))
        e.append(sample_small(e_seed + i.to_bytes(4,"big")))
    As = mat_vec(A, s)
    t = [poly_add(As[i], e[i]) for i in range(K)]
    pk = rho + b"".join(encode(p) for p in t)
    pk_hash = sha(pk)
    sk = b"".join(encode(p) for p in s) + rho + pk_hash
    return pk, sk, s, t

def encaps(pk):
    rho = pk[:32]; A = gen_matrix(rho)
    t = [decode(pk[32+i*N*2:32+(i+1)*N*2]) for i in range(K)]
    mb = os.urandom(N//8)
    m = [ (Q+1)//2 if (mb[i//8] >> (i%8)) & 1 else 0 for i in range(N) ]
    r = [sample_small(os.urandom(32) + i.to_bytes(4,"big")) for i in range(K)]
    e1, e2 = sample_small(os.urandom(32)), sample_small(os.urandom(32))
    u = []
    Atr = vec_mat(r, A)
    for i in range(K): u.append(poly_add(Atr[i], e1))
    v = poly_add(poly_add(dot(t, r), e2), m)
    ct = b"".join(encode(p) for p in u) + encode(v)
    ss = sha(mb + sha(pk))
    return ct, ss, mb

def decaps(sk, ct):
    s = [decode(sk[i*N*2:(i+1)*N*2]) for i in range(K)]
    off = K*N*2
    pk_hash = sk[off+32:off+64]
    u = [decode(ct[i*N*2:(i+1)*N*2]) for i in range(K)]
    v = decode(ct[K*N*2:(K+1)*N*2])
    stu = dot(s, u)
    mp = poly_sub(v, stu)
    mb = bytearray(N//8)
    for i in range(N):
        c = mp[i]
        if Q//4 < c < 3*Q//4: mb[i//8] |= 1 << (i % 8)
    return sha(bytes(mb) + pk_hash), bytes(mb), mp

pk, sk, s, t = keygen()
ct, ss, mb_sent = encaps(pk)
ss_ok, mb_ok, mp = decaps(sk, ct)
print("roundtrip ss == :", ss == ss_ok, "| m bits recovered:", mb_sent == mb_ok)

pk2, sk2, s2, t2 = keygen()
ss_wrong, mb_wrong, mp2 = decaps(sk2, ct)
print("WRONG KEY ss equal:", ss == ss_wrong, "| wrong m bits == sent:", mb_sent == mb_wrong)
print("  mb_sent :", mb_sent.hex())
print("  mb_wrong:", mb_wrong.hex())
print("  mp (correct) first 8:", mp[:8])
print("  mp2 (wrong) first 8:", mp2[:8])
print("  s == s2 :", s == s2, "| t == t2:", t == t2, "| sk == sk2:", sk == sk2)

# Проверка структуры sample_small: сколько уникальных коэффициентов
u_s = sorted(set(s[0]))
print("  unique coeffs of s[0]:", u_s, "count:", len(u_s))
print("  s[0][:12]:", s[0][:12])
