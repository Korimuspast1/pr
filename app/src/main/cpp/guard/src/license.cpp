#include "mscan_gate/license.h"

#include <cstdint>
#include <cstring>
#include <map>
#include <string>

#include "mscan_gate/sha512.h"

namespace msgate {
namespace {

constexpr const char kMagic[] = "LIC1.";
constexpr size_t kMagicLen = 5;

/** Strict, tiny JSON object reader for the flat payload we issue. */
class JsonReader {
public:
    explicit JsonReader(const std::string& text) : text_(text) {}

    bool parseFlatObject(std::map<std::string, std::string>& out) {
        skipSpace();
        if (!consume('{')) return false;
        skipSpace();
        if (peek() == '}') {
            ++pos_;
            skipSpace();
            return pos_ == text_.size();
        }
        while (true) {
            std::string key;
            if (!parseString(key)) return false;
            skipSpace();
            if (!consume(':')) return false;
            skipSpace();
            std::string value;
            if (peek() == '"') {
                std::string str;
                if (!parseString(str)) return false;
                value = "s:" + str;
            } else if (peek() == '-' || (peek() >= '0' && peek() <= '9')) {
                std::string num;
                if (!parseNumber(num)) return false;
                value = "n:" + num;
            } else {
                return false;  // booleans/null/objects are rejected: fixed schema
            }
            out[key] = value;
            skipSpace();
            if (consume(',')) {
                skipSpace();
                continue;
            }
            if (consume('}')) break;
            return false;
        }
        skipSpace();
        if (pos_ != text_.size()) return false;  // trailing garbage
        return true;
    }

private:
    char peek() const { return pos_ < text_.size() ? text_[pos_] : '\0'; }
    void skipSpace() {
        while (pos_ < text_.size()) {
            const char c = text_[pos_];
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                ++pos_;
            } else {
                break;
            }
        }
    }
    bool consume(char c) {
        if (peek() != c) return false;
        ++pos_;
        return true;
    }
    bool parseString(std::string& out) {
        if (!consume('"')) return false;
        out.clear();
        while (pos_ < text_.size()) {
            const char c = text_[pos_++];
            if (c == '"') return true;
            if (c == '\\') {
                if (pos_ >= text_.size()) return false;
                const char esc = text_[pos_++];
                switch (esc) {
                    case '"': out.push_back('"'); break;
                    case '\\': out.push_back('\\'); break;
                    case '/': out.push_back('/'); break;
                    case 'n': out.push_back('\n'); break;
                    case 't': out.push_back('\t'); break;
                    default: return false;  // \u escapes are not used in tokens
                }
                continue;
            }
            if (static_cast<unsigned char>(c) < 0x20) return false;
            out.push_back(c);
        }
        return false;
    }
    bool parseNumber(std::string& out) {
        out.clear();
        if (consume('-')) out.push_back('-');
        bool digits = false;
        while (pos_ < text_.size() && text_[pos_] >= '0' && text_[pos_] <= '9') {
            out.push_back(text_[pos_++]);
            digits = true;
        }
        if (!digits) return false;
        if (out.size() > 20) return false;
        return true;
    }

    const std::string& text_;
    size_t pos_ = 0;
};

bool parseInt64(const std::string& value, int64_t& out) {
    // Fields are stored as "n:<digits>" (see JsonReader) or "s:<text>".
    if (value.size() < 3 || value[0] != 'n' || value[1] != ':') return false;
    constexpr int64_t kMax = 9223372036854775807LL;
    const std::string digits = value.substr(2);
    bool negative = false;
    size_t index = 0;
    if (digits[0] == '-') {
        negative = true;
        index = 1;
    }
    if (index >= digits.size()) return false;
    int64_t result = 0;
    for (; index < digits.size(); ++index) {
        const char c = digits[index];
        if (c < '0' || c > '9') return false;
        if (result > (kMax - (c - '0')) / 10) return false;
        result = result * 10 + (c - '0');
    }
    out = negative ? -result : result;
    return true;
}

bool isLowerHex(const std::string& text) {
    if (text.empty()) return false;
    for (char c : text) {
        const bool ok = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
        if (!ok) return false;
    }
    return true;
}


std::string hexKeyOf(const PublicKey& key) {
    return toHex(key.data(), key.size());
}

}  // namespace

