// A stand-in for the game: draws colored blocks and a menu as Minecraft's shaders do, and knows nothing of VR. It then
// looks at the screen: each eye must have its own picture, and the game's own state must be as it was left.
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>
#include "math3d.h"
#ifdef BY_NAME
#include "by_name.h"
#else
static void loadTable() {}
#endif

void readScreen(int, int, void*);

namespace {
constexpr int W = 640, H = 360;
int failures = 0;
#define CHECK(x) do { if (!(x)) { printf("%s:%d: %s\n", __FILE__, __LINE__, #x); failures++; } } while (0)

GLuint makeProgram(const char* vertex) {
    GLuint p = glCreateProgram();
    const char* fragment = "precision mediump float; uniform vec4 COLOR; void main() { gl_FragColor = COLOR; }";
    for (auto [type, text] : {std::pair{GL_VERTEX_SHADER, vertex}, {GL_FRAGMENT_SHADER, fragment}}) {
        GLuint s = glCreateShader(type);
        glShaderSource(s, 1, &text, nullptr);
        glCompileShader(s);
        glAttachShader(p, s);
    }
    glBindAttribLocation(p, 0, "POSITION");
    glLinkProgram(p);
    GLint ok = 0;
    glGetProgramiv(p, GL_LINK_STATUS, &ok);
    CHECK(ok);
    return p;
}

struct Pixels {
    std::vector<unsigned char> data = std::vector<unsigned char>(W * H * 4);
    /** Middle and count of the pixels of a color in an eye's half. */
    struct Spot { float x = 0, y = 0; int count = 0; };
    Spot find(int eye, int r, int g, int b) const {
        Spot s;
        for (int y = 0; y < H; y++) for (int x = eye * W / 2; x < (eye + 1) * W / 2; x++) {
            auto p = &data[(y * W + x) * 4];
            if (abs(p[0] - r) < 40 && abs(p[1] - g) < 40 && abs(p[2] - b) < 40) { s.x += x - eye * W / 2; s.y += y; s.count++; }
        }
        if (s.count) { s.x /= s.count; s.y /= s.count; }
        return s;
    }
    void save(const std::string& path) const {
        FILE* f = fopen(path.c_str(), "wb");
        if (!f) return;
        fprintf(f, "P6 %d %d 255\n", W, H);
        for (int y = H - 1; y >= 0; y--) for (int x = 0; x < W; x++) fwrite(&data[(y * W + x) * 4], 1, 3, f);
        fclose(f);
    }
};

Mat4 perspective() {
    Mat4 p;
    float f = 1 / std::tan(1.2f / 2), near = 0.05f, far = 100;
    p.at(0, 0) = f * H / W; p.at(1, 1) = f;
    p.at(2, 2) = -(far + near) / (far - near); p.at(2, 3) = -2 * far * near / (far - near);
    p.at(3, 2) = -1; p.at(3, 3) = 0;
    return p;
}
} // namespace

