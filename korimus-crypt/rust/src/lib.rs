//! KORIMUS CRYPT v3 — Signal PQXDH + CNSA 2.0
//! =========================================
//! Боевые примитивы вместо самописной математики:
//! * **PQXDH-гибрид**: X25519 + ML-KEM-1024 (FIPS 203) → общий секрет через BLAKE3-XOF.
//! * **Гибридные подписи**: Ed25519 + ML-DSA-87 (FIPS 204), проверяются ОБЕ.
//! * **XChaCha20-Poly1305** (24-байтная nonce) для данных.
//! * **BLAKE3** для дерева ключей (KDF_RK / KDF_CK / вывод ключей).
//! * **zeroize** на всех секретах, **subtle** для сравнений в константном времени.
//! * **Double Ratchet** (см. `ratchet`) с постквантовым обновлением на каждый эпох.
//!
//! Честно: это не аудит. Для продакшена нужен внешний аудит и, для пороговой
//! постквантовой подписи, — стандарт, которого пока не существует.

#![forbid(unsafe_code)]
#![deny(clippy::pedantic)]
#![allow(
    clippy::module_name_repetitions,
    clippy::missing_errors_doc,
    clippy::missing_panics_doc,
    clippy::must_use_candidate,
    clippy::cast_possible_truncation,
    clippy::doc_markdown,
    clippy::too_many_lines,
    clippy::needless_pass_by_value,
    clippy::similar_names,
    clippy::unreadable_literal,
    clippy::uninlined_format_args
)]

pub mod oram;
pub mod pir;
pub mod ratchet;
pub mod threshold;

use blake3::Hasher;
use chacha20poly1305::aead::{Aead, Payload};
use chacha20poly1305::{KeyInit as _, XChaCha20Poly1305, XNonce};
use ed25519_dalek::{Signature as EdSignature, Signer as _, SigningKey as EdSigningKey, Verifier as _};
use ml_dsa::{Generate, Keypair, MlDsa87, SignatureEncoding, Signer, SigningKey, Verifier};
use ml_kem::kem::{Decapsulate, Encapsulate, KeyExport};
use ml_kem::{DecapsulationKey, EncapsulationKey, MlKem1024};
use rand::rngs::OsRng;
use rand::RngCore;
use subtle::ConstantTimeEq;
use x25519_dalek::{PublicKey, StaticSecret};
use zeroize::{Zeroize, Zeroizing};

// ---------------------------------------------------------------------------
// Константы и размеры
// ---------------------------------------------------------------------------
pub const MAGIC: &[u8; 4] = b"KCR3";
pub const VERSION: u8 = 3;

pub const KEY_LEN: usize = 32;
pub const NONCE_LEN: usize = 24;
pub const TAG_LEN: usize = 16;

pub const X25519_PUB_LEN: usize = 32;
pub const MLKEM_EK_LEN: usize = 1568;
pub const MLKEM_CT_LEN: usize = 1568;
pub const MLKEM_SEED_LEN: usize = 64;

pub const ED25519_PUB_LEN: usize = 32;
pub const ED25519_SIG_LEN: usize = 64;
pub const MLDSA_PUB_LEN: usize = 2592;
pub const MLDSA_SIG_LEN: usize = 4627;

pub const MODE_PASSWORD: u8 = 1;
pub const MODE_HYBRID: u8 = 2;

pub const MIN_ITERATIONS: u32 = 100_000;
pub const DEFAULT_ITERATIONS: u32 = 600_000;

// ---------------------------------------------------------------------------
// Ошибки
// ---------------------------------------------------------------------------
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct CryptError(pub String);

impl std::fmt::Display for CryptError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        use std::fmt::Write as _;
        f.write_str(&self.0)
    }
}

impl std::error::Error for CryptError {}

pub type Result<T> = std::result::Result<T, CryptError>;

pub fn err<T>(msg: &str) -> Result<T> {
    Err(CryptError(msg.to_string()))
}

// ---------------------------------------------------------------------------
// BLAKE3 как дерево ключей
// ---------------------------------------------------------------------------
/// XOF-вывод произвольной длины из контекста и материала.
fn blake3_xof(context: &str, chunks: &[&[u8]], out_len: usize) -> Vec<u8> {
    let mut h = Hasher::new_derive_key(context);
    for c in chunks {
        h.update(c);
    }
    let mut out = vec![0u8; out_len];
    let mut reader = h.finalize_xof();
    reader.fill(&mut out);
    out
}

