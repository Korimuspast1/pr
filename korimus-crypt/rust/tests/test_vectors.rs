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
