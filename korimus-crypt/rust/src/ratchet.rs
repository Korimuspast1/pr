//! Double Ratchet с постквантовым обновлением (Signal-style + ML-KEM-1024).
//!
//! Свойства:
//! * **Forward Secrecy**: цепочка симметричных ключей необратима (BLAKE3), ключ
//!   сообщения удаляется после использования.
//! * **Post-Compromise Security**: каждый DH-эпох добавляет свежий X25519-DH,
//!   а вместе с ним — свежую ML-KEM-1024 инкапсуляцию к PQ-ключу собеседника.
//! * **Порядок/пропуски**: ключи пропущенных сообщений сохраняются ограниченно.
//!
//! Формат сообщения:
//! ```text
//! "KRM3" | ver(1) | dh_pub(32) | pn(4) | n(4) | pq_len(2) | pq_ct | ek_len(2) | ek | nonce(24) | ct||tag
//! ```
//! Заголовок целиком идёт в AAD.

use crate::{
    aead_open, aead_seal, blake3_xof_public, err, kdf_ck, kdf_rk, mlkem_decapsulate,
    mlkem_encapsulate, random_array, CryptError, HybridKeyPair, Result, HYBRID_CT_LEN, KEY_LEN,
    MLKEM_CT_LEN, MLKEM_EK_LEN, NONCE_LEN,
};
use ml_kem::kem::{Kem, KeyExport};
use ml_kem::{DecapsulationKey, MlKem1024};
use rand::rngs::OsRng;
use std::collections::BTreeMap;
use x25519_dalek::{PublicKey, StaticSecret};
use zeroize::Zeroize;

pub const RATCHET_MAGIC: &[u8; 4] = b"KRM3";
pub const RATCHET_VERSION: u8 = 3;
pub const DEFAULT_MAX_SKIP: u32 = 256;

/// Смешивание постквантового секрета в (root, chain_key).
fn mix_pq(root: &[u8; 32], ck: &[u8; 32], ss: &[u8; 32]) -> ([u8; 32], [u8; 32]) {
    let v = blake3_xof_public("KORIMUS-v3 pq-mix", &[root, ck, ss], 64);
    let mut r = [0u8; 32];
    let mut c = [0u8; 32];
    r.copy_from_slice(&v[..32]);
    c.copy_from_slice(&v[32..]);
    (r, c)
}

struct Header {
    dh_pub: [u8; 32],
    pn: u32,
    n: u32,
    pq_ct: Option<Vec<u8>>,
    ek: Option<Vec<u8>>,
    nonce: [u8; NONCE_LEN],
    len: usize,
}

fn parse_message(msg: &[u8]) -> Result<Header> {
    let min = 4 + 1 + 32 + 4 + 4 + 2 + 2 + NONCE_LEN;
    if msg.len() < min {
        return err("ratchet: сообщение слишком короткое");
    }
    if &msg[0..4] != RATCHET_MAGIC {
        return err("ratchet: неверный magic");
    }
    if msg[4] != RATCHET_VERSION {
        return err("ratchet: неподдерживаемая версия");
    }
    let mut dh_pub = [0u8; 32];
    dh_pub.copy_from_slice(&msg[5..37]);
    let pn = u32::from_be_bytes([msg[37], msg[38], msg[39], msg[40]]);
    let n = u32::from_be_bytes([msg[41], msg[42], msg[43], msg[44]]);
    let mut off = 45;
    let pq_len = u16::from_be_bytes([msg[off], msg[off + 1]]) as usize;
    off += 2;
    if msg.len() < off + pq_len + 2 + NONCE_LEN {
        return err("ratchet: обрезанный pq-блок");
    }
    if pq_len != 0 && pq_len != MLKEM_CT_LEN {
        return err("ratchet: неверная длина pq_ct");
    }
    let pq_ct = if pq_len == 0 { None } else { Some(msg[off..off + pq_len].to_vec()) };
    off += pq_len;
    let ek_len = u16::from_be_bytes([msg[off], msg[off + 1]]) as usize;
    off += 2;
    if msg.len() < off + ek_len + NONCE_LEN + 16 {
        return err("ratchet: обрезанный ek-блок");
    }
    if ek_len != 0 && ek_len != MLKEM_EK_LEN {
        return err("ratchet: неверная длина ek");
    }
    let ek = if ek_len == 0 { None } else { Some(msg[off..off + ek_len].to_vec()) };
    off += ek_len;
    let mut nonce = [0u8; NONCE_LEN];
    nonce.copy_from_slice(&msg[off..off + NONCE_LEN]);
    off += NONCE_LEN;
    Ok(Header { dh_pub, pn, n, pq_ct, ek, nonce, len: off })
}