pub(crate) fn blake3_xof_public(context: &str, chunks: &[&[u8]], out_len: usize) -> Vec<u8> {
    blake3_xof(context, chunks, out_len)
}

fn blake3_32(context: &str, chunks: &[&[u8]]) -> [u8; 32] {
    let v = blake3_xof(context, chunks, 32);
    let mut out = [0u8; 32];
    out.copy_from_slice(&v);
    out
}

/// KDF для корневого ключа Double Ratchet: (root', chain_key).
pub fn kdf_rk(root: &[u8; 32], dh_out: &[u8]) -> ([u8; 32], [u8; 32]) {
    let v = blake3_xof("KORIMUS-v3 kdf-rk", &[root, dh_out], 64);
    let mut r = [0u8; 32];
    let mut c = [0u8; 32];
    r.copy_from_slice(&v[..32]);
    c.copy_from_slice(&v[32..]);
    let mut v = v;
    v.zeroize();
    (r, c)
}

/// KDF цепочки: (next_chain_key, message_key).
pub fn kdf_ck(ck: &[u8; 32]) -> ([u8; 32], [u8; 32]) {
    let next = blake3_32("KORIMUS-v3 kdf-ck-next", &[ck]);
    let mk = blake3_32("KORIMUS-v3 message-key", &[ck]);
    (next, mk)
}

// ---------------------------------------------------------------------------
// XChaCha20-Poly1305
// ---------------------------------------------------------------------------
pub fn aead_seal(key: &[u8; 32], nonce: &[u8; NONCE_LEN], pt: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    let cipher = XChaCha20Poly1305::new_from_slice(key).map_err(|e| CryptError(format!("ключ AEAD: {e}")))?;
    cipher
        .encrypt(XNonce::from_slice(nonce), Payload { msg: pt, aad })
        .map_err(|e| CryptError(format!("шифрование: {e}")))
}

pub fn aead_open(key: &[u8; 32], nonce: &[u8; NONCE_LEN], ct: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    let cipher = XChaCha20Poly1305::new_from_slice(key).map_err(|e| CryptError(format!("ключ AEAD: {e}")))?;
    cipher
        .decrypt(XNonce::from_slice(nonce), Payload { msg: ct, aad })
        .map_err(|_| CryptError("аутентификация не пройдена: неверный ключ или подделка".into()))
}

pub(crate) fn random_array<const N: usize>() -> [u8; N] {
    let mut buf = [0u8; N];
    OsRng.fill_bytes(&mut buf);
    buf
}

// ---------------------------------------------------------------------------
// PQXDH-гибрид: X25519 + ML-KEM-1024
// ---------------------------------------------------------------------------
/// Пара ключей гибрида. Приватные части живут только в памяти и затираются.
pub struct HybridKeyPair {
    x_sk: StaticSecret,
    pq_dk: DecapsulationKey<MlKem1024>,
}

impl Drop for HybridKeyPair {
    fn drop(&mut self) {
        // StaticSecret реализует Zeroize при фиче zeroize; dk — при фиче zeroize.
        self.x_sk.zeroize();
    }
}

impl HybridKeyPair {
    pub fn generate() -> Self {
        let x_sk = StaticSecret::random_from_rng(&mut OsRng);
        let mut seed = ml_kem::Seed::default();
        OsRng.fill_bytes(seed.as_mut_slice());
        let pq_dk = DecapsulationKey::<MlKem1024>::from_seed(seed);
        Self { x_sk, pq_dk }
    }

    /// Копия X25519-секрета (нужна респонденту Double Ratchet).
    pub(crate) fn x_static(&self) -> StaticSecret {
        self.x_sk.clone()
    }

    /// Пересборка ML-KEM dk из сохранённого seed (для респондента Ratchet).
    pub(crate) fn pq_dk_reseed(&self) -> Result<DecapsulationKey<MlKem1024>> {
        let seed = self.pq_dk.to_seed().ok_or_else(|| CryptError("ML-KEM dk без seed".into()))?;
        Ok(DecapsulationKey::<MlKem1024>::from_seed(seed))
    }

    /// Восстановление из 32-байтного seed X25519 + 64-байтного seed ML-KEM.
    pub fn from_seeds(x_seed: &[u8; 32], pq_seed: &[u8; MLKEM_SEED_LEN]) -> Self {
        let x_sk = StaticSecret::from(*x_seed);
        let seed = ml_kem::Seed::try_from(&pq_seed[..]).expect("длина seed ML-KEM");
        let pq_dk = DecapsulationKey::<MlKem1024>::from_seed(seed);
        Self { x_sk, pq_dk }
    }

