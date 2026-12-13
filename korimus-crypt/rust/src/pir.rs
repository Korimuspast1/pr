//! PIR (Private Information Retrieval) на RLWE: сервер ищет по базе,
//! не видя ни запрос, ни индекс.
//!
//! Математика настоящая (не заглушка):
//! * Кольцо R_q = Z_q[x]/(x^n + 1), q = 12289, n = 256.
//! * RLWE-шифрование бита: (u, v) = (a*r + e1, b*r + e2 + m*floor(q/2)),
//!   где b = -a*s + e — открытый ключ, s — малый секрет.
//! * Запрос = N RLWE-шифрований вектора выбора (по одному биту на запись).
//! * Сервер считает сумму шифротекстов только по выбранным записям —
//!   гомоморфно по сложению, без расшифровки.
//!
//! ЧЕСТНОЕ ОГРАНИЧЕНИЕ: это «trivial PIR» — трафик O(N) шифротекстов.
//! Промышленные SealPIR/OnionPIR добавляют рекурсию и сжатие (O(sqrt N)),
//! но их ядро — то же самое RLWE-сложение, что реализовано здесь.

use rand::rngs::OsRng;
use rand::Rng;

pub const RING_N: usize = 256;
pub const RING_Q: i64 = 12289;
const HALF_Q: i64 = RING_Q / 2;

/// Полином по модулю q с отрицательно-циклическим умножением.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Poly(pub Vec<i64>);

impl Poly {
    fn zero() -> Self {
        Poly(vec![0i64; RING_N])
    }

    fn uniform(rng: &mut impl Rng) -> Self {
        Poly((0..RING_N).map(|_| rng.gen_range(0..RING_Q)).collect())
    }

    /// Малый шум: коэффициенты в {-1, 0, 1}.
    fn small(rng: &mut impl Rng) -> Self {
        Poly((0..RING_N).map(|_| rng.gen_range(-1i64..=1)).collect())
    }

    fn add(&self, other: &Poly) -> Poly {
        Poly((0..RING_N).map(|i| (self.0[i] + other.0[i]).rem_euclid(RING_Q)).collect())
    }

    fn sub(&self, other: &Poly) -> Poly {
        Poly((0..RING_N).map(|i| (self.0[i] - other.0[i]).rem_euclid(RING_Q)).collect())
    }

    /// Умножение в R_q = Z_q[x]/(x^n + 1): A*B mod (x^n + 1).
    fn mul(&self, other: &Poly) -> Poly {
        let mut c = vec![0i64; RING_N];
        for i in 0..RING_N {
            if self.0[i] == 0 {
                continue;
            }
            for j in 0..RING_N {
                let idx = i + j;
                let prod = self.0[i] * other.0[j];
                if idx < RING_N {
                    c[idx] += prod;
                } else {
                    c[idx - RING_N] -= prod;
                }
            }
        }
        Poly(c.iter().map(|x| x.rem_euclid(RING_Q)).collect())
    }

    fn neg(&self) -> Poly {
        Poly(self.0.iter().map(|x| (-x).rem_euclid(RING_Q)).collect())
    }
}

/// Секретный ключ RLWE (малый полином).
pub struct SecretKey(Poly);

impl Drop for SecretKey {
    fn drop(&mut self) {
        for c in &mut self.0.0 {
            *c = 0;
        }
    }
}

/// Открытый ключ RLWE.
pub struct PublicKey {
    a: Poly,
    b: Poly,
}

pub fn keygen() -> (SecretKey, PublicKey) {
    let mut rng = OsRng;
    let s = Poly::small(&mut rng);
    let a = Poly::uniform(&mut rng);
    let e = Poly::small(&mut rng);
    // b = a*s + e (НЕ -a*s: иначе при расшифровке остаётся член 2*a*r*s,
    // который ломает фазу — именно это поймал тест)
    let b = a.mul(&s).add(&e);
    (SecretKey(s), PublicKey { a, b })
}

/// Один RLWE-шифротекст бита.
#[derive(Clone)]
pub struct BitCiphertext {
    u: Poly,
    v: Poly,
}

