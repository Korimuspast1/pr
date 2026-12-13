//! KORIMUS CRYPT v2.0 — NEURA-256 + PQ
//! =====================================
//! Rust-реализация (быстрее Python в ~100-1000 раз, без GC, с безопасностью памяти).
//!
//! Что внутри:
//! * ChaCha20-Poly1305 AEAD (RFC 8439) через крейт `chacha20poly1305` — 256-битный ключ.
//! * HKDF-SHA384 (RFC 5869) + PBKDF2-HMAC-SHA512, 600 000 итераций — пароль -> ключ.
//! * X25519 (RFC 7748) через `x25519-dalek` — обмен ключами, forward secrecy.
//! * **PQ-подписи на хешах (WOTS+/Merkle, в духе SPHINCS+ / LMS)** — замена ECDSA:
//!   ECDSA ломается алгоритмом Шора на квантовом компьютере (0 бит PQ-стойкости),
//!   хеш-подпись держится только на стойкости SHA-256 к Гроверу (~128 бит PQ-стойкости).
//! * **PQ-KEM на решётках (Module-LWE, учебный, в духе Kyber/ML-KEM)** — замена ECDH:
//!   ECDH тоже ломается Шором, решётки — нет (нет известного квантового ускорения).
//!
//! Формат пакета KCR1 полностью совместим с Python-прототипом (`korimus_crypt.py`):
//! файл, зашифрованный в Python, расшифровывается в Rust и наоборот.
//!
//! ВАЖНО: это экспериментальная система, не аудитирована и не сертифицирована.
//! Для реальных секретов используй Signal / age / libsodium / ML-KEM+ML-DSA из
//! RustCrypto. См. README.md.

#![allow(clippy::needless_range_loop)]
#![allow(clippy::too_many_arguments)]

use base64::{engine::general_purpose::STANDARD as B64, Engine as _};
use chacha20poly1305::{
    aead::{Aead, Payload},
    ChaCha20Poly1305, KeyInit as _, Nonce,
};
use hkdf::Hkdf;
use hmac::{Hmac, Mac};
use pbkdf2::pbkdf2_hmac;
use rand::{rngs::OsRng, RngCore};
use sha2::{Digest, Sha256, Sha384, Sha512};
use x25519_dalek::{PublicKey, StaticSecret};
use zeroize::Zeroize;

pub const VERSION: u8 = 1;
pub const MAGIC: &[u8; 4] = b"KCR1";
pub const KDF_PBKDF2_SHA512: u8 = 1;
pub const KDF_X25519: u8 = 2;
pub const SALT_LEN: usize = 16;
pub const NONCE_LEN: usize = 12;
pub const TAG_LEN: usize = 16;
pub const KEY_LEN: usize = 32;
pub const DEFAULT_ITERATIONS: u32 = 600_000;
pub const MIN_ITERATIONS: u32 = 100_000;
pub const MAX_ITERATIONS: u32 = 5_000_000;

#[derive(Debug, Clone)]
pub struct CryptError(pub String);
impl std::fmt::Display for CryptError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "CryptError: {}", self.0)
    }
}
impl std::error::Error for CryptError {}
type Result<T> = std::result::Result<T, CryptError>;
fn err<T>(msg: impl Into<String>) -> Result<T> {
    Err(CryptError(msg.into()))
}

fn random_bytes(n: usize) -> Vec<u8> {
    let mut v = vec![0u8; n];
    OsRng.fill_bytes(&mut v);
    v
}

// ---------------------------------------------------------------------------
// Ключ из пароля: PBKDF2-HMAC-SHA512 -> HKDF-SHA384 (как в Python v1)
// ---------------------------------------------------------------------------
fn derive_key_from_password(password: &str, salt: &[u8], iterations: u32) -> Result<[u8; KEY_LEN]> {
    if password.is_empty() {
        return err("пароль не должен быть пустым");
    }
    let mut raw = [0u8; 64];
    pbkdf2_hmac::<Sha512>(password.as_bytes(), salt, iterations, &mut raw);
    let hk = Hkdf::<Sha384>::new(Some(salt), &raw);
    let mut key = [0u8; KEY_LEN];
    hk.expand(b"KORIMUS-CRYPT-v1/enc-key", &mut key)
        .map_err(|e| CryptError(format!("HKDF: {e}")))?;
    raw.zeroize();
    Ok(key)
}

// ---------------------------------------------------------------------------
// Пакет KCR1: magic(4)|ver(1)|kdf(1)|iter u32le|salt_len u8|salt|nonce(12)|[eph(32)]|ct|tag(16)
// Заголовок = AAD (подделка заголовка детектируется тегом).
// ---------------------------------------------------------------------------
fn build_header(kdf_id: u8, iterations: u32, salt: &[u8], nonce: &[u8], eph: &[u8]) -> Vec<u8> {
    let mut h = Vec::new();
    h.extend_from_slice(MAGIC);
    h.push(VERSION);
    h.push(kdf_id);
    h.extend_from_slice(&iterations.to_le_bytes());
    h.push(salt.len() as u8);
    h.extend_from_slice(salt);
    h.extend_from_slice(nonce);
    if kdf_id == KDF_X25519 {
        h.extend_from_slice(eph);
    }
    h
}

