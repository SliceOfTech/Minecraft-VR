// What the app tells the game's process. See docs/HOW_IT_WORKS.md.
#pragma once
#include <cmath>
#include <cstdlib>
#include <string>

struct Config {
    // The screen, held sideways, and the viewer, in meters.
    float screenWidth = 0.1254f, screenHeight = 0.0706f; // Galaxy Note 4
    float screenToLens = 0.042f, betweenLenses = 0.060f, lensHeight = 0.032f; // lens center above the lit screen's lower edge
    float fov = 40; // degrees from the middle to each side
    float k1 = 0.441f, k2 = 0.156f;
    float eyes = 0.063f;       // between the user's eyes, in blocks (a block is a meter)
    float scale = 0.6f;        // resolution of what the game draws, as a part of the screen's
    float panelDistance = 2;   // the game's menus and hotbar, in meters
    float panelWidth = 2.2f;
    float predict = 0.035f;    // seconds
    float turnSpeed = 3;       // rad/s that the game turns with a full stick, to begin with
    bool handAim = true;       // aim with the Joy-Con when there is one, or else with the head

    /** Takes one setting. False if it is unknown or makes no sense, and then nothing changes. */
    bool set(const std::string& name, const std::string& text) {
        char* end = nullptr;
        float v = std::strtof(text.c_str(), &end);
        if (end == text.c_str() || *end || !std::isfinite(v)) return false;
        struct Entry { const char* name; float Config::*field; float low, high; };
        static const Entry entries[] = {
            {"screenWidth", &Config::screenWidth, 0.07f, 0.22f}, {"screenHeight", &Config::screenHeight, 0.04f, 0.14f},
            {"screenToLens", &Config::screenToLens, 0.025f, 0.15f}, {"betweenLenses", &Config::betweenLenses, 0.05f, 0.08f},
            {"lensHeight", &Config::lensHeight, 0.002f, 0.14f}, {"fov", &Config::fov, 20, 75},
            {"k1", &Config::k1, 0, 10}, {"k2", &Config::k2, 0, 10}, {"eyes", &Config::eyes, 0, 0.1f},
            {"scale", &Config::scale, 0.25f, 1}, {"panelDistance", &Config::panelDistance, 0.5f, 10},
            {"panelWidth", &Config::panelWidth, 0.3f, 20}, {"predict", &Config::predict, 0, 0.1f},
            {"turnSpeed", &Config::turnSpeed, 0.3f, 20},
        };
        for (auto& e : entries) if (name == e.name) {
            if (v < e.low || v > e.high) return false;
            this->*e.field = v;
            return true;
        }
        if (name == "handAim") { handAim = v != 0; return true; }
        return false;
    }
};
