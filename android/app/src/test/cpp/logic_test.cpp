#include <cstdio>
#include <deque>
#include "follow.h"
#include "stereo.h"

static int failures = 0;
#define CHECK(x) do { if (!(x)) { printf("%s:%d: %s\n", __FILE__, __LINE__, #x); failures++; } } while (0)
#define NEAR(a, b, by) do { float A = (a), B = (b); if (!(std::fabs(A - B) <= (by))) { \
    printf("%s:%d: %s = %g, not %g\n", __FILE__, __LINE__, #a, A, B); failures++; } } while (0)

static Mat4 perspective(float fovY, float aspect, float near, float far) { // aspect: height by width
    Mat4 p;
    float f = 1 / std::tan(fovY / 2);
    p.at(0, 0) = f * aspect; p.at(1, 1) = f;
    p.at(2, 2) = -(far + near) / (far - near); p.at(2, 3) = -2 * far * near / (far - near);
    p.at(3, 2) = -1; p.at(3, 3) = 0;
    return p;
}
static Mat4 scale(float x, float y, float z) { Mat4 m; m.at(0, 0) = x; m.at(1, 1) = y; m.at(2, 2) = z; return m; }
static Vec3 project(const Mat4& m, Vec3 p, float* w = nullptr) {
    auto v = [&](int r) { return dot(m.row(r), p) + m.at(r, 3); };
    if (w) *w = v(3);
    return {v(0) / v(3), v(1) / v(3), v(2) / v(3)};
}

static void directions() {
    for (float yaw : {-3.f, -1.f, 0.f, 0.5f, 2.f}) for (float pitch : {-1.55f, -0.7f, 0.f, 1.2f, 1.57f}) {
        float y, p;
        directionOf(orientation(yaw, pitch), y, p);
        NEAR(wrap(y - yaw), 0, 0.01f); NEAR(p, pitch, 0.01f);
    }
    Vec3 right = {-orientation(PI / 2, 0).at(0, 2), 0, -orientation(PI / 2, 0).at(2, 2)};
    NEAR(right.x, 1, 1e-5f); // yaw grows to the right
}

static void splitting() {
    float aspect = 1440.f / 2560;
    Mat4 p = perspective(1.2f, aspect, 0.05f, 200);
    Mat4 view = transposed(orientation(0.7f, -0.3f)) * translation(3, -70, 12);
    for (float size : {1.f, 0.0625f, 2.f}) {
        Lens lens;
        CHECK(splitPerspective(p * view * scale(size, size, size), aspect, lens));
        NEAR(lens.x, p.at(0, 0), 1e-3f); NEAR(lens.y, p.at(1, 1), 1e-3f);
        NEAR(lens.a, p.at(2, 2), 1e-3f); NEAR(lens.b, p.at(2, 3), 2e-2f);
    }
    Lens lens;
    CHECK(!splitPerspective(p * view * scale(1, 2, 1), aspect, lens));
    CHECK(splitPerspective(p, aspect, lens)); // the projection alone
    Mat4 toWorld;
    CHECK(splitPerspective(p * view, aspect, lens));
    CHECK(pureRotation(withoutLens(p * view, lens), toWorld));
    NEAR(angleBetween(toWorld, orientation(0.7f, -0.3f)), 0, 2e-3f);
    CHECK(!pureRotation(withoutLens(p * view * scale(2, 2, 2), lens), toWorld));
    CHECK(kindOf(p) == Kind::WORLD); CHECK(kindOf(Mat4()) == Kind::FLAT);
    Mat4 broken; broken.at(3, 0) = NAN;
    CHECK(kindOf(broken) == Kind::OTHER);
}

static void lensOfMost() {
    float aspect = 0.5625f;
    Mat4 p = perspective(1.2f, aspect, 0.05f, 200), wide = perspective(1.25f, aspect, 0.05f, 200);
    LensFinder finder;
    Lens found, use;
    CHECK(!finder.draw(nullptr, use));
    for (int i = 0; i < 5; i++) { CHECK(splitPerspective(p, aspect, found)); CHECK(finder.draw(&found, use)); }
    finder.end();
    CHECK(splitPerspective(p * translation(0, 0, -3) * scale(0.2f, 0.2f, 1), aspect, found)); // a small flat thing before the player
    NEAR(found.x, p.at(0, 0) * 0.2f, 1e-3f);
    CHECK(finder.draw(&found, use)); NEAR(use.x, p.at(0, 0), 1e-3f); NEAR(use.b, p.at(2, 3), 1e-2f);
    CHECK(splitPerspective(wide, aspect, found));
    CHECK(finder.draw(&found, use)); NEAR(use.x, wide.at(0, 0), 1e-3f);
    CHECK(finder.draw(nullptr, use)); NEAR(use.x, p.at(0, 0), 1e-3f);
}

static void eyes() {
    Config c;
    Optics optics(c);
    float aspect = 1440.f / 2560;
    Mat4 p = perspective(1.2f, aspect, 0.05f, 200), head = orientation(1.1f, 0.2f, 0.1f), game = orientation(0.8f, 0.1f);
    Mat4 m = p * transposed(game) * translation(-5, -64, 9); // the player stands at 5, 64, -9
    Lens lens;
    CHECK(splitPerspective(m, aspect, lens));
    Eye left(0, optics.view(0), c, head, game, game, aspect), right(1, optics.view(1), c, head, game, game, aspect);
    // A block straight before the user's nose, though the game looks elsewhere.
    Vec3 ahead{-head.at(0, 2), -head.at(1, 2), -head.at(2, 2)};
    Vec3 block = Vec3{5, 64, -9} + ahead * 4;
    float w;
    Vec3 l = project(left.worldMatrix(m, lens), block, &w), r = project(right.worldMatrix(m, lens), block);
    NEAR(w, 4, 0.01f);
    View v = optics.view(0);
    auto tangent = [](float ndc, View v) { return (ndc + 1) / 2 * (v.left + v.right) - v.left; };
    NEAR(tangent(l.x, v), c.eyes / 2 / 4, 2e-3f); // each eye sees it a bit toward the other
    NEAR(tangent(r.x, optics.view(1)), -c.eyes / 2 / 4, 2e-3f);
    NEAR(l.y, r.y, 1e-3f);
    CHECK(l.z > -1 && l.z < 1);
    // The middle of the menus is where the game looks, before all of the world, and their order stays.
    Mat4 menu = scale(1.f / 200, 1.f / 100, -0.01f);
    Eye straight(0, optics.view(0), c, game, game, game, aspect);
    Vec3 middle = project(straight.flatMatrix(menu), {0, 0, 0}, &w);
    NEAR(w, c.panelDistance, 1e-3f);
    NEAR(tangent(middle.x, v), c.eyes / 2 / c.panelDistance, 1e-3f);
    CHECK(middle.z < l.z && middle.z > -1);
    CHECK(project(left.flatMatrix(menu), {150, 80, 50}).z < project(left.flatMatrix(menu), {150, 80, -50}).z);
    float b[4];
    CHECK(straight.flatBounds(-0.5f, -0.5f, 0.5f, 0.5f, b));
    CHECK(b[0] > 0 && b[0] < b[2] && b[2] < 1 && b[1] < b[3]);
    CHECK(!Eye(0, optics.view(0), c, orientation(PI, 0), game, game, aspect).flatBounds(-1, -1, 1, 1, b)); // behind the user
}

static void lenses() {
    Config c;
    Optics optics(c);
    auto mesh = optics.mesh(0), right = optics.mesh(1);
    CHECK(mesh.size() == 32 * 32 * 6 * 4);
    // What the lens center shows is the middle of the view, for both eyes mirrored.
    View v = optics.view(0);
    float best = 9, u = 0, at = 0;
    for (size_t i = 0; i < mesh.size(); i += 4) {
        float tx = mesh[i + 2] * (v.left + v.right) - v.left, ty = mesh[i + 3] * (v.bottom + v.top) - v.bottom;
        if (std::hypot(tx, ty) < best) { best = std::hypot(tx, ty); u = tx; at = mesh[i]; }
    }
    CHECK(best < 0.1f); NEAR(u, 0, 0.1f);
    NEAR((at + 1) / 2 * c.screenWidth / 2, c.screenWidth / 2 - c.betweenLenses / 2, 0.003f);
    CHECK(optics.view(1).left == v.right);
    CHECK(!c.set("fov", "nan") && !c.set("fov", "500") && !c.set("fov", "50x") && !c.set("other", "1"));
    CHECK(c.set("fov", "50") && c.fov == 50);
}

static void camera() {
    CameraFinder f;
    auto picture = [&](const Mat4& game) {
        f.draw(game * rotationZ(1)); // the sun
        const Mat4 seen = f.draw(game); // the first part of the world
        for (int i = 0; i < 20; i++) f.draw(game);
        for (int i = 0; i < 8; i++) f.draw(game * rotationY(0.3f)); // a turned animal
        float wrong = angleBetween(seen, game);
        f.end();
        return wrong;
    };
    CHECK(!f.hasWorld());
    picture(orientation(0, 0));
    CHECK(f.hasWorld());
    for (int i = 1; i < 30; i++) CHECK(picture(orientation(i * 0.1f, i * 0.02f)) < 1e-3f); // no delay of one picture
    for (int i = 0; i < 3; i++) f.draw(Mat4());
    f.end();
    CHECK(!f.hasWorld());
}

/** Games with other settings: speed at a full stick, dead zone, curve and pictures of delay. */
static void following(float speed, float dead, float power, int delay) {
    Config c;
    Pilot pilot(c);
    float yaw = 2, pitch = 0.3f, dt = 1 / 45.f;
    std::deque<std::pair<float, float>> pipe(delay, {0.f, 0.f});
    bool menu = false;
    auto run = [&](float seconds, float headYaw, float headPitch) {
        float worst = 0, moved = 0;
        for (int i = 0; i < seconds / dt; i++) {
            pilot.update(dt, orientation(headYaw, headPitch), orientation(yaw, pitch), true);
            pipe.push_back({pilot.follower.x, pilot.follower.y});
            auto [x, y] = pipe.front();
            pipe.pop_front();
            float size = std::hypot(x, y);
            if (size > dead && !menu) {
                float rate = speed * std::pow((std::fmin(size, 1.f) - dead) / (1 - dead), power);
                yaw = wrap(yaw + x / size * rate * dt);
                pitch = clampf(pitch + y / size * rate * dt, -PI / 2, PI / 2);
            }
            if (i * dt > seconds - 0.5f) worst = std::fmax(worst, angleBetween(orientation(yaw, pitch), pilot.head()));
            moved += size;
        }
        return menu ? moved : worst;
    };
    run(0.1f, 0, 0);
    CHECK(!pilot.follower.active()); // not before a button
    float gameYaw, gamePitch;
    directionOf(pilot.head(), gameYaw, gamePitch);
    NEAR(gameYaw, 2, 1e-3f); // the world opened before the user
    pilot.follower.wake();
    NEAR(run(4, 0, 0), 0, 0.03f);
    NEAR(run(4, 1, -0.4f), 0, 0.03f);
    NEAR(run(4, -2, 0.8f), 0, 0.03f);
    CHECK(pilot.follower.active());
    pilot.turn(PI / 4);
    NEAR(run(3, -2, 0.8f), 0, 0.03f);
    // A menu opens, and the user looks around in it: the stick must come to rest.
    menu = true;
    run(2, -1, 0);
    CHECK(!pilot.follower.active());
    CHECK(run(1, -1.5f, 0) == 0);
    menu = false;
    pilot.follower.wake();
    NEAR(run(4, -1.5f, 0), 0, 0.03f);
    // Aiming by hand leaves the head alone.
    pilot.hand(0.5f, 0);
    run(0.1f, -1.5f, 0);
    pilot.hand(0.8f, 0.2f);
    run(4, -1.5f, 0);
    float headYaw, headPitch;
    directionOf(pilot.head(), headYaw, headPitch);
    NEAR(wrap(yaw - headYaw), 0.3f, 0.03f);
    NEAR(pitch, 0.2f, 0.03f);
    NEAR(pilot.ahead(), -0.3f, 0.03f); // the head is to the left of the hand
}

int main() {
    directions(); splitting(); lensOfMost(); eyes(); lenses(); camera();
    following(3, 0.15f, 1, 3);
    following(1.5f, 0.25f, 1, 4);
    following(6, 0, 1, 3);
    following(4, 0.1f, 2, 4);
    puts(failures ? "FAILED" : "OK");
    return failures != 0;
}