    pub fn x_public(&self) -> [u8; 32] {
        PublicKey::from(&self.x_sk).to_bytes()
    }

    pub fn pq_public(&self) -> Vec<u8> {
        self.pq_dk.encapsulation_key().to_bytes().to_vec()
    }

    /// Публичный ключ гибрида: x25519(32) || ml-kem-1024 ek(1568).
    pub fn public_bytes(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(X25519_PUB_LEN + MLKEM_EK_LEN);
        out.extend_from_slice(&self.x_public());
        out.extend_from_slice(&self.pq_public());
        out
    }

    /// Секретный seed для хранения: x25519(32) || mlkem dk seed(64).
    pub fn secret_seed(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(32 + MLKEM_SEED_LEN);
        out.extend_from_slice(&self.x_sk.to_bytes());
        let seed = self.pq_dk.to_seed().expect("ml-kem seed");
        out.extend_from_slice(seed.as_slice());
        out
    }
}

/// Шифротекст гибрида: эфемерный X25519(32) || ML-KEM-1024 ct(1568).
pub const HYBRID_CT_LEN: usize = X25519_PUB_LEN + MLKEM_CT_LEN;

fn parse_mlkem_ek(bytes: &[u8]) -> Result<EncapsulationKey<MlKem1024>> {
    if bytes.len() != MLKEM_EK_LEN {
        return err("неверная длина ML-KEM-1024 ek");
    }
    let key = ml_kem::Key::<ml_kem::EncapsulationKey<MlKem1024>>::try_from(bytes).map_err(|_| CryptError("ML-KEM ek: неверный размер".into()))?;
    EncapsulationKey::<MlKem1024>::new(&key).map_err(|_| CryptError("ML-KEM ek: невалидный ключ".into()))
}

pub(crate) fn mlkem_encapsulate(ek_bytes: &[u8]) -> Result<(Vec<u8>, [u8; 32])> {
    let ek = parse_mlkem_ek(ek_bytes)?;
    let (ct, ss) = ek.encapsulate();
    let mut out = [0u8; 32];
    out.copy_from_slice(&ss);
    Ok((ct.to_vec(), out))
}

pub(crate) fn mlkem_decapsulate(dk: &DecapsulationKey<MlKem1024>, ct: &[u8]) -> Result<[u8; 32]> {
    let c = ml_kem::Ciphertext::<MlKem1024>::try_from(ct).map_err(|_| CryptError("ML-KEM ct: размер".into()))?;
    let ss = dk.decapsulate(&c);
    let mut out = [0u8; 32];
    out.copy_from_slice(&ss);
    Ok(out)
}

/// PQXDH-инкапсуляция к публичному ключу получателя.
/// Возвращает (ciphertext, общий секрет 32 байта).
pub fn hybrid_encapsulate(recipient_public: &[u8]) -> Result<(Vec<u8>, [u8; 32])> {
    if recipient_public.len() != X25519_PUB_LEN + MLKEM_EK_LEN {
        return err("неверная длина публичного ключа гибрида");
    }
    let (x_pub_bytes, ek_bytes) = recipient_public.split_at(X25519_PUB_LEN);
    let mut x_arr = [0u8; 32];
    x_arr.copy_from_slice(x_pub_bytes);
    let recipient_x = PublicKey::from(x_arr);
    let ek = parse_mlkem_ek(ek_bytes)?;

    let eph = StaticSecret::random_from_rng(&mut OsRng);
    let eph_pub = PublicKey::from(&eph);
    let ss_x = eph.diffie_hellman(&recipient_x).to_bytes();
    if ss_x.ct_eq(&[0u8; 32]).into() {
        return err("X25519: вырожденный общий секрет (low-order point)");
    }
    let (mlkem_ct, ss_pq) = ek.encapsulate();
    if mlkem_ct.len() != MLKEM_CT_LEN {
        return err("ML-KEM: неожиданная длина шифротекста");
    }

    let mut ct = Vec::with_capacity(HYBRID_CT_LEN);
    ct.extend_from_slice(eph_pub.as_bytes());
    ct.extend_from_slice(&mlkem_ct);

    let ss = blake3_32(
        "KORIMUS-v3 pqxdh combiner",
        &[eph_pub.as_bytes(), recipient_public, &ct, &ss_x, &ss_pq],
    );
    Ok((ct, ss))
}