__attribute__((visibility("default"))) int play(int version, const char* folder) {
    EGLDisplay display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (!eglInitialize(display, nullptr, nullptr)) { puts("No EGL"); return 1; }
    const EGLint wanted[] = {EGL_SURFACE_TYPE, EGL_PBUFFER_BIT, EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT, EGL_RED_SIZE, 8, EGL_DEPTH_SIZE, 16, EGL_NONE};
    const EGLint size[] = {EGL_WIDTH, W, EGL_HEIGHT, H, EGL_NONE}, kind[] = {EGL_CONTEXT_CLIENT_VERSION, version, EGL_NONE};
    EGLConfig config;
    EGLint count = 0;
    eglChooseConfig(display, wanted, &config, 1, &count);
    EGLSurface surface = eglCreatePbufferSurface(display, config, size);
    EGLContext context = eglCreateContext(display, config, EGL_NO_CONTEXT, kind);
    if (!count || !eglMakeCurrent(display, surface, surface, context)) { puts("No context"); return 1; }
    loadTable();
    printf("%s\n", glGetString(GL_VERSION));

    // Minecraft's two ways: one matrix, or a view and a projection apart as for the world's chunks since 1.2.
    GLuint one = makeProgram("attribute vec4 POSITION; uniform mat4 WORLDVIEWPROJ; void main() { gl_Position = WORLDVIEWPROJ * POSITION; }");
    GLuint two = makeProgram("attribute vec4 POSITION; uniform mat4 WORLDVIEW; uniform mat4 PROJ; void main() { gl_Position = PROJ * (WORLDVIEW * POSITION); }");
    float square[] = {-1, -1, 0, 1, 1, -1, 0, 1, -1, 1, 0, 1, 1, 1, 0, 1};
    GLuint buffer, texture, frame;
    glGenBuffers(1, &buffer);
    glBindBuffer(GL_ARRAY_BUFFER, buffer);
    glBufferData(GL_ARRAY_BUFFER, sizeof square, square, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 4, GL_FLOAT, GL_FALSE, 0, nullptr);
    glGenTextures(1, &texture);
    glBindTexture(GL_TEXTURE_2D, texture);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glGenFramebuffers(1, &frame);
    glBindFramebuffer(GL_FRAMEBUFFER, frame);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glEnable(GL_DEPTH_TEST);

    auto draw = [&](GLuint program, const Mat4& projection, const Mat4& view, float r, float g, float b) {
        glUseProgram(program);
        glUniform4f(glGetUniformLocation(program, "COLOR"), r, g, b, 1);
        if (program == one) glUniformMatrix4fv(glGetUniformLocation(one, "WORLDVIEWPROJ"), 1, GL_FALSE, (projection * view).m);
        else {
            glUniformMatrix4fv(glGetUniformLocation(two, "WORLDVIEW"), 1, GL_FALSE, view.m);
            glUniformMatrix4fv(glGetUniformLocation(two, "PROJ"), 1, GL_FALSE, projection.m);
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    };
    auto scale = [](float x, float y) { Mat4 m; m.at(0, 0) = x; m.at(1, 1) = y; return m; };

    Pixels pixels;
    auto picture = [&](float yaw) {
        Mat4 p = perspective(), view = transposed(orientation(yaw, 0)), flat;
        // A picture of the game's own, such as a map.
        glBindFramebuffer(GL_FRAMEBUFFER, frame);
        glViewport(0, 0, 64, 64);
        glClearColor(1, 0, 1, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        draw(one, flat, scale(0.5f, 1), 0, 1, 1);
        unsigned char side[4], middle[4];
        glReadPixels(2, 32, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, side);
        glReadPixels(32, 32, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, middle);
        CHECK(side[0] == 255 && side[1] == 0 && middle[0] == 0 && middle[1] == 255);

        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        glViewport(0, 0, W, H);
        glClearColor(0.5f, 0.5f, 0.5f, 1);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
        // The world: a far wall in parts, and a near red block before the player.
        for (int i = 0; i < 10; i++) draw(i % 2 ? one : two, p, view * translation(i * 2 - 9.f, 0, -30), 0, 0, 1);
        draw(two, p, view * translation(0, 0.2f, -1.5f) * scale(0.1f, 0.1f), 0, 0, 0); // hidden behind the next one
        draw(one, p, view * translation(0, 0.15f, -1) * scale(0.2f, 0.2f) * rotationZ(PI / 4), 1, 0, 0);
        // A menu, cut off by a scissor on its right half.
        glDisable(GL_DEPTH_TEST);
        glEnable(GL_SCISSOR_TEST);
        glScissor(W / 4, 0, W / 4, H);
        draw(one, flat, translation(0, -0.6f, 0) * scale(0.5f, 0.15f), 0, 1, 0);
        glDisable(GL_SCISSOR_TEST);
        glEnable(GL_DEPTH_TEST);
        GLint view4[4], bound = -1;
        glGetIntegerv(GL_VIEWPORT, view4);
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &bound);
        CHECK(view4[2] == W && view4[3] == H && bound == 0);
        eglSwapBuffers(display, surface);
        GLint program = 0, active = 0, array = 0;
        glGetIntegerv(GL_CURRENT_PROGRAM, &program);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &active);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &array);
        CHECK(program == (GLint) one && active == (GLint) texture && array == (GLint) buffer && glIsEnabled(GL_DEPTH_TEST));
        CHECK(glGetError() == GL_NO_ERROR);
    };
    // The picture that was shown. Asked through EGL's driver directly, so that the hook does not change it.
    auto look = [&](const std::string& name) {
        readScreen(W, H, pixels.data.data());
        pixels.save(std::string(folder) + name + ".ppm");
    };
    for (int i = 0; i < 4; i++) picture(0);
    look("-ahead");
    for (int eye = 0; eye < 2; eye++) {
        auto red = pixels.find(eye, 255, 0, 0), blue = pixels.find(eye, 0, 0, 255), green = pixels.find(eye, 0, 255, 0);
        printf("eye %d: red %.1f %.1f (%d), blue %.1f (%d), green %.1f %.1f (%d)\n", eye, red.x, red.y, red.count, blue.x, blue.count, green.x, green.y, green.count);
        CHECK(red.count > 1000 && blue.count > 100 && green.count > 200);
        CHECK(pixels.find(eye, 0, 0, 0).count < W * H / 4); // around the picture only
    }
    // The near block is further to the right for the left eye than for the right one, compared with the far menu.
    auto l = pixels.find(0, 255, 0, 0), r = pixels.find(1, 255, 0, 0);
    auto lg = pixels.find(0, 0, 255, 0), rg = pixels.find(1, 0, 255, 0);
    CHECK((l.x - lg.x) - (r.x - rg.x) > 3);
    CHECK(std::fabs(l.y - r.y) < 1.5f && std::fabs(lg.y - rg.y) < 1.5f);

    // The game's camera turns by itself a little, as when it lags: the user still sees the world where it was.
    picture(0.1f);
    look("-turned");
    for (int eye = 0; eye < 2; eye++) {
        auto red = pixels.find(eye, 255, 0, 0), was = eye ? r : l;
        printf("eye %d after turning: red %.1f, was %.1f\n", eye, red.x, was.x);
        CHECK(std::fabs(red.x - was.x) < 2);
    }
    puts(failures ? "FAILED" : "OK");
    return failures != 0;
}
