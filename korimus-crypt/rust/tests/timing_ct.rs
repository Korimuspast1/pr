#![allow(clippy::cast_precision_loss)]
// Тайминг-тест имеет смысл только в release; в debug он просто жжёт минуты CI.
#![cfg(not(debug_assertions))]
//! Проверка константного времени в стиле dudect (Welch t-test).
//!
//! ЧЕСТНО: это статистический тест на шумной CI-машине, а не доказательство.
//! Он ловит грубые утечки (ранний выход по секрету), но не доказывает
//! отсутствие тайминг-атак. Для строгой проверки нужен dudect/ctgrind на железе.
use korimus_crypt::{decrypt_with_password, encrypt_with_password};
use std::time::Instant;

fn welch_t(a: &[f64], b: &[f64]) -> f64 {
    let mean = |v: &[f64]| v.iter().sum::<f64>() / v.len() as f64;
    let var = |v: &[f64]| {
        let m = mean(v);
        v.iter().map(|x| (x - m) * (x - m)).sum::<f64>() / (v.len() as f64 - 1.0)
    };
    let (ma, mb) = (mean(a), mean(b));
    let (va, vb) = (var(a), var(b));
    (ma - mb) / ((va / a.len() as f64 + vb / b.len() as f64).sqrt() + 1e-12)
}

#[test]
fn decrypt_timing_independent_of_tag_validity() {
    // Одинаковый путь до проверки тега: валидный пакет vs. пакет с испорченным тегом.
    let packet = encrypt_with_password(b"timing probe", "timing-password-123", 100_000, b"").unwrap();
    let mut bad = packet.clone();
    let n = bad.len();
    bad[n - 1] ^= 1;

    let mut t_good = Vec::with_capacity(1500);
    let mut t_bad = Vec::with_capacity(1500);

    // прогрев
    for _ in 0..50 {
        let _ = decrypt_with_password(&packet, "timing-password-123", b"");
        let _ = decrypt_with_password(&bad, "timing-password-123", b"");
    }

    for _ in 0..1500 {
        let s = Instant::now();
        let _ = decrypt_with_password(&packet, "timing-password-123", b"");
        t_good.push(s.elapsed().as_nanos() as f64);

        let s = Instant::now();
        let _ = decrypt_with_password(&bad, "timing-password-123", b"");
        t_bad.push(s.elapsed().as_nanos() as f64);
    }

    let t = welch_t(&t_good, &t_bad).abs();
    println!("Welch t-статистика (валидный vs испорченный тег): {t:.2}");
    println!("порог для CI: 10.0 (мягкий, чтобы не ловить шум планировщика)");
    assert!(t < 10.0, "обнаружена разница времени {t:.2} — возможна утечка через тег");
}