struct Parsed {
    kdf_id: u8,
    iterations: u32,
    salt: Vec<u8>,
    nonce: Vec<u8>,
    eph: Vec<u8>,
    header: Vec<u8>,
    body: Vec<u8>,
    tag: Vec<u8>,
}

fn parse_packet(packet: &[u8]) -> Result<Parsed> {
    if packet.len() < 11 + NONCE_LEN + TAG_LEN {
        return err("пакет слишком короткий");
    }
    if &packet[0..4] != MAGIC {
        return err("не KCR1-пакет (неверный magic)");
    }
    if packet[4] != VERSION {
        return err(format!("неподдерживаемая версия пакета: {}", packet[4]));
    }
    let kdf_id = packet[5];
    let iterations = u32::from_le_bytes(packet[6..10].try_into().unwrap());
    let salt_len = packet[10] as usize;
    let mut off = 11usize;
    if off + salt_len + NONCE_LEN + TAG_LEN > packet.len() {
        return err("пакет обрезан (salt/nonce)");
    }
    let salt = packet[off..off + salt_len].to_vec();
    off += salt_len;
    let nonce = packet[off..off + NONCE_LEN].to_vec();
    off += NONCE_LEN;
    let mut eph = Vec::new();
    if kdf_id == KDF_X25519 {
        if off + 32 + TAG_LEN > packet.len() {
            return err("пакет обрезан (ephemeral key)");
        }
        eph = packet[off..off + 32].to_vec();
        off += 32;
    } else if kdf_id != KDF_PBKDF2_SHA512 {
        return err(format!("неизвестный kdf_id: {kdf_id}"));
    }
    let header = packet[..off].to_vec();
    let body = packet[off..packet.len() - TAG_LEN].to_vec();
    let tag = packet[packet.len() - TAG_LEN..].to_vec();
    Ok(Parsed { kdf_id, iterations, salt, nonce, eph, header, body, tag })
}

fn aead_encrypt(key: &[u8; KEY_LEN], nonce: &[u8], pt: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    let cipher = <ChaCha20Poly1305 as chacha20poly1305::KeyInit>::new_from_slice(key)
        .map_err(|e| CryptError(format!("ключ AEAD: {e}")))?;
    let n = Nonce::from_slice(nonce);
    cipher
        .encrypt(n, Payload { msg: pt, aad })
        .map_err(|e| CryptError(format!("шифрование: {e}")))
}

fn aead_decrypt(key: &[u8; KEY_LEN], nonce: &[u8], ct_with_tag: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    let cipher = <ChaCha20Poly1305 as chacha20poly1305::KeyInit>::new_from_slice(key)
        .map_err(|e| CryptError(format!("ключ AEAD: {e}")))?;
    let n = Nonce::from_slice(nonce);
    cipher
        .decrypt(n, Payload { msg: ct_with_tag, aad })
        .map_err(|_| CryptError("аутентификация не пройдена: неверный пароль/ключ или пакет подделан".into()))
}

// ---------------------------------------------------------------------------
// Публичное API: пароль
// ---------------------------------------------------------------------------
pub fn encrypt_bytes(plaintext: &[u8], password: &str, aad: &[u8]) -> Result<Vec<u8>> {
    encrypt_bytes_iter(plaintext, password, aad, DEFAULT_ITERATIONS)
}

pub fn encrypt_bytes_iter(plaintext: &[u8], password: &str, aad: &[u8], iterations: u32) -> Result<Vec<u8>> {
    if iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS {
        return err(format!("iterations должен быть {MIN_ITERATIONS}..{MAX_ITERATIONS}"));
    }
    let salt = random_bytes(SALT_LEN);
    let nonce = random_bytes(NONCE_LEN);
    let mut key = derive_key_from_password(password, &salt, iterations)?;
    let header = build_header(KDF_PBKDF2_SHA512, iterations, &salt, &nonce, &[]);
    let mut full_aad = header.clone();
    full_aad.extend_from_slice(aad);
    let ct = aead_encrypt(&key, &nonce, plaintext, &full_aad)?;
    key.zeroize();
    let mut out = header;
    out.extend_from_slice(&ct);
    Ok(out)
}

pub fn decrypt_bytes(packet: &[u8], password: &str, aad: &[u8]) -> Result<Vec<u8>> {
    let p = parse_packet(packet)?;
    if p.kdf_id != KDF_PBKDF2_SHA512 {
        return err("пакет зашифрован публичным ключом (используй decrypt_with_private_key)");
    }
    if p.iterations < MIN_ITERATIONS || p.iterations > MAX_ITERATIONS {
        return err("подозрительные параметры KDF в заголовке");
    }
    let mut key = derive_key_from_password(password, &p.salt, p.iterations)?;
    let mut full_aad = p.header.clone();
    full_aad.extend_from_slice(aad);
    let mut ct_with_tag = p.body.clone();
    ct_with_tag.extend_from_slice(&p.tag);
    let pt = aead_decrypt(&key, &p.nonce, &ct_with_tag, &full_aad)?;
    key.zeroize();
    Ok(pt)
}

pub fn encrypt_text(text: &str, password: &str) -> Result<String> {
    Ok(B64.encode(encrypt_bytes(text.as_bytes(), password, b"")?))
}

