//! Бенчмарки: PQXDH, подписи, Ratchet, порог, PIR.
use criterion::{black_box, criterion_group, criterion_main, Criterion};
use korimus_crypt::pir;
use korimus_crypt::ratchet::RatchetState;
use korimus_crypt::threshold;
use korimus_crypt::{hybrid_decapsulate, hybrid_encapsulate, hybrid_verify, HybridKeyPair, HybridSigningKey};

fn bench_kem(c: &mut Criterion) {
    let bob = HybridKeyPair::generate();
    let pk = bob.public_bytes();
    let (ct, _ss) = hybrid_encapsulate(&pk).unwrap();
    c.bench_function("hybrid_encapsulate", |b| {
        b.iter(|| hybrid_encapsulate(black_box(&pk)).unwrap());
    });
    c.bench_function("hybrid_decapsulate", |b| {
        b.iter(|| hybrid_decapsulate(black_box(&bob), black_box(&ct)).unwrap());
    });
}

fn bench_signatures(c: &mut Criterion) {
    let sk = HybridSigningKey::generate();
    let pk = sk.public_bytes();
    let sig = sk.sign(b"benchmark message");
    c.bench_function("hybrid_sign", |b| {
        b.iter(|| sk.sign(black_box(b"benchmark message")));
    });
    c.bench_function("hybrid_verify", |b| {
        b.iter(|| hybrid_verify(black_box(&pk), black_box(b"benchmark message"), black_box(&sig)));
    });
}

fn bench_ratchet(c: &mut Criterion) {
    let bob = HybridKeyPair::generate();
    let (mut alice, hs) = RatchetState::initiator(&bob.public_bytes()).unwrap();
    let mut bob_st = RatchetState::responder(&bob, &hs).unwrap();
    c.bench_function("ratchet_encrypt", |b| {
        b.iter(|| alice.encrypt(black_box(b"message payload")).unwrap());
    });
    let ct = alice.encrypt(b"payload").unwrap();
    c.bench_function("ratchet_decrypt", |b| {
        b.iter(|| bob_st.decrypt(black_box(&ct)));
    });
}

fn bench_threshold(c: &mut Criterion) {
    c.bench_function("threshold_dkg_3_of_5", |b| {
        b.iter(|| threshold::dkg(3, 5).unwrap());
    });
}

fn bench_pir(c: &mut Criterion) {
    let db: Vec<bool> = (0..32).map(|i| i % 3 == 0).collect();
    c.bench_function("pir_retrieve_32_bits", |b| {
        b.iter(|| pir::retrieve(black_box(&db), 7));
    });
}

criterion_group!(benches, bench_kem, bench_signatures, bench_ratchet, bench_threshold, bench_pir);
criterion_main!(benches);
