//! CLI KORIMUS CRYPT v3 (PQXDH + CNSA 2.0).
//!
//! Команды:
//!   demo
//!   compare
//!   kem-keygen <secret.bin> <public.bin>
//!   kem-encrypt <файл> <public.bin> <выход.kcr3>
//!   kem-decrypt <файл.kcr3> <secret.bin> <выход>
//!   sig-keygen <secret.bin> <public.bin>
//!   sign <файл> <secret.bin> <подпись.bin>
//!   verify <файл> <public.bin> <подпись.bin>
//!   ratchet-demo
//!   threshold-demo
//!   pir-demo
//!   oram-demo
//!   encrypt <файл> <пароль> <выход.kcr3>
//!   decrypt <файл.kcr3> <пароль> <выход>

#![allow(clippy::uninlined_format_args)]

use korimus_crypt::ratchet::RatchetState;
use korimus_crypt::oram::PathOram;
use korimus_crypt::pir;
use korimus_crypt::threshold::{dkg, reconstruct_key};
use korimus_crypt::{
    comparison_table, decrypt_with_hybrid, decrypt_with_password, encrypt_to_hybrid,
    encrypt_with_password, err, hybrid_decapsulate, hybrid_encapsulate, hybrid_verify,
    CryptError, HybridKeyPair, HybridSigningKey, Result, DEFAULT_ITERATIONS,
};
use std::env;
use std::fs;
use std::process::ExitCode;

fn usage() {
    println!(
        "KORIMUS CRYPT v3 — Signal PQXDH + CNSA 2.0\n\n\
         Команды:\n  \
         demo\n  \
         compare\n  \
         kem-keygen <secret.bin> <public.bin>\n  \
         kem-encrypt <файл> <public.bin> <выход.kcr3>\n  \
         kem-decrypt <файл.kcr3> <secret.bin> <выход>\n  \
         sig-keygen <secret.bin> <public.bin>\n  \
         sign <файл> <secret.bin> <подпись.bin>\n  \
         verify <файл> <public.bin> <подпись.bin>\n  \
         ratchet-demo\n  \
         threshold-demo\n  \
         pir-demo\n  \
         oram-demo\n  \
         encrypt <файл> <пароль> <выход.kcr3>\n  \
         decrypt <файл.kcr3> <пароль> <выход>"
    );
}

fn read(path: &str) -> Result<Vec<u8>> {
    fs::read(path).map_err(|e| CryptError(format!("не могу прочитать {path}: {e}")))
}

fn write(path: &str, data: &[u8]) -> Result<()> {
    fs::write(path, data).map_err(|e| CryptError(format!("не могу записать {path}: {e}")))
}

fn demo() -> Result<()> {
    println!("KORIMUS CRYPT v3 — демонстрация");
    println!("{}", comparison_table());

    let bob = HybridKeyPair::generate();
    let alice = HybridKeyPair::generate();
    let (ct, ss_a) = hybrid_encapsulate(&bob.public_bytes())?;
    let ss_b = hybrid_decapsulate(&bob, &ct)?;
    println!("\n[1] PQXDH: ML-KEM-1024 + X25519");
    println!("    ct = {} Б, общий секрет совпал: {}", ct.len(), ss_a == ss_b);
    println!("    чужой ключ не подходит: {}", hybrid_decapsulate(&alice, &ct).is_err() || hybrid_decapsulate(&alice, &ct)? != ss_a);

    println!("\n[2] Гибридные подписи Ed25519 + ML-DSA-87");
    let sk = HybridSigningKey::generate();
    let msg = b"quantum-safe message";
    let sig = sk.sign(msg);
    println!("    pk = {} Б, sig = {} Б", sk.public_bytes().len(), sig.len());
    println!("    verify: {}", hybrid_verify(&sk.public_bytes(), msg, &sig));
    println!("    подделка отклонена: {}", !hybrid_verify(&sk.public_bytes(), b"tampered", &sig));

    println!("\n[3] Пакет KCR3 (XChaCha20-Poly1305)");
    let pkt = encrypt_to_hybrid(b"secret file content", &bob.public_bytes(), b"")?;
    let out = decrypt_with_hybrid(&pkt, &bob, b"")?;
    println!("    расшифровано: {:?}", String::from_utf8_lossy(&out));
    let pw_pkt = encrypt_with_password(b"password-protected", "correct horse", DEFAULT_ITERATIONS, b"")?;
    println!("    парольный режим: {:?}", String::from_utf8_lossy(&decrypt_with_password(&pw_pkt, "correct horse", b"")?));

    println!("\n[4] Double Ratchet с PQ-обновлением");
    let (mut a, handshake) = RatchetState::initiator(&bob.public_bytes())?;
    let mut b = RatchetState::responder(&bob, &handshake)?;
    let m1 = a.encrypt(b"hello bob")?;
    println!("    A->B: {:?}", String::from_utf8_lossy(&b.decrypt(&m1)?));
    let m2 = b.encrypt(b"hello alice")?;
    println!("    B->A: {:?}", String::from_utf8_lossy(&a.decrypt(&m2)?));
    println!("    размер сообщения с PQ-обновлением: {} Б", m1.len());

    Ok(())
}

