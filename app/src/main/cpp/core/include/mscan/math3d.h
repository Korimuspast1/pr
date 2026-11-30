#pragma once
// Small self-contained linear algebra for the MonoScan reconstruction core.
// Conventions:
//   * Vec3 is a column vector.
//   * Mat3 stores column-major (m[col * 3 + row]), matching OpenGL / ARCore.
//   * Pose = (R, t) with p_world = R * p_camera + t  (camera-to-world).

#include <array>
#include <cmath>
#include <cstdint>
#include <limits>

namespace mscan {

constexpr float kPi = 3.14159265358979323846f;
constexpr float kEpsilon = 1e-6f;

struct Vec2 {
    float x = 0.f;
    float y = 0.f;

    constexpr Vec2() = default;
    constexpr Vec2(float x_, float y_) : x(x_), y(y_) {}

    Vec2 operator+(const Vec2& o) const { return {x + o.x, y + o.y}; }
    Vec2 operator-(const Vec2& o) const { return {x - o.x, y - o.y}; }
    Vec2 operator*(float s) const { return {x * s, y * s}; }
    Vec2 operator/(float s) const { return {x / s, y / s}; }
    Vec2& operator+=(const Vec2& o) { x += o.x; y += o.y; return *this; }
};

struct Vec3 {
    float x = 0.f;
    float y = 0.f;
    float z = 0.f;

    constexpr Vec3() = default;
    constexpr Vec3(float x_, float y_, float z_) : x(x_), y(y_), z(z_) {}
    explicit constexpr Vec3(float v) : x(v), y(v), z(v) {}

    Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
    Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
    Vec3 operator-() const { return {-x, -y, -z}; }
    Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }
    Vec3 operator/(float s) const { return {x / s, y / s, z / s}; }
    Vec3 operator*(const Vec3& o) const { return {x * o.x, y * o.y, z * o.z}; }
    Vec3& operator+=(const Vec3& o) { x += o.x; y += o.y; z += o.z; return *this; }
    Vec3& operator-=(const Vec3& o) { x -= o.x; y -= o.y; z -= o.z; return *this; }
    Vec3& operator*=(float s) { x *= s; y *= s; z *= s; return *this; }
    bool operator==(const Vec3& o) const { return x == o.x && y == o.y && z == o.z; }

    float operator[](int i) const { return (&x)[i]; }
    float& operator[](int i) { return (&x)[i]; }

    float lengthSquared() const { return x * x + y * y + z * z; }
    float length() const { return std::sqrt(lengthSquared()); }

    Vec3 normalized(float fallbackLen = 1.f) const {
        const float len = length();
        if (len < kEpsilon * fallbackLen) return {0.f, 0.f, 0.f};
        return *this / len;
    }
};

inline Vec3 operator*(float s, const Vec3& v) { return v * s; }