const char* licenseParseName(LicenseParse value) {
    switch (value) {
        case LicenseParse::Ok: return "ok";
        case LicenseParse::Malformed: return "malformed";
        case LicenseParse::BadBase64: return "bad-base64";
        case LicenseParse::BadPayload: return "bad-payload";
        case LicenseParse::BadSignature: return "bad-signature";
        case LicenseParse::WrongDevice: return "wrong-device";
        case LicenseParse::Expired: return "expired";
        case LicenseParse::NotYetValid: return "not-yet-valid";
        case LicenseParse::UnknownKey: return "unknown-key";
        case LicenseParse::Unsupported: return "unsupported";
    }
    return "unknown";
}

int64_t License::daysRemaining(int64_t nowSeconds) const {
    if (perpetual()) return -1;  // sentinel: unlimited
    if (nowSeconds >= expiresAt) return 0;
    return (expiresAt - nowSeconds) / 86400;
}

std::string base64UrlEncode(const uint8_t* data, size_t size) {
    static const char* alphabet =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    std::string out;
    out.reserve((size * 4 + 2) / 3);
    size_t i = 0;
    for (; i + 2 < size; i += 3) {
        const uint32_t v = (static_cast<uint32_t>(data[i]) << 16) |
                           (static_cast<uint32_t>(data[i + 1]) << 8) | data[i + 2];
        out.push_back(alphabet[(v >> 18) & 0x3F]);
        out.push_back(alphabet[(v >> 12) & 0x3F]);
        out.push_back(alphabet[(v >> 6) & 0x3F]);
        out.push_back(alphabet[v & 0x3F]);
    }
    if (i + 1 == size) {
        const uint32_t v = static_cast<uint32_t>(data[i]) << 16;
        out.push_back(alphabet[(v >> 18) & 0x3F]);
        out.push_back(alphabet[(v >> 12) & 0x3F]);
    } else if (i + 2 == size) {
        const uint32_t v = (static_cast<uint32_t>(data[i]) << 16) |
                           (static_cast<uint32_t>(data[i + 1]) << 8);
        out.push_back(alphabet[(v >> 18) & 0x3F]);
        out.push_back(alphabet[(v >> 12) & 0x3F]);
        out.push_back(alphabet[(v >> 6) & 0x3F]);
    }
    return out;
}

bool base64UrlDecode(const std::string& text, std::string& out) {
    auto value = [](char c) -> int {
        if (c >= 'A' && c <= 'Z') return c - 'A';
        if (c >= 'a' && c <= 'z') return c - 'a' + 26;
        if (c >= '0' && c <= '9') return c - '0' + 52;
        if (c == '-') return 62;
        if (c == '_') return 63;
        return -1;
    };
    out.clear();
    uint32_t buffer = 0;
    int bits = 0;
    for (char c : text) {
        const int v = value(c);
        if (v < 0) return false;
        buffer = (buffer << 6) | static_cast<uint32_t>(v);
        bits += 6;
        if (bits >= 8) {
            bits -= 8;
            out.push_back(static_cast<char>((buffer >> bits) & 0xFFu));
            buffer &= (1u << bits) - 1u;  // drop consumed bits, keep the uint32 small
        }
    }
    // Non-canonical trailing bits are rejected (prevents token mutation).
    if (bits >= 6) return false;
    if (bits > 0 && (buffer & ((1u << bits) - 1)) != 0) return false;
    return true;
}

