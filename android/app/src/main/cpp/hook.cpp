// Runs inside the game's own process, which finds it before the system's libraries. The game's calls to OpenGL ES come here first.
// Each draw call to the screen is done twice, once for each eye, with changed matrices. The game's code is not changed.
//
// All state belongs to the thread that draws the game. Calls from other libraries, such as Android's own, go straight on.

#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <dlfcn.h>
#include <link.h>
#include <atomic>
#include <chrono>
#include <cstring>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>
#include "follow.h"
#include "platform.h"
#include "stereo.h"

#define HOOK extern "C" __attribute__((visibility("default")))
#define FROM_GAME (isGame(__builtin_return_address(0)))

namespace {

#ifdef __ANDROID__
const char* const GL_LIBRARY = "libGLESv2.so";
const char* const EGL_LIBRARY = "libEGL.so";
#else
const char* const GL_LIBRARY = "libGLESv2.so.2";
const char* const EGL_LIBRARY = "libEGL.so.1";
#endif

const char* gameLibrary() {
    static const char* name = [] { const char* n = getenv("MCVR_GAME"); return n && *n ? n : "libminecraftpe.so"; }();
    return name;
}

struct Range { std::atomic<uintptr_t> low{0}, high{0}; } gameCode;

/** Whether an address is in the game's library. */
bool isGame(void* address) {
    auto at = reinterpret_cast<uintptr_t>(address);
    uintptr_t high = gameCode.high.load(std::memory_order_acquire);
    if (high) return at >= gameCode.low.load(std::memory_order_relaxed) && at < high;
    static std::atomic<int> calls{0};
    int n = calls.fetch_add(1);
    if (n > 200 && n % 64) return false; // it is not loaded yet: looking costs time
    dl_iterate_phdr([](dl_phdr_info* info, size_t, void*) {
        if (!info->dlpi_name || !strstr(info->dlpi_name, gameLibrary())) return 0;
        uintptr_t low = UINTPTR_MAX, high = 0;
        for (int i = 0; i < info->dlpi_phnum; i++) {
            auto& p = info->dlpi_phdr[i];
            if (p.p_type != PT_LOAD) continue;
            low = std::min<uintptr_t>(low, info->dlpi_addr + p.p_vaddr);
            high = std::max<uintptr_t>(high, info->dlpi_addr + p.p_vaddr + p.p_memsz);
        }
        if (high) { gameCode.low = low; gameCode.high.store(high, std::memory_order_release); }
        return 1;
    }, nullptr);
    high = gameCode.high.load();
    return high && at >= gameCode.low.load() && at < high;
}

void* realGl(const char* name) {
    static void* library = dlopen(GL_LIBRARY, RTLD_NOW | RTLD_LOCAL);
    return library ? dlsym(library, name) : nullptr;
}
void* realEgl(const char* name) {
    static void* library = dlopen(EGL_LIBRARY, RTLD_NOW | RTLD_LOCAL);
    return library ? dlsym(library, name) : nullptr;
}
#define REAL(name) ([]{ static auto f = reinterpret_cast<decltype(&name)>(realGl(#name)); return f; }())
#define REAL_EGL(name) ([]{ static auto f = reinterpret_cast<decltype(&name)>(realEgl(#name)); return f; }())

struct Named { const char* name; void* function; };
constexpr int OUR_COUNT = 22;
extern const Named OURS[OUR_COUNT]; // at the end

struct Box { GLint x = 0, y = 0, w = 0, h = 0; };

struct Program {
    GLint both = -1, projection = -1, view = -1; // WORLDVIEWPROJ, PROJ and WORLDVIEW
    Mat4 bothValue, projectionValue, viewValue;  // what the game set
    bool hasBoth = false, hasProjection = false;
    bool changed = false;             // the values in OpenGL are an eye's
};

struct Stats { int pictures = 0, world = 0, flat = 0, plain = 0, unsplit = 0, elsewhere = 0; };

struct State {
    pthread_t thread{};
    bool ready = false;     // there is a picture for the eyes to draw into
    bool es3 = false;
    int width = 0, height = 0;         // the screen
    int eyeWidth = 0, eyeHeight = 0;   // the picture of one eye; both are in one texture side by side
    GLuint frame = 0, color = 0, depth = 0, program = 0, buffer = 0, array = 0;
    GLint drawBound = 0, readBound = 0; // the game's framebuffers; 0 is the screen
    Box viewport, scissor;
    bool scissorOn = false;
    GLuint used = 0;
    Program* current = nullptr;
    std::unordered_map<GLuint, Program> programs;
    LensFinder lens;
    CameraFinder camera;
    Eye eyes[2];
    Mat4 eyesFor;           // the game's camera that [eyes] were made for
    bool eyesMade = false;
    int meshSize = 0;       // corners of one eye's mesh
    int configMade = -1;
    std::chrono::steady_clock::time_point last{};
    Stats stats;
    float aspect() const { return (float) height / width; }
};
State s;
bool mine() { return s.ready && pthread_equal(s.thread, pthread_self()); }

std::mutex inbox; // guards what the helper sent
Config config;
int configCount = 0;
std::vector<std::string> events;

Config used;
Pilot* pilot = nullptr;

void received(const std::string& line) {
    std::lock_guard<std::mutex> lock(inbox);
    if (line.compare(0, 2, "S ") == 0) {
        size_t equals = line.find('=');
        if (equals != std::string::npos && config.set(line.substr(2, equals - 2), line.substr(equals + 1))) configCount++;
    } else if (events.size() < 256) events.push_back(line);
}

/** Lines of the helper: T angle, C, B, A yaw pitch, A. */
void handle(const std::string& line) {
    float a = 0, b = 0;
    int n = sscanf(line.c_str() + 1, "%f %f", &a, &b);
    if (n >= 1 && !std::isfinite(a)) return;
    if (n >= 2 && !std::isfinite(b)) return;
    switch (line.empty() ? 0 : line[0]) {
        case 'T': if (n >= 1) pilot->turn(clampf(a, -PI, PI)); break;
        case 'C': pilot->recenter(); break;
        case 'B': pilot->follower.wake(); break;
        case 'A': if (n >= 2) pilot->hand(wrap(a), clampf(b, -PI / 2, PI / 2)); else pilot->noHand(); break;
        default: break;
    }
}

GLuint compile(GLenum type, const char* text) {
    GLuint shader = REAL(glCreateShader)(type);
    REAL(glShaderSource)(shader, 1, &text, nullptr);
    REAL(glCompileShader)(shader);
    GLint ok = 0;
    REAL(glGetShaderiv)(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) logLine("A shader of the lens correction did not compile");
    return shader;
}

/** Makes the texture that the game draws into, in place of the screen. */
bool makeFrame() {
    GLint texture = 0, renderbuffer = 0;
    REAL(glGetIntegerv)(GL_TEXTURE_BINDING_2D, &texture);
    REAL(glGetIntegerv)(GL_RENDERBUFFER_BINDING, &renderbuffer);
    if (!s.frame) {
        REAL(glGenFramebuffers)(1, &s.frame);
        REAL(glGenTextures)(1, &s.color);
        REAL(glGenRenderbuffers)(1, &s.depth);
    }
    s.eyeWidth = std::max(16, (int) (s.width * used.scale / 2));
    s.eyeHeight = std::max(16, (int) (s.height * used.scale));
    REAL(glBindTexture)(GL_TEXTURE_2D, s.color);
    // Pixel unpacking that the game may have left on does not matter without data, except for a buffer.
    GLint unpack = 0;
    if (s.es3) { REAL(glGetIntegerv)(GL_PIXEL_UNPACK_BUFFER_BINDING, &unpack); REAL(glBindBuffer)(GL_PIXEL_UNPACK_BUFFER, 0); }
    REAL(glTexImage2D)(GL_TEXTURE_2D, 0, GL_RGBA, s.eyeWidth * 2, s.eyeHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
    if (s.es3) REAL(glBindBuffer)(GL_PIXEL_UNPACK_BUFFER, unpack);
    REAL(glTexParameteri)(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    REAL(glTexParameteri)(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    REAL(glTexParameteri)(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    REAL(glTexParameteri)(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    REAL(glBindRenderbuffer)(GL_RENDERBUFFER, s.depth);
    auto extensions = reinterpret_cast<const char*>(REAL(glGetString)(GL_EXTENSIONS));
    bool packed = s.es3 || (extensions && strstr(extensions, "GL_OES_packed_depth_stencil"));
    REAL(glRenderbufferStorage)(GL_RENDERBUFFER, packed ? GL_DEPTH24_STENCIL8_OES : GL_DEPTH_COMPONENT16, s.eyeWidth * 2, s.eyeHeight);
    REAL(glBindFramebuffer)(GL_FRAMEBUFFER, s.frame);
    REAL(glFramebufferTexture2D)(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, s.color, 0);
    REAL(glFramebufferRenderbuffer)(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, s.depth);
    if (packed) REAL(glFramebufferRenderbuffer)(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_RENDERBUFFER, s.depth);
    GLenum status = REAL(glCheckFramebufferStatus)(GL_FRAMEBUFFER);
    REAL(glBindTexture)(GL_TEXTURE_2D, texture);
    REAL(glBindRenderbuffer)(GL_RENDERBUFFER, renderbuffer);
    if (status != GL_FRAMEBUFFER_COMPLETE) { logLine("No picture for the eyes: framebuffer status 0x%x", status); return false; }
    return true;
}

bool makeLens() {
    if (!s.program) {
        GLuint vertex = compile(GL_VERTEX_SHADER,
            "attribute vec4 a; varying vec2 v; uniform float eye;\n"
            "void main() { gl_Position = vec4(a.xy, 0.0, 1.0); v = a.zw; }");
        // Outside of what was drawn it is black. Each eye has half of the texture.
        GLuint fragment = compile(GL_FRAGMENT_SHADER,
            "precision highp float; varying vec2 v; uniform sampler2D picture; uniform float side;\n"
            "void main() { vec2 e = step(vec2(0.0), v) * step(v, vec2(1.0));\n"
            "gl_FragColor = vec4(texture2D(picture, vec2((clamp(v.x, 0.001, 0.999) + side) * 0.5, v.y)).rgb * e.x * e.y, 1.0); }");
        s.program = REAL(glCreateProgram)();
        REAL(glAttachShader)(s.program, vertex);
        REAL(glAttachShader)(s.program, fragment);
        REAL(glBindAttribLocation)(s.program, 0, "a");
        REAL(glLinkProgram)(s.program);
        REAL(glDeleteShader)(vertex);
        REAL(glDeleteShader)(fragment);
        GLint ok = 0;
        REAL(glGetProgramiv)(s.program, GL_LINK_STATUS, &ok);
        if (!ok) { logLine("The lens correction did not link"); return false; }
        REAL(glGenBuffers)(1, &s.buffer);
        if (s.es3) REAL(glGenVertexArrays)(1, &s.array);
    }
    Optics optics(used);
    std::vector<float> mesh = optics.mesh(0), right = optics.mesh(1);
    s.meshSize = (int) mesh.size() / 4;
    mesh.insert(mesh.end(), right.begin(), right.end());
    GLint bound = 0;
    REAL(glGetIntegerv)(GL_ARRAY_BUFFER_BINDING, &bound);
    REAL(glBindBuffer)(GL_ARRAY_BUFFER, s.buffer);
    REAL(glBufferData)(GL_ARRAY_BUFFER, mesh.size() * sizeof(float), mesh.data(), GL_STATIC_DRAW);
    REAL(glBindBuffer)(GL_ARRAY_BUFFER, bound);
    return true;
}

/** Binds what the game means by its framebuffers, for drawing and for reading. */
void bindFrames() {
    if (!s.es3) { REAL(glBindFramebuffer)(GL_FRAMEBUFFER, s.drawBound ? s.drawBound : s.frame); return; }
    REAL(glBindFramebuffer)(GL_DRAW_FRAMEBUFFER, s.drawBound ? s.drawBound : s.frame);
    REAL(glBindFramebuffer)(GL_READ_FRAMEBUFFER, s.readBound ? s.readBound : s.frame);
}

void applyViewport() { REAL(glViewport)(s.viewport.x, s.viewport.y, s.viewport.w, s.viewport.h); }
void applyScissor() {
    REAL(glScissor)(s.scissor.x, s.scissor.y, s.scissor.w, s.scissor.h);
    if (s.scissorOn) REAL(glEnable)(GL_SCISSOR_TEST); else REAL(glDisable)(GL_SCISSOR_TEST);
}

/** Takes over the screen of the current context, or finds that nothing is to be done. */
void start(EGLDisplay display, EGLSurface surface) {
    EGLint w = 0, h = 0;
    REAL_EGL(eglQuerySurface)(display, surface, EGL_WIDTH, &w);
    REAL_EGL(eglQuerySurface)(display, surface, EGL_HEIGHT, &h);
    int count;
    bool newConfig;
    {
        std::lock_guard<std::mutex> lock(inbox);
        count = configCount;
        newConfig = count != s.configMade;
        if (newConfig) used = config;
    }
    if (!count) return; // opened without the VR app: an ordinary game
    if (s.ready && w == s.width && h == s.height && !newConfig) return;
    if (w <= h) { // still upright, as while the game opens
        if (s.ready) { s.ready = false; REAL(glBindFramebuffer)(GL_FRAMEBUFFER, 0); }
        return;
    }
    bool first = !s.frame;
    if (first) {
        auto version = reinterpret_cast<const char*>(REAL(glGetString)(GL_VERSION));
        s.es3 = version && strstr(version, "OpenGL ES 3");
        s.thread = pthread_self();
        // What the game has set before is asked once, and followed from now on.
        REAL(glGetIntegerv)(GL_FRAMEBUFFER_BINDING, &s.drawBound);
        s.readBound = s.drawBound;
        REAL(glGetIntegerv)(GL_VIEWPORT, &s.viewport.x);
        REAL(glGetIntegerv)(GL_SCISSOR_BOX, &s.scissor.x);
        s.scissorOn = REAL(glIsEnabled)(GL_SCISSOR_TEST);
        GLint program = 0;
        REAL(glGetIntegerv)(GL_CURRENT_PROGRAM, &program);
        s.used = program;
        s.current = nullptr;
        logLine("Drawing for two eyes: %s, screen %dx%d", version ? version : "?", w, h);
    }
    s.width = w; s.height = h;
    s.configMade = count;
    if (!pilot) pilot = new Pilot(used);
    pilot->handAim = used.handAim;
    s.ready = makeFrame() && makeLens();
    s.eyesMade = false;
    if (s.ready) bindFrames(); else REAL(glBindFramebuffer)(GL_FRAMEBUFFER, s.drawBound);
}

/** Looks for the matrices of a program once it is in use. */
Program* program() {
    if (s.current || !s.used) return s.current;
    auto found = s.programs.find(s.used);
    if (found == s.programs.end()) {
        Program p;
        p.both = REAL(glGetUniformLocation)(s.used, "WORLDVIEWPROJ");
        p.projection = REAL(glGetUniformLocation)(s.used, "PROJ");
        // Values from before: the program may have been set up earlier.
        if (p.both >= 0) { REAL(glGetUniformfv)(s.used, p.both, p.bothValue.m); p.hasBoth = true; }
        if (p.projection >= 0) { REAL(glGetUniformfv)(s.used, p.projection, p.projectionValue.m); p.hasProjection = true; }
        p.view = REAL(glGetUniformLocation)(s.used, "WORLDVIEW");
        if (p.view >= 0) REAL(glGetUniformfv)(s.used, p.view, p.viewValue.m);
        found = s.programs.emplace(s.used, p).first;
    }
    return s.current = &found->second;
}

void makeEyes() {
    const Mat4& game = s.camera.rotation();
    if (s.eyesMade && std::memcmp(game.m, s.eyesFor.m, sizeof game.m) == 0) return;
    Optics optics(used);
    for (int eye = 0; eye < 2; eye++)
        s.eyes[eye] = Eye(eye, optics.view(eye), used, pilot->head(), game, pilot->panel(), s.aspect());
    s.eyesFor = game;
    s.eyesMade = true;
}

/** The game's viewport, or a rectangle on the menus, in the picture of an eye. */
void eyeViewport(int eye) {
    float x = (float) s.eyeWidth / s.width, y = (float) s.eyeHeight / s.height;
    REAL(glViewport)(eye * s.eyeWidth + (int) std::lround(s.viewport.x * x), (int) std::lround(s.viewport.y * y),
                     (int) std::lround(s.viewport.w * x), (int) std::lround(s.viewport.h * y));
}
void eyeScissor(int eye, bool onPanel) {
    float b[4] = {0, 0, 1, 1};
    if (onPanel) {
        float w = s.width / 2.f, h = s.height / 2.f;
        if (!s.eyes[eye].flatBounds(s.scissor.x / w - 1, s.scissor.y / h - 1,
                (s.scissor.x + s.scissor.w) / w - 1, (s.scissor.y + s.scissor.h) / h - 1, b)) { b[0] = b[1] = 0; b[2] = b[3] = 1; }
    }
    int left = (int) std::floor(b[0] * s.eyeWidth), bottom = (int) std::floor(b[1] * s.eyeHeight);
    int right = (int) std::ceil(b[2] * s.eyeWidth), top = (int) std::ceil(b[3] * s.eyeHeight);
    REAL(glScissor)(eye * s.eyeWidth + left, bottom, std::max(0, right - left), std::max(0, top - bottom));
    REAL(glEnable)(GL_SCISSOR_TEST);
}

void restoreMatrices(Program& p) {
    if (!p.changed) return;
    if (p.hasBoth) REAL(glUniformMatrix4fv)(p.both, 1, GL_FALSE, p.bothValue.m);
    if (p.hasProjection) REAL(glUniformMatrix4fv)(p.projection, 1, GL_FALSE, p.projectionValue.m);
    p.changed = false;
}

/** Does a draw call of the game, for each eye if it goes to the screen. */
template <typename Draw> void forEyes(Draw draw) {
    Program* p = program();
    if (s.drawBound) { // a texture of the game's own
        s.stats.elsewhere++;
        if (p) restoreMatrices(*p);
        draw();
        return;
    }
    bool both = p && p->hasBoth, projection = p && p->hasProjection;
    Kind kind = both ? kindOf(p->bothValue) : projection ? kindOf(p->projectionValue) : Kind::OTHER;
    Lens lens;
    if (kind == Kind::WORLD) {
        float aspect = s.viewport.w > 0 ? (float) s.viewport.h / s.viewport.w : s.aspect();
        // The matrix gives sx / sy, which is the picture's height by its width.
        Lens found;
        bool split = splitPerspective(projection ? p->projectionValue : p->bothValue, aspect, found);
        if (projection && split) lens = found; // exactly the game's
        else if (!s.lens.draw(split ? &found : nullptr, lens)) kind = Kind::OTHER;
        if (!split) s.stats.unsplit++;
    }
    if (kind == Kind::WORLD) {
        s.stats.world++;
        Mat4 toWorld;
        // Without WORLDVIEWPROJ, the rest is in WORLDVIEW.
        if (both || p->view >= 0) if (pureRotation(both ? withoutLens(p->bothValue, lens) : p->viewValue, toWorld)) s.camera.draw(toWorld);
    } else if (kind == Kind::FLAT) s.stats.flat++;
    else s.stats.plain++;
    makeEyes();
    for (int eye = 0; eye < 2; eye++) {
        eyeViewport(eye);
        eyeScissor(eye, s.scissorOn && kind != Kind::WORLD);
        if (kind != Kind::OTHER) {
            const Eye& e = s.eyes[eye];
            auto changed = [&](const Mat4& m) { return kind == Kind::WORLD ? e.worldMatrix(m, lens) : e.flatMatrix(m); };
            if (both) REAL(glUniformMatrix4fv)(p->both, 1, GL_FALSE, changed(p->bothValue).m);
            if (projection) REAL(glUniformMatrix4fv)(p->projection, 1, GL_FALSE, changed(p->projectionValue).m);
            p->changed = true;
        }
        draw();
    }
}

/** Shows the eyes' pictures through the lens correction, and leaves everything as the game had it. */
void present() {
    GLint program, buffer, unit, texture, array = 0, sampler = 0;
    GLfloat clear[4];
    GLboolean mask[4];
    const GLenum switches[] = {GL_BLEND, GL_CULL_FACE, GL_DEPTH_TEST, GL_STENCIL_TEST, GL_SCISSOR_TEST, GL_DITHER};
    bool on[6];
    REAL(glGetIntegerv)(GL_CURRENT_PROGRAM, &program);
    REAL(glGetIntegerv)(GL_ARRAY_BUFFER_BINDING, &buffer);
    REAL(glGetIntegerv)(GL_ACTIVE_TEXTURE, &unit);
    REAL(glActiveTexture)(GL_TEXTURE0);
    REAL(glGetIntegerv)(GL_TEXTURE_BINDING_2D, &texture);
    REAL(glGetFloatv)(GL_COLOR_CLEAR_VALUE, clear);
    REAL(glGetBooleanv)(GL_COLOR_WRITEMASK, mask);
    for (int i = 0; i < 6; i++) { on[i] = REAL(glIsEnabled)(switches[i]); REAL(glDisable)(switches[i]); }
    struct { GLint on, size, type, normal, stride, buffer; void* pointer; } a{};
    if (s.es3) {
        REAL(glGetIntegerv)(GL_VERTEX_ARRAY_BINDING, &array);
        REAL(glGetIntegerv)(GL_SAMPLER_BINDING, &sampler);
        REAL(glBindSampler)(0, 0);
        REAL(glBindVertexArray)(s.array);
    } else {
        REAL(glGetVertexAttribiv)(0, GL_VERTEX_ATTRIB_ARRAY_ENABLED, &a.on);
        REAL(glGetVertexAttribiv)(0, GL_VERTEX_ATTRIB_ARRAY_SIZE, &a.size);
        REAL(glGetVertexAttribiv)(0, GL_VERTEX_ATTRIB_ARRAY_TYPE, &a.type);
        REAL(glGetVertexAttribiv)(0, GL_VERTEX_ATTRIB_ARRAY_NORMALIZED, &a.normal);
        REAL(glGetVertexAttribiv)(0, GL_VERTEX_ATTRIB_ARRAY_STRIDE, &a.stride);
        REAL(glGetVertexAttribiv)(0, GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING, &a.buffer);
        REAL(glGetVertexAttribPointerv)(0, GL_VERTEX_ATTRIB_ARRAY_POINTER, &a.pointer);
    }

    REAL(glBindFramebuffer)(GL_FRAMEBUFFER, 0);
    REAL(glColorMask)(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    REAL(glClearColor)(0, 0, 0, 1);
    REAL(glViewport)(0, 0, s.width, s.height);
    REAL(glClear)(GL_COLOR_BUFFER_BIT);
    REAL(glUseProgram)(s.program);
    REAL(glBindTexture)(GL_TEXTURE_2D, s.color);
    REAL(glBindBuffer)(GL_ARRAY_BUFFER, s.buffer);
    REAL(glEnableVertexAttribArray)(0);
    REAL(glVertexAttribPointer)(0, 4, GL_FLOAT, GL_FALSE, 0, nullptr);
    GLint side = REAL(glGetUniformLocation)(s.program, "side");
    for (int eye = 0; eye < 2; eye++) {
        REAL(glViewport)(eye * (s.width / 2), 0, s.width / 2, s.height);
        REAL(glUniform1f)(side, (float) eye);
        REAL(glDrawArrays)(GL_TRIANGLES, eye * s.meshSize, s.meshSize);
    }

    if (s.es3) { REAL(glBindVertexArray)(array); REAL(glBindSampler)(0, sampler); }
    else {
        REAL(glBindBuffer)(GL_ARRAY_BUFFER, a.buffer);
        REAL(glVertexAttribPointer)(0, a.size, a.type, a.normal, a.stride, a.pointer);
        if (!a.on) REAL(glDisableVertexAttribArray)(0);
    }
    REAL(glBindTexture)(GL_TEXTURE_2D, texture);
    REAL(glActiveTexture)(unit);
    REAL(glBindBuffer)(GL_ARRAY_BUFFER, buffer);
    REAL(glUseProgram)(program);
    REAL(glClearColor)(clear[0], clear[1], clear[2], clear[3]);
    REAL(glColorMask)(mask[0], mask[1], mask[2], mask[3]);
    for (int i = 0; i < 6; i++) if (on[i]) REAL(glEnable)(switches[i]);
}

/** Between two pictures: takes what the helper sent and aims the game. */
void nextPicture() {
    auto now = std::chrono::steady_clock::now();
    float seconds = s.last.time_since_epoch().count() ? std::chrono::duration<float>(now - s.last).count() : 0;
    s.last = now;
    std::vector<std::string> lines;
    { std::lock_guard<std::mutex> lock(inbox); lines.swap(events); }
    for (auto& line : lines) handle(line);
    s.camera.end();
    s.lens.end();
    bool before = pilot->follower.active();
    float oldX = pilot->follower.x, oldY = pilot->follower.y;
    pilot->update(seconds, headPose(used.predict), s.camera.rotation(), s.camera.hasWorld());
    auto& f = pilot->follower;
    if (f.active() || f.x != oldX || f.y != oldY || f.active() != before) { // also a sign of life while it aims
        char line[64];
        snprintf(line, sizeof line, "L %.3f %.3f %d %.3f", f.x, f.y, f.active(), pilot->ahead());
        sendLine(line);
    }
    s.eyesMade = false;
    static float logged = 0;
    s.stats.pictures++;
    if ((logged += seconds) > 10) {
        float n = s.stats.pictures;
        logLine("%.1f pictures a second. In each: %.1f world, %.1f flat, %.1f without matrix, %.1f elsewhere, %.1f guessed. World %s, aiming %s",
                s.stats.pictures / logged, s.stats.world / n, s.stats.flat / n,
                s.stats.plain / n, s.stats.elsewhere / n, s.stats.unsplit / n,
                s.camera.hasWorld() ? "found" : "not found", f.active() ? "on" : "off");
        s.stats = {};
        logged = 0;
    }
}

} // namespace

namespace { void takePointers(); }

HOOK EGLBoolean eglSwapBuffers(EGLDisplay display, EGLSurface surface) {
    if (!FROM_GAME) return REAL_EGL(eglSwapBuffers)(display, surface);
    static bool started = false;
    if (!started) { started = true; startPlatform(received); }
    takePointers();
    if (!mine()) {
        if (s.ready) return REAL_EGL(eglSwapBuffers)(display, surface); // another thread of the game
        start(display, surface); // this picture is still a plain one
        if (s.ready) { REAL(glBindFramebuffer)(GL_FRAMEBUFFER, 0); }
        EGLBoolean done = REAL_EGL(eglSwapBuffers)(display, surface);
        if (s.ready) bindFrames();
        return done;
    }
    present();
    EGLBoolean done = REAL_EGL(eglSwapBuffers)(display, surface);
    nextPicture();
    start(display, surface); // in case the size or the settings changed
    if (s.ready) { bindFrames(); applyViewport(); applyScissor(); }
    return done;
}

/** With another context, all names of textures and programs are gone. */
HOOK EGLBoolean eglDestroyContext(EGLDisplay display, EGLContext context) {
    if (FROM_GAME && s.frame && context == REAL_EGL(eglGetCurrentContext)()) logLine("The context ends while in use");
    EGLBoolean done = REAL_EGL(eglDestroyContext)(display, context);
    if (FROM_GAME) s = State();
    return done;
}

HOOK void glBindFramebuffer(GLenum target, GLuint name) {
    if (!FROM_GAME || !mine()) return REAL(glBindFramebuffer)(target, name);
    if (target != GL_READ_FRAMEBUFFER) s.drawBound = name;
    if (target != GL_DRAW_FRAMEBUFFER) s.readBound = name;
    REAL(glBindFramebuffer)(target, name ? name : s.frame);
    if (target != GL_READ_FRAMEBUFFER) { applyViewport(); applyScissor(); }
}

HOOK void glDeleteFramebuffers(GLsizei n, const GLuint* names) {
    REAL(glDeleteFramebuffers)(n, names);
    if (!FROM_GAME || !mine() || !names) return;
    for (int i = 0; i < n; i++) if (names[i]) { // what is deleted while bound becomes the screen
        if ((GLuint) s.drawBound == names[i]) s.drawBound = 0;
        if ((GLuint) s.readBound == names[i]) s.readBound = 0;
    }
    bindFrames();
}

HOOK void glViewport(GLint x, GLint y, GLsizei w, GLsizei h) {
    if (FROM_GAME && mine()) s.viewport = {x, y, w, h};
    REAL(glViewport)(x, y, w, h);
}

HOOK void glScissor(GLint x, GLint y, GLsizei w, GLsizei h) {
    if (FROM_GAME && mine()) s.scissor = {x, y, w, h};
    REAL(glScissor)(x, y, w, h);
}

HOOK void glEnable(GLenum what) {
    if (what == GL_SCISSOR_TEST && FROM_GAME && mine()) s.scissorOn = true;
    REAL(glEnable)(what);
}

HOOK void glDisable(GLenum what) {
    if (what == GL_SCISSOR_TEST && FROM_GAME && mine()) s.scissorOn = false;
    REAL(glDisable)(what);
}

HOOK GLboolean glIsEnabled(GLenum what) {
    if (what == GL_SCISSOR_TEST && FROM_GAME && mine()) return s.scissorOn;
    return REAL(glIsEnabled)(what);
}

HOOK void glGetIntegerv(GLenum what, GLint* out) {
    if (FROM_GAME && mine() && out) switch (what) {
        case GL_VIEWPORT: std::memcpy(out, &s.viewport, sizeof(Box)); return;
        case GL_SCISSOR_BOX: std::memcpy(out, &s.scissor, sizeof(Box)); return;
        case GL_FRAMEBUFFER_BINDING: *out = s.drawBound; return;
        case GL_READ_FRAMEBUFFER_BINDING: *out = s.readBound; return;
        default: break;
    }
    REAL(glGetIntegerv)(what, out);
}

HOOK void glClear(GLbitfield mask) {
    if (!FROM_GAME || !mine() || s.drawBound) return REAL(glClear)(mask);
    bool part = s.scissorOn && (s.scissor.x > 0 || s.scissor.y > 0 || s.scissor.w < s.width || s.scissor.h < s.height);
    if (!part) { REAL(glDisable)(GL_SCISSOR_TEST); REAL(glClear)(mask); return; }
    makeEyes();
    for (int eye = 0; eye < 2; eye++) { eyeScissor(eye, true); REAL(glClear)(mask); }
}

// A tip that the screen's depth is not needed any more. The names differ for a framebuffer, and it saves little.
HOOK void glDiscardFramebufferEXT(GLenum target, GLsizei n, const GLenum* what) {
    if (FROM_GAME && mine() && !s.drawBound) return;
    static auto real = reinterpret_cast<PFNGLDISCARDFRAMEBUFFEREXTPROC>(REAL_EGL(eglGetProcAddress)("glDiscardFramebufferEXT"));
    if (real) real(target, n, what);
}
HOOK void glInvalidateFramebuffer(GLenum target, GLsizei n, const GLenum* what) {
    if (FROM_GAME && mine() && !(target == GL_READ_FRAMEBUFFER ? s.readBound : s.drawBound)) return;
    if (auto real = REAL(glInvalidateFramebuffer)) real(target, n, what);
}

HOOK void glUseProgram(GLuint name) {
    if (FROM_GAME && mine() && name != s.used) { s.used = name; s.current = nullptr; }
    REAL(glUseProgram)(name);
}

HOOK void glLinkProgram(GLuint name) {
    if (FROM_GAME && mine()) { s.programs.erase(name); s.current = nullptr; }
    REAL(glLinkProgram)(name);
}

HOOK void glDeleteProgram(GLuint name) {
    if (FROM_GAME && mine() && name != s.used) { s.programs.erase(name); s.current = nullptr; }
    REAL(glDeleteProgram)(name);
}

HOOK void glUniformMatrix4fv(GLint location, GLsizei count, GLboolean transpose, const GLfloat* value) {
    if (FROM_GAME && mine() && location >= 0 && count > 0 && value) if (Program* p = program()) {
        auto keep = [&](Mat4& to) { std::memcpy(to.m, value, sizeof to.m); if (transpose) to = transposed(to); };
        if (location == p->both) keep(p->bothValue);
        if (location == p->projection) keep(p->projectionValue);
        if (location == p->view) keep(p->viewValue);
    }
    REAL(glUniformMatrix4fv)(location, count, transpose, value);
}

HOOK void glDrawArrays(GLenum mode, GLint first, GLsizei count) {
    if (!FROM_GAME || !mine()) return REAL(glDrawArrays)(mode, first, count);
    forEyes([&] { REAL(glDrawArrays)(mode, first, count); });
}
HOOK void glDrawElements(GLenum mode, GLsizei count, GLenum type, const void* indices) {
    if (!FROM_GAME || !mine()) return REAL(glDrawElements)(mode, count, type, indices);
    forEyes([&] { REAL(glDrawElements)(mode, count, type, indices); });
}
HOOK void glDrawRangeElements(GLenum mode, GLuint start, GLuint end, GLsizei count, GLenum type, const void* indices) {
    auto real = REAL(glDrawRangeElements);
    if (!real) return;
    if (!FROM_GAME || !mine()) return real(mode, start, end, count, type, indices);
    forEyes([&] { real(mode, start, end, count, type, indices); });
}
HOOK void glDrawArraysInstanced(GLenum mode, GLint first, GLsizei count, GLsizei instances) {
    auto real = REAL(glDrawArraysInstanced);
    if (!real) return;
    if (!FROM_GAME || !mine()) return real(mode, first, count, instances);
    forEyes([&] { real(mode, first, count, instances); });
}
HOOK void glDrawElementsInstanced(GLenum mode, GLsizei count, GLenum type, const void* indices, GLsizei instances) {
    auto real = REAL(glDrawElementsInstanced);
    if (!real) return;
    if (!FROM_GAME || !mine()) return real(mode, count, type, indices, instances);
    forEyes([&] { real(mode, count, type, indices, instances); });
}

/** The game may ask for functions by name. */
HOOK __eglMustCastToProperFunctionPointerType eglGetProcAddress(const char* name) {
    auto real = REAL_EGL(eglGetProcAddress)(name);
    if (!FROM_GAME || !name || !real) return real;
    for (auto& o : OURS) if (!strcmp(name, o.name)) return reinterpret_cast<__eglMustCastToProperFunctionPointerType>(o.function);
    return real;
}

namespace {

#define NAMED(f) {#f, reinterpret_cast<void*>(&f)}
const Named OURS[OUR_COUNT] = {
    NAMED(eglSwapBuffers), NAMED(eglDestroyContext), NAMED(glBindFramebuffer), NAMED(glDeleteFramebuffers), NAMED(glViewport),
    NAMED(glScissor), NAMED(glEnable), NAMED(glDisable), NAMED(glIsEnabled), NAMED(glGetIntegerv), NAMED(glClear),
    NAMED(glDiscardFramebufferEXT), NAMED(glInvalidateFramebuffer), NAMED(glUseProgram), NAMED(glLinkProgram), NAMED(glDeleteProgram),
    NAMED(glUniformMatrix4fv), NAMED(glDrawArrays), NAMED(glDrawElements), NAMED(glDrawRangeElements), NAMED(glDrawArraysInstanced),
    NAMED(glDrawElementsInstanced),
};

/**
 * Minecraft 1.1.5 looks OpenGL's functions up with dlsym, which finds the system's, and keeps them in variables. This finds those
 * variables by what is in them, and puts ours there. Called at each picture, as the game looks them up again for a new context.
 */
void takePointers() {
    struct Real { uintptr_t system; void* ours; };
    static std::vector<Real> reals;
    static std::vector<std::pair<uintptr_t*, Real>> taken;
    static int searches = 0, wait = 0;
    for (auto& [at, real] : taken) if (*at == real.system) *at = reinterpret_cast<uintptr_t>(real.ours);
    if (!taken.empty() || searches >= 20 || wait-- > 0) return;
    searches++;
    wait = 30;
    if (reals.empty()) {
        for (auto& o : OURS) {
            bool egl = o.name[0] == 'e';
            auto add = [&](void* system) {
                auto address = reinterpret_cast<uintptr_t>(system);
                if (!address || system == o.function) return;
                for (auto& r : reals) if (r.system == address) return;
                reals.push_back({address, o.function});
            };
            add(egl ? realEgl(o.name) : realGl(o.name));
            // The system has some of them in several libraries, and the game gets the one that was loaded first.
            add(dlsym(RTLD_DEFAULT, o.name));
#ifdef __ANDROID__
            for (const char* name : {"libGLESv1_CM.so", "libGLESv3.so"})
                if (void* library = egl ? nullptr : dlopen(name, RTLD_NOW | RTLD_LOCAL)) add(dlsym(library, o.name));
#endif
            add(reinterpret_cast<void*>(REAL_EGL(eglGetProcAddress)(o.name)));
        }
        std::sort(reals.begin(), reals.end(), [](const Real& a, const Real& b) { return a.system < b.system; });
    }
    if (reals.empty()) return;
    // The game's variables: what of its library can be written, without the part that is closed after loading.
    struct Parts { uintptr_t low = 0, high = 0, closedLow = 0, closedHigh = 0; };
    std::vector<Parts> parts;
    dl_iterate_phdr([](dl_phdr_info* info, size_t, void* out) {
        if (!info->dlpi_name || !strstr(info->dlpi_name, gameLibrary())) return 0;
        Parts closed;
        for (int i = 0; i < info->dlpi_phnum; i++) if (info->dlpi_phdr[i].p_type == PT_GNU_RELRO) {
            closed.closedLow = info->dlpi_addr + info->dlpi_phdr[i].p_vaddr;
            closed.closedHigh = (closed.closedLow + info->dlpi_phdr[i].p_memsz + 4095) & ~(uintptr_t) 4095;
        }
        for (int i = 0; i < info->dlpi_phnum; i++) {
            auto& p = info->dlpi_phdr[i];
            if (p.p_type != PT_LOAD || !(p.p_flags & PF_W)) continue;
            closed.low = info->dlpi_addr + p.p_vaddr;
            closed.high = closed.low + p.p_memsz;
            static_cast<std::vector<Parts>*>(out)->push_back(closed);
        }
        return 1;
    }, &parts);
    for (auto& part : parts) for (uintptr_t a = (part.low + sizeof a - 1) & ~(sizeof a - 1); a + sizeof a <= part.high; a += sizeof a) {
        if (a >= part.closedLow && a < part.closedHigh) { a = part.closedHigh - sizeof a; continue; }
        auto at = reinterpret_cast<uintptr_t*>(a);
        if (*at < reals.front().system || *at > reals.back().system) continue;
        for (auto& r : reals) if (*at == r.system) { taken.push_back({at, r}); *at = reinterpret_cast<uintptr_t>(r.ours); break; }
    }
    if (!taken.empty()) logLine("The game keeps %d of OpenGL's functions in variables. They are ours now", (int) taken.size());
}

} // namespace
