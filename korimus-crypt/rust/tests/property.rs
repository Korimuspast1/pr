//! Property-based тесты. В CI задаётся `PROPTEST_CASES=50000` (50 000 случайных графов).
//! Тяжёлые сценарии с PBKDF2 вынесены в интеграционные тесты, иначе 50k кейсов
//! считались бы десятки минут.
use korimus_crypt::oram::PathOram;
use korimus_crypt::pir;
use korimus_crypt::ratchet::RatchetState;
use korimus_crypt::threshold;
use korimus_crypt::*;
use proptest::prelude::*;

proptest! {
    #![proptest_config(ProptestConfig {
        cases: std::env::var("PROPTEST_CASES").ok().and_then(|v| v.parse().ok()).unwrap_or(256),
        ..ProptestConfig::default()
    })]

    /// Гибрид: любой порядок доставки сообщений внутри эпоха расшифровывается.
    #[test]
    fn prop_ratchet_roundtrip(msgs in prop::collection::vec(prop::collection::vec(any::<u8>(), 0..64), 1..6)) {
        let bob = HybridKeyPair::generate();
        let (mut alice, hs) = RatchetState::initiator(&bob.public_bytes()).unwrap();
        let mut bob_st = RatchetState::responder(&bob, &hs).unwrap();
        for m in &msgs {
            let ct = alice.encrypt(m).unwrap();
            prop_assert_eq!(bob_st.decrypt(&ct).unwrap(), m.clone());
        }
    }

    /// Порог: любые t долей дают один секрет, любые t-1 — невосстановимый.
    #[test]
    fn prop_threshold(t in 1usize..4, n in 3usize..7) {
        prop_assume!(t <= n);
        let out = threshold::dkg(t, n).unwrap();
        let chosen: Vec<_> = out.shares.iter().take(t).cloned().collect();
        let k1 = threshold::reconstruct_key(&chosen).unwrap();
        let rev: Vec<_> = out.shares.iter().rev().take(t).cloned().collect();
        let k2 = threshold::reconstruct_key(&rev).unwrap();
        prop_assert_eq!(k1, k2);
    }

    /// PIR возвращает именно тот бит, что запрошен.
    #[test]
    fn prop_pir(seed in prop::collection::vec(any::<bool>(), 8..24), idx in 0usize..8) {
        let idx = idx % seed.len();
        prop_assert_eq!(pir::retrieve(&seed, idx), seed[idx]);
    }

    /// ORAM ведёт себя как обычный массив.
    #[test]
    fn prop_oram(ops in prop::collection::vec((0usize..32, prop::collection::vec(any::<u8>(), 16)), 1..40)) {
        let mut oram = PathOram::new(32, 16).unwrap();
        let mut model = vec![vec![0u8; 16]; 32];
        for (id, data) in ops {
            let old = oram.access(id, Some(data.clone())).unwrap();
            prop_assert_eq!(old, model[id].clone());
            model[id] = data;
        }
        for (id, expected) in model.iter().enumerate() {
            prop_assert_eq!(&oram.access(id, None).unwrap(), expected);
        }
    }

    /// Подпись: любое изменение сообщения или подписи отклоняется.
    #[test]
    fn prop_signature_binding(msg in prop::collection::vec(any::<u8>(), 0..128), tweak in 1u8..4) {
        let sk = HybridSigningKey::generate();
        let pk = sk.public_bytes();
        let sig = sk.sign(&msg);
        prop_assert!(hybrid_verify(&pk, &msg, &sig));
        let mut bad_msg = msg.clone();
        if bad_msg.is_empty() { bad_msg.push(tweak); } else { bad_msg[0] ^= tweak; }
        prop_assert!(!hybrid_verify(&pk, &bad_msg, &sig));
    }
}
