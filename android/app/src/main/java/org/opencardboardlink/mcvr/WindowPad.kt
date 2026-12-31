package org.opencardboardlink.mcvr

import kotlin.math.abs
import kotlin.math.hypot

/**
 * A controller as Android gives it to the window in front, for when there is no root. The game's side sends its events here.
 * No Android dependencies, so it is unit tested. Not thread safe.
 *
 * @param generic whether Android knows a button C on it: only the kernel's generic driver has that, which numbers the
 *   buttons in the order of the controller and not by their meaning
 */
class WindowPad(name: String, vendor: Int, product: Int, private val generic: Boolean) {
    private val kind = JoyCon.of(vendor, product) ?: JoyCon.named(name)
    private val single = generic && (kind == JoyCon.LEFT || kind == JoyCon.RIGHT)
    /** By the kernel's number, where Android's own names are wrong. */
    private val numbers: Map<Int, Key>? = when {
        kind != null && !generic -> Pad.NINTENDO_DRIVER
        kind == JoyCon.LEFT -> Nintendo.LEFT
        kind == JoyCon.RIGHT -> Nintendo.RIGHT
        kind == JoyCon.PRO -> Nintendo.PRO
        generic && vendor == 0x054c && product in Pad.SONY -> Pad.SONY_GENERIC
        else -> null
    }
    private val sony = numbers === Pad.SONY_GENERIC
    private val held = HashSet<Key>()
    private var axes = FloatArray(AXES)
    // Whether these are triggers. Android gives them as sticks if it does not know the controller, and then they rest at -1.
    private var zTriggers = false
    private var rTriggers = false

    /** A line "K device number key down" or "J device" with the axes of input_game.cpp. Returns the new state, or null. */
    fun line(line: String): PadState? {
        val parts = line.split(" ")
        if (parts[0] == "K" && parts.size == 5) {
            val key = (if (numbers != null) numbers[parts[2].toIntOrNull()] else NAMES[parts[3].toIntOrNull()]) ?: return null
            if (!(if (parts[4] == "1") held.add(key) else held.remove(key))) return null
        } else if (parts[0] == "J" && parts.size == 2 + AXES) {
            axes = FloatArray(AXES) { parts[it + 2].toFloatOrNull()?.takeIf { v -> v.isFinite() }?.coerceIn(-1f, 1f) ?: return null }
            // No stick reaches this corner.
            if (axes[Z] < -0.9f && axes[RZ] < -0.9f) zTriggers = true
            if (axes[RX] < -0.9f && axes[RY] < -0.9f) rTriggers = true
        } else return null
        return state()
    }

    private fun state(): PadState {
        val keys = HashSet(held)
        val across = turned(axes[HAT_X])
        val along = turned(axes[HAT_Y])
        // The generic driver is meant for a Joy-Con that is held sideways, and has its stick as a D-pad.
        if (single) return if (kind == JoyCon.LEFT) PadState(keys, leftX = -along, leftY = across) else PadState(keys, rightX = along, rightY = -across)
        if (across < 0) keys += Key.LEFT else if (across > 0) keys += Key.RIGHT
        if (along < 0) keys += Key.UP else if (along > 0) keys += Key.DOWN
        fun pull(key: Key, value: Float) { if (value > 0.4f) keys += key }
        pull(Key.L2, maxOf(axes[L], axes[BRAKE]))
        pull(Key.R2, maxOf(axes[R], axes[GAS]))
        if (kind == null && !sony) {
            if (zTriggers) { pull(Key.L2, (axes[Z] + 1) / 2); pull(Key.R2, (axes[RZ] + 1) / 2) }
            if (rTriggers) { pull(Key.L2, (axes[RX] + 1) / 2); pull(Key.R2, (axes[RY] + 1) / 2) }
        }
        // Drivers put the right stick on either pair. The other one is 0 or has the triggers.
        val z = if (zTriggers || kind != null) 0f to 0f else axes[Z] to axes[RZ]
        val r = if (rTriggers || sony) 0f to 0f else axes[RX] to axes[RY]
        val right = if (hypot(z.first, z.second) >= hypot(r.first, r.second)) z else r
        return PadState(keys, dead(axes[X]), dead(axes[Y]), dead(right.first), dead(right.second))
    }

    private fun turned(value: Float) = if (value > 0.5f) 1f else if (value < -0.5f) -1f else 0f
    private fun dead(value: Float) = if (abs(value) < 0.1f) 0f else value

    private companion object {
        const val X = 0; const val Y = 1; const val Z = 2; const val RZ = 3; const val RX = 4; const val RY = 5
        const val HAT_X = 6; const val HAT_Y = 7; const val L = 8; const val R = 9; const val GAS = 10; const val BRAKE = 11
        const val AXES = 12
        /** Android's key codes. */
        val NAMES = mapOf(96 to Key.A, 97 to Key.B, 99 to Key.X, 100 to Key.Y, 102 to Key.L1, 103 to Key.R1, 104 to Key.L2, 105 to Key.R2,
            106 to Key.L3, 107 to Key.R3, 108 to Key.START, 109 to Key.SELECT, 4 to Key.SELECT, 110 to Key.HOME,
            19 to Key.UP, 20 to Key.DOWN, 21 to Key.LEFT, 22 to Key.RIGHT)
    }
}
