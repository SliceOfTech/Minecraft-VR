// Controllers without root, inside the game's process. The game's calls for input events come here first: those of real controllers are
// kept from it and sent to the app, which answers with what the game's one controller does. That is put into the game's own window as
// ordinary Android events. Android lets a process do so for its own windows without any permission.
#include <android/input.h>
#include <dlfcn.h>
#include <jni.h>
#include <atomic>
#include <cstdlib>
#include <string>
#include "input_game.h"
#include "platform.h"

namespace {

constexpr int MARK = 0x4d56; // says that an event is ours: an edge flag of a motion or the scan code of a key
constexpr int GAMEPAD = 0x401, JOYSTICK = 0x1000010; // of android.view.InputDevice
std::atomic<bool> on{false};

// Android's axes that controllers use, in the order in which they are sent.
constexpr int AXES[] = {0, 1, 11, 14, 12, 13, 15, 16, 17, 18, 22, 23}; // X Y Z RZ RX RY HAT_X HAT_Y LTRIGGER RTRIGGER GAS BRAKE

template <typename F> F android(const char* name) {
    static void* library = dlopen("libandroid.so", RTLD_NOW | RTLD_LOCAL);
    return library ? reinterpret_cast<F>(dlsym(library, name)) : nullptr;
}

/** Sends the event to the app if it is from a real controller. */
bool take(const AInputEvent* event) {
    int source = AInputEvent_getSource(event), device = AInputEvent_getDeviceId(event);
    char line[256];
    if (AInputEvent_getType(event) == AINPUT_EVENT_TYPE_KEY) {
        if (AKeyEvent_getScanCode(event) == MARK || (source & GAMEPAD) != GAMEPAD) return false;
        if (AKeyEvent_getRepeatCount(event) > 0) return true;
        snprintf(line, sizeof line, "K %d %d %d %d", device, AKeyEvent_getScanCode(event), AKeyEvent_getKeyCode(event),
                 AKeyEvent_getAction(event) == AKEY_EVENT_ACTION_DOWN);
    } else {
        if ((source & JOYSTICK) != JOYSTICK || AMotionEvent_getEdgeFlags(event) == MARK) return false;
        int n = snprintf(line, sizeof line, "J %d", device);
        for (int axis : AXES) if (n < (int) sizeof line - 16) n += snprintf(line + n, sizeof line - n, " %.3f", AMotionEvent_getAxisValue(event, axis, 0));
    }
    sendLine(line);
    return true;
}

/** Android's Java side, for the thread that puts events in. */
struct Java {
    JNIEnv* env = nullptr;
    jobject manager = nullptr;
    jclass motion = nullptr, key = nullptr, clock = nullptr;
    jmethodID inject = nullptr, obtain = nullptr, makeKey = nullptr, uptime = nullptr, setAxis = nullptr;
    jobjectArray properties = nullptr, coords = nullptr;
    jobject point = nullptr;

    bool failed(const char* what) {
        if (!env->ExceptionCheck()) return false;
        env->ExceptionClear();
        logLine("Controllers without root: %s failed", what);
        return true;
    }
    jobject keep(jobject local) { jobject global = local ? env->NewGlobalRef(local) : nullptr; if (local) env->DeleteLocalRef(local); return global; }

    bool open() {
        using Get = jint (*)(JavaVM**, jsize, jsize*);
        void* art = dlopen("libart.so", RTLD_NOW);
        auto get = art ? reinterpret_cast<Get>(dlsym(art, "JNI_GetCreatedJavaVMs")) : nullptr;
        JavaVM* vm = nullptr;
        jsize count = 0;
        if (!get || get(&vm, 1, &count) != JNI_OK || !count || vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
            logLine("Controllers without root: Android's Java is out of reach");
            env = nullptr;
            return false;
        }
        jclass managers = env->FindClass("android/hardware/input/InputManager");
        jmethodID instance = env->GetStaticMethodID(managers, "getInstance", "()Landroid/hardware/input/InputManager;");
        if (failed("InputManager")) return false;
        manager = keep(env->CallStaticObjectMethod(managers, instance));
        inject = env->GetMethodID(managers, "injectInputEvent", "(Landroid/view/InputEvent;I)Z");
        if (failed("injectInputEvent")) return false;
        motion = (jclass) keep(env->FindClass("android/view/MotionEvent"));
        key = (jclass) keep(env->FindClass("android/view/KeyEvent"));
        clock = (jclass) keep(env->FindClass("android/os/SystemClock"));
        uptime = env->GetStaticMethodID(clock, "uptimeMillis", "()J");
        obtain = env->GetStaticMethodID(motion, "obtain", "(JJII[Landroid/view/MotionEvent$PointerProperties;"
            "[Landroid/view/MotionEvent$PointerCoords;IIFFIIII)Landroid/view/MotionEvent;");
        makeKey = env->GetMethodID(key, "<init>", "(JJIIIIIIII)V");
        if (failed("the events' classes")) return false;
        jclass property = env->FindClass("android/view/MotionEvent$PointerProperties"), coord = env->FindClass("android/view/MotionEvent$PointerCoords");
        jobject one = env->NewObject(property, env->GetMethodID(property, "<init>", "()V"));
        point = keep(env->NewObject(coord, env->GetMethodID(coord, "<init>", "()V")));
        setAxis = env->GetMethodID(coord, "setAxisValue", "(IF)V");
        properties = (jobjectArray) keep(env->NewObjectArray(1, property, one));
        coords = (jobjectArray) keep(env->NewObjectArray(1, coord, point));
        env->DeleteLocalRef(one);
        env->DeleteLocalRef(property);
        env->DeleteLocalRef(coord);
        env->DeleteLocalRef(managers);
        return !failed("making events");
    }

