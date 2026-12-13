// Minimal assertion harness: no dependency on gtest so the guard tests build
// on a bare CI runner.
#pragma once

#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace gtest {

inline int& failures() {
    static int value = 0;
    return value;
}

inline void record(bool ok, const char* expr, const char* file, int line) {
    if (ok) return;
    ++failures();
    std::fprintf(stderr, "FAIL %s:%d  %s\n", file, line, expr);
}

inline std::vector<uint8_t> fromHex(const std::string& hex) {
    std::vector<uint8_t> out;
    out.reserve(hex.size() / 2);
    for (size_t i = 0; i + 1 < hex.size(); i += 2) {
        const auto nibble = [](char c) -> int {
            if (c >= '0' && c <= '9') return c - '0';
            if (c >= 'a' && c <= 'f') return c - 'a' + 10;
            if (c >= 'A' && c <= 'F') return c - 'A' + 10;
            return 0;
        };
        out.push_back(static_cast<uint8_t>((nibble(hex[i]) << 4) | nibble(hex[i + 1])));
    }
    return out;
}

inline std::string toHex(const uint8_t* data, size_t size) {
    static const char* digits = "0123456789abcdef";
    std::string out;
    out.reserve(size * 2);
    for (size_t i = 0; i < size; ++i) {
        out.push_back(digits[data[i] >> 4]);
        out.push_back(digits[data[i] & 0x0F]);
    }
    return out;
}

template <typename T>
std::string toHex(const T& container) {
    return toHex(reinterpret_cast<const uint8_t*>(container.data()), container.size());
}

}  // namespace gtest

#define CHECK_TRUE(expr) ::gtest::record(static_cast<bool>(expr), #expr, __FILE__, __LINE__)
#define CHECK_FALSE(expr) ::gtest::record(!static_cast<bool>(expr), "!" #expr, __FILE__, __LINE__)
#define CHECK_EQ_HEX(actual, expectedHex)                                                 \
    ::gtest::record(::gtest::toHex(actual) == (expectedHex),                              \
                    "hex mismatch: " #actual " != " #expectedHex, __FILE__, __LINE__)
#define CHECK_EQ_INT(actual, expected)                                                    \
    ::gtest::record((actual) == (expected), "int mismatch: " #actual " != " #expected,    \
                    __FILE__, __LINE__)

#define RUN_TEST(fn)                         \
    do {                                     \
        std::printf("-- %s\n", #fn);         \
        fn();                                \
    } while (0)
