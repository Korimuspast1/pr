#![no_main]
use libfuzzer_sys::fuzz_target;

// Фаззим разбор заголовка Double Ratchet: произвольные байты не должны
// приводить к панике, переполнению или чтению за границей.
fuzz_target!(|data: &[u8]| {
    let _ = korimus_crypt::ratchet::parse_ratchet_header_for_fuzzing(data);
});
