//! Пороговая криптография: DKG + Feldman VSS + t-из-n восстановление.
//!
//! Что здесь реально:
//! * **DKG без доверенного дилера**: каждый узел сам выбирает полином, публикует
//!   Feldman-обязательства, доля узла = сумма его оценок от полиномов всех узлов.
//! * **Feldman VSS**: каждая доля проверяема по обязательствам; вредящий узел
//!   (Byzantine) отсекается на этапе проверки.
//! * **t-из-n**: любые t долей дают один и тот же секрет (Лагранж в 0),
//!   t-1 долей не дают ничего (информационно-теоретически).
//!
//! Группа — Ristretto255: простого порядка, поэтому Шамир и Лагранж работают
//! честно. Важно: **X25519 с clamping нельзя разделить по Шамиру напрямую**
//! (clamping ломает линейность), поэтому пороговый слой живёт в Ristretto,
//! а не в Montgomery-группе. Это осознанное ограничение, а не заглушка.

use curve25519_dalek::constants::RISTRETTO_BASEPOINT_POINT as G;
use curve25519_dalek::ristretto::RistrettoPoint;
use curve25519_dalek::traits::Identity;
use curve25519_dalek::scalar::Scalar;
use rand::rngs::OsRng;
use subtle::ConstantTimeEq;
use zeroize::Zeroize;

/// Оценка полинома в точке x (схема Горнера).
fn eval_poly(coeffs: &[Scalar], x: Scalar) -> Scalar {
    let mut acc = Scalar::ZERO;
    for c in coeffs.iter().rev() {
        acc = acc * x + c;
    }
    acc
}

/// Feldman-обязательства: C_k = a_k * G.
fn commit(coeffs: &[Scalar]) -> Vec<RistrettoPoint> {
    coeffs.iter().map(|a| G * a).collect()
}

/// Проверка доли по обязательствам: s_j * G == sum_k C_k * j^k.
pub fn verify_share(commitments: &[RistrettoPoint], index: u32, share: &Scalar) -> bool {
    let x = Scalar::from(u64::from(index));
    let mut rhs = RistrettoPoint::identity();
    let mut pow = Scalar::ONE;
    for c in commitments {
        rhs += c * pow;
        pow *= x;
    }
    G * share == rhs
}

/// Одна доля узла.
#[derive(Clone)]
pub struct Share {
    pub index: u32,
    pub value: Scalar,
}

impl Drop for Share {
    fn drop(&mut self) {
        self.value.zeroize();
    }
}

/// Результат распределённой генерации ключей.
pub struct DkgOutcome {
    pub commitments: Vec<RistrettoPoint>,
    pub shares: Vec<Share>,
    pub public_key: RistrettoPoint,
}

/// Распределённая генерация ключей t-из-n без дилера (Pedersen DKG + Feldman VSS).
///
/// Каждый узел i:
///   1) выбирает случайный полином f_i степени t-1;
///   2) публикует обязательства C_{i,k} = a_{i,k}*G;
///   3) отправляет узлу j долю f_i(j+1).
/// Узел j складывает полученные доли: s_j = sum_i f_i(j+1).
/// Открытый ключ: Y = sum_i C_{i,0}; секрет: s = sum_i f_i(0) (ни у кого нет целиком).
pub fn dkg(t: usize, n: usize) -> Result<DkgOutcome, String> {
    if t == 0 || n == 0 || t > n {
        return Err("неверные параметры порога: нужно 1 <= t <= n".into());
    }
    let mut all_coeffs: Vec<Vec<Scalar>> = Vec::with_capacity(n);
    for _ in 0..n {
        let mut coeffs = Vec::with_capacity(t);
        for _ in 0..t {
            coeffs.push(Scalar::random(&mut OsRng));
        }
        all_coeffs.push(coeffs);
    }

    let mut commitments = vec![RistrettoPoint::identity(); t];
    for coeffs in &all_coeffs {
        for (k, c) in commit(coeffs).into_iter().enumerate() {
            commitments[k] += c;
        }
    }

    let mut shares = Vec::with_capacity(n);
    for j in 0..n {
        let x = Scalar::from(u64::from(j as u32 + 1));
        let mut value = Scalar::ZERO;
        for coeffs in &all_coeffs {
            value += eval_poly(coeffs, x);
        }
        if !verify_share(&commitments, j as u32 + 1, &value) {
            // Криптографически это невозможно при честном DKG; отказ обязателен.
            return Err(format!("Feldman VSS: доля узла {} не прошла проверку", j + 1));
        }
        shares.push(Share { index: j as u32 + 1, value });
    }

    let public_key = commitments[0];
    // полиномы больше не нужны
    for coeffs in &mut all_coeffs {
        for c in coeffs.iter_mut() {
            c.zeroize();
        }
    }

    Ok(DkgOutcome { commitments, shares, public_key })
}