pub fn decrypt_text(armor: &str, password: &str) -> Result<String> {
    let packet = B64.decode(armor.trim()).map_err(|e| CryptError(format!("неверная base64-броня: {e}")))?;
    let pt = decrypt_bytes(&packet, password, b"")?;
    String::from_utf8(pt).map_err(|e| CryptError(format!("не UTF-8: {e}")))
}

// ---------------------------------------------------------------------------
// Публичное API: X25519
// ---------------------------------------------------------------------------
pub fn generate_keypair() -> (Vec<u8>, Vec<u8>) {
    let secret = StaticSecret::random_from_rng(&mut OsRng);
    let public = PublicKey::from(&secret);
    (secret.to_bytes().to_vec(), public.to_bytes().to_vec())
}

pub fn encrypt_to_public_key(plaintext: &[u8], recipient_pub: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    if recipient_pub.len() != 32 {
        return err("публичный ключ должен быть 32 байта");
    }
    let eph_secret = StaticSecret::random_from_rng(&mut OsRng);
    let eph_pub = PublicKey::from(&eph_secret);
    let recip = PublicKey::from(<[u8; 32]>::try_from(recipient_pub).unwrap());
    let shared = eph_secret.diffie_hellman(&recip);
    let shared_bytes = shared.as_bytes();
    if shared_bytes == &[0u8; 32] {
        return err("низкопорядковая точка X25519 (возможная атака)");
    }
    let salt = random_bytes(SALT_LEN);
    let nonce = random_bytes(NONCE_LEN);
    let hk = Hkdf::<Sha384>::new(Some(&salt), shared_bytes);
    let mut key = [0u8; KEY_LEN];
    hk.expand(b"KORIMUS-CRYPT-v1/x25519-key", &mut key)
        .map_err(|e| CryptError(format!("HKDF: {e}")))?;
    let header = build_header(KDF_X25519, 0, &salt, &nonce, &eph_pub.to_bytes());
    let mut full_aad = header.clone();
    full_aad.extend_from_slice(aad);
    let ct = aead_encrypt(&key, &nonce, plaintext, &full_aad)?;
    key.zeroize();
    let mut out = header;
    out.extend_from_slice(&ct);
    Ok(out)
}

pub fn decrypt_with_private_key(packet: &[u8], recipient_priv: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    let p = parse_packet(packet)?;
    if p.kdf_id != KDF_X25519 {
        return err("пакет зашифрован паролем, а не публичным ключом");
    }
    if recipient_priv.len() != 32 {
        return err("приватный ключ должен быть 32 байта");
    }
    let secret = StaticSecret::from(<[u8; 32]>::try_from(recipient_priv).unwrap());
    let eph = PublicKey::from(<[u8; 32]>::try_from(&p.eph[..]).unwrap());
    let shared = secret.diffie_hellman(&eph);
    let shared_bytes = shared.as_bytes();
    if shared_bytes == &[0u8; 32] {
        return err("низкопорядковая точка X25519");
    }
    let hk = Hkdf::<Sha384>::new(Some(&p.salt), shared_bytes);
    let mut key = [0u8; KEY_LEN];
    hk.expand(b"KORIMUS-CRYPT-v1/x25519-key", &mut key)
        .map_err(|e| CryptError(format!("HKDF: {e}")))?;
    let mut full_aad = p.header.clone();
    full_aad.extend_from_slice(aad);
    let mut ct_with_tag = p.body.clone();
    ct_with_tag.extend_from_slice(&p.tag);
    let pt = aead_decrypt(&key, &p.nonce, &ct_with_tag, &full_aad)?;
    key.zeroize();
    Ok(pt)
}

// ===========================================================================
// PQ-ПОДПИСИ НА ХЕШАХ (WOTS+ / Merkle) — замена ECDSA
// ===========================================================================
// ECDSA (P-256): ~128 бит классической стойкости, 0 бит квантовой (Шор ломает
// за полиномиальное время). Подпись 64 байта, ключ 65 байт.
// WOTS+/Merkle на SHA-256: ~128 бит квантовой стойкости (Гровер даёт только
// квадратное ускорение, поэтому SHA-256 -> 128 бит PQ). Подпись больше
// (~2-3 КБ при h=8), ключ — 32 байта (корень Меркла). Зато переживёт квантовый
// компьютер. Это тот же принцип, что в SPHINCS+ (FIPS 205) и LMS (SP 800-208).
//
// ВНИМАНИЕ: одноразовость! Один WOTS-ключ подписывает ОДНО сообщение.
// Повторное использование одного индекса = утечка и подделка. API ниже
// stateful: sign() возвращает НОВОЕ секретное состояние, его надо сохранять.

pub const WOTS_N: usize = 32; // SHA-256
pub const WOTS_W: usize = 16;
pub const WOTS_LEN1: usize = 64; // ceil(8*32/4)
pub const WOTS_LEN2: usize = 3; // checksum 10 бит -> 3 ниббла
pub const WOTS_LEN: usize = WOTS_LEN1 + WOTS_LEN2; // 67
pub const MERKLE_H: u8 = 8; // 2^8 = 256 одноразовых ключей на один публичный ключ