fn build_header(dh_pub: &[u8; 32], pn: u32, n: u32, pq_ct: Option<&[u8]>, ek: Option<&[u8]>, nonce: &[u8; NONCE_LEN]) -> Vec<u8> {
    let pq_len = pq_ct.map_or(0, <[u8]>::len);
    let ek_len = ek.map_or(0, <[u8]>::len);
    let mut h = Vec::with_capacity(45 + pq_len + 2 + ek_len + NONCE_LEN);
    h.extend_from_slice(RATCHET_MAGIC);
    h.push(RATCHET_VERSION);
    h.extend_from_slice(dh_pub);
    h.extend_from_slice(&pn.to_be_bytes());
    h.extend_from_slice(&n.to_be_bytes());
    h.extend_from_slice(&(pq_len as u16).to_be_bytes());
    if let Some(c) = pq_ct {
        h.extend_from_slice(c);
    }
    h.extend_from_slice(&(ek_len as u16).to_be_bytes());
    if let Some(e) = ek {
        h.extend_from_slice(e);
    }
    h.extend_from_slice(nonce);
    h
}

/// Состояние Double Ratchet.
pub struct RatchetState {
    root: [u8; 32],
    dh_self: StaticSecret,
    dh_remote: Option<[u8; 32]>,
    ck_send: Option<[u8; 32]>,
    ck_recv: Option<[u8; 32]>,
    n_send: u32,
    n_recv: u32,
    pn: u32,
    pq_dk: DecapsulationKey<MlKem1024>,
    pq_ek: Vec<u8>,
    pq_ek_remote: Option<Vec<u8>>,
    epoch_pq_ct: Option<Vec<u8>>,
    announce_ek: bool,
    skipped: BTreeMap<(Vec<u8>, u32), [u8; 32]>,
    max_skip: u32,
}

impl Drop for RatchetState {
    fn drop(&mut self) {
        self.root.zeroize();
        if let Some(mut ck) = self.ck_send.take() {
            ck.zeroize();
        }
        if let Some(mut ck) = self.ck_recv.take() {
            ck.zeroize();
        }
        for (_, mut k) in std::mem::take(&mut self.skipped) {
            k.zeroize();
        }
    }
}

impl RatchetState {
    fn new_with_root(root: [u8; 32], dh_self: StaticSecret, pq_dk: DecapsulationKey<MlKem1024>, pq_ek: Vec<u8>, pq_ek_remote: Option<Vec<u8>>) -> Self {
        Self {
            root,
            dh_self,
            dh_remote: None,
            ck_send: None,
            ck_recv: None,
            n_send: 0,
            n_recv: 0,
            pn: 0,
            pq_dk,
            pq_ek,
            pq_ek_remote,
            epoch_pq_ct: None,
            announce_ek: true,
            skipped: BTreeMap::new(),
            max_skip: DEFAULT_MAX_SKIP,
        }
    }

    /// Инициатор: PQXDH к публичному ключу получателя.
    /// Возвращает (состояние, handshake-сообщение для получателя).
    pub fn initiator(recipient_public: &[u8]) -> Result<(Self, Vec<u8>)> {
        if recipient_public.len() != 32 + MLKEM_EK_LEN {
            return err("ratchet: неверный публичный ключ получателя");
        }
        let (pqxdh_ct, ss) = crate::hybrid_encapsulate(recipient_public)?;
        let (pq_dk, pq_ek) = MlKem1024::generate_keypair();
        let pq_ek_bytes = pq_ek.to_bytes().to_vec();

        let mut x_arr = [0u8; 32];
        x_arr.copy_from_slice(&recipient_public[..32]);
        let remote_x = x_arr;

        let dh_self = StaticSecret::random_from_rng(&mut OsRng);
        let dh_out = dh_self.diffie_hellman(&PublicKey::from(remote_x)).to_bytes();
        let (root1, ck1) = kdf_rk(&ss, &dh_out);

        // PQ-обновление: инкапсуляция к ek получателя
        let (pq_ct, pq_ss) = mlkem_encapsulate(&recipient_public[32..])?;
        let (root2, ck2) = mix_pq(&root1, &ck1, &pq_ss);

        let mut st = Self::new_with_root(root2, dh_self, pq_dk, pq_ek_bytes.clone(), Some(recipient_public[32..].to_vec()));
        st.dh_remote = Some(remote_x);
        st.ck_send = Some(ck2);
        st.epoch_pq_ct = Some(pq_ct);

        let mut handshake = Vec::with_capacity(HYBRID_CT_LEN + MLKEM_EK_LEN);
        handshake.extend_from_slice(&pqxdh_ct);
        handshake.extend_from_slice(&pq_ek_bytes);
        Ok((st, handshake))
    }