fn ratchet_demo() -> Result<()> {
    let bob = HybridKeyPair::generate();
    let (mut alice, handshake) = RatchetState::initiator(&bob.public_bytes())?;
    let mut bob_st = RatchetState::responder(&bob, &handshake)?;
    println!("Double Ratchet: 3 эпоха, по 3 сообщения в каждую сторону");
    for epoch in 0..3 {
        for i in 0..3 {
            let msg = format!("A->B эпоха {epoch} сообщение {i}");
            let ct = alice.encrypt(msg.as_bytes())?;
            assert_eq!(bob_st.decrypt(&ct)?, msg.as_bytes());
        }
        for i in 0..3 {
            let msg = format!("B->A эпоха {epoch} сообщение {i}");
            let ct = bob_st.encrypt(msg.as_bytes())?;
            assert_eq!(alice.decrypt(&ct)?, msg.as_bytes());
        }
        println!("  эпоха {epoch}: ок");
    }
    println!("Forward Secrecy: ключи эпохи затираются; PCS: каждая эпоха = новый X25519+ML-KEM-1024");
    Ok(())
}

fn run(args: &[String]) -> Result<()> {
    if args.len() < 2 {
        usage();
        return err("нет команды");
    }
    match args[1].as_str() {
        "demo" => demo(),
        "compare" => {
            println!("{}", comparison_table());
            Ok(())
        }
        "ratchet-demo" => ratchet_demo(),
        "threshold-demo" => threshold_demo(),
        "pir-demo" => pir_demo(),
        "oram-demo" => oram_demo(),
        "encrypt" if args.len() >= 5 => {
            let data = read(&args[2])?;
            let pkt = encrypt_with_password(&data, &args[3], DEFAULT_ITERATIONS, b"")?;
            write(&args[4], &pkt)?;
            println!("зашифровано {} Б -> {}", data.len(), args[4]);
            Ok(())
        }
        "decrypt" if args.len() >= 5 => {
            let data = read(&args[2])?;
            let out = decrypt_with_password(&data, &args[3], b"")?;
            write(&args[4], &out)?;
            println!("расшифровано {} Б -> {}", out.len(), args[4]);
            Ok(())
        }
        "kem-keygen" if args.len() >= 4 => {
            let kp = HybridKeyPair::generate();
            write(&args[2], &kp.secret_seed())?;
            write(&args[3], &kp.public_bytes())?;
            println!("ключи записаны: {} / {}", args[2], args[3]);
            Ok(())
        }
        "kem-encrypt" if args.len() >= 5 => {
            let pk = read(&args[3])?;
            let data = read(&args[2])?;
            let pkt = encrypt_to_hybrid(&data, &pk, b"")?;
            write(&args[4], &pkt)?;
            println!("зашифровано {} Б -> {}", data.len(), args[4]);
            Ok(())
        }
        "kem-decrypt" if args.len() >= 5 => {
            let seed = read(&args[3])?;
            if seed.len() != 96 {
                return err("неверный формат секретного ключа");
            }
            let mut x = [0u8; 32];
            x.copy_from_slice(&seed[..32]);
            let mut pq = [0u8; 64];
            pq.copy_from_slice(&seed[32..]);
            let kp = HybridKeyPair::from_seeds(&x, &pq);
            let data = read(&args[2])?;
            let out = decrypt_with_hybrid(&data, &kp, b"")?;
            write(&args[4], &out)?;
            println!("расшифровано {} Б -> {}", out.len(), args[4]);
            Ok(())
        }
        "sig-keygen" if args.len() >= 4 => {
            let sk = HybridSigningKey::generate();
            write(&args[2], &sk.secret_bytes())?;
            write(&args[3], &sk.public_bytes())?;
            println!("ключи подписи записаны");
            Ok(())
        }
        "sign" if args.len() >= 5 => {
            let seed = read(&args[3])?;
            if seed.len() != 64 {
                return err("неверный формат секретного ключа подписи");
            }
            let sk = HybridSigningKey::from_seed(&seed)?;
            let data = read(&args[2])?;
            let sig = sk.sign(&data);
            write(&args[4], &sig)?;
            println!("подпись {} Б -> {}", sig.len(), args[4]);
            Ok(())
        }
        "verify" if args.len() >= 5 => {
            let pk = read(&args[3])?;
            let data = read(&args[2])?;
            let sig = read(&args[4])?;
            if hybrid_verify(&pk, &data, &sig) {
                println!("подпись ВЕРНА");
                Ok(())
            } else {
                err("подпись НЕВЕРНА")
            }
        }
        other => {
            usage();
            err(&format!("неизвестная команда: {other}"))
        }
    }
}

