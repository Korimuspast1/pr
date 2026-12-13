#![allow(clippy::uninlined_format_args)]
//! Пробник API: проверяет, что официальные крейты вызываются именно так, как мы думаем.
//! Этот файл — временная страховка: он компилируется раньше основного ядра.
use ml_dsa::{Generate, Keypair, MlDsa87, SignatureEncoding, Signer, SigningKey, Verifier};
use ml_kem::kem::{Decapsulate, Encapsulate, Kem, KeyExport};
use ml_kem::MlKem1024;

#[test]
fn probe_mlkem() {
    let (dk, ek) = MlKem1024::generate_keypair();
    let (ct, k_send) = ek.encapsulate();
    let k_recv = dk.decapsulate(&ct);
    assert_eq!(k_send, k_recv, "ML-KEM-1024 roundtrip");
    println!(
        "ML-KEM-1024: ek={} ct={} ss={}",
        ek.to_bytes().len(),
        ct.len(),
        k_send.len()
    );
    let seed = dk.to_seed().expect("seed must be available");
    println!("dk seed len = {}", seed.len());
}

#[test]
fn probe_mldsa() {
    let sk = SigningKey::<MlDsa87>::generate();
    let msg = b"hello quantum";
    let sig = sk.sign(msg);
    sk.verifying_key().verify(msg, &sig).expect("verify");
    println!(
        "ML-DSA-87: vk={} sig={}",
        sk.verifying_key().encode().len(),
        sig.to_bytes().len()
    );
    let seed = sk.to_seed();
    let sk2 = SigningKey::<MlDsa87>::from_seed(&seed);
    assert_eq!(sk2.verifying_key().encode(), sk.verifying_key().encode());
    assert!(sk.verifying_key().verify(b"tampered", &sig).is_err());
}

#[test]
fn probe_blake3_xchacha_ed25519() {
    // BLAKE3 как KDF
    let k = blake3::derive_key("KORIMUS-v3 root", b"input keying material");
    assert_eq!(k.len(), 32);
    // XChaCha20-Poly1305
    use chacha20poly1305::aead::{Aead, Payload};
    use chacha20poly1305::{KeyInit, XChaCha20Poly1305, XNonce};
    let key = [7u8; 32];
    let nonce = [9u8; 24];
    let cipher = XChaCha20Poly1305::new_from_slice(&key).unwrap();
    let ct = cipher
        .encrypt(XNonce::from_slice(&nonce), Payload { msg: b"hi", aad: b"hdr" })
        .unwrap();
    let pt = cipher
        .decrypt(XNonce::from_slice(&nonce), Payload { msg: &ct, aad: b"hdr" })
        .unwrap();
    assert_eq!(pt, b"hi");
    // Ed25519
    use ed25519_dalek::{Signer as _, SigningKey as EdSigningKey, Verifier as _};
    let sk = EdSigningKey::generate(&mut rand::rngs::OsRng);
    let sig = sk.sign(b"msg");
    sk.verifying_key().verify(b"msg", &sig).unwrap();
    println!("ed25519 sk={} vk={} sig={}", sk.to_bytes().len(), sk.verifying_key().to_bytes().len(), sig.to_bytes().len());
}

#[test]
fn probe_conversions() {
    // ml-kem: ek из байтов
    let (dk, ek) = MlKem1024::generate_keypair();
    let ek_bytes = ek.to_bytes();
    let key = ml_kem::Key::<ml_kem::EncapsulationKey<MlKem1024>>::try_from(ek_bytes.as_slice()).expect("key from bytes");
    let _ek2 = ml_kem::EncapsulationKey::<MlKem1024>::new(&key).expect("ek new");
    // ml-kem: dk из seed
    let seed = dk.to_seed().expect("seed");
    let _dk2 = ml_kem::DecapsulationKey::<MlKem1024>::from_seed(seed);
    // ml-dsa: публичный ключ и подпись из байтов
    let sk = SigningKey::<MlDsa87>::generate();
    let sig = sk.sign(b"x");
    let pk_bytes = sk.verifying_key().encode();
    let enc = ml_dsa::EncodedVerifyingKey::<MlDsa87>::try_from(pk_bytes.as_slice()).expect("vk bytes");
    let vk = ml_dsa::VerifyingKey::<MlDsa87>::decode(&enc);
    let sig_bytes = sig.to_bytes();
    let sig2 = ml_dsa::Signature::<MlDsa87>::try_from(sig_bytes.as_slice()).expect("sig bytes");
    vk.verify(b"x", &sig2).expect("verify");
    // ml-dsa seed
    let ms = ml_dsa::Seed::default();
    let _sk2 = SigningKey::<MlDsa87>::from_seed(&ms);
}