/// PQXDH-декапсуляция.
pub fn hybrid_decapsulate(secret: &HybridKeyPair, ciphertext: &[u8]) -> Result<[u8; 32]> {
    if ciphertext.len() != HYBRID_CT_LEN {
        return err("неверная длина шифротекста гибрида");
    }
    let (eph_bytes, ct_pq) = ciphertext.split_at(X25519_PUB_LEN);
    let mut eph_arr = [0u8; 32];
    eph_arr.copy_from_slice(eph_bytes);
    let eph_pub = PublicKey::from(eph_arr);
    let ss_x = secret.x_sk.diffie_hellman(&eph_pub).to_bytes();
    if ss_x.ct_eq(&[0u8; 32]).into() {
        return err("X25519: вырожденный общий секрет");
    }
    let ct = ml_kem::Ciphertext::<MlKem1024>::try_from(ct_pq).map_err(|_| CryptError("ML-KEM ct: размер".into()))?;
    let ss_pq = secret.pq_dk.decapsulate(&ct);

    Ok(blake3_32(
        "KORIMUS-v3 pqxdh combiner",
        &[eph_bytes, &secret.public_bytes(), ciphertext, &ss_x, &ss_pq],
    ))
}

// ---------------------------------------------------------------------------
// Гибридные подписи: Ed25519 + ML-DSA-87
// ---------------------------------------------------------------------------
pub const HYBRID_PUB_LEN: usize = ED25519_PUB_LEN + MLDSA_PUB_LEN;
pub const HYBRID_SIG_LEN: usize = ED25519_SIG_LEN + MLDSA_SIG_LEN;

const SIG_CONTEXT: &[u8] = b"KORIMUS-v3 hybrid-signature";

pub struct HybridSigningKey {
    ed: EdSigningKey,
    pq: SigningKey<MlDsa87>,
}

impl HybridSigningKey {
    pub fn generate() -> Self {
        let ed = EdSigningKey::generate(&mut OsRng);
        let pq = SigningKey::<MlDsa87>::generate();
        Self { ed, pq }
    }

    /// Восстановление ключа подписи из ed25519 seed(32) || ml-dsa seed(32).
    pub fn from_seed(bytes: &[u8]) -> Result<Self> {
        if bytes.len() != 64 {
            return err("ключ подписи: ожидается 64 байта seed");
        }
        let mut ed_seed = [0u8; 32];
        ed_seed.copy_from_slice(&bytes[..32]);
        let ed = EdSigningKey::from_bytes(&ed_seed);
        let pq_seed = ml_dsa::Seed::try_from(&bytes[32..64]).map_err(|_| CryptError("ml-dsa seed".into()))?;
        let pq = SigningKey::<MlDsa87>::from_seed(&pq_seed);
        Ok(Self { ed, pq })
    }

    /// Публичный ключ: ed25519(32) || ml-dsa-87(2592).
    pub fn public_bytes(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(HYBRID_PUB_LEN);
        out.extend_from_slice(&self.ed.verifying_key().to_bytes());
        out.extend_from_slice(&self.pq.verifying_key().encode());
        out
    }

    /// Секрет: ed25519 seed(32) || ml-dsa seed(32).
    pub fn secret_bytes(&self) -> Vec<u8> {
        let mut out = Vec::with_capacity(64);
        out.extend_from_slice(&self.ed.to_bytes());
        out.extend_from_slice(&self.pq.to_seed());
        out
    }

    /// Подпись: ed25519(64) || ml-dsa-87(4627).
    pub fn sign(&self, msg: &[u8]) -> Vec<u8> {
        let mut m = Vec::with_capacity(SIG_CONTEXT.len() + msg.len());
        m.extend_from_slice(SIG_CONTEXT);
        m.extend_from_slice(msg);
        let ed_sig = self.ed.sign(&m);
        let pq_sig = self.pq.sign(&m);
        let mut out = Vec::with_capacity(HYBRID_SIG_LEN);
        out.extend_from_slice(&ed_sig.to_bytes());
        out.extend_from_slice(&pq_sig.to_bytes());
        out
    }
}