LicenseParse licenseVerify(const std::string& token,
                           const std::array<PublicKey, 2>& anchors,
                           size_t anchorCount,
                           const PublicKey* expectedDevice,
                           License& out) {
    if (token.size() > 4096) return LicenseParse::Malformed;
    if (token.compare(0, kMagicLen, kMagic) != 0) return LicenseParse::Malformed;

    // Token grammar: "LIC1." <payload> "." <signature>. The magic itself ends
    // with a dot, so exactly one further dot separates payload and signature.
    size_t dot = token.size();
    for (size_t i = kMagicLen; i < token.size(); ++i) {
        if (token[i] == '.') {
            dot = i;
            break;
        }
    }
    if (dot == token.size()) return LicenseParse::Malformed;
    if (dot + 1 >= token.size()) return LicenseParse::Malformed;  // empty signature
    for (size_t i = dot + 1; i < token.size(); ++i) {
        if (token[i] == '.') return LicenseParse::Malformed;  // no third segment
    }

    const std::string payloadText = token.substr(kMagicLen, dot - kMagicLen);
    const std::string signatureText = token.substr(dot + 1);
    if (payloadText.empty() || signatureText.empty()) return LicenseParse::Malformed;

    std::string payloadJson;
    std::string signatureRaw;
    if (!base64UrlDecode(payloadText, payloadJson)) return LicenseParse::BadBase64;
    if (!base64UrlDecode(signatureText, signatureRaw)) return LicenseParse::BadBase64;
    if (signatureRaw.size() != 64) return LicenseParse::BadBase64;

    License license;
    std::map<std::string, std::string> fields;
    JsonReader reader(payloadJson);
    if (!reader.parseFlatObject(fields)) return LicenseParse::BadPayload;

    auto stringField = [&](const char* name, std::string& target) -> bool {
        const auto it = fields.find(name);
        if (it == fields.end() || it->second.size() < 2 || it->second[0] != 's') return false;
        target = it->second.substr(2);
        return true;
    };
    auto numberField = [&](const char* name, int64_t& target) -> bool {
        const auto it = fields.find(name);
        if (it == fields.end()) return false;
        return parseInt64(it->second, target);
    };

    int64_t version = 0;
    if (!numberField("v", version) || version != 1) return LicenseParse::Unsupported;
    license.version = static_cast<int>(version);
    if (!stringField("uid", license.uid) || license.uid.empty() || license.uid.size() > 128) {
        return LicenseParse::BadPayload;
    }
    if (!stringField("sku", license.sku) || license.sku.empty() || license.sku.size() > 64) {
        return LicenseParse::BadPayload;
    }
    if (!numberField("iat", license.issuedAt) || license.issuedAt <= 0) {
        return LicenseParse::BadPayload;
    }
    if (!numberField("exp", license.expiresAt) || license.expiresAt < 0) {
        return LicenseParse::BadPayload;
    }
    if (!stringField("device", license.deviceHex) ||
        !isLowerHex(license.deviceHex) || license.deviceHex.size() != 64) {
        return LicenseParse::BadPayload;
    }
    if (!stringField("kid", license.keyId) || license.keyId.empty() || license.keyId.size() > 32) {
        return LicenseParse::BadPayload;
    }
    int64_t flags = 0;
    if (!numberField("flags", flags) || flags < 0 || flags > 0xFFFF) {
        return LicenseParse::BadPayload;
    }
    license.flags = static_cast<uint32_t>(flags);

    // Exactly one trust anchor may match the kid; any other kid is unknown.
    const PublicKey* signer = nullptr;
    if (anchorCount > 2) anchorCount = 2;
    for (size_t i = 0; i < anchorCount; ++i) {
        const PublicKey& anchor = anchors[i];
        if (license.keyId == "any" || license.keyId == hexKeyOf(anchor).substr(0, 16) ||
            license.keyId == hexKeyOf(anchor)) {
            signer = &anchor;
            break;
        }
    }
    if (signer == nullptr) return LicenseParse::UnknownKey;

    SignatureBytes signature{};
    std::memcpy(signature.data(), signatureRaw.data(), 64);
    std::memcpy(license.rawSignature.data(), signatureRaw.data(), 64);
    if (!ed25519Verify(reinterpret_cast<const uint8_t*>(payloadJson.data()), payloadJson.size(),
                       signature, *signer)) {
        return LicenseParse::BadSignature;
    }

    if (expectedDevice != nullptr) {
        const std::string expectedHex = hexKeyOf(*expectedDevice);
        if (license.deviceHex != expectedHex) return LicenseParse::WrongDevice;
    }

    out = license;
    return LicenseParse::Ok;
}

}  // namespace msgate