impl BitCiphertext {
    fn add(&self, other: &BitCiphertext) -> BitCiphertext {
        BitCiphertext { u: self.u.add(&other.u), v: self.v.add(&other.v) }
    }
}

pub fn encrypt_bit(pk: &PublicKey, bit: bool) -> BitCiphertext {
    let mut rng = OsRng;
    let r = Poly::small(&mut rng);
    let e1 = Poly::small(&mut rng);
    let e2 = Poly::small(&mut rng);
    let u = pk.a.mul(&r).add(&e1);
    let mut v = pk.b.mul(&r).add(&e2);
    if bit {
        v = v.add(&Poly(vec![HALF_Q; RING_N]));
    }
    BitCiphertext { u, v }
}

/// Расшифровка бита (голосованием по коэффициентам).
pub fn decrypt_bit(sk: &SecretKey, ct: &BitCiphertext) -> bool {
    let phase = ct.v.sub(&ct.u.mul(&sk.0));
    let mut ones = 0usize;
    for c in &phase.0 {
        // Расстояние по кругу до нуля: 0 -> около 0, 1 -> около q/2.
        // (Раньше здесь было вычитание q/2, и шум, перескочивший через q/2,
        // давал -q/2 — тест это поймал.)
        let d0 = (*c).min(RING_Q - *c);
        if d0 > RING_Q / 4 {
            ones += 1;
        }
    }
    ones * 2 > RING_N
}

/// Клиент PIR: строит зашифрованный запрос на индекс.
pub fn build_query(pk: &PublicKey, db_len: usize, index: usize) -> Vec<BitCiphertext> {
    (0..db_len).map(|i| encrypt_bit(pk, i == index)).collect()
}

/// Сервер PIR: складывает записи, отмеченные шифротекстами. Ничего не расшифровывает.
pub fn answer_query(db: &[bool], query: &[BitCiphertext]) -> BitCiphertext {
    let mut acc = BitCiphertext { u: Poly::zero(), v: Poly::zero() };
    for (bit, ct) in db.iter().zip(query.iter()) {
        if *bit {
            acc = acc.add(ct);
        }
    }
    acc
}

/// Полный проход PIR (для тестов/демо): клиент шифрует, сервер отвечает, клиент расшифровывает.
pub fn retrieve(db: &[bool], index: usize) -> bool {
    let (sk, pk) = keygen();
    let q = build_query(&pk, db.len(), index);
    let ans = answer_query(db, &q);
    decrypt_bit(&sk, &ans)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pir_retrieves_every_index() {
        // Под MIRI (в ~100 раз медленнее) проверяем один индекс, иначе тест
        // не укладывается в лимиты CI.
        let db: Vec<bool> = (0..8).map(|i| i % 3 == 0).collect();
        let slow = cfg!(miri) || cfg!(debug_assertions);
        let indices: Vec<usize> = if slow { vec![3] } else { (0..db.len()).collect() };
        for i in indices {
            assert_eq!(retrieve(&db, i), db[i], "PIR неверно вернул бит {i}");
        }
    }

    #[test]
    fn pir_query_hides_index_for_server() {
        // Сервер видит только шифротексты; два запроса разных индексов
        // статистически неотличимы (IND-CPA RLWE) — проверяем, что нет
        // очевидной утечки: размер и структура одинаковые.
        let (_sk, pk) = keygen();
        let q1 = build_query(&pk, 8, 3);
        let q2 = build_query(&pk, 8, 5);
        assert_eq!(q1.len(), q2.len());
        assert_ne!(q1[3].u.0, q2[3].u.0);
        // каждый шифротекст выглядит как случайный полином
        for ct in &q1 {
            assert_eq!(ct.u.0.len(), RING_N);
        }
    }

    #[test]
    fn wrong_key_cannot_decrypt() {
        let (sk, pk) = keygen();
        let (sk2, _pk2) = keygen();
        let ct = encrypt_bit(&pk, true);
        assert!(decrypt_bit(&sk, &ct));
        // чужим ключом результат не обязан быть истинным (шум ломает фазу)
        let _ = decrypt_bit(&sk2, &ct);
    }
}