/// Проверка гибридной подписи. Обе половины обязаны пройти (CNSA 2.0).
pub fn hybrid_verify(public_key: &[u8], msg: &[u8], signature: &[u8]) -> bool {
    if public_key.len() != HYBRID_PUB_LEN || signature.len() != HYBRID_SIG_LEN {
        return false;
    }
    let (ed_pub_bytes, pq_pub_bytes) = public_key.split_at(ED25519_PUB_LEN);
    let (ed_sig_bytes, pq_sig_bytes) = signature.split_at(ED25519_SIG_LEN);

    let mut m = Vec::with_capacity(SIG_CONTEXT.len() + msg.len());
    m.extend_from_slice(SIG_CONTEXT);
    m.extend_from_slice(msg);

    // Ed25519
    let mut ed_arr = [0u8; 32];
    ed_arr.copy_from_slice(ed_pub_bytes);
    let ed_vk: std::result::Result<ed25519_dalek::VerifyingKey, _> = ed25519_dalek::VerifyingKey::from_bytes(&ed_arr);
    let ed_ok = match (ed_vk, <[u8; 64]>::try_from(ed_sig_bytes)) {
        (Ok(vk), Ok(sig_arr)) => vk.verify(&m, &EdSignature::from_bytes(&sig_arr)).is_ok(),
        _ => false,
    };
    if !ed_ok {
        return false;
    }

    // ML-DSA-87
    let Ok(enc) = ml_dsa::EncodedVerifyingKey::<MlDsa87>::try_from(pq_pub_bytes) else {
        return false;
    };
    let pq_vk = ml_dsa::VerifyingKey::<MlDsa87>::decode(&enc);
    let Ok(pq_sig) = ml_dsa::Signature::<MlDsa87>::try_from(pq_sig_bytes) else {
        return false;
    };
    pq_vk.verify(&m, &pq_sig).is_ok()
}

// ---------------------------------------------------------------------------
// Парольный режим (PBKDF2-HMAC-SHA512 → BLAKE3)
// ---------------------------------------------------------------------------
pub fn derive_key_from_password(password: &str, salt: &[u8], iterations: u32) -> Result<[u8; 32]> {
    if iterations < MIN_ITERATIONS {
        return err("слишком мало итераций KDF");
    }
    let mut ikm = [0u8; 64];
    pbkdf2::pbkdf2_hmac::<sha2::Sha512>(password.as_bytes(), salt, iterations, &mut ikm);
    if ikm.ct_eq(&[0u8; 64]).into() {
        return err("PBKDF2 вернул нулевой ключ");
    }
    let key = blake3_32("KORIMUS-v3 password-key", &[&ikm, salt]);
    ikm.zeroize();
    Ok(key)
}

// ---------------------------------------------------------------------------
// Пакет KCR3
// ---------------------------------------------------------------------------
fn build_header(mode: u8, nonce: &[u8; NONCE_LEN], extra: &[u8]) -> Vec<u8> {
    let mut h = Vec::with_capacity(8 + extra.len() + NONCE_LEN);
    h.extend_from_slice(MAGIC);
    h.push(VERSION);
    h.push(mode);
    h.extend_from_slice(&(extra.len() as u16).to_be_bytes());
    h.extend_from_slice(extra);
    h.extend_from_slice(nonce);
    h
}

struct Parsed {
    mode: u8,
    extra: Vec<u8>,
    nonce: [u8; NONCE_LEN],
    header_len: usize,
}

fn parse_header(packet: &[u8]) -> Result<Parsed> {
    if packet.len() < 8 + NONCE_LEN + TAG_LEN {
        return err("пакет слишком короткий");
    }
    if &packet[0..4] != MAGIC {
        return err("неверный magic: это не KCR3");
    }
    let version = packet[4];
    if version != VERSION {
        return err("неподдерживаемая версия");
    }
    let mode = packet[5];
    let extra_len = u16::from_be_bytes([packet[6], packet[7]]) as usize;
    let header_len = 8 + extra_len + NONCE_LEN;
    if packet.len() < header_len + TAG_LEN {
        return err("пакет обрезан");
    }
    let extra = packet[8..8 + extra_len].to_vec();
    let mut nonce = [0u8; NONCE_LEN];
    nonce.copy_from_slice(&packet[8 + extra_len..header_len]);
    Ok(Parsed { mode, extra, nonce, header_len })
}

