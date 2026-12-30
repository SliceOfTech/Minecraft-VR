// What differs between the phone and the test on a PC.
#pragma once
#include <functional>
#include <string>
#include "math3d.h"

void logLine(const char* format, ...) __attribute__((format(printf, 1, 2)));

/** The head in the room, [ahead] seconds from now: from the view to a world with y up. */
Mat4 headPose(float ahead);

/** Starts the sensors and the connection to the helper. [received] gets each line of it, on another thread. */
void startPlatform(std::function<void(const std::string&)> received);

/** Sends a line to the helper, or drops it when there is none. Does not wait. */
void sendLine(const std::string& line);