    /// Респондент: принимает handshake и восстанавливает корень PQXDH.
    pub fn responder(secret: &HybridKeyPair, handshake: &[u8]) -> Result<Self> {
        if handshake.len() != HYBRID_CT_LEN + MLKEM_EK_LEN {
            return err("ratchet: неверный размер handshake");
        }
        let (pqxdh_ct, peer_ek) = handshake.split_at(HYBRID_CT_LEN);
        let ss = crate::hybrid_decapsulate(secret, pqxdh_ct)?;
        // PQ-ключ респондента — его гибридный ML-KEM-ключ (инициатор шифрует на него).
        let pq_dk = secret.pq_dk_reseed()?;
        let pq_ek = secret.pq_public();
        let mut st = Self::new_with_root(ss, secret.x_static(), pq_dk, pq_ek, Some(peer_ek.to_vec()));
        st.announce_ek = true;
        Ok(st)
    }

    fn decapsulate_pq(&self, ct: &[u8]) -> Result<[u8; 32]> {
        mlkem_decapsulate(&self.pq_dk, ct)
    }

    /// DH-шаг храповика: новая цепочка приёма + новая цепочка отправки.
    fn dh_ratchet(&mut self, remote: [u8; 32], pq_ct: Option<&[u8]>) -> Result<()> {
        let remote_pub = PublicKey::from(remote);
        let dh = self.dh_self.diffie_hellman(&remote_pub);
        let (root1, ck_recv_raw) = kdf_rk(&self.root, dh.as_bytes());
        let (root2, ck_recv) = match pq_ct {
            Some(ct) => {
                let ss = self.decapsulate_pq(ct)?;
                mix_pq(&root1, &ck_recv_raw, &ss)
            }
            None => (root1, ck_recv_raw),
        };
        self.root = root2;
        self.ck_recv = Some(ck_recv);
        self.dh_remote = Some(remote);
        self.pn = self.n_send;
        self.n_send = 0;
        self.n_recv = 0;

        // новая пара для отправки
        self.dh_self = StaticSecret::random_from_rng(&mut OsRng);
        let dh2 = self.dh_self.diffie_hellman(&remote_pub);
        let (root3, ck_send_raw) = kdf_rk(&self.root, dh2.as_bytes());
        if let Some(ek) = self.pq_ek_remote.clone() {
            let (pq_ct, pq_ss) = mlkem_encapsulate(&ek)?;
            let (root4, ck_send) = mix_pq(&root3, &ck_send_raw, &pq_ss);
            self.root = root4;
            self.ck_send = Some(ck_send);
            self.epoch_pq_ct = Some(pq_ct);
        } else {
            self.root = root3;
            self.ck_send = Some(ck_send_raw);
        }
        Ok(())
    }

    fn skip_message_keys(&mut self, until: u32) -> Result<()> {
        if self.ck_recv.is_none() {
            return Ok(());
        }
        if until > self.n_recv + self.max_skip {
            return err("ratchet: слишком много пропущенных сообщений");
        }
        let dh = self.dh_remote.ok_or_else(|| CryptError("ratchet: нет удалённого ключа".into()))?;
        while self.n_recv < until {
            let ck = self.ck_recv.ok_or_else(|| CryptError("ratchet: нет цепочки приёма".into()))?;
            let (next, mk) = kdf_ck(&ck);
            self.skipped.insert((dh.to_vec(), self.n_recv), mk);
            self.ck_recv = Some(next);
            self.n_recv += 1;
        }
        Ok(())
    }

    /// Зашифровать сообщение.
    pub fn encrypt(&mut self, plaintext: &[u8]) -> Result<Vec<u8>> {
        let ck = self.ck_send.ok_or_else(|| CryptError("ratchet: нет цепочки отправки".into()))?;
        let (next, mk) = kdf_ck(&ck);
        self.ck_send = Some(next);

        let n = self.n_send;
        self.n_send += 1;
        let dh_pub = PublicKey::from(&self.dh_self).to_bytes();
        // PQ-блок эпоха кладём в КАЖДОЕ сообщение: иначе при доставке
        // не по порядку получатель не сможет вывести цепочку.
        let pq_ct = self.epoch_pq_ct.clone();
        let ek = if self.announce_ek {
            self.announce_ek = false;
            Some(self.pq_ek.clone())
        } else {
            None
        };
        let nonce = random_array::<NONCE_LEN>();
        let header = build_header(&dh_pub, self.pn, n, pq_ct.as_deref(), ek.as_deref(), &nonce);
        let ct = aead_seal(&mk, &nonce, plaintext, &header)?;
        let mut out = header;
        out.extend_from_slice(&ct);
        Ok(out)
    }

