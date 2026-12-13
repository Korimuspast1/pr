//! Интеграционные тесты KORIMUS CRYPT v3 (PQXDH + CNSA 2.0).
use korimus_crypt::ratchet::RatchetState;
use korimus_crypt::*;

#[test]
fn hybrid_kem_roundtrip_and_sizes() {
    let bob = HybridKeyPair::generate();
    let pubkey = bob.public_bytes();
    assert_eq!(pubkey.len(), 32 + 1568);
    let (ct, ss_a) = hybrid_encapsulate(&pubkey).unwrap();
    assert_eq!(ct.len(), HYBRID_CT_LEN);
    let ss_b = hybrid_decapsulate(&bob, &ct).unwrap();
    assert_eq!(ss_a, ss_b);
}

#[test]
fn hybrid_kem_wrong_key_and_tamper() {
    let bob = HybridKeyPair::generate();
    let eve = HybridKeyPair::generate();
    let (ct, ss) = hybrid_encapsulate(&bob.public_bytes()).unwrap();

    // чужой ключ
    let ss_eve = hybrid_decapsulate(&eve, &ct).unwrap();
    assert_ne!(ss, ss_eve, "чужой ключ не должен давать тот же секрет");

    // подмена в ML-KEM части
    for pos in [32usize, 100, 800, 1599] {
        let mut bad = ct.clone();
        bad[pos] ^= 1;
        if let Ok(ss_bad) = hybrid_decapsulate(&bob, &bad) {
            assert_ne!(ss, ss_bad, "подмена ct[{pos}] не изменила секрет");
        }
    }
    // подмена эфемерного X25519
    let mut bad = ct.clone();
    bad[0] ^= 1;
    let ss_bad = hybrid_decapsulate(&bob, &bad);
    assert!(ss_bad.is_err() || ss_bad.unwrap() != ss);
}

#[test]
fn hybrid_signatures() {
    let sk = HybridSigningKey::generate();
    let pk = sk.public_bytes();
    assert_eq!(pk.len(), HYBRID_PUB_LEN);
    let msg = b"important document";
    let sig = sk.sign(msg);
    assert_eq!(sig.len(), HYBRID_SIG_LEN);
    assert!(hybrid_verify(&pk, msg, &sig));
    assert!(!hybrid_verify(&pk, b"important documenT", &sig));

    // повреждение каждой половины подписи
    let mut bad = sig.clone();
    bad[0] ^= 1; // ed25519
    assert!(!hybrid_verify(&pk, msg, &bad));
    let mut bad = sig.clone();
    bad[100] ^= 1; // ml-dsa
    assert!(!hybrid_verify(&pk, msg, &bad));

    // чужой публичный ключ
    let sk2 = HybridSigningKey::generate();
    assert!(!hybrid_verify(&sk2.public_bytes(), msg, &sig));

    // восстановление из seed
    let sk3 = HybridSigningKey::from_seed(&sk.secret_bytes()).unwrap();
    assert_eq!(sk3.public_bytes(), pk);
}

#[test]
fn hybrid_keypair_from_seed_is_deterministic() {
    let kp = HybridKeyPair::generate();
    let seed = kp.secret_seed();
    assert_eq!(seed.len(), 96);
    let mut x = [0u8; 32];
    x.copy_from_slice(&seed[..32]);
    let mut pq = [0u8; 64];
    pq.copy_from_slice(&seed[32..]);
    let restored = HybridKeyPair::from_seeds(&x, &pq);
    assert_eq!(restored.public_bytes(), kp.public_bytes());
}

#[test]
fn packet_hybrid_roundtrip_and_tamper() {
    let bob = HybridKeyPair::generate();
    let msg = b"top secret payload";
    let pkt = encrypt_to_hybrid(msg, &bob.public_bytes(), b"ctx").unwrap();
    assert_eq!(decrypt_with_hybrid(&pkt, &bob, b"ctx").unwrap(), msg);
    // чужой AAD
    assert!(decrypt_with_hybrid(&pkt, &bob, b"other").is_err());
    // каждый байт пакета
    let mut undetected = 0;
    for i in 0..pkt.len() {
        let mut bad = pkt.clone();
        bad[i] ^= 1;
        if decrypt_with_hybrid(&bad, &bob, b"ctx").is_ok() {
            undetected += 1;
        }
    }
    assert_eq!(undetected, 0, "подмена байтов пакета должна ломать аутентификацию");
}

#[test]
fn packet_password_mode() {
    let pkt = encrypt_with_password(b"pw data", "strong-password-123!", 100_000, b"").unwrap();
    assert_eq!(decrypt_with_password(&pkt, "strong-password-123!", b"").unwrap(), b"pw data");
    assert!(decrypt_with_password(&pkt, "wrong", b"").is_err());
    // обрезка
    assert!(decrypt_with_password(&pkt[..pkt.len() - 1], "strong-password-123!", b"").is_err());
}

#[test]
fn ratchet_long_conversation() {
    let bob = HybridKeyPair::generate();
    let (mut a, hs) = RatchetState::initiator(&bob.public_bytes()).unwrap();
    let mut b = RatchetState::responder(&bob, &hs).unwrap();
    for round in 0..6 {
        for i in 0..4 {
            let m = format!("a r{round} #{i}");
            let ct = a.encrypt(m.as_bytes()).unwrap();
            assert_eq!(b.decrypt(&ct).unwrap(), m.as_bytes());
        }
        for i in 0..4 {
            let m = format!("b r{round} #{i}");
            let ct = b.encrypt(m.as_bytes()).unwrap();
            assert_eq!(a.decrypt(&ct).unwrap(), m.as_bytes());
        }
    }
}

#[test]
fn ratchet_rejects_replay_and_foreign_messages() {
    let bob = HybridKeyPair::generate();
    let (mut a, hs) = RatchetState::initiator(&bob.public_bytes()).unwrap();
    let mut b = RatchetState::responder(&bob, &hs).unwrap();
    let ct = a.encrypt(b"once").unwrap();
    assert_eq!(b.decrypt(&ct).unwrap(), b"once");
    // повтор того же сообщения: ключ уже использован и удалён
    assert!(b.decrypt(&ct).is_err(), "replay должен отклоняться");

    // чужая сессия
    let eve = HybridKeyPair::generate();
    let (mut e, hs_e) = RatchetState::initiator(&eve.public_bytes()).unwrap();
    let mut eb = RatchetState::responder(&eve, &hs_e).unwrap();
    let e_ct = e.encrypt(b"eve message").unwrap();
    assert!(b.decrypt(&e_ct).is_err());
    assert_eq!(eb.decrypt(&e_ct).unwrap(), b"eve message");
}

#[test]
fn hybrid_keypair_zero_x25519_rejected() {
    // публичный ключ с нулевым X25519 и валидным ML-KEM: должен быть отклонён
    let bob = HybridKeyPair::generate();
    let mut pubkey = bob.public_bytes();
    pubkey[..32].copy_from_slice(&[0u8; 32]);
    // encapsulated может пройти, но shared secret будет вырожденным — проверяем отказ
    let res = hybrid_encapsulate(&pubkey);
    assert!(res.is_err(), "нулевой X25519 должен отклоняться");
}
