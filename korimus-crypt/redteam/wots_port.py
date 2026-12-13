#!/usr/bin/env python3
"""Точный Python-порт WOTS+/Merkle из rust/src/lib.rs — для атак на подпись."""
import hashlib, hmac

WOTS_W = 16
WOTS_LEN1 = 64
WOTS_LEN2 = 3
WOTS_LEN = WOTS_LEN1 + WOTS_LEN2
MERKLE_H = 8

def sha256(b): return hashlib.sha256(b).digest()

def prf(seed: bytes, adrs: bytes) -> bytes:
    return hmac.new(seed, adrs, hashlib.sha256).digest()

def adrs(ots_idx, chain, hash_idx):
    return ots_idx.to_bytes(4, "big") + chain.to_bytes(4, "big") + hash_idx.to_bytes(4, "big")

def wots_chain(x: bytes, ots_idx, chain, start, steps) -> bytes:
    cur = x
    for i in range(steps):
        cur = sha256(cur + adrs(ots_idx, chain, start + i))
    return cur

def wots_sk(seed: bytes, ots_idx):
    return [prf(seed, adrs(ots_idx, c, 0)) for c in range(WOTS_LEN)]

def wots_pk_from_sk(sk, ots_idx) -> bytes:
    return sha256(b"".join(wots_chain(s, ots_idx, i, 0, WOTS_W - 1) for i, s in enumerate(sk)))

def msg_chunks(digest: bytes):
    chunks = []
    for b in digest:
        chunks.append(b >> 4); chunks.append(b & 0x0F)
    csum = sum(WOTS_W - 1 - c for c in chunks)
    chunks += [(csum >> 8) & 0x0F, (csum >> 4) & 0x0F, csum & 0x0F]
    return chunks

def merkle_root(leaves):
    level = list(leaves)
    while len(level) > 1:
        level = [sha256(level[i] + level[i+1]) for i in range(0, len(level), 2)]
    return level[0]

def merkle_path(leaves, idx):
    level = list(leaves); path = []; pos = idx
    while len(level) > 1:
        path.append(level[pos + 1 if pos % 2 == 0 else pos - 1])
        level = [sha256(level[i] + level[i+1]) for i in range(0, len(level), 2)]
        pos //= 2
    return path

def merkle_root_from_path(leaf, idx, path):
    cur = leaf; pos = idx
    for sib in path:
        cur = sha256(cur + sib) if pos % 2 == 0 else sha256(sib + cur)
        pos //= 2
    return cur

class PQKey:
    """Кэширует дерево (в Rust оно пересчитывается на каждую подпись — это медленно)."""
    def __init__(self, seed: bytes, h: int = MERKLE_H):
        self.seed = seed
        self.h = h
        self.n = 1 << h
        self.leaves = [wots_pk_from_sk(wots_sk(seed, i), i) for i in range(self.n)]
        self.root = merkle_root(self.leaves)

    def public(self) -> bytes:
        return self.root

    def sign_at(self, idx: int, msg: bytes) -> bytes:
        path = merkle_path(self.leaves, idx)
        chunks = msg_chunks(sha256(msg))
        sk = wots_sk(self.seed, idx)
        sig = idx.to_bytes(4, "big")
        sig += b"".join(wots_chain(s, idx, i, 0, chunks[i]) for i, s in enumerate(sk))
        sig += b"".join(path)
        return sig

def pq_verify(public_key: bytes, msg: bytes, sig: bytes) -> bool:
    if len(public_key) != 32: return False
    if len(sig) != 4 + WOTS_LEN * 32 + MERKLE_H * 32: return False
    idx = int.from_bytes(sig[0:4], "big")
    if idx >= (1 << MERKLE_H): return False
    chunks = msg_chunks(sha256(msg))
    parts = []
    for i in range(WOTS_LEN):
        el = sig[4 + i*32: 4 + (i+1)*32]
        parts.append(wots_chain(el, idx, i, chunks[i], WOTS_W - 1 - chunks[i]))
    leaf = sha256(b"".join(parts))
    path = [sig[4 + WOTS_LEN*32 + i*32: 4 + WOTS_LEN*32 + (i+1)*32] for i in range(MERKLE_H)]
    return merkle_root_from_path(leaf, idx, path) == public_key
