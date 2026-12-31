#pragma once
#include <string>

/** Plays the game's one controller with Android's own events, for when there is no root. Used by one thread. */
class Injector {
public:
    void start();
    void stop();
    void line(const std::string& text);

private:
    void press(int button, bool down);
    void move();
    void release();
    // A B X Y L1 R1 Select Start and the stick clicks, for Linux and for Android.
    static constexpr int LINUX_KEYS[] = {304, 305, 307, 308, 310, 311, 314, 315, 317, 318};
    static constexpr int ANDROID_KEYS[] = {96, 97, 99, 100, 102, 103, 109, 108, 106, 107};
    bool held[10] = {};
    float axes[8] = {}; // left stick, right stick, triggers, D-pad
    int device = 0;
};