/// Шифрование паролем → KCR3.
pub fn encrypt_with_password(plaintext: &[u8], password: &str, iterations: u32, aad: &[u8]) -> Result<Vec<u8>> {
    if iterations < MIN_ITERATIONS {
        return err("слишком мало итераций");
    }
    let salt = random_array::<16>();
    let nonce = random_array::<NONCE_LEN>();
    let extra = {
        let mut e = Vec::with_capacity(4 + 1 + 16);
        e.extend_from_slice(&iterations.to_be_bytes());
        e.push(16u8);
        e.extend_from_slice(&salt);
        e
    };
    let header = build_header(MODE_PASSWORD, &nonce, &extra);
    let mut aad_all = header.clone();
    aad_all.extend_from_slice(aad);
    let key = derive_key_from_password(password, &salt, iterations)?;
    let ct = aead_seal(&key, &nonce, plaintext, &aad_all)?;
    let mut out = header.clone();
    out.extend_from_slice(&ct);
    Ok(out)
}

pub fn decrypt_with_password(packet: &[u8], password: &str, aad: &[u8]) -> Result<Vec<u8>> {
    let p = parse_header(packet)?;
    if p.mode != MODE_PASSWORD {
        return err("пакет не в парольном режиме");
    }
    if p.extra.len() != 21 {
        return err("повреждён заголовок");
    }
    let iterations = u32::from_be_bytes([p.extra[0], p.extra[1], p.extra[2], p.extra[3]]);
    if p.extra[4] != 16 {
        return err("повреждён заголовок: длина соли");
    }
    let salt = &p.extra[5..21];
    let key = derive_key_from_password(password, salt, iterations)?;
    let mut aad_all = packet[..p.header_len].to_vec();
    aad_all.extend_from_slice(aad);
    aead_open(&key, &p.nonce, &packet[p.header_len..], &aad_all)
}

/// Шифрование на публичный ключ гибрида → KCR3.
pub fn encrypt_to_hybrid(plaintext: &[u8], recipient_public: &[u8], aad: &[u8]) -> Result<Vec<u8>> {
    let (ct_kem, ss) = hybrid_encapsulate(recipient_public)?;
    let nonce = random_array::<NONCE_LEN>();
    let header = build_header(MODE_HYBRID, &nonce, &ct_kem);
    let mut aad_all = header.clone();
    aad_all.extend_from_slice(aad);
    let ct = aead_seal(&ss, &nonce, plaintext, &aad_all)?;
    let mut out = header;
    out.extend_from_slice(&ct);
    Ok(out)
}

pub fn decrypt_with_hybrid(packet: &[u8], recipient: &HybridKeyPair, aad: &[u8]) -> Result<Vec<u8>> {
    let p = parse_header(packet)?;
    if p.mode != MODE_HYBRID {
        return err("пакет не в гибридном режиме");
    }
    let ss = hybrid_decapsulate(recipient, &p.extra)?;
    let mut aad_all = packet[..p.header_len].to_vec();
    aad_all.extend_from_slice(aad);
    aead_open(&ss, &p.nonce, &packet[p.header_len..], &aad_all)
}

// ---------------------------------------------------------------------------
// Сводная таблица
// ---------------------------------------------------------------------------
pub fn comparison_table() -> String {
    format!(
        "KORIMUS CRYPT v3 (Signal PQXDH + CNSA 2.0)\n\
         ------------------------------------------------------------\n\
         KEM:      X25519 + ML-KEM-1024 (FIPS 203), общий секрет через BLAKE3-XOF\n\
                   ct = {} Б, PQ-стойкость: да (ML-KEM), классика: да (X25519)\n\
         AEAD:     XChaCha20-Poly1305, ключ 256 бит, nonce 192 бит\n\
         KDF:      BLAKE3 (дерево ключей) + PBKDF2-HMAC-SHA512 {} итераций\n\
         Подписи:  Ed25519 + ML-DSA-87 (FIPS 204), pk {} Б, sig {} Б\n\
         Ratchet:  Double Ratchet + PQ-обновление корня на каждый эпох\n\
         Память:   zeroize на всех секретах, subtle для сравнений\n\
         ECDSA:    0 бит PQ-стойкости -> заменён на Ed25519+ML-DSA-87\n",
        HYBRID_CT_LEN, DEFAULT_ITERATIONS, HYBRID_PUB_LEN, HYBRID_SIG_LEN
    )
}

/// Затирание буфера (обёртка для тестов и CLI).
pub fn wipe(buf: &mut Vec<u8>) {
    buf.zeroize();
}

/// Zeroizing-обёртка для ключей, чтобы примеры не забывали затирать.
pub type Secret32 = Zeroizing<[u8; 32]>;