fn sha256(data: &[u8]) -> [u8; 32] {
    let mut h = Sha256::new();
    h.update(data);
    h.finalize().into()
}

fn prf(seed: &[u8; 32], adrs: &[u8]) -> [u8; 32] {
    // HMAC-SHA256(seed, adrs) — доменное разделение через adrs
    type H = Hmac<Sha256>;
    let mut mac = <H as Mac>::new_from_slice(seed).expect("HMAC key");
    mac.update(adrs);
    let bytes = mac.finalize().into_bytes();
    let mut out = [0u8; 32];
    out.copy_from_slice(&bytes);
    out
}

fn adrs(ots_idx: u32, chain: u32, hash_idx: u32) -> Vec<u8> {
    let mut v = Vec::with_capacity(12);
    v.extend_from_slice(&ots_idx.to_be_bytes());
    v.extend_from_slice(&chain.to_be_bytes());
    v.extend_from_slice(&hash_idx.to_be_bytes());
    v
}

fn wots_chain(x: [u8; 32], ots_idx: u32, chain: u32, start: u32, steps: u32) -> [u8; 32] {
    let mut cur = x;
    for i in 0..steps {
        // sha256(cur || adrs) — хеш цепочки зависит от адреса (как в WOTS+)
        let mut data = Vec::with_capacity(32 + 12);
        data.extend_from_slice(&cur);
        data.extend_from_slice(&adrs(ots_idx, chain, start + i));
        cur = sha256(&data);
    }
    cur
}

fn wots_sk(seed: &[u8; 32], ots_idx: u32) -> Vec<[u8; 32]> {
    (0..WOTS_LEN as u32)
        .map(|c| prf(seed, &adrs(ots_idx, c, 0)))
        .collect()
}

fn wots_pk_from_sk(sk: &[[u8; 32]], ots_idx: u32) -> [u8; 32] {
    let mut concat = Vec::with_capacity(WOTS_LEN * 32);
    for (i, s) in sk.iter().enumerate() {
        let pk_i = wots_chain(*s, ots_idx, i as u32, 0, (WOTS_W - 1) as u32);
        concat.extend_from_slice(&pk_i);
    }
    sha256(&concat)
}

fn msg_chunks(digest: &[u8; 32]) -> Vec<u8> {
    let mut chunks = Vec::with_capacity(WOTS_LEN);
    for b in digest {
        chunks.push(b >> 4);
        chunks.push(b & 0x0F);
    }
    let csum: u16 = chunks.iter().map(|c| (WOTS_W as u16 - 1 - *c as u16)).sum();
    chunks.push(((csum >> 8) & 0x0F) as u8);
    chunks.push(((csum >> 4) & 0x0F) as u8);
    chunks.push((csum & 0x0F) as u8);
    chunks
}

fn merkle_root(leaves: &[[u8; 32]]) -> [u8; 32] {
    let mut level = leaves.to_vec();
    while level.len() > 1 {
        let mut next = Vec::with_capacity(level.len() / 2);
        for i in (0..level.len()).step_by(2) {
            let mut both = Vec::with_capacity(64);
            both.extend_from_slice(&level[i]);
            both.extend_from_slice(&level[i + 1]);
            next.push(sha256(&both));
        }
        level = next;
    }
    level[0]
}

fn merkle_path(leaves: &[[u8; 32]], idx: usize) -> Vec<[u8; 32]> {
    let mut level = leaves.to_vec();
    let mut path = Vec::new();
    let mut pos = idx;
    while level.len() > 1 {
        let sibling = if pos % 2 == 0 { pos + 1 } else { pos - 1 };
        path.push(level[sibling]);
        let mut next = Vec::with_capacity(level.len() / 2);
        for i in (0..level.len()).step_by(2) {
            let mut both = Vec::with_capacity(64);
            both.extend_from_slice(&level[i]);
            both.extend_from_slice(&level[i + 1]);
            next.push(sha256(&both));
        }
        level = next;
        pos /= 2;
    }
    path
}

fn merkle_root_from_path(leaf: &[u8; 32], idx: usize, path: &[[u8; 32]]) -> [u8; 32] {
    let mut cur = *leaf;
    let mut pos = idx;
    for sib in path {
        let mut both = Vec::with_capacity(64);
        if pos % 2 == 0 {
            both.extend_from_slice(&cur);
            both.extend_from_slice(sib);
        } else {
            both.extend_from_slice(sib);
            both.extend_from_slice(&cur);
        }
        cur = sha256(&both);
        pos /= 2;
    }
    cur
}

/// Сгенерировать PQ-ключевую пару.
/// Возвращает (секретное_состояние, публичный_ключ).
/// Секретное состояние = seed(32) || ots_idx u32be || h u8 — его надо хранить
/// и обновлять после каждой подписи! Публичный ключ = корень Меркла (32 байта).
pub fn pq_keygen() -> (Vec<u8>, Vec<u8>) {
    pq_keygen_h(MERKLE_H)
}