    void put(jobject event) {
        if (!failed("making an event") && event) {
            env->CallBooleanMethod(manager, inject, event, 0); // without waiting
            // Refused while another app's window is in front. Nothing is lost then.
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
        if (event) env->DeleteLocalRef(event);
    }
};

} // namespace

void Injector::start() { on = true; }

void Injector::stop() {
    if (!on) return;
    release();
    on = false;
}

void Injector::release() {
    for (int i = 0; i < 10; i++) if (held[i]) press(i, false);
    bool moved = false;
    for (float& a : axes) { moved |= a != 0; a = 0; }
    if (moved) move();
}

/** The app's line "E type code value ...", with the events of an Xbox 360 controller as Linux gives them, after "D device". */
void Injector::line(const std::string& text) {
    if (!on) return;
    if (text[0] == 'D') { release(); device = atoi(text.c_str() + 1); return; }
    const char* at = text.c_str() + 1;
    bool moved = false;
    while (true) {
        long v[3];
        for (long& value : v) {
            char* end = nullptr;
            value = strtol(at, &end, 10);
            if (end == at) { if (moved) move(); return; }
            at = end;
        }
        if (v[0] == 1) { for (int i = 0; i < 10; i++) if (v[1] == LINUX_KEYS[i]) press(i, v[2] != 0); }
        else if (v[0] == 3) {
            float value = (float) v[2];
            int slot = -1;
            switch (v[1]) {
                case 0: slot = 0; value /= 32767; break;
                case 1: slot = 1; value /= 32767; break;
                case 3: slot = 2; value /= 32767; break;
                case 4: slot = 3; value /= 32767; break;
                case 2: slot = 4; value /= 255; break;
                case 5: slot = 5; value /= 255; break;
                case 16: slot = 6; break;
                case 17: slot = 7; break;
                default: break;
            }
            if (slot >= 0) { axes[slot] = clampf(value, -1, 1); moved = true; }
        }
    }
}

static Java* java() {
    static Java it; // used by one thread only
    static bool good = it.open();
    return good ? &it : nullptr;
}

void Injector::press(int button, bool down) {
    held[button] = down;
    Java* j = java();
    if (!j) return;
    jlong now = j->env->CallStaticLongMethod(j->clock, j->uptime);
    j->put(j->env->NewObject(j->key, j->makeKey, now, now, down ? 0 : 1, ANDROID_KEYS[button], 0, 0, device, MARK, 0, GAMEPAD | JOYSTICK));
}

void Injector::move() {
    Java* j = java();
    if (!j) return;
    // As Android's layout for this controller names them.
    constexpr int NAMES[] = {0, 1, 11, 14, 17, 18, 15, 16}; // X Y Z RZ LTRIGGER RTRIGGER HAT_X HAT_Y
    for (int i = 0; i < 8; i++) j->env->CallVoidMethod(j->point, j->setAxis, NAMES[i], axes[i]);
    jlong now = j->env->CallStaticLongMethod(j->clock, j->uptime);
    j->put(j->env->CallStaticObjectMethod(j->motion, j->obtain, now, now, 2 /* move */, 1, j->properties, j->coords, 0, 0, 1.f, 1.f,
                                          device, MARK, JOYSTICK, 0));
}

extern "C" __attribute__((visibility("default"))) int32_t AInputQueue_getEvent(AInputQueue* queue, AInputEvent** event) {
    static auto real = android<int32_t (*)(AInputQueue*, AInputEvent**)>("AInputQueue_getEvent");
    static auto finish = android<void (*)(AInputQueue*, AInputEvent*, int)>("AInputQueue_finishEvent");
    while (true) {
        int32_t result = real(queue, event);
        if (result < 0 || !on || !take(*event)) return result;
        finish(queue, *event, 1);
    }
}
