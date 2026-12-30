// In place of the phone's sensors and helper: the environment says where the head is.
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include "platform.h"

void logLine(const char* format, ...) {
    va_list list;
    va_start(list, format);
    vprintf(format, list);
    puts("");
    va_end(list);
}
Mat4 headPose(float) {
    const char* yaw = getenv("TEST_HEAD_YAW");
    return orientation(yaw ? strtof(yaw, nullptr) : 0, 0);
}
void startPlatform(std::function<void(const std::string&)> received) { received("S scale=1"); received("S k1=0"); received("S k2=0"); }
void sendLine(const std::string&) {}