pub fn pq_keygen_h(h: u8) -> (Vec<u8>, Vec<u8>) {
    let mut seed = [0u8; 32];
    OsRng.fill_bytes(&mut seed);
    let n_leaves = 1usize << h;
    let leaves: Vec<[u8; 32]> = (0..n_leaves as u32)
        .map(|i| {
            let sk = wots_sk(&seed, i);
            wots_pk_from_sk(&sk, i)
        })
        .collect();
    let root = merkle_root(&leaves);
    let mut secret = Vec::with_capacity(32 + 4 + 1);
    secret.extend_from_slice(&seed);
    secret.extend_from_slice(&0u32.to_be_bytes());
    secret.push(h);
    seed.zeroize();
    (secret, root.to_vec())
}

fn parse_secret(secret: &[u8]) -> Result<([u8; 32], u32, u8)> {
    if secret.len() != 32 + 4 + 1 {
        return err("неверное секретное состояние PQ-ключа");
    }
    let mut seed = [0u8; 32];
    seed.copy_from_slice(&secret[0..32]);
    let idx = u32::from_be_bytes(secret[32..36].try_into().unwrap());
    let h = secret[36];
    Ok((seed, idx, h))
}

fn build_secret(seed: &[u8; 32], idx: u32, h: u8) -> Vec<u8> {
    let mut v = Vec::with_capacity(37);
    v.extend_from_slice(seed);
    v.extend_from_slice(&idx.to_be_bytes());
    v.push(h);
    v
}

/// Подписать сообщение PQ-подписью. Возвращает (подпись, НОВОЕ секретное состояние).
/// Подпись = ots_idx u32be || WOTS-сигнатура (67*32) || путь Меркла (h*32).
pub fn pq_sign(secret_state: &[u8], msg: &[u8]) -> Result<(Vec<u8>, Vec<u8>)> {
    let (seed, idx, h) = parse_secret(secret_state)?;
    let n_leaves = 1u32 << h;
    if idx >= n_leaves {
        return err("PQ-ключ исчерпан: все одноразовые ключи использованы, нужен новый ключ");
    }
    // Пересобираем листья для пути Меркла (в SPHINCS это делается быстрее,
    // но для учебного варианта просто пересчитываем — h=8 это 256 ключей).
    let leaves: Vec<[u8; 32]> = (0..n_leaves)
        .map(|i| {
            let sk = wots_sk(&seed, i);
            wots_pk_from_sk(&sk, i)
        })
        .collect();
    let path = merkle_path(&leaves, idx as usize);
    let digest = sha256(msg);
    let chunks = msg_chunks(&digest);
    let sk = wots_sk(&seed, idx);
    let mut sig = Vec::with_capacity(4 + WOTS_LEN * 32 + (h as usize) * 32);
    sig.extend_from_slice(&idx.to_be_bytes());
    for (i, s) in sk.iter().enumerate() {
        let el = wots_chain(*s, idx, i as u32, 0, chunks[i] as u32);
        sig.extend_from_slice(&el);
    }
    for p in &path {
        sig.extend_from_slice(p);
    }
    let new_secret = build_secret(&seed, idx + 1, h);
    Ok((sig, new_secret))
}

/// Проверить PQ-подпись. true = подпись верна.
pub fn pq_verify(public_key: &[u8], msg: &[u8], signature: &[u8]) -> bool {
    if public_key.len() != 32 {
        return false;
    }
    if signature.len() < 4 + WOTS_LEN * 32 {
        return false;
    }
    let idx = u32::from_be_bytes(signature[0..4].try_into().unwrap());
    let h = 8u8; // для проверки нужен h; храним его в публичном ключе? Для простоты h=8.
    // Если ключ сгенерирован с другим h, проверка не пройдёт — см. pq_keygen_h.
    // Чтобы поддержать произвольный h, публичный ключ должен содержать h.
    // Здесь поддерживаем только MERKLE_H=8 (стандарт для этого API).
    let _ = h;
    let expected_sig_len = 4 + WOTS_LEN * 32 + (MERKLE_H as usize) * 32;
    if signature.len() != expected_sig_len {
        return false;
    }
    if idx >= (1u32 << MERKLE_H) {
        return false;
    }
    let digest = sha256(msg);
    let chunks = msg_chunks(&digest);
    let mut concat = Vec::with_capacity(WOTS_LEN * 32);
    for i in 0..WOTS_LEN {
        let off = 4 + i * 32;
        let mut el = [0u8; 32];
        el.copy_from_slice(&signature[off..off + 32]);
        let pk_i = wots_chain(el, idx, i as u32, chunks[i] as u32, (WOTS_W - 1 - chunks[i] as usize) as u32);
        concat.extend_from_slice(&pk_i);
    }
    let leaf = sha256(&concat);
    let mut path = Vec::with_capacity(MERKLE_H as usize);
    for i in 0..MERKLE_H as usize {
        let off = 4 + WOTS_LEN * 32 + i * 32;
        let mut p = [0u8; 32];
        p.copy_from_slice(&signature[off..off + 32]);
        path.push(p);
    }
    let root = merkle_root_from_path(&leaf, idx as usize, &path);
    // constant-time сравнение
    let mut diff = 0u8;
    for i in 0..32 {
        diff |= root[i] ^ public_key[i];
    }
    diff == 0
}

