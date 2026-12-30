// Turns one picture of the game into two, by changing the matrices of each draw call. No OpenGL here, so it is unit tested.
#pragma once
#include <vector>
#include "config.h"
#include "math3d.h"

/** How far an eye sees to each side, as tangents of the angle from the lens center. All are positive. */
struct View { float left, right, bottom, top; };

/** What the lenses need. The math is that of Google's Cardboard SDK. Eye 0 is the left one. */
class Optics {
public:
    explicit Optics(const Config& c) : c(c) {
        float outer = (c.screenWidth - c.betweenLenses) / 2;
        edges = {outer / c.screenToLens, c.betweenLenses / 2 / c.screenToLens,
                 c.lensHeight / c.screenToLens, (c.screenHeight - c.lensHeight) / c.screenToLens};
        float most = std::tan(c.fov * PI / 180);
        auto reach = [&](float edge) { return std::fmin(distort(edge), most); };
        drawn = {reach(edges.left), reach(edges.right), reach(edges.bottom), reach(edges.top)};
    }

    View view(int eye) const { return mirrored(drawn, eye); }

    /** Triangles over the eye's half of the screen: x, y (-1 to 1), u, v (0 to 1 where something was drawn). */
    std::vector<float> mesh(int eye, int cells = 32) const {
        View half = mirrored(edges, eye), seen = view(eye);
        std::vector<float> out;
        out.reserve(cells * cells * 24);
        auto corner = [&](int i, int j) {
            float x = (float) i / cells, y = (float) j / cells;
            float tx = x * (half.left + half.right) - half.left, ty = y * (half.bottom + half.top) - half.bottom;
            float r = std::hypot(tx, ty), s = r > 0 ? distort(r) / r : 1;
            out.insert(out.end(), {2 * x - 1, 2 * y - 1, (tx * s + seen.left) / (seen.left + seen.right),
                                   (ty * s + seen.bottom) / (seen.bottom + seen.top)});
        };
        for (int i = 0; i < cells; i++) for (int j = 0; j < cells; j++) {
            corner(i, j); corner(i, j + 1); corner(i + 1, j);
            corner(i + 1, j); corner(i, j + 1); corner(i + 1, j + 1);
        }
        return out;
    }

    float distort(float r) const { return r * (1 + c.k1 * r * r + c.k2 * r * r * r * r); }

private:
    static View mirrored(View v, int eye) { return eye == 0 ? v : View{v.right, v.left, v.bottom, v.top}; }
    Config c;
    View edges, drawn;
};

/** The parts of a perspective projection: x and y scale, and what makes depth. */
struct Lens { float x = 1, y = 1, a = -1, b = -0.1f; };

enum class Kind { WORLD, FLAT, OTHER };

/** WORLD is drawn with perspective, FLAT is a menu. Tells from the matrix's last row, which gives w. */
inline Kind kindOf(const Mat4& m) {
    float w = length(m.row(3));
    if (!std::isfinite(w)) return Kind::OTHER;
    if (w < 1e-6f) return std::fabs(m.at(3, 3) - 1) < 1e-3f ? Kind::FLAT : Kind::OTHER;
    return Kind::WORLD;
}

/**
 * Splits a perspective matrix, projection * view * model, into the projection and the rest. [aspect] is the picture's height
 * by its width. Works if the model is not stretched, which shows in the rows: their angles and the aspect are right.
 */
inline bool splitPerspective(const Mat4& m, float aspect, Lens& lens) {
    Vec3 x = m.row(0), y = m.row(1), z = m.row(2), w = m.row(3);
    float size = length(w), sx = length(x), sy = length(y);
    if (!(size > 1e-6f && sx > 1e-6f && sy > 1e-6f)) return false;
    if (std::fabs(dot(x, w)) > 3e-3f * sx * size || std::fabs(dot(y, w)) > 3e-3f * sy * size ||
        std::fabs(dot(x, y)) > 3e-3f * sx * sy || std::fabs(sx / sy / aspect - 1) > 0.02f) return false;
    lens.x = sx / size;
    lens.y = sy / size;
    lens.a = -dot(z, w) / (size * size);
    lens.b = m.at(2, 3) + lens.a * m.at(3, 3); // z of the view is -w
    return true;
}

