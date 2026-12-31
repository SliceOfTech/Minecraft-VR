package org.opencardboardlink.mcvr

import kotlin.math.abs

/* Reads controllers of all kinds into one form. No Android dependencies, so it is unit tested. */

/** Buttons, named as on an Xbox controller. HOME leaves the game and RECENTER is Capture on a Joy-Con. */
enum class Key { A, B, X, Y, L1, R1, L2, R2, SELECT, START, L3, R3, UP, DOWN, LEFT, RIGHT, HOME, RECENTER }

/** What a controller's hands do now. Sticks go from -1 to 1, right and down are positive. */
data class PadState(val keys: Set<Key> = emptySet(), val leftX: Float = 0f, val leftY: Float = 0f,
                    val rightX: Float = 0f, val rightY: Float = 0f)

/** The buttons of Joy-Cons and Pro Controllers. */
object Nintendo {
    // Bits as in the line of [JoyConButtons]. A Joy-Con's SL and SR stay unused: the two are held upright, as a pair.
    private val BITS = mapOf(0x08 to Key.A, 0x04 to Key.B, 0x02 to Key.X, 0x01 to Key.Y, 0x40 to Key.R1, 0x80 to Key.R2,
        0x0100 to Key.SELECT, 0x0200 to Key.START, 0x0400 to Key.R3, 0x0800 to Key.L3, 0x1000 to Key.HOME, 0x2000 to Key.RECENTER,
        0x010000 to Key.DOWN, 0x020000 to Key.UP, 0x040000 to Key.RIGHT, 0x080000 to Key.LEFT, 0x400000 to Key.L1, 0x800000 to Key.L2)

    /** The line "N controller buttons leftX leftY rightX rightY", or null. */
    fun parse(line: String): PadState? {
        val parts = line.split(" ")
        if (parts.size != 7 || parts[0] != "N") return null
        val buttons = parts[2].toIntOrNull() ?: return null
        val sticks = parts.drop(3).map { it.toFloatOrNull()?.coerceIn(-1f, 1f) ?: return null }
        return PadState(BITS.filterKeys { buttons and it != 0 }.values.toSet(), sticks[0], sticks[1], sticks[2], sticks[3])
    }

    // Codes of the kernel's generic driver, before motion is on or if it cannot be.
    internal val LEFT = mapOf(304 to Key.LEFT, 305 to Key.DOWN, 306 to Key.UP, 307 to Key.RIGHT, 312 to Key.SELECT, 314 to Key.L3,
        317 to Key.RECENTER, 318 to Key.L1, 319 to Key.L2)
    internal val RIGHT = mapOf(304 to Key.A, 305 to Key.X, 306 to Key.B, 307 to Key.Y, 313 to Key.START, 315 to Key.R3, 316 to Key.HOME,
        318 to Key.R1, 319 to Key.R2)
    internal val PRO = mapOf(304 to Key.B, 305 to Key.A, 306 to Key.Y, 307 to Key.X, 308 to Key.L1, 309 to Key.R1, 310 to Key.L2,
        311 to Key.R2, 312 to Key.SELECT, 313 to Key.START, 314 to Key.L3, 315 to Key.R3, 316 to Key.HOME, 317 to Key.RECENTER)
}

/**
 * A controller among Android's input devices.
 *
 * @param kind which Nintendo controller it is, or null
 * @param sticks evdev axes: left across, left along, right across, right along; -1 if there is none
 * @param triggers evdev axes of L2 and R2, or -1
 */