// ===========================================================================
// PQ-KEM НА РЕШЁТКАХ (Module-LWE, учебный) — замена ECDH
// ===========================================================================
// ECDH (X25519): 128 бит классической стойкости, 0 бит квантовой (Шор).
// Module-LWE (Kyber/ML-KEM): ~128 бит квантовой стойкости при n=256,k=3.
// Здесь учебные параметры n=64,k=2 — МЕНЬШЕ стойкости, только чтобы показать
// идею и проверить логику. Для реальных данных бери ML-KEM-768 из RustCrypto
// (крейт `ml-kem`, FIPS 203). См. README.

pub const LWE_N: usize = 64;
pub const LWE_K: usize = 2;
pub const LWE_Q: i32 = 3329;

type Poly = [i32; LWE_N];

fn mod_q(x: i32) -> i32 {
    let r = x % LWE_Q;
    if r < 0 { r + LWE_Q } else { r }
}

fn poly_add(a: &Poly, b: &Poly) -> Poly {
    let mut c = [0i32; LWE_N];
    for i in 0..LWE_N {
        c[i] = mod_q(a[i] + b[i]);
    }
    c
}

fn poly_sub(a: &Poly, b: &Poly) -> Poly {
    let mut c = [0i32; LWE_N];
    for i in 0..LWE_N {
        c[i] = mod_q(a[i] - b[i]);
    }
    c
}

fn poly_mul(a: &Poly, b: &Poly) -> Poly {
    // Негациклическое умножение mod (x^n + 1), наивное O(n^2) — для n=64 быстро.
    let mut c = [0i64; LWE_N];
    for i in 0..LWE_N {
        for j in 0..LWE_N {
            let idx = i + j;
            let prod = (a[i] as i64) * (b[j] as i64);
            if idx < LWE_N {
                c[idx] += prod;
            } else {
                c[idx - LWE_N] -= prod;
            }
        }
    }
    let mut out = [0i32; LWE_N];
    for i in 0..LWE_N {
        out[i] = mod_q(c[i] as i32);
    }
    out
}

fn poly_encode(p: &Poly) -> Vec<u8> {
    let mut v = Vec::with_capacity(LWE_N * 2);
    for c in p {
        v.extend_from_slice(&(*c as u16).to_le_bytes());
    }
    v
}

fn poly_decode(bytes: &[u8]) -> Poly {
    let mut p = [0i32; LWE_N];
    for i in 0..LWE_N {
        let v = u16::from_le_bytes([bytes[i * 2], bytes[i * 2 + 1]]);
        p[i] = v as i32;
    }
    p
}

fn xof_stream(seed: &[u8], len: usize) -> Vec<u8> {
    // SHA-256 в режиме счётчика как XOF (учебно; в Kyber — SHAKE256)
    let mut out = Vec::with_capacity(len);
    let mut ctr = 0u32;
    while out.len() < len {
        let mut data = Vec::with_capacity(seed.len() + 4);
        data.extend_from_slice(seed);
        data.extend_from_slice(&ctr.to_be_bytes());
        out.extend_from_slice(&sha256(&data));
        ctr += 1;
    }
    out.truncate(len);
    out
}

fn gen_matrix(rho: &[u8; 32]) -> Vec<Vec<Poly>> {
    // A[i][j] из XOF(rho || i || j)
    let mut a = vec![vec![[0i32; LWE_N]; LWE_K]; LWE_K];
    for i in 0..LWE_K {
        for j in 0..LWE_K {
            let mut seed = Vec::with_capacity(32 + 8);
            seed.extend_from_slice(rho);
            seed.extend_from_slice(&(i as u32).to_be_bytes());
            seed.extend_from_slice(&(j as u32).to_be_bytes());
            let stream = xof_stream(&seed, LWE_N * 2);
            let mut p = [0i32; LWE_N];
            for k in 0..LWE_N {
                let v = u16::from_le_bytes([stream[k * 2], stream[k * 2 + 1]]) as i32;
                p[k] = v % LWE_Q;
            }
            a[i][j] = p;
        }
    }
    a
}

fn sample_small(seed: &[u8], eta: usize) -> Poly {
    // Центрированное биномиальное распределение CBD(eta): сумма eta бит - сумма eta бит.
    //
    // ВАЖНО (исправление после red-team): раньше здесь был баг — поток длиной
    // eta*2 байта индексировался по модулю длины, из-за чего ВСЕ коэффициенты
    // зависели только от чётности k. Секретный полином становился 2-периодичным
    // (~4 бита энтропии вместо ~192), и секретный ключ перебирался за 2^8 попыток.
    // Теперь на КАЖДЫЙ коэффициент берутся свои 2*eta бит без заворота.
    let need_bits = LWE_N * 2 * eta;
    let stream = xof_stream(seed, need_bits / 8);
    let bit = |i: usize| ((stream[i / 8] >> (i % 8)) & 1) as i32;
    let mut p = [0i32; LWE_N];
    for k in 0..LWE_N {
        let base = k * 2 * eta;
        let mut sum = 0i32;
        for t in 0..eta {
            sum += bit(base + t);
        }
        for t in 0..eta {
            sum -= bit(base + eta + t);
        }
        p[k] = mod_q(sum);
    }
    p
}

