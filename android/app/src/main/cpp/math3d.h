// Vectors and matrices. Matrices are column-major, as OpenGL takes them: m[column * 4 + row].
//
// The world is Minecraft's as seen by OpenGL: y is up, and a view with yaw 0 and pitch 0 looks along -z.
// Yaw grows to the right and pitch grows upward, both in radians.
#pragma once
#include <cmath>

constexpr float PI = 3.14159265f;

struct Vec3 { float x = 0, y = 0, z = 0; };
inline Vec3 operator+(Vec3 a, Vec3 b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
inline Vec3 operator*(Vec3 a, float s) { return {a.x * s, a.y * s, a.z * s}; }
inline float dot(Vec3 a, Vec3 b) { return a.x * b.x + a.y * b.y + a.z * b.z; }
inline Vec3 cross(Vec3 a, Vec3 b) { return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x}; }
inline float length(Vec3 a) { return std::sqrt(dot(a, a)); }

inline float wrap(float angle) { return std::remainder(angle, 2 * PI); }
inline float clampf(float v, float low, float high) { return v < low ? low : v > high ? high : v; }

struct Mat4 {
    float m[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
    float& at(int row, int column) { return m[column * 4 + row]; }
    float at(int row, int column) const { return m[column * 4 + row]; }
    Vec3 row(int r) const { return {at(r, 0), at(r, 1), at(r, 2)}; }
    void setRow(int r, Vec3 v, float w) { at(r, 0) = v.x; at(r, 1) = v.y; at(r, 2) = v.z; at(r, 3) = w; }
};

inline Mat4 operator*(const Mat4& a, const Mat4& b) {
    Mat4 out;
    for (int c = 0; c < 4; c++) for (int r = 0; r < 4; r++) {
        float sum = 0;
        for (int k = 0; k < 4; k++) sum += a.at(r, k) * b.at(k, c);
        out.at(r, c) = sum;
    }
    return out;
}

/** Of a matrix that only rotates. */
inline Mat4 transposed(const Mat4& a) {
    Mat4 out;
    for (int c = 0; c < 4; c++) for (int r = 0; r < 4; r++) out.at(r, c) = a.at(c, r);
    return out;
}

inline Mat4 translation(float x, float y, float z) { Mat4 out; out.at(0, 3) = x; out.at(1, 3) = y; out.at(2, 3) = z; return out; }

inline Mat4 rotationX(float a) {
    Mat4 out; float c = std::cos(a), s = std::sin(a);
    out.at(1, 1) = c; out.at(1, 2) = -s; out.at(2, 1) = s; out.at(2, 2) = c;
    return out;
}
inline Mat4 rotationY(float a) {
    Mat4 out; float c = std::cos(a), s = std::sin(a);
    out.at(0, 0) = c; out.at(0, 2) = s; out.at(2, 0) = -s; out.at(2, 2) = c;
    return out;
}
inline Mat4 rotationZ(float a) {
    Mat4 out; float c = std::cos(a), s = std::sin(a);
    out.at(0, 0) = c; out.at(0, 1) = -s; out.at(1, 0) = s; out.at(1, 1) = c;
    return out;
}

/** The rotation from a view to the world. Its transpose is a view matrix. */
inline Mat4 orientation(float yaw, float pitch, float roll = 0) { return rotationY(-yaw) * rotationX(pitch) * rotationZ(-roll); }

/** Which way a view-to-world rotation looks. */
inline void directionOf(const Mat4& r, float& yaw, float& pitch) {
    Vec3 forward{-r.at(0, 2), -r.at(1, 2), -r.at(2, 2)};
    pitch = std::asin(clampf(forward.y, -1, 1));
    if (std::hypot(forward.x, forward.z) > 0.02f) yaw = std::atan2(forward.x, -forward.z);
    else { // straight up or down: the top of the view tells
        float side = forward.y > 0 ? -1.f : 1.f;
        yaw = std::atan2(side * r.at(0, 1), -side * r.at(2, 1));
    }
}

/** Radians between two rotations. */
inline float angleBetween(const Mat4& a, const Mat4& b) {
    float trace = 0;
    for (int c = 0; c < 3; c++) for (int r = 0; r < 3; r++) trace += a.at(r, c) * b.at(r, c);
    return std::acos(clampf((trace - 1) / 2, -1, 1));
}

struct Quat {
    float w = 1, x = 0, y = 0, z = 0;
    Quat normalized() const { float l = std::sqrt(w * w + x * x + y * y + z * z); return {w / l, x / l, y / l, z / l}; }
    Quat inverse() const { return {w, -x, -y, -z}; }
};
inline Quat operator*(Quat a, Quat b) {
    return {a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z, a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y,
            a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x, a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w};
}
inline Mat4 matrixOf(Quat q) {
    Mat4 r;
    r.at(0, 0) = 1 - 2 * (q.y * q.y + q.z * q.z); r.at(0, 1) = 2 * (q.x * q.y - q.w * q.z); r.at(0, 2) = 2 * (q.x * q.z + q.w * q.y);
    r.at(1, 0) = 2 * (q.x * q.y + q.w * q.z); r.at(1, 1) = 1 - 2 * (q.x * q.x + q.z * q.z); r.at(1, 2) = 2 * (q.y * q.z - q.w * q.x);
    r.at(2, 0) = 2 * (q.x * q.z - q.w * q.y); r.at(2, 1) = 2 * (q.y * q.z + q.w * q.x); r.at(2, 2) = 1 - 2 * (q.x * q.x + q.y * q.y);
    return r;
}
/** The rotation [q], made [factor] times as large. Turns by less than half a circle only. */
inline Quat scaled(Quat q, float factor) {
    if (q.w < 0) q = {-q.w, -q.x, -q.y, -q.z};
    float s = std::sqrt(q.x * q.x + q.y * q.y + q.z * q.z);
    if (s < 1e-6f) return {};
    float half = std::atan2(s, q.w) * factor, k = std::sin(half) / s;
    return {std::cos(half), q.x * k, q.y * k, q.z * k};
}
