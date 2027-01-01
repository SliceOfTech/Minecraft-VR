// Finds out which way the game looks, and makes it look where the user aims. No Android and no OpenGL, so it is unit tested.
#pragma once
#include <vector>
#include "config.h"
#include "math3d.h"
#include "stereo.h"

/**
 * Finds the rotation of the game's camera among the rotations of its draw calls. Most of the world is not turned itself, so
 * the most common rotation is the camera's. The draw call that has it first is remembered: in the next picture that
 * one tells the rotation before most of the world is drawn.
 */
class CameraFinder {
public:
    /** A draw call that turns and moves, but does not scale. Returns the camera to draw it with. */
    const Mat4& draw(const Mat4& toWorld) {
        if (count == anchor && (!known || angleBetween(toWorld, camera) < LARGEST_STEP)) camera = toWorld;
        count++;
        for (auto& g : groups) if (angleBetween(g.toWorld, toWorld) < SAME) { g.count++; return camera; }
        if (groups.size() < 48) groups.push_back({toWorld, 1, count - 1});
        return camera;
    }

    /** The picture is complete. */
    void end() {
        const Group* best = nullptr;
        for (auto& g : groups) if (!best || g.count > best->count) best = &g;
        world = best && best->count >= LEAST;
        if (world) { anchor = best->first; camera = best->toWorld; known = true; }
        else { anchor = -1; known = false; }
        groups.clear();
        count = 0;
    }

    /** Whether the last picture showed a world, and not just a menu. */
    bool hasWorld() const { return world; }
    const Mat4& rotation() const { return camera; }

private:
    struct Group { Mat4 toWorld; int count, first; };
    static constexpr float SAME = 0.0015f, LARGEST_STEP = 0.6f;
    static constexpr int LEAST = 6; // parts of the world in sight
    std::vector<Group> groups;
    Mat4 camera;
    int count = 0, anchor = -1;
    bool world = false, known = false;
};

/**
 * Remembers how wide the game sees. From one matrix alone a flat thing that was made smaller, such as a dropped item, looks like
 * a thing seen through a longer lens. So the lens is the one that most draw calls of the last picture had.
 */
class LensFinder {
public:
    /** [found] is what one matrix looks like, or null. Returns false if nothing is known. Depth is always the matrix's own. */
    bool draw(const Lens* found, Lens& use) {
        if (found) {
            Group* same = nullptr;
            for (auto& g : groups) if (close(g.lens, *found, 0.01f)) { same = &g; break; }
            if (same) same->count++; else if (groups.size() < 32) groups.push_back({*found, 1});
        }
        if (!known && !found) return false;
        // A small change is real: the game widens the view a little while the player runs.
        if (found && (!known || close(lens, *found, 0.08f))) use = *found;
        else { use = lens; if (found) { use.a = found->a; use.b = found->b; } }
        return true;
    }

    void end() {
        const Group* best = nullptr;
        for (auto& g : groups) if (!best || g.count > best->count) best = &g;
        if (best) { lens = best->lens; known = true; }
        groups.clear();
    }

private:
    struct Group { Lens lens; int count; };
    static bool close(const Lens& a, const Lens& b, float by) { return std::fabs(a.x / b.x - 1) < by && std::fabs(a.y / b.y - 1) < by; }
    std::vector<Group> groups;
    Lens lens;
    bool known = false;
};

/**
 * Turns the game with a virtual stick until it looks where the user aims. The picture is always corrected to the head, so a
 * delay here only shows in the crosshair. How fast the game turns depends on its settings, so that is learned.
 */
class Follower {
public:
    explicit Follower(float speed = 3) : speed(speed) {}
    float x = 0, y = 0; // the stick, right and up are positive

    /** Whether the game turns when told to. It does not while a menu is open. */
    bool active() const { return on; }

    /** A button was pressed, so a menu may have closed. */
    void wake() { if (!on) waking = WAKE; }