fn mat_vec_mul(a: &[Vec<Poly>], v: &[Poly]) -> Vec<Poly> {
    let mut out = vec![[0i32; LWE_N]; LWE_K];
    for i in 0..LWE_K {
        let mut acc = [0i32; LWE_N];
        for j in 0..LWE_K {
            let prod = poly_mul(&a[i][j], &v[j]);
            acc = poly_add(&acc, &prod);
        }
        out[i] = acc;
    }
    out
}

fn vec_mat_mul(v: &[Poly], a: &[Vec<Poly>]) -> Vec<Poly> {
    // v^T * A : (v^T A)[j] = sum_i v[i] * A[i][j]
    let mut out = vec![[0i32; LWE_N]; LWE_K];
    for j in 0..LWE_K {
        let mut acc = [0i32; LWE_N];
        for i in 0..LWE_K {
            let prod = poly_mul(&v[i], &a[i][j]);
            acc = poly_add(&acc, &prod);
        }
        out[j] = acc;
    }
    out
}

fn dot_poly(v: &[Poly], w: &[Poly]) -> Poly {
    let mut acc = [0i32; LWE_N];
    for i in 0..v.len() {
        let prod = poly_mul(&v[i], &w[i]);
        acc = poly_add(&acc, &prod);
    }
    acc
}

/// PQ-KEM: сгенерировать ключи. (публичный, секретный)
/// pk = rho(32) || t (k полиномов), sk = s (k полиномов) || rho(32) || pk_hash(32)
pub fn kem_keygen() -> (Vec<u8>, Vec<u8>) {
    let mut rho = [0u8; 32];
    OsRng.fill_bytes(&mut rho);
    let a = gen_matrix(&rho);
    let s_seed = random_bytes(32);
    let e_seed = random_bytes(32);
    let mut s = Vec::with_capacity(LWE_K);
    let mut e = Vec::with_capacity(LWE_K);
    for i in 0..LWE_K {
        let mut seed = s_seed.clone();
        seed.extend_from_slice(&(i as u32).to_be_bytes());
        s.push(sample_small(&seed, 2));
        let mut seed2 = e_seed.clone();
        seed2.extend_from_slice(&(i as u32).to_be_bytes());
        e.push(sample_small(&seed2, 2));
    }
    let t = {
        let as_ = mat_vec_mul(&a, &s);
        let mut t = Vec::with_capacity(LWE_K);
        for i in 0..LWE_K {
            t.push(poly_add(&as_[i], &e[i]));
        }
        t
    };
    let mut pk = Vec::new();
    pk.extend_from_slice(&rho);
    for p in &t {
        pk.extend_from_slice(&poly_encode(p));
    }
    let pk_hash = sha256(&pk);
    let mut sk = Vec::new();
    for p in &s {
        sk.extend_from_slice(&poly_encode(p));
    }
    sk.extend_from_slice(&rho);
    sk.extend_from_slice(&pk_hash);
    (pk, sk)
}

/// PQ-KEM: инкапсуляция. (шифротекст, общий секрет 32 байта)
pub fn kem_encaps(pk: &[u8]) -> Result<(Vec<u8>, Vec<u8>)> {
    if pk.len() != 32 + LWE_K * LWE_N * 2 {
        return err("неверный размер PQ-KEM публичного ключа");
    }
    let mut rho = [0u8; 32];
    rho.copy_from_slice(&pk[0..32]);
    let a = gen_matrix(&rho);
    let mut t = Vec::with_capacity(LWE_K);
    for i in 0..LWE_K {
        let off = 32 + i * LWE_N * 2;
        t.push(poly_decode(&pk[off..off + LWE_N * 2]));
    }
    // Сообщение: 64 случайных бита -> полином (0 или (q+1)/2)
    let m_bits = random_bytes(LWE_N / 8);
    let mut m = [0i32; LWE_N];
    for i in 0..LWE_N {
        let byte = m_bits[i / 8];
        let bit = (byte >> (i % 8)) & 1;
        m[i] = if bit == 1 { (LWE_Q + 1) / 2 } else { 0 };
    }
    let r_seed = random_bytes(32);
    let e1_seed = random_bytes(32);
    let e2_seed = random_bytes(32);
    let mut r = Vec::with_capacity(LWE_K);
    for i in 0..LWE_K {
        let mut seed = r_seed.clone();
        seed.extend_from_slice(&(i as u32).to_be_bytes());
        r.push(sample_small(&seed, 2));
    }
    let e1 = sample_small(&e1_seed, 2);
    let e2 = sample_small(&e2_seed, 2);
    let u = {
        let atr = vec_mat_mul(&r, &a);
        let mut u = Vec::with_capacity(LWE_K);
        for i in 0..LWE_K {
            u.push(poly_add(&atr[i], &e1));
        }
        u
    };
    let v = {
        let ttr = dot_poly(&t, &r);
        let v = poly_add(&ttr, &e2);
        poly_add(&v, &m)
    };
    let mut ct = Vec::new();
    for p in &u {
        ct.extend_from_slice(&poly_encode(p));
    }
    ct.extend_from_slice(&poly_encode(&v));
    let pk_hash = sha256(pk);
    // Привязка шифротекста к общему секрету (как в ML-KEM FIPS 203): без этого
    // атакующий мог менять байты ct в пределах шумового допуска, не меняя ss.
    let mut kdf_in = Vec::with_capacity(m_bits.len() + 32 + ct.len());
    kdf_in.extend_from_slice(&m_bits);
    kdf_in.extend_from_slice(&pk_hash);
    kdf_in.extend_from_slice(&ct);
    let ss = sha256(&kdf_in).to_vec();
    Ok((ct, ss))
}