/** What is left of a perspective matrix without its projection: view * model. */
inline Mat4 withoutLens(const Mat4& m, const Lens& lens) {
    Mat4 out;
    out.setRow(0, m.row(0) * (1 / lens.x), m.at(0, 3) / lens.x);
    out.setRow(1, m.row(1) * (1 / lens.y), m.at(1, 3) / lens.y);
    out.setRow(2, m.row(3) * -1, -m.at(3, 3));
    out.setRow(3, {}, 1);
    return out;
}

/** The rotation from the view to the world if [viewModel] only turns and moves. */
inline bool pureRotation(const Mat4& viewModel, Mat4& toWorld) {
    Vec3 x = viewModel.row(0), y = viewModel.row(1), z = viewModel.row(2);
    if (std::fabs(length(x) - 1) > 0.01f || std::fabs(length(y) - 1) > 0.01f || std::fabs(length(z) - 1) > 0.01f) return false;
    if (dot(cross(x, y), z) < 0.98f) return false;
    toWorld = Mat4();
    for (int c = 0; c < 3; c++) {
        Vec3 row = c == 0 ? x : c == 1 ? y : z;
        toWorld.at(0, c) = row.x; toWorld.at(1, c) = row.y; toWorld.at(2, c) = row.z;
    }
    return true;
}

/** All that is the same for one eye during one picture. */
class Eye {
public:
    Eye() = default;

    /**
     * [head] and [game] are rotations from the view to the world: how the user really looks and how the game believes they do.
     * [panel] is which way the menus are.
     */
    Eye(int eye, const View& v, const Config& c, const Mat4& head, const Mat4& game, const Mat4& panel, float aspect) : v(v) {
        Mat4 toHead = transposed(head);
        Mat4 toEye = translation(eye == 0 ? c.eyes / 2 : -c.eyes / 2, 0, 0);
        world = toEye * toHead * game;
        Mat4 place; // from -1..1 on the menus to meters, in the panel's own view
        place.at(0, 0) = c.panelWidth / 2;
        place.at(1, 1) = c.panelWidth / 2 * aspect;
        place.at(2, 2) = 0;
        place.at(2, 3) = -c.panelDistance;
        flat = projection({}) * (toEye * toHead * panel * place);
        depth = 0.05f * c.panelDistance;
    }

    /** The matrix to use in place of [m], or of the projection alone when [m] is just that. */
    Mat4 worldMatrix(const Mat4& m, const Lens& lens) const { return projection(lens) * world * withoutLens(m, lens); }

    /**
     * Places what would be drawn flat on the panel. All of it is in front of the world. The order of depths stays, as at one
     * place on the screen all of the panel has the same w.
     */
    Mat4 flatMatrix(const Mat4& m) const {
        Mat4 out = flat * m;
        for (int c = 0; c < 4; c++) out.at(2, c) = -0.9f * out.at(3, c) + depth * m.at(2, c);
        return out;
    }

    /** A rectangle on the menus, -1 to 1, as the smallest one around it on the eye's picture, 0 to 1. False: it can be anywhere. */
    bool flatBounds(float x0, float y0, float x1, float y1, float out[4]) const {
        out[0] = out[1] = 1; out[2] = out[3] = 0;
        for (int i = 0; i < 4; i++) {
            float x = i & 1 ? x1 : x0, y = i & 2 ? y1 : y0;
            auto value = [&](int row) { return flat.at(row, 0) * x + flat.at(row, 1) * y + flat.at(row, 3); };
            float w = value(3);
            if (w < 0.05f) return false;
            float px = clampf((value(0) / w + 1) / 2, 0, 1), py = clampf((value(1) / w + 1) / 2, 0, 1);
            out[0] = std::fmin(out[0], px); out[1] = std::fmin(out[1], py);
            out[2] = std::fmax(out[2], px); out[3] = std::fmax(out[3], py);
        }
        return true;
    }

private:
    Mat4 projection(const Lens& lens) const {
        Mat4 p;
        p.at(0, 0) = 2 / (v.left + v.right);
        p.at(0, 2) = (v.right - v.left) / (v.left + v.right);
        p.at(1, 1) = 2 / (v.bottom + v.top);
        p.at(1, 2) = (v.top - v.bottom) / (v.bottom + v.top);
        p.at(2, 2) = lens.a; p.at(2, 3) = lens.b;
        p.at(3, 2) = -1; p.at(3, 3) = 0;
        return p;
    }

    View v{1, 1, 1, 1};
    Mat4 world, flat;
    float depth = 0;
};