fn threshold_demo() -> Result<()> {
    println!("Порог 3-из-5: DKG (Pedersen) + Feldman VSS + Ristretto255");
    let out = dkg(3, 5).map_err(CryptError)?;
    println!("  узлов: {}, обязательств: {}", out.shares.len(), out.commitments.len());
    let subset_a = [out.shares[0].clone(), out.shares[1].clone(), out.shares[4].clone()];
    let subset_b = [out.shares[1].clone(), out.shares[2].clone(), out.shares[3].clone()];
    let ka = reconstruct_key(&subset_a).map_err(CryptError)?;
    let kb = reconstruct_key(&subset_b).map_err(CryptError)?;
    let two = [out.shares[0].clone(), out.shares[1].clone()];
    let k2 = reconstruct_key(&two).map_err(CryptError)?;
    println!("  узлы 1,2,5 -> ключ {}", hex::encode(&ka[..8]));
    println!("  узлы 2,3,4 -> ключ {}", hex::encode(&kb[..8]));
    println!("  одинаковые: {}", ka == kb);
    println!("  только 2 доли -> другой ключ: {}", k2 != ka);
    Ok(())
}

#[allow(clippy::unnecessary_wraps)]
fn pir_demo() -> Result<()> {
    // База из 32 записей: сервер ищет, не видя индекс.
    let db: Vec<bool> = (0..32).map(|i| i % 5 == 0).collect();
    let index = 20usize;
    let t0 = std::time::Instant::now();
    let bit = pir::retrieve(&db, index);
    let dt = t0.elapsed();
    println!("PIR (RLWE): база {} бит, индекс {index} скрыт от сервера", db.len());
    println!("  найденный бит: {bit} (ожидалось {})", db[index]);
    println!("  время запроса+ответа: {:?}", dt);
    Ok(())
}

fn oram_demo() -> Result<()> {
    let mut oram = PathOram::new(16, 32).map_err(CryptError)?;
    println!("Path ORAM: 16 блоков, bucket Z={}", korimus_crypt::oram::BUCKET_SIZE);
    let mut leaves = std::collections::HashSet::new();
    for i in 0..10 {
        let byte = u8::try_from(i).unwrap_or(0);
        let _ = oram.access(3, Some(vec![byte; 32])).map_err(CryptError)?;
        leaves.insert(oram.leaf_of(3));
        println!("  обращение {i}: лист блока 3 = {}, stash = {}", oram.leaf_of(3), oram.stash_size());
    }
    println!("  различных листьев: {} (паттерн не фиксирован)", leaves.len());
    Ok(())
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().collect();
    match run(&args) {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("ошибка: {e}");
            ExitCode::FAILURE
        }
    }
}