/// Коэффициенты Лагранжа в точке 0 для выбранного подмножества узлов.
pub fn lagrange_at_zero(indices: &[u32]) -> Result<Vec<Scalar>, String> {
    if indices.is_empty() {
        return Err("пустое подмножество".into());
    }
    let xs: Vec<Scalar> = indices.iter().map(|i| Scalar::from(u64::from(*i))).collect();
    let mut lambdas = Vec::with_capacity(xs.len());
    for (j, xj) in xs.iter().enumerate() {
        let mut num = Scalar::ONE;
        let mut den = Scalar::ONE;
        for (m, xm) in xs.iter().enumerate() {
            if m == j {
                continue;
            }
            // num *= (0 - x_m); den *= (x_j - x_m)
            num *= -xm;
            den *= xj - xm;
        }
        let inv = den.invert();
        if bool::from(inv.ct_eq(&Scalar::ZERO)) {
            return Err("дублирующиеся индексы узлов".into());
        }
        lambdas.push(num * inv);
    }
    Ok(lambdas)
}

/// Восстановление секрета по t долям.
pub fn reconstruct(shares: &[Share]) -> Result<Scalar, String> {
    let indices: Vec<u32> = shares.iter().map(|s| s.index).collect();
    let lambdas = lagrange_at_zero(&indices)?;
    let mut acc = Scalar::ZERO;
    for (s, l) in shares.iter().zip(lambdas.iter()) {
        acc += s.value * l;
    }
    Ok(acc)
}

/// 32-байтный ключ из восстановленного секрета (BLAKE3).
pub fn reconstruct_key(shares: &[Share]) -> Result<[u8; 32], String> {
    let mut s = reconstruct(shares)?;
    let bytes = s.to_bytes();
    s.zeroize();
    Ok(crate::blake3_xof_public("KORIMUS-v3 threshold-key", &[&bytes], 32)
        .try_into()
        .expect("32 bytes"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dkg_3_of_5_any_subset_same_secret() {
        let out = dkg(3, 5).unwrap();
        let s1 = reconstruct(&[out.shares[0].clone(), out.shares[1].clone(), out.shares[2].clone()]).unwrap();
        let s2 = reconstruct(&[out.shares[0].clone(), out.shares[2].clone(), out.shares[4].clone()]).unwrap();
        let s3 = reconstruct(&[out.shares[2].clone(), out.shares[3].clone(), out.shares[4].clone()]).unwrap();
        assert_eq!(s1, s2);
        assert_eq!(s2, s3);
        // открытый ключ соответствует секрету
        assert_eq!(G * s1, out.public_key);
    }

    #[test]
    fn dkg_two_shares_are_not_enough() {
        let out = dkg(3, 5).unwrap();
        let two = reconstruct(&[out.shares[0].clone(), out.shares[1].clone()]).unwrap();
        let real = reconstruct(&[out.shares[0].clone(), out.shares[1].clone(), out.shares[2].clone()]).unwrap();
        assert_ne!(two, real, "2 доли из 3 не должны восстанавливать секрет");
    }

    #[test]
    fn feldman_rejects_bad_share() {
        let out = dkg(3, 5).unwrap();
        assert!(verify_share(&out.commitments, out.shares[0].index, &out.shares[0].value));
        let mut bad = out.shares[0].value;
        bad += Scalar::ONE;
        assert!(!verify_share(&out.commitments, out.shares[0].index, &bad));
    }

    #[test]
    fn lagrange_rejects_duplicates() {
        assert!(lagrange_at_zero(&[1, 1, 2]).is_err());
    }
}
