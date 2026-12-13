#![no_main]
use libfuzzer_sys::fuzz_target;

// Фаззим парсер пакета KCR3 и путь аутентификации: любой вход должен либо
// вернуть ошибку, либо успешно расшифроваться. Паники/UB — баг.
fuzz_target!(|data: &[u8]| {
    let _ = korimus_crypt::decrypt_with_password(data, "fuzz-password", b"");
});