    /// Расшифровать сообщение (в том числе пришедшее не по порядку).
    pub fn decrypt(&mut self, message: &[u8]) -> Result<Vec<u8>> {
        let h = parse_message(message)?;

        if self.dh_remote != Some(h.dh_pub) {
            self.skip_message_keys(h.pn)?;
            self.dh_ratchet(h.dh_pub, h.pq_ct.as_deref())?;
        }
        if let Some(ek) = &h.ek {
            self.pq_ek_remote = Some(ek.clone());
        }

        let mk = if h.n < self.n_recv {
            let key = self
                .skipped
                .remove(&(h.dh_pub.to_vec(), h.n))
                .ok_or_else(|| CryptError("ratchet: нет ключа для пропущенного сообщения".into()))?;
            key
        } else {
            while self.n_recv < h.n {
                let ck = self.ck_recv.ok_or_else(|| CryptError("ratchet: нет цепочки приёма".into()))?;
                let (next, mk) = kdf_ck(&ck);
                self.skipped.insert((h.dh_pub.to_vec(), self.n_recv), mk);
                self.ck_recv = Some(next);
                self.n_recv += 1;
            }
            let ck = self.ck_recv.ok_or_else(|| CryptError("ratchet: нет цепочки приёма".into()))?;
            let (next, mk) = kdf_ck(&ck);
            self.ck_recv = Some(next);
            self.n_recv += 1;
            mk
        };

        aead_open(&mk, &h.nonce, &message[h.len..], &message[..h.len])
    }

    /// Диагностика (для тестов): сколько пропущенных ключей хранится.
    pub fn skipped_count(&self) -> usize {
        self.skipped.len()
    }

    /// Диагностика: состояние эпоха.
    pub fn epoch_key(&self) -> [u8; KEY_LEN] {
        self.root
    }
}

/// Публичная обёртка для фаззинга парсера заголовка (не для продакшена).
/// Возвращает `true`, если заголовок разобран без паники.
pub fn parse_ratchet_header_for_fuzzing(bytes: &[u8]) -> bool {
    parse_message(bytes).is_ok()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ratchet_roundtrip_and_ratchet_steps() {
        let bob = HybridKeyPair::generate();
        let (mut alice, handshake) = RatchetState::initiator(&bob.public_bytes()).unwrap();
        let mut bob_st = RatchetState::responder(&bob, &handshake).unwrap();

        // Alice -> Bob (первая эпоха)
        for i in 0..3 {
            let msg = format!("a->b {i}");
            let ct = alice.encrypt(msg.as_bytes()).unwrap();
            assert_eq!(bob_st.decrypt(&ct).unwrap(), msg.as_bytes());
        }
        // Bob -> Alice (новая эпоха: Bob делает DH-ratchet)
        for i in 0..3 {
            let msg = format!("b->a {i}");
            let ct = bob_st.encrypt(msg.as_bytes()).unwrap();
            assert_eq!(alice.decrypt(&ct).unwrap(), msg.as_bytes());
        }
        // снова Alice -> Bob (ещё эпоха)
        let ct = alice.encrypt(b"a->b again").unwrap();
        assert_eq!(bob_st.decrypt(&ct).unwrap(), b"a->b again");
    }

    #[test]
    fn ratchet_out_of_order() {
        let bob = HybridKeyPair::generate();
        let (mut alice, handshake) = RatchetState::initiator(&bob.public_bytes()).unwrap();
        let mut bob_st = RatchetState::responder(&bob, &handshake).unwrap();

        let m0 = alice.encrypt(b"zero").unwrap();
        let m1 = alice.encrypt(b"one").unwrap();
        let m2 = alice.encrypt(b"two").unwrap();

        // доставляем в обратном порядке
        assert_eq!(bob_st.decrypt(&m2).unwrap(), b"two");
        assert_eq!(bob_st.decrypt(&m0).unwrap(), b"zero");
        assert_eq!(bob_st.decrypt(&m1).unwrap(), b"one");
    }

    #[test]
    fn ratchet_tamper_and_wrong_recipient() {
        let bob = HybridKeyPair::generate();
        let (mut alice, handshake) = RatchetState::initiator(&bob.public_bytes()).unwrap();
        let mut bob_st = RatchetState::responder(&bob, &handshake).unwrap();

        let mut ct = alice.encrypt(b"secret").unwrap();
        let last = ct.len() - 1;
        ct[last] ^= 1;
        assert!(bob_st.decrypt(&ct).is_err());

        // чужой получатель не может расшифровать handshake
        let eve = HybridKeyPair::generate();
        assert!(RatchetState::responder(&eve, &handshake).is_err()
            || RatchetState::responder(&eve, &handshake).unwrap().decrypt(&alice.encrypt(b"x").unwrap()).is_err());
    }
}
