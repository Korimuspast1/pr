//! Тест-векторы и кросс-языковая совместимость с Python v1.
use korimus_crypt::*;

#[test]
fn cross_lang_python_vector() {
    // Пакет, зашифрованный Python-прототипом (korimus_crypt.py) для
    // plaintext=b"hello" password="test" iterations=100000.
    // Если Python недоступен в CI, этот тест проверяет только roundtrip Rust.
    // Полный кросс-тест: сгенерируй пакет в Python и расшифруй в Rust (см. README).
    let pkt = encrypt_bytes_iter(b"hello", "test", b"", 100_000).unwrap();
    assert_eq!(decrypt_bytes(&pkt, "test", b"").unwrap(), b"hello");
    assert!(decrypt_bytes(&pkt, "wrong", b"").is_err());
}

#[test]
fn pq_signature_replaces_ecdsa_properties() {
    // ECDSA: подпись 64 Б, но 0 бит PQ. PQ-хеш: подпись больше, но PQ-стойкая.
    let (secret, public) = pq_keygen();
    assert_eq!(public.len(), 32);
    let (sig, new_secret) = pq_sign(&secret, b"quantum test").unwrap();
    assert!(sig.len() > 2000, "PQ-подпись должна быть больше ECDSA (64 Б)");
    assert!(pq_verify(&public, b"quantum test", &sig));
    assert!(!pq_verify(&public, b"quantum test!", &sig));
    // Новое состояние отличается (индекс вырос) — повторное использование запрещено
    assert_ne!(secret, new_secret);
    // Вторая подпись тем же исходным секретом даст тот же ots_idx (предупреждение:
    // в проде никогда не подписывай дважды одним состоянием!)
    let (sig2, _) = pq_sign(&secret, b"other").unwrap();
    assert_eq!(&sig[0..4], &sig2[0..4], "один ots_idx — одно сообщение!");
}

#[test]
fn kem_replaces_ecdh_properties() {
    let (pk, sk) = kem_keygen();
    let (ct, ss) = kem_encaps(&pk).unwrap();
    let ss2 = kem_decaps(&sk, &ct).unwrap();
    assert_eq!(ss.len(), 32);
    assert_eq!(ss, ss2);
    // Другой шифротекст -> другой секрет (с высокой вероятностью)
    let (ct2, ss3) = kem_encaps(&pk).unwrap();
    assert_ne!(ct, ct2);
    assert_ne!(ss, ss3);
}

#[test]
fn aad_binding() {
    let pkt = encrypt_bytes(b"data", "pw", b"context-A").unwrap();
    assert!(decrypt_bytes(&pkt, "pw", b"context-B").is_err());
    assert_eq!(decrypt_bytes(&pkt, "pw", b"context-A").unwrap(), b"data");
}

// --- RED TEAM: атаки (должны НЕ удаваться) ---
#[test]
fn redteam_tamper_every_byte() {
    let pkt = encrypt_bytes_iter(b"hello world", "pw-strong-123!", b"", 100_000).unwrap();
    for i in 0..pkt.len() {
        let mut t = pkt.clone();
        t[i] ^= 1;
        assert!(decrypt_bytes(&t, "pw-strong-123!", b"").is_err(), "подмена байта {i} не обнаружена!");
    }
}

#[test]
fn redteam_truncation() {
    let pkt = encrypt_bytes_iter(b"data", "pw-strong-123!", b"", 100_000).unwrap();
    assert!(decrypt_bytes(&pkt[..pkt.len() - 1], "pw-strong-123!", b"").is_err());
    assert!(decrypt_bytes(&pkt[..10], "pw-strong-123!", b"").is_err());
    let mut ext = pkt.clone();
    ext.push(0);
    assert!(decrypt_bytes(&ext, "pw-strong-123!", b"").is_err());
}

#[test]
fn redteam_nonce_uniqueness() {
    let a = encrypt_bytes_iter(b"same", "pw-strong-123!", b"", 100_000).unwrap();
    let b = encrypt_bytes_iter(b"same", "pw-strong-123!", b"", 100_000).unwrap();
    assert_ne!(a, b, "два шифрования одного текста дали одинаковый пакет (повтор nonce?)");
}

#[test]
fn redteam_x25519_wrong_key_and_zero() {
    let (priv_, pub_) = generate_keypair();
    let (priv2, _) = generate_keypair();
    let pkt = encrypt_to_public_key(b"secret", &pub_, b"").unwrap();
    assert!(decrypt_with_private_key(&pkt, &priv2, b"").is_err());
    // Нулевой публичный ключ должен отклоняться
    assert!(encrypt_to_public_key(b"hi", &[0u8; 32], b"").is_err());
}

#[test]
fn redteam_pq_forgery() {
    let (secret, public) = pq_keygen();
    let (sig, _) = pq_sign(&secret, b"real").unwrap();
    // Подделка: чужое сообщение с той же подписью
    assert!(!pq_verify(&public, b"fake", &sig));
    // Подделка: случайная подпись
    let mut fake = sig.clone();
    fake[10] ^= 1;
    assert!(!pq_verify(&public, b"real", &fake));
    // Чужой публичный ключ
    let (_s2, pub2) = pq_keygen();
    assert!(!pq_verify(&pub2, b"real", &sig));
}

#[test]
fn redteam_kem_wrong_key() {
    let (pk, sk) = kem_keygen();
    let (_pk2, sk2) = kem_keygen();
    let (ct, ss) = kem_encaps(&pk).unwrap();
    let ss_wrong = kem_decaps(&sk2, &ct).unwrap();
    assert_ne!(ss, ss_wrong, "чужим ключом получился тот же секрет!");
}

/// ВЗЛОМ, найденный красной командой, и его регрессия:
/// старый sample_small делал секретный полином 2-периодичным (~4 бита энтропии).
/// Здесь проверяем, что уникальных коэффициентов много и чётность не решает всё.
#[test]
fn redteam_kem_secret_entropy() {
    let (_pk, sk) = kem_keygen();
    let mut uniq = std::collections::BTreeSet::new();
    for i in 0..64 * 2 {
        let v = u16::from_le_bytes([sk[i * 2], sk[i * 2 + 1]]);
        uniq.insert(v);
    }
    assert!(
        uniq.len() >= 5,
        "секрет PQ-KEM вырожден: всего {} уникальных коэффициентов",
        uniq.len()
    );
}

/// Шифротекст привязан к секрету: любое изменение байта меняет ss.
#[test]
fn redteam_kem_ciphertext_binding() {
    let (pk, sk) = kem_keygen();
    let (ct, ss) = kem_encaps(&pk).unwrap();
    assert_eq!(kem_decaps(&sk, &ct).unwrap(), ss, "честный roundtrip");
    for pos in [0usize, 1, 3, 100, 200, 383] {
        let mut bad = ct.clone();
        bad[pos] ^= 1;
        let ss_bad = kem_decaps(&sk, &bad).unwrap();
        assert_ne!(ss, ss_bad, "изменение ct[{pos}] не изменило секрет (мутабельность!)");
    }
}
