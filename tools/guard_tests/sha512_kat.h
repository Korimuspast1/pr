// KAT vectors shared by the guard host tests and the key-generation tool.
#pragma once

#include <cstdint>

namespace msgate_test {

struct HexVector {
    const char* message;
    const char* digest;  // 128 hex chars
};

// Cross-checked with Python's hashlib.sha512.
inline constexpr const char* kSha512Empty =
    "cf83e1357eefb8bdf1542850d66d8007d620e4050b5715dc83f4a921d36ce9ce"
    "47d0d13c5d85f2b0ff8318d2877eec2f63b931bd47417a81a538327af927da3e";
inline constexpr const char* kSha512Abc =
    "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a"
    "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f";
inline constexpr const char* kSha512ThousandAs =
    "67ba5535a46e3f86dbfbed8cbbaf0125c76ed549ff8b0b9e03e0c88cf90fa634"
    "fa7b12b47d77b694de488ace8d9a65967dc96df599727d3292a8d9d447709c97";

}  // namespace msgate_test