    /** [settled] is false when the game shows no world. */
    void update(float seconds, float gameYaw, float gamePitch, float aimYaw, float aimPitch, bool settled) {
        x = y = 0;
        if (seconds <= 0) return;
        float movedYaw = wrap(gameYaw - lastYaw), movedPitch = gamePitch - lastPitch;
        lastYaw = gameYaw; lastPitch = gamePitch;
        if (!settled || seconds > 0.5f) { on = false; still = 0; previous = 0; return; }
        if (!on) {
            if (waking <= 0) return;
            waking -= seconds;
            if (waking > 0) return;
            on = true;
            still = 0;
            previous = 0;
        }
        float dx = wrap(aimYaw - gameYaw), dy = clampf(aimPitch, -LIMIT, LIMIT) - gamePitch;
        float error = std::hypot(dx, dy), rate = std::hypot(movedYaw, movedPitch) / seconds;
        learn(seconds, error, rate);
        if (still > PATIENCE) { on = false; still = 0; return; } // a menu is open
        if (error < CLOSE) { previous = 0; return; }
        float wanted = clampf(GAIN * error / speed, 0, 1);
        float out = dead + (1 - dead) * wanted;
        x = out * dx / error;
        y = out * dy / error;
        previous = out;
        if (previousError > 0 && error < 0.1f && dx * lastX + dy * lastY < 0) dead = std::fmax(0.f, dead - 0.01f); // it went too far
        lastX = dx; lastY = dy;
        previousError = error;
    }

private:
    void learn(float seconds, float error, float rate) {
        if (previous <= 0) { held = 0; still = 0; return; }
        held += seconds;
        if (held < DELAY) return; // the game has not seen it yet
        if (rate < 0.02f) {
            dead = std::fmin(0.45f, dead + 0.25f * seconds); // the stick must go further before the game notices it
            if (error > CLOSE * 2) still += seconds;
        } else still = 0;
        if (previous > 0.95f && rate > 0.1f) speed += (clampf(rate, 0.3f, 20) - speed) * std::fmin(1.f, 3 * seconds);
    }

    static constexpr float LIMIT = 1.5f, CLOSE = 0.006f, GAIN = 5, DELAY = 0.12f, PATIENCE = 0.7f, WAKE = 0.25f;
    float speed, dead = 0.15f;
    float lastYaw = 0, lastPitch = 0, lastX = 0, lastY = 0, previous = 0, previousError = 0, held = 0, still = 0, waking = 0;
    bool on = false;
};

/** Joins the head, the controller and the game into the rotations that a picture is drawn with. */
class Pilot {
public:
    explicit Pilot(const Config& c) : follower(c.turnSpeed), handAim(c.handAim) {}
    Follower follower;
    bool handAim;

    Mat4 head() const { return headNow; }   // from the user's view to the game's world
    Mat4 panel() const { return orientation(panelYaw, panelPitch); }

    /** How far to the right of the game's camera the user looks. The game walks where its camera looks, the user wants to walk ahead. */
    float ahead() const { return aheadNow; }

    /** Turns the user in the game. */
    void turn(float angle) { offset = wrap(offset + angle); }
    /** The controller points where the user looks. */
    void recenter() { recenterHand = true; }
    void hand(float yaw, float pitch) { if (!hasHand) recenterHand = true; hasHand = true; handYaw = yaw; handPitch = pitch; }
    void noHand() { hasHand = false; }

    /** Call between two pictures. [headPose] is the head in the room, [game] the camera of the last picture. */
    void update(float seconds, const Mat4& headPose, const Mat4& game, bool world) {
        float headYaw, headPitch, gameYaw, gamePitch;
        directionOf(headPose, headYaw, headPitch);
        directionOf(game, gameYaw, gamePitch);
        // A world has opened, or the game turned the player itself: what the user sees first is what is before the player.
        if (world && (away > 0.3f || std::fabs(wrap(gameYaw - lastGame)) > 0.8f)) offset = wrap(gameYaw - headYaw);
        if (world) lastGame = gameYaw;
        away = world ? 0 : away + seconds;
        headNow = rotationY(-offset) * headPose;
        if (recenterHand) { handOffset = wrap(headYaw - handYaw); recenterHand = false; }
        aheadNow = wrap(offset + headYaw - gameYaw);
        bool byHand = handAim && hasHand;
        float aimYaw = wrap(offset + (byHand ? handYaw + handOffset : headYaw)), aimPitch = byHand ? handPitch : headPitch;
        follower.update(seconds, gameYaw, gamePitch, aimYaw, aimPitch, world);
        if (follower.active()) { panelYaw = gameYaw; panelPitch = gamePitch; } // the crosshair is where the game aims
        else { // a menu: it stays, unless the user turns away from it
            float side = wrap(headYaw + offset - panelYaw);
            if (std::fabs(side) > REACH) panelYaw = wrap(panelYaw + side - std::copysign(REACH, side));
            panelPitch += (clampf(panelPitch, headPitch - REACH, headPitch + REACH) * 0.7f - panelPitch) * std::fmin(1.f, 3 * seconds);
        }
    }

private:
    static constexpr float REACH = 0.6f;
    Mat4 headNow;
    float aheadNow = 0, offset = 0, lastGame = 0, away = 1, handYaw = 0, handPitch = 0, handOffset = 0, panelYaw = 0, panelPitch = 0;
    bool hasHand = false, recenterHand = false;
};
