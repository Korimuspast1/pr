//! CLI для KORIMUS CRYPT v2 (Rust).
//! Использование:
//!   korimus-crypt demo
//!   korimus-crypt encrypt <файл> <пароль> [выход.kcr]
//!   korimus-crypt decrypt <файл.kcr> <пароль> [выход]
//!   korimus-crypt keygen-x25519
//!   korimus-crypt pq-keygen <секрет.файл> <публич.файл>
//!   korimus-crypt pq-sign <файл> <секрет.файл> <подпись.файл> <новый_секрет.файл>
//!   korimus-crypt pq-verify <файл> <публич.файл> <подпись.файл>
//!   korimus-crypt kem-keygen <публич.файл> <секрет.файл>
//!   korimus-crypt kem-encaps <публич.файл> <шифротекст.файл> <секрет.файл>
//!   korimus-crypt kem-decaps <секрет.файл> <шифротекст.файл> <секрет.файл>
//!   korimus-crypt compare

use korimus_crypt::*;
use std::env;
use std::fs;
use std::process::ExitCode;

fn usage() {
    println!(
        "KORIMUS CRYPT v2 — Rust, quantum-resistant\n\
         \n\
         Команды:\n  \
         demo\n  \
         encrypt <файл> <пароль> [выход.kcr]\n  \
         decrypt <файл.kcr> <пароль> [выход]\n  \
         keygen-x25519\n  \
         pq-keygen <секрет.файл> <публич.файл>\n  \
         pq-sign <файл> <секрет.файл> <подпись.файл> <новый_секрет.файл>\n  \
         pq-verify <файл> <публич.файл> <подпись.файл>\n  \
         kem-keygen <публич.файл> <секрет.файл>\n  \
         kem-encaps <публич.файл> <шифротекст.файл> <секрет.файл>\n  \
         kem-decaps <секрет.файл> <шифротекст.файл> <секрет.файл>\n  \
         compare\n"
    );
}

fn read(path: &str) -> Vec<u8> {
    fs::read(path).unwrap_or_else(|e| {
        eprintln!("ошибка чтения {path}: {e}");
        std::process::exit(2);
    })
}

fn write(path: &str, data: &[u8]) {
    fs::write(path, data).unwrap_or_else(|e| {
        eprintln!("ошибка записи {path}: {e}");
        std::process::exit(2);
    });
}

fn main() -> ExitCode {
    let args: Vec<String> = env::args().collect();
    if args.len() < 2 {
        usage();
        return ExitCode::from(0);
    }
    match args[1].as_str() {
        "demo" => {
            let pw = "demo-password-123";
            let msg = "Привет! Это секретное сообщение KORIMUS CRYPT v2 (Rust).";
            let arm = encrypt_text(msg, pw).unwrap();
            println!("Открытый текст: {msg}");
            println!("Шифротекст (base64): {arm}");
            println!("Расшифровка: {}", decrypt_text(&arm, pw).unwrap());
            println!();
            println!("--- PQ-подпись (замена ECDSA) ---");
            let (secret, public) = pq_keygen();
            let (sig, _new_secret) = pq_sign(&secret, msg.as_bytes()).unwrap();
            println!("Публичный ключ ({} Б): {}", public.len(), hex::encode(&public));
            println!("Подпись ({} Б), проверка: {}", sig.len(), pq_verify(&public, msg.as_bytes(), &sig));
            println!();
            println!("--- PQ-KEM (замена ECDH) ---");
            let (pk, sk) = kem_keygen();
            let (ct, ss) = kem_encaps(&pk).unwrap();
            let ss2 = kem_decaps(&sk, &ct).unwrap();
            println!("PQ-KEM публичный ключ: {} Б, шифротекст: {} Б", pk.len(), ct.len());
            println!("Общие секреты совпадают: {}", ss == ss2);
            println!();
            print!("{}", comparison_table());
        }
        "encrypt" if args.len() >= 4 => {
            let data = read(&args[2]);
            let out = if args.len() > 4 { args[4].clone() } else { format!("{}.kcr", args[2]) };
            let pkt = encrypt_bytes(&data, &args[3], b"").unwrap();
            write(&out, &pkt);
            println!("Зашифровано -> {out}");
        }
        "decrypt" if args.len() >= 4 => {
            let pkt = read(&args[2]);
            let out = if args.len() > 4 { args[4].clone() } else { format!("{}.out", args[2]) };
            match decrypt_bytes(&pkt, &args[3], b"") {
                Ok(pt) => {
                    write(&out, &pt);
                    println!("Расшифровано -> {out}");
                }
                Err(e) => {
                    eprintln!("ошибка расшифровки: {e}");
                    return ExitCode::from(1);
                }
            }
        }
        "keygen-x25519" => {
            let (priv_, pub_) = generate_keypair();
            println!("priv: {}", hex::encode(&priv_));
            println!("pub : {}", hex::encode(&pub_));
        }
        "pq-keygen" if args.len() >= 4 => {
            let (secret, public) = pq_keygen();
            write(&args[2], &secret);
            write(&args[3], &public);
            println!("PQ-ключи: секрет -> {}, публичный -> {}", args[2], args[3]);
        }
        "pq-sign" if args.len() >= 6 => {
            let msg = read(&args[2]);
            let secret = read(&args[3]);
            let (sig, new_secret) = pq_sign(&secret, &msg).unwrap();
            write(&args[4], &sig);
            write(&args[5], &new_secret);
            println!("Подпись -> {}, НОВОЕ секретное состояние -> {} (сохрани его!)", args[4], args[5]);
        }
        "pq-verify" if args.len() >= 5 => {
            let msg = read(&args[2]);
            let public = read(&args[3]);
            let sig = read(&args[4]);
            if pq_verify(&public, &msg, &sig) {
                println!("подпись верна");
            } else {
                eprintln!("подпись НЕВЕРНА");
                return ExitCode::from(1);
            }
        }
        "kem-keygen" if args.len() >= 4 => {
            let (pk, sk) = kem_keygen();
            write(&args[2], &pk);
            write(&args[3], &sk);
            println!("PQ-KEM ключи: публичный -> {}, секретный -> {}", args[2], args[3]);
        }
        "kem-encaps" if args.len() >= 5 => {
            let pk = read(&args[2]);
            let (ct, ss) = kem_encaps(&pk).unwrap();
            write(&args[3], &ct);
            write(&args[4], &ss);
            println!("PQ-KEM: шифротекст -> {}, секрет -> {}", args[3], args[4]);
        }
        "kem-decaps" if args.len() >= 5 => {
            let sk = read(&args[2]);
            let ct = read(&args[3]);
            let ss = kem_decaps(&sk, &ct).unwrap();
            write(&args[4], &ss);
            println!("PQ-KEM: секрет -> {}", args[4]);
        }
        "compare" => {
            print!("{}", comparison_table());
        }
        _ => {
            usage();
            return ExitCode::from(2);
        }
    }
    ExitCode::from(0)
}
