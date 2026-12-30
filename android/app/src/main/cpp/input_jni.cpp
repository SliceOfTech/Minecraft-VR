// For the helper, which runs as root: takes controllers from Android, and makes one of its own for the game.
#include <cerrno>
#include <cstring>
#include <initializer_list>
#include <fcntl.h>
#include <jni.h>
#include <linux/input.h>
#include <linux/uinput.h>
#include <sys/ioctl.h>
#include <unistd.h>

namespace {
// The layout of an Xbox 360 controller with Linux's xpad driver, which Android and Minecraft know.
const int BUTTONS[] = {BTN_A, BTN_B, BTN_X, BTN_Y, BTN_TL, BTN_TR, BTN_SELECT, BTN_START, BTN_THUMBL, BTN_THUMBR};
}

extern "C" JNIEXPORT jint JNICALL Java_org_opencardboardlink_mcvr_Native_createPad(JNIEnv* env, jobject, jstring name) {
    int fd = open("/dev/uinput", O_WRONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) return -errno;
    uinput_user_dev device{};
    const char* text = env->GetStringUTFChars(name, nullptr);
    strncpy(device.name, text, UINPUT_MAX_NAME_SIZE - 1);
    env->ReleaseStringUTFChars(name, text);
    device.id.bustype = BUS_USB;
    device.id.vendor = 0x045e;
    device.id.product = 0x028e;
    device.id.version = 0x0114;
    bool ok = ioctl(fd, UI_SET_EVBIT, EV_KEY) >= 0 && ioctl(fd, UI_SET_EVBIT, EV_ABS) >= 0;
    for (int code : BUTTONS) ok = ok && ioctl(fd, UI_SET_KEYBIT, code) >= 0;
    auto axis = [&](int code, int low, int high) {
        ok = ok && ioctl(fd, UI_SET_ABSBIT, code) >= 0;
        device.absmin[code] = low;
        device.absmax[code] = high;
    };
    for (int code : {ABS_X, ABS_Y, ABS_RX, ABS_RY}) axis(code, -32768, 32767);
    for (int code : {ABS_Z, ABS_RZ}) axis(code, 0, 255);
    for (int code : {ABS_HAT0X, ABS_HAT0Y}) axis(code, -1, 1);
    ok = ok && write(fd, &device, sizeof device) == sizeof device && ioctl(fd, UI_DEV_CREATE) >= 0;
    if (ok) return fd;
    int error = errno ? errno : EIO;
    close(fd);
    return -error;
}

/** [events] are type, code and value of each. A report follows them. */
extern "C" JNIEXPORT jboolean JNICALL Java_org_opencardboardlink_mcvr_Native_emit(JNIEnv* env, jobject, jint fd, jintArray events) {
    int size = env->GetArrayLength(events);
    jint* data = env->GetIntArrayElements(events, nullptr);
    bool ok = true;
    auto send = [&](int type, int code, int value) {
        input_event e{};
        e.type = (__u16) type; e.code = (__u16) code; e.value = value;
        ok = write(fd, &e, sizeof e) == sizeof e && ok;
    };
    for (int i = 0; i + 2 < size; i += 3) send(data[i], data[i + 1], data[i + 2]);
    send(EV_SYN, SYN_REPORT, 0);
    env->ReleaseIntArrayElements(events, data, JNI_ABORT);
    return ok;
}

/** Keeps the events of a controller from everyone else. */
extern "C" JNIEXPORT jboolean JNICALL Java_org_opencardboardlink_mcvr_Native_grab(JNIEnv*, jobject, jint fd) {
    return ioctl(fd, EVIOCGRAB, 1) == 0;
}