inline float dot(const Vec3& a, const Vec3& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
inline Vec3 cross(const Vec3& a, const Vec3& b) {
    return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}
inline Vec3 vmin(const Vec3& a, const Vec3& b) {
    return {std::min(a.x, b.x), std::min(a.y, b.y), std::min(a.z, b.z)};
}
inline Vec3 vmax(const Vec3& a, const Vec3& b) {
    return {std::max(a.x, b.x), std::max(a.y, b.y), std::max(a.z, b.z)};
}
inline Vec3 lerp(const Vec3& a, const Vec3& b, float t) { return a + (b - a) * t; }
inline Vec3 absVec(const Vec3& v) { return {std::abs(v.x), std::abs(v.y), std::abs(v.z)}; }

struct Mat3 {
    // Column-major: m[col * 3 + row].
    std::array<float, 9> m{1.f, 0.f, 0.f, 0.f, 1.f, 0.f, 0.f, 0.f, 1.f};

    Mat3() = default;
    explicit Mat3(const std::array<float, 9>& values) : m(values) {}

    static Mat3 identity() { return Mat3(); }

    static Mat3 fromColumns(const Vec3& c0, const Vec3& c1, const Vec3& c2) {
        Mat3 r;
        r.m[0] = c0.x; r.m[1] = c0.y; r.m[2] = c0.z;
        r.m[3] = c1.x; r.m[4] = c1.y; r.m[5] = c1.z;
        r.m[6] = c2.x; r.m[7] = c2.y; r.m[8] = c2.z;
        return r;
    }

    // Column-major 4x4 -> rotation block (top-left 3x3).
    static Mat3 fromMatrix4(const float* mat4ColumnMajor) {
        Mat3 r;
        for (int c = 0; c < 3; ++c) {
            for (int row = 0; row < 3; ++row) {
                r.m[c * 3 + row] = mat4ColumnMajor[c * 4 + row];
            }
        }
        return r;
    }

    float operator()(int row, int col) const { return m[col * 3 + row]; }
    float& operator()(int row, int col) { return m[col * 3 + row]; }

    Vec3 col(int c) const { return {m[c * 3], m[c * 3 + 1], m[c * 3 + 2]}; }
    Vec3 row(int r) const { return {m[r], m[3 + r], m[6 + r]}; }

    Vec3 apply(const Vec3& v) const {
        return {m[0] * v.x + m[3] * v.y + m[6] * v.z,
                m[1] * v.x + m[4] * v.y + m[7] * v.z,
                m[2] * v.x + m[5] * v.y + m[8] * v.z};
    }

    Vec3 applyTranspose(const Vec3& v) const {
        return {m[0] * v.x + m[1] * v.y + m[2] * v.z,
                m[3] * v.x + m[4] * v.y + m[5] * v.z,
                m[6] * v.x + m[7] * v.y + m[8] * v.z};
    }

    Mat3 transposed() const {
        Mat3 r;
        for (int c = 0; c < 3; ++c) {
            for (int row = 0; row < 3; ++row) r.m[c * 3 + row] = m[row * 3 + c];
        }
        return r;
    }

    Mat3 operator*(const Mat3& o) const {
        Mat3 r;
        for (int c = 0; c < 3; ++c) {
            const Vec3 colV = apply(o.col(c));
            r.m[c * 3] = colV.x;
            r.m[c * 3 + 1] = colV.y;
            r.m[c * 3 + 2] = colV.z;
        }
        return r;
    }
};

struct Pose {
    Mat3 rotation;
    Vec3 translation;

    Pose() = default;
    Pose(const Mat3& r, const Vec3& t) : rotation(r), translation(t) {}

    // `mat4ColumnMajor` follows the Android/OpenGL convention (ARCore Pose.toMatrix).
    static Pose fromMatrix4(const float* mat4ColumnMajor) {
        return Pose(Mat3::fromMatrix4(mat4ColumnMajor),
                    Vec3(mat4ColumnMajor[12], mat4ColumnMajor[13], mat4ColumnMajor[14]));
    }

    Vec3 transformPoint(const Vec3& pCamera) const { return rotation.apply(pCamera) + translation; }
    Vec3 toCamera(const Vec3& pWorld) const {
        return rotation.applyTranspose(pWorld - translation);
    }
    Vec3 cameraCenter() const { return translation; }
};

// Bounding box. Default state is "invalid/empty".
struct Bounds3 {
    Vec3 min{std::numeric_limits<float>::max(), std::numeric_limits<float>::max(),
             std::numeric_limits<float>::max()};
    Vec3 max{std::numeric_limits<float>::lowest(), std::numeric_limits<float>::lowest(),
             std::numeric_limits<float>::lowest()};

    bool valid() const { return min.x <= max.x && min.y <= max.y && min.z <= max.z; }

    void expand(const Vec3& p) {
        min = vmin(min, p);
        max = vmax(max, p);
    }

    void expand(const Bounds3& b) {
        if (!b.valid()) return;
        expand(b.min);
        expand(b.max);
    }

    Vec3 size() const { return valid() ? max - min : Vec3(0.f); }
    Vec3 center() const { return valid() ? (min + max) * 0.5f : Vec3(0.f); }
    float diagonal() const { return size().length(); }
    float volume() const {
        const Vec3 s = size();
        return s.x * s.y * s.z;
    }
    bool contains(const Vec3& p, float margin = 0.f) const {
        return p.x >= min.x - margin && p.x <= max.x + margin && p.y >= min.y - margin &&
               p.y <= max.y + margin && p.z >= min.z - margin && p.z <= max.z + margin;
    }
};

inline float clampf(float v, float lo, float hi) { return v < lo ? lo : (v > hi ? hi : v); }
inline int clampi(int v, int lo, int hi) { return v < lo ? lo : (v > hi ? hi : v); }

// Positive modulo 2*pi.
inline float wrapAngle(float a) {
    while (a > kPi) a -= 2.f * kPi;
    while (a < -kPi) a += 2.f * kPi;
    return a;
}

inline float radians(float deg) { return deg * (kPi / 180.f); }
inline float degrees(float rad) { return rad * (180.f / kPi); }

}  // namespace mscan
