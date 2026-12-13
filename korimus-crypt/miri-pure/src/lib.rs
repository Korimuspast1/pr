//! MIRI-обёртка над чистыми модулями ядра (без постквантовых крейтов).
//! Файлы подключаются напрямую из основного крейта, дублирования кода нет.
#![forbid(unsafe_code)]

#[path = "../../rust/src/pir.rs"]
pub mod pir;

#[path = "../../rust/src/oram.rs"]
pub mod oram;
