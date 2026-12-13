#!/usr/bin/env python3
"""Licence signing key generator.

Generates an Ed25519 key pair in pure Python (hashlib only), prints the public
key as a C header snippet for ``keys.generated.h`` and stores the private seed
in a JSON keystore that never belongs in the app repository.

    python3 keygen.py --out private_keys.json
    python3 keygen.py --write-header app/src/main/cpp/guard/include/mscan_gate/keys.generated.h
    python3 keygen.py --sign-token --keystore private_keys.json ...

The signing routine mirrors RFC 8032 exactly (deterministic nonce derived from
the seed's second half), so tokens are verifiable by any standard Ed25519
implementation, including the one compiled into the app.
"""

from __future__ import annotations

import argparse
import base64
import hashlib
import json
import os
import secrets
import sys
import time

# --------------------------------------------------------------------------
# Ed25519 (RFC 8032) — pure Python reference implementation.
# --------------------------------------------------------------------------

P = 2**255 - 19
L = 2**252 + 27742317777372353535851937790883648493
D = -121665 * pow(121666, P - 2, P) % P
I = pow(2, (P - 1) // 4, P)


def _sha512(data: bytes) -> bytes:
    return hashlib.sha512(data).digest()


def _inv(x: int) -> int:
    return pow(x, P - 2, P)


def _x_recover(y: int, sign: int) -> int:
    xx = (y * y - 1) * _inv(D * y * y + 1)
    x = pow(xx, (P + 3) // 8, P)
    if (x * x - xx) % P != 0:
        x = x * I % P
    if (x * x - xx) % P != 0:
        raise ValueError("not a square")
    if x == 0 and sign:
        raise ValueError("invalid point")
    if x & 1 != sign:
        x = P - x
    return x


BY = 4 * _inv(5) % P
BX = _x_recover(BY, 0)
BASE = (BX, BY, 1, BX * BY % P)  # extended coordinates


def _point_add(p, q):
    x1, y1, z1, t1 = p
    x2, y2, z2, t2 = q
    a = (y1 - x1) * (y2 - x2) % P
    b = (y1 + x1) * (y2 + x2) % P
    c = t1 * 2 * D * t2 % P
    d = z1 * 2 * z2 % P
    e, f, g, h = b - a, d - c, d + c, b + a
    return (e * f % P, g * h % P, f * g % P, e * h % P)


def _point_mul(scalar: int, point):
    result = (0, 1, 1, 0)
    addend = point
    while scalar:
        if scalar & 1:
            result = _point_add(result, addend)
        addend = _point_add(addend, addend)
        scalar >>= 1
    return result


def _point_compress(point) -> bytes:
    x, y, z, _ = point
    zinv = _inv(z)
    x = x * zinv % P
    y = y * zinv % P
    encoded = bytearray(y.to_bytes(32, "little"))
    if x & 1:
        encoded[31] |= 0x80
    return bytes(encoded)


def _clamp(seed: bytes) -> int:
    expanded = _sha512(seed)
    scalar = int.from_bytes(expanded[:32], "little")
    scalar &= (1 << 254) - 8
    scalar |= 1 << 254
    return scalar, expanded


def public_key(seed: bytes) -> bytes:
    scalar, _ = _clamp(seed)
    return _point_compress(_point_mul(scalar, BASE))


def sign(seed: bytes, message: bytes) -> bytes:
    scalar, expanded = _clamp(seed)
    pub = _point_compress(_point_mul(scalar, BASE))
    prefix = expanded[32:]
    r = int.from_bytes(_sha512(prefix + message), "little") % L
    r_enc = _point_compress(_point_mul(r, BASE))
    h = int.from_bytes(_sha512(r_enc + pub + message), "little") % L
    s = (r + h * scalar) % L
    return r_enc + s.to_bytes(32, "little")


def verify(pub: bytes, message: bytes, signature: bytes) -> bool:
    if len(signature) != 64 or len(pub) != 32:
        return False
    r_enc, s_enc = signature[:32], signature[32:]
    s = int.from_bytes(s_enc, "little")
    if s >= L:
        return False
    try:
        y = int.from_bytes(pub, "little") & ((1 << 255) - 1)
        a_x = _x_recover(y, pub[31] >> 7)
        a = (a_x, y, 1, a_x * y % P)
        ry = int.from_bytes(r_enc, "little") & ((1 << 255) - 1)
        r_x = _x_recover(ry, r_enc[31] >> 7)
        r = (r_x, ry, 1, r_x * ry % P)
    except ValueError:
        return False
    h = int.from_bytes(_sha512(r_enc + pub + message), "little") % L
    left = _point_mul(s, BASE)
    right = _point_add(r, _point_mul(h, a))
    # Compare projective coordinates by cross-multiplying.
    x1, y1, z1, _ = left
    x2, y2, z2, _ = right
    return (x1 * z2 - x2 * z1) % P == 0 and (y1 * z2 - y2 * z1) % P == 0


# --------------------------------------------------------------------------
# Key store + CLI
# --------------------------------------------------------------------------


def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode().rstrip("=")


def load_keystore(path: str) -> dict:
    with open(path, "r", encoding="utf-8") as handle:
        data = json.load(handle)
    if "seed" not in data:
        raise SystemExit(f"{path} does not look like a licence keystore")
    return data


def make_token(seed: bytes, key_id: str, uid: str, sku: str, exp: int,
               device_hex: str, flags: int = 3) -> str:
    payload = json.dumps(
        {
            "v": 1,
            "uid": uid,
            "sku": sku,
            "iat": int(time.time()),
            "exp": int(exp),
            "device": device_hex.lower(),
            "kid": key_id,
            "flags": int(flags),
        },
        separators=(",", ":"),
        sort_keys=True,
    ).encode()
    signature = sign(seed, payload)
    return f"LIC1.{b64url(payload)}.{b64url(signature)}"


def write_header(path: str, pub: bytes, key_id: str) -> None:
    lines = []
    lines.append("// Trust anchors for licence tokens. GENERATED by tools/license_server/keygen.py")
    lines.append("// Keep the matching private seed on the licence server only.")
    lines.append("#pragma once")
    lines.append("")
    lines.append("#include <array>")
    lines.append("#include <cstdint>")
    lines.append("")
    lines.append("namespace msgate {")
    lines.append("")
    lines.append(f'inline constexpr const char* kAnchorKeyId = "{key_id}";')
    lines.append("inline constexpr std::array<uint8_t, 32> kAnchor0 = {")
    for start in range(0, 32, 16):
        chunk = ", ".join(f"0x{b:02x}" for b in pub[start:start + 16])
        lines.append(f"    {chunk},")
    lines.append("};")
    lines.append("")
    lines.append("}  // namespace msgate")
    lines.append("")
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path, "w", encoding="utf-8") as handle:
        handle.write("\n".join(lines))
    print(f"wrote {path}")


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out", help="write a new keystore JSON here")
    parser.add_argument("--keystore", help="keystore JSON with the signing seed")
    parser.add_argument("--write-header", help="emit keys.generated.h to this path")
    parser.add_argument("--sign-token", action="store_true", help="issue a token")
    parser.add_argument("--uid", default="demo@example.com")
    parser.add_argument("--sku", default="pro")
    parser.add_argument("--exp", type=int, default=0,
                        help="unix expiry, 0 = perpetual")
    parser.add_argument("--device", default="0" * 64, help="device public key hex")
    parser.add_argument("--flags", type=int, default=3)
    args = parser.parse_args(argv)

    if args.out:
        if os.path.exists(args.out):
            raise SystemExit(f"refusing to overwrite {args.out}; delete it first")
        seed = secrets.token_bytes(32)
        data = {
            "key_id": "k" + b64url(public_key(seed))[:10],
            "seed": seed.hex(),
            "created": int(time.time()),
            "note": "NEVER commit this file. Keep it on the licence server.",
        }
        with open(args.out, "w", encoding="utf-8") as handle:
            json.dump(data, handle, indent=2)
        os.chmod(args.out, 0o600)
        print(f"wrote {args.out} (key_id={data['key_id']})")
        print(f"public key: {public_key(seed).hex()}")
        return 0

    if args.write_header:
        if not args.keystore:
            raise SystemExit("--write-header needs --keystore")
        data = load_keystore(args.keystore)
        seed = bytes.fromhex(data["seed"])
        write_header(args.write_header, public_key(seed), data.get("key_id", "k0"))
        return 0

    if args.sign_token:
        if not args.keystore:
            raise SystemExit("--sign-token needs --keystore")
        data = load_keystore(args.keystore)
        seed = bytes.fromhex(data["seed"])
        token = make_token(
            seed,
            key_id=data.get("key_id", "k0"),
            uid=args.uid,
            sku=args.sku,
            exp=args.exp,
            device_hex=args.device,
            flags=args.flags,
        )
        print(token)
        return 0

    parser.print_help()
    return 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
