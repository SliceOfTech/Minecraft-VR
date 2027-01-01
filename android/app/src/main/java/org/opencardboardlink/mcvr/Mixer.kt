package org.opencardboardlink.mcvr

import kotlin.math.*

/**
 * Makes one Xbox controller for the game out of all real ones and of the aiming that the game's side asks for. While the player
 * walks around, the right stick turns the user and the game's right stick aims. In menus all of it is passed on.
 * Times are in milliseconds. No Android dependencies, so it is unit tested. Not thread safe.
 *
 * @param tell gets lines for the game's side: "T angle" turns, "A yaw pitch" aims, "A" ends that, "C" recenters, "B" is any press
 */
class Mixer(private val options: Options, private val leave: () -> Unit, private val tell: (String) -> Unit) {
    private val pads = LinkedHashMap<String, PadState>()
    private var aimX = 0f
    private var aimY = 0f
    private var aiming = false
    private var ahead = 0f // of the user, to the right of where the game looks
    private var aimedAt = 0L
    private var turned = false
    private var last = 0L
    private var pointing: String? = null // the controller that aims
    private var ray: FloatArray? = null
    private var rayAt = 0L
    private var swung = false
    private var hitUntil = 0L

    /** A controller has changed, or is gone if [state] is null. */
    fun pad(name: String, state: PadState?) {
        val before = pads[name]?.keys.orEmpty()
        if (state == null) { pads.remove(name); return }
        pads[name] = state
        val pressed = state.keys - before
        if (pressed.isNotEmpty() || abs(state.leftX) > 0.5f || abs(state.leftY) > 0.5f) tell("B")
        if (Key.RECENTER in pressed) tell("C")
        if (Key.HOME in before && Key.HOME !in state.keys) leave() // on the release, so that no other app sees half a press
    }

    /** A line "Z controller yaw pitch tilt" of [MotionRay], or "Z controller" when its motion has ended. */
    fun motion(line: String, now: Long) {
        val parts = line.split(" ")
        val name = parts.getOrNull(1) ?: return
        val wanted = if (options.leftHanded) JoyCon.LEFT else JoyCon.RIGHT
        if (parts.size < 4) {
            if (name == pointing) { pointing = null; ray = null; tell("A") }
            return
        }
        // Without the usual hand, the other one aims.
        if (pointing == null || name == wanted.name) pointing = name
        if (name != pointing) return
        val yaw = parts[2].toFloatOrNull() ?: return
        val pitch = parts[3].toFloatOrNull() ?: return
        ray?.let { old ->
            val seconds = (now - rayAt) / 1000f
            if (options.swing && seconds in 0.004f..0.1f) {
                val speed = hypot(wrap(yaw - old[0]) * cos(pitch), pitch - old[1]) / seconds
                if (speed > HIT && !swung) { swung = true; hitUntil = now + HIT_MILLIS } else if (speed < HIT / 3) swung = false
            }
        }
        ray = floatArrayOf(yaw, pitch)
        rayAt = now
        tell("A $yaw $pitch")
    }

    /**
     * A line "L x y on ahead" of the game's side: the stick with which the game would aim right, up is positive, and how far to the
     * right of the game's view the user looks.
     */
    fun aim(line: String, now: Long) {
        val parts = line.split(" ")
        if (parts.size != 5) return
        ahead = parts[4].toFloatOrNull()?.takeIf { it.isFinite() } ?: return
        aimX = parts[1].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: return
        aimY = parts[2].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(-1f, 1f) ?: return
        aiming = parts[3] == "1"
        aimedAt = now
    }

    /** What the game's controller does now. Call this every 10 ms or so. */
    fun mix(now: Long): PadState {
        val seconds = (now - last).coerceIn(0, 100) / 1000f
        last = now
        val keys = pads.values.flatMapTo(HashSet()) { it.keys }
        fun most(axis: (PadState) -> Float) = pads.values.map(axis).maxByOrNull { abs(it) } ?: 0f
        var rightX = most { it.rightX }
        var rightY = most { it.rightY }
        var leftX = most { it.leftX }
        var leftY = most { it.leftY }
        if (aiming && now - aimedAt < SILENCE) {
            // The game walks where it looks, which is where the hand points. The user wants to walk where the head looks.
            val right = leftX * cos(ahead) - leftY * sin(ahead)
            leftY = (leftY * cos(ahead) + leftX * sin(ahead)).coerceIn(-1f, 1f)
            leftX = right.coerceIn(-1f, 1f)
            if (options.snap == 0) { if (abs(rightX) > 0.15f) tell("T ${rightX * SMOOTH * seconds}") }
            else if (abs(rightX) > 0.7f) { if (!turned) { turned = true; tell("T ${sign(rightX) * Math.toRadians(options.snap.toDouble()).toFloat()}") } }
            else if (abs(rightX) < 0.4f) turned = false
            rightX = aimX
            rightY = -aimY
            if (now < hitUntil) keys += Key.R2
        } else turned = abs(rightX) > 0.4f // not a turn when the menu closes
        keys -= Key.HOME
        keys -= Key.RECENTER
        return PadState(keys, leftX, leftY, rightX, rightY)
    }


    private companion object {
        const val SMOOTH = 2.1f // rad/s, 120 degrees
        const val HIT = 7f // rad/s
        const val HIT_MILLIS = 120L // long enough for the game to see it in one of its pictures
        const val SILENCE = 300L
    }
}

/** Turns states into the events of an Xbox 360 controller, only what has changed. */
class XboxEvents {
    private val sent = HashMap<Int, Int>() // by type * 1000 + code

    /** Type, code and value of each event. */
    fun of(state: PadState): IntArray {
        val out = ArrayList<Int>()
        fun set(type: Int, code: Int, value: Int) {
            if ((sent.put(type * 1000 + code, value) ?: 0) != value) { out += type; out += code; out += value }
        }
        for ((key, code) in CODES) set(1, code, if (key in state.keys) 1 else 0)
        fun stick(code: Int, value: Float) = set(3, code, (value * 32767).roundToInt())
        stick(0, state.leftX); stick(1, state.leftY); stick(3, state.rightX); stick(4, state.rightY)
        set(3, 2, if (Key.L2 in state.keys) 255 else 0)
        set(3, 5, if (Key.R2 in state.keys) 255 else 0)
        fun hat(code: Int, low: Key, high: Key) = set(3, code, (if (high in state.keys) 1 else 0) - (if (low in state.keys) 1 else 0))
        hat(16, Key.LEFT, Key.RIGHT)
        hat(17, Key.UP, Key.DOWN)
        return out.toIntArray()
    }

    private companion object {
        val CODES = mapOf(Key.A to 304, Key.B to 305, Key.X to 307, Key.Y to 308, Key.L1 to 310, Key.R1 to 311,
            Key.SELECT to 314, Key.START to 315, Key.L3 to 317, Key.R3 to 318)
    }
}
