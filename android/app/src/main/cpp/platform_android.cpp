// Head tracking and the connection to the helper, inside the game's process.
#include <android/log.h>
#include <android/looper.h>
#include <android/sensor.h>
#include <arpa/inet.h>
#include <atomic>
#include <cstdarg>
#include <ctime>
#include <mutex>
#include <netinet/tcp.h>
#include <poll.h>
#include <sys/socket.h>
#include <thread>
#include <unistd.h>
#include "input_game.h"
#include "platform.h"

namespace {

constexpr int PORT = 38918; // as in Protocol.kt
constexpr int GAME_ROTATION_VECTOR = 15, ROTATION_VECTOR = 11; // of android.hardware.Sensor

std::mutex lock; // guards the samples
struct Sample { Quat q; int64_t time = 0; } now, before; // two, about 20 ms apart
bool flipped = false; // the phone's top is to the right

std::atomic<int> connection{-1};

void track(const ASensorEvent& e) {
    float x = e.data[0], y = e.data[1], z = e.data[2];
    float w = std::sqrt(std::fmax(0.f, 1 - x * x - y * y - z * z));
    std::lock_guard<std::mutex> guard(lock);
    Quat q = Quat{w, x, y, z}.normalized();
    if (e.timestamp - before.time > 40000000 || e.timestamp < before.time) before = now;
    else if (e.timestamp - now.time > 15000000) before = now;
    now = {q, e.timestamp};
    // The world's up along the phone's x axis says which long side is down.
    float up = 2 * (x * z - w * y);
    if (std::fabs(up) > 0.7f) flipped = up < 0;
}

void sense() {
    ALooper* looper = ALooper_prepare(ALOOPER_PREPARE_ALLOW_NON_CALLBACKS);
    ASensorManager* manager = ASensorManager_getInstance();
    // The first one does not use the compass, which jumps near the magnets of some viewers.
    const ASensor* sensor = ASensorManager_getDefaultSensor(manager, GAME_ROTATION_VECTOR);
    if (!sensor) sensor = ASensorManager_getDefaultSensor(manager, ROTATION_VECTOR);
    if (!sensor) { logLine("This phone has no rotation sensor, so the view cannot follow the head"); return; }
    ASensorEventQueue* queue = ASensorManager_createEventQueue(manager, looper, 1, nullptr, nullptr);
    ASensorEventQueue_enableSensor(queue, sensor);
    ASensorEventQueue_setEventRate(queue, sensor, std::max(5000, ASensor_getMinDelay(sensor)));
    logLine("Head tracking with %s", ASensor_getName(sensor));
    while (true) {
        ALooper_pollOnce(-1, nullptr, nullptr, nullptr);
        ASensorEvent e;
        while (ASensorEventQueue_getEvents(queue, &e, 1) > 0) track(e);
    }
}

void talk(const std::function<void(const std::string&)>& received) {
    while (true) {
        int fd = socket(AF_INET, SOCK_STREAM | SOCK_CLOEXEC, 0);
        sockaddr_in to{};
        to.sin_family = AF_INET;
        to.sin_port = htons(PORT);
        to.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        if (fd >= 0 && connect(fd, (sockaddr*) &to, sizeof to) == 0) {
            int one = 1;
            setsockopt(fd, IPPROTO_TCP, TCP_NODELAY, &one, sizeof one);
            send(fd, "G\n", 2, MSG_NOSIGNAL);
            connection = fd;
            logLine("Connected to the helper");
            Injector injector;
            std::string text;
            char bytes[1024];
            ssize_t n;
            while ((n = recv(fd, bytes, sizeof bytes, 0)) > 0) {
                text.append(bytes, n);
                size_t end;
                while ((end = text.find('\n')) != std::string::npos) {
                    std::string line = text.substr(0, end);
                    text.erase(0, end + 1);
                    if (line == "I") injector.start();
                    else if (line[0] == 'E' || line[0] == 'D') injector.line(line);
                    else received(line);
                }
                if (text.size() > 4096) break;
            }
            connection = -1;
            injector.stop();
            received("A"); // no controller points any more
            logLine("The helper is gone");
        }
        if (fd >= 0) close(fd);
        sleep(1);
    }
}

} // namespace

void logLine(const char* format, ...) {
    va_list list;
    va_start(list, format);
    __android_log_vprint(ANDROID_LOG_INFO, "MinecraftVR", format, list);
    va_end(list);
}

Mat4 headPose(float ahead) {
    Quat q;
    bool flip;
    {
        std::lock_guard<std::mutex> guard(lock);
        if (!now.time) return {};
        q = now.q;
        flip = flipped;
        timespec t{};
        clock_gettime(CLOCK_MONOTONIC, &t);
        // Some phones stamp sensors with a clock that also counts sleep, so only a believable age is used.
        double age = t.tv_sec + t.tv_nsec / 1e9 - now.time / 1e9;
        if (age > 0 && age < 0.05) ahead += (float) age;
        double between = (now.time - before.time) / 1e9;
        if (before.time && between > 0.004 && between < 0.1)
            q = q * scaled(before.q.inverse() * now.q, clampf(ahead, 0, 0.08f) / (float) between);
    }
    Mat4 world; // from Android's x east, y north, z up
    world.at(1, 1) = 0; world.at(1, 2) = 1;
    world.at(2, 1) = -1; world.at(2, 2) = 0;
    Mat4 screen; // the view's right and up, held sideways, in the phone's axes
    float side = flip ? -1.f : 1.f;
    screen.at(0, 0) = 0; screen.at(1, 0) = -side;
    screen.at(0, 1) = side; screen.at(1, 1) = 0;
    return world * matrixOf(q) * screen;
}

void startPlatform(std::function<void(const std::string&)> received) {
    std::thread(sense).detach();
    std::thread(talk, std::move(received)).detach();
}

void sendLine(const std::string& line) {
    int fd = connection;
    if (fd >= 0) send(fd, (line + "\n").c_str(), line.size() + 1, MSG_DONTWAIT | MSG_NOSIGNAL);
}