/// PQ-KEM: декапсуляция. Общий секрет 32 байта.
pub fn kem_decaps(sk: &[u8], ct: &[u8]) -> Result<Vec<u8>> {
    let sk_poly_len = LWE_K * LWE_N * 2;
    if sk.len() != sk_poly_len + 32 + 32 {
        return err("неверный размер PQ-KEM секретного ключа");
    }
    if ct.len() != (LWE_K + 1) * LWE_N * 2 {
        return err("неверный размер PQ-KEM шифротекста");
    }
    let mut s = Vec::with_capacity(LWE_K);
    for i in 0..LWE_K {
        let off = i * LWE_N * 2;
        s.push(poly_decode(&sk[off..off + LWE_N * 2]));
    }
    let pk_hash = &sk[sk_poly_len + 32..sk_poly_len + 64];
    let mut u = Vec::with_capacity(LWE_K);
    for i in 0..LWE_K {
        let off = i * LWE_N * 2;
        u.push(poly_decode(&ct[off..off + LWE_N * 2]));
    }
    let v = poly_decode(&ct[LWE_K * LWE_N * 2..(LWE_K + 1) * LWE_N * 2]);
    let stu = dot_poly(&s, &u);
    let m_prime = poly_sub(&v, &stu);
    let mut m_bits = vec![0u8; LWE_N / 8];
    for i in 0..LWE_N {
        let c = m_prime[i];
        let bit = if c > LWE_Q / 4 && c < 3 * LWE_Q / 4 { 1u8 } else { 0u8 };
        m_bits[i / 8] |= bit << (i % 8);
    }
    let mut kdf_in = Vec::with_capacity(m_bits.len() + 32 + ct.len());
    kdf_in.extend_from_slice(&m_bits);
    kdf_in.extend_from_slice(pk_hash);
    kdf_in.extend_from_slice(ct);
    Ok(sha256(&kdf_in).to_vec())
}

// ---------------------------------------------------------------------------
// Сравнение ECDSA vs PQ (для README/CLI)
// ---------------------------------------------------------------------------
pub fn comparison_table() -> String {
    format!(
        "ECDSA P-256: ключ 65 Б, подпись 64 Б, ~128 бит классика, 0 бит квант (Шор ломает)\n\
         PQ-хеш (WOTS+/Merkle, h={}): ключ 32 Б, подпись {} Б, ~128 бит квант (Гровер)\n\
         X25519: ключ 32 Б, ~128 бит классика, 0 бит квант (Шор ломает)\n\
         PQ-KEM (Module-LWE учебный n={},k={}): ключ {} Б, шифротекст {} Б, квант-стойкий (учебные параметры)\n\
         ChaCha20-Poly1305: ключ 32 Б, 256 бит классика, 128 бит квант (Гровер делит пополам) — уже PQ-безопасен\n",
        MERKLE_H,
        4 + WOTS_LEN * 32 + (MERKLE_H as usize) * 32,
        LWE_N,
        LWE_K,
        32 + LWE_K * LWE_N * 2,
        (LWE_K + 1) * LWE_N * 2,
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sha256_abc() {
        let h = sha256(b"abc");
        assert_eq!(hex::encode(h), "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    #[test]
    fn password_roundtrip() {
        let msg = b"hello quantum world";
        let pkt = encrypt_bytes(msg, "test-password-123", b"").unwrap();
        assert_eq!(decrypt_bytes(&pkt, "test-password-123", b"").unwrap(), msg);
    }

    #[test]
    fn password_wrong_fails() {
        let pkt = encrypt_bytes(b"secret", "right", b"").unwrap();
        assert!(decrypt_bytes(&pkt, "wrong", b"").is_err());
    }

    #[test]
    fn password_tamper_fails() {
        let mut pkt = encrypt_bytes(b"secret", "pw", b"").unwrap();
        let n = pkt.len();
        pkt[n - 1] ^= 1;
        assert!(decrypt_bytes(&pkt, "pw", b"").is_err());
    }

    #[test]
    fn x25519_roundtrip() {
        let (priv_, pub_) = generate_keypair();
        let pkt = encrypt_to_public_key(b"for bob", &pub_, b"").unwrap();
        assert_eq!(decrypt_with_private_key(&pkt, &priv_, b"").unwrap(), b"for bob");
    }

    #[test]
    fn pq_sign_verify() {
        let (secret, public) = pq_keygen();
        let (sig, _new_secret) = pq_sign(&secret, b"important message").unwrap();
        assert!(pq_verify(&public, b"important message", &sig));
        assert!(!pq_verify(&public, b"tampered", &sig));
    }

    #[test]
    fn kem_roundtrip() {
        let (pk, sk) = kem_keygen();
        let (ct, ss) = kem_encaps(&pk).unwrap();
        let ss2 = kem_decaps(&sk, &ct).unwrap();
        assert_eq!(ss, ss2);
    }
}