class Pad(val path: String, val name: String, val kind: JoyCon?, internal val keys: Map<Int, Key>, internal val ranges: Map<Int, IntRange>,
          internal val sticks: List<Int>, internal val triggers: List<Int>) {
    companion object {
        /** The controller that the helper makes for the game. It must not read that itself. */
        const val OWN = "Minecraft VR controller"
        private val AXES = mapOf("ABS_X" to 0, "ABS_Y" to 1, "ABS_Z" to 2, "ABS_RX" to 3, "ABS_RY" to 4, "ABS_RZ" to 5,
            "ABS_GAS" to 9, "ABS_BRAKE" to 10)
        private val AXIS = Regex("\\b(ABS_(?:R?[XYZ]|GAS|BRAKE))\\s*:\\s*value -?\\d+, min (-?\\d+), max (-?\\d+)")
        private val GAMEPAD = Regex("\\bBTN_(GAMEPAD|SOUTH|A|JOYSTICK|TRIGGER)\\b")
        private val STANDARD = mapOf(304 to Key.A, 305 to Key.B, 307 to Key.X, 308 to Key.Y, 310 to Key.L1, 311 to Key.R1, 312 to Key.L2,
            313 to Key.R2, 314 to Key.SELECT, 315 to Key.START, 316 to Key.HOME, 317 to Key.L3, 318 to Key.R3, 158 to Key.SELECT,
            544 to Key.UP, 545 to Key.DOWN, 546 to Key.LEFT, 547 to Key.RIGHT)
        internal val NINTENDO_DRIVER = STANDARD + mapOf(304 to Key.B, 305 to Key.A, 309 to Key.RECENTER)
        // DualShock 4 and DualSense, with Sony's driver and with the generic one.
        internal val SONY = setOf(0x05c4, 0x09cc, 0x0ce6, 0x0df2)
        private val SONY_DRIVER = STANDARD + mapOf(307 to Key.Y, 308 to Key.X)
        internal val SONY_GENERIC = mapOf(304 to Key.X, 305 to Key.A, 306 to Key.B, 307 to Key.Y, 308 to Key.L1, 309 to Key.R1, 310 to Key.L2,
            311 to Key.R2, 312 to Key.SELECT, 313 to Key.START, 314 to Key.L3, 315 to Key.R3, 316 to Key.HOME)

        /** Controllers in `getevent -pil` output, without their touchpads and motion sensors. */
        fun parse(getevent: String): List<Pad> = getevent.split("add device").mapNotNull { block ->
            fun id(name: String) = Regex("$name\\s+([0-9a-f]{4})").find(block)?.groupValues?.get(1)?.toInt(16) ?: -1
            val path = Regex("/dev/input/event\\d+").find(block)?.value ?: return@mapNotNull null
            val name = Regex("name:\\s*\"(.*)\"").find(block)?.groupValues?.get(1) ?: return@mapNotNull null
            if (name == OWN || "IMU" in name || "BTN_TOUCH" in block || "BTN_TOOL" in block || !GAMEPAD.containsMatchIn(block)) return@mapNotNull null
            val ranges = HashMap<Int, IntRange>()
            for (match in AXIS.findAll(block)) {
                val low = match.groupValues[2].toIntOrNull() ?: continue
                val high = match.groupValues[3].toIntOrNull() ?: continue
                if (low < high) ranges[AXES.getValue(match.groupValues[1])] = low..high
            }
            val kind = JoyCon.of(id("vendor"), id("product")) ?: JoyCon.named(name)
            // The kernel's hid-nintendo driver gives them the codes of other gamepads. Its sticks have a middle of 0.
            if (kind != null && ranges.values.any { it.first < -20000 })
                return@mapNotNull Pad(path, name, null, NINTENDO_DRIVER, ranges,
                    listOf(0, 1, 3, 4).map { if (it in ranges) it else -1 }, listOf(-1, -1))
            // With the generic driver a Joy-Con reports its stick as a hat, and sends filler on these axes.
            if (kind == JoyCon.LEFT || kind == JoyCon.RIGHT)
                return@mapNotNull Pad(path, name, kind, if (kind == JoyCon.LEFT) Nintendo.LEFT else Nintendo.RIGHT, emptyMap(), listOf(-1, -1, -1, -1), listOf(-1, -1))
            if (kind == JoyCon.PRO) return@mapNotNull Pad(path, name, kind, Nintendo.PRO, ranges, listOf(0, 1, 3, 4), listOf(-1, -1))
            if (0 !in ranges && "ABS_HAT0X" !in block) return@mapNotNull null
            // Drivers put the right stick on Z and RZ or on RX and RY, and may put triggers on the other two. Triggers
            // mostly have another range than the left stick. If not, the stick is on Z and RZ, as on a DualShock 4.
            val sony = id("vendor") == 0x054c && id("product") in SONY
            val generic = Regex("\\bBTN_C\\b").containsMatchIn(block) // only the generic driver has it for these
            val right = if (sony) (if (generic) 2 to 5 else 3 to 4)
                else listOf(2 to 5, 3 to 4).firstOrNull { (x, y) -> 0 in ranges && ranges[x] == ranges[0] && ranges[y] == ranges[0] } ?: (-1 to -1)
            val triggers = when { // Sony's are buttons as well
                sony -> listOf(-1, -1)
                9 in ranges && 10 in ranges -> listOf(10, 9)
                right.first != 2 && 2 in ranges && 5 in ranges -> listOf(2, 5)
                right.first == 2 && 3 in ranges && 4 in ranges -> listOf(3, 4)
                else -> listOf(-1, -1)
            }
            Pad(path, name, null, if (!sony) STANDARD else if (generic) SONY_GENERIC else SONY_DRIVER, ranges,
                listOf(0, 1, right.first, right.second), triggers)
        }
    }
}

/** Turns the evdev events of a [pad] into its state. Not thread safe. */
class PadReader(private val pad: Pad) {
    private val held = HashSet<Key>() // by a button
    private val hat = IntArray(2)
    private val sticks = FloatArray(4)
    private val pulled = BooleanArray(2)

    /** The new state, or null if nothing has changed. */
    fun event(type: Int, code: Int, value: Int): PadState? {
        if (type == 1) {
            val key = pad.keys[code] ?: return null
            if (!(if (value != 0) held.add(key) else held.remove(key))) return null
        } else if (type != 3) return null
        else if (code == 16 || code == 17) hat[code - 16] = value.coerceIn(-1, 1)
        else {
            val range = pad.ranges[code] ?: return null
            val part = ((value - range.first).toFloat() / (range.last - range.first)).coerceIn(0f, 1f)
            val stick = pad.sticks.indexOf(code)
            val trigger = pad.triggers.indexOf(code)
            if (stick >= 0) {
                val position = (part * 2 - 1).let { if (abs(it) < DEAD) 0f else it }
                if (position == sticks[stick]) return null
                sticks[stick] = position
            } else if (trigger >= 0) {
                val now = part > if (pulled[trigger]) 0.3f else 0.45f
                if (now == pulled[trigger]) return null
                pulled[trigger] = now
            } else return null
        }
        return state()
    }

    private fun state(): PadState {
        val keys = HashSet(held)
        if (pulled[0]) keys += Key.L2
        if (pulled[1]) keys += Key.R2
        // The generic driver is meant for a Joy-Con that is held sideways.
        if (pad.kind == JoyCon.LEFT) return PadState(keys, leftX = hat[1].toFloat() * -1, leftY = hat[0].toFloat())
        if (pad.kind == JoyCon.RIGHT) return PadState(keys, rightX = hat[1].toFloat(), rightY = -hat[0].toFloat())
        if (hat[0] < 0) keys += Key.LEFT else if (hat[0] > 0) keys += Key.RIGHT
        if (hat[1] < 0) keys += Key.UP else if (hat[1] > 0) keys += Key.DOWN
        return PadState(keys, sticks[0], sticks[1], sticks[2], sticks[3])
    }

    private companion object { const val DEAD = 0.1f }
}
