package org.opencardboardlink.mcvr

import org.junit.Assert.*
import org.junit.Test

class ControllerTest {
    private fun options(snap: Int = 45, swing: Boolean = true, left: Boolean = false) =
        Options("1", "a/b", 1, 2, "/lib", "/game", snap, swing, left, listOf("fov=40"))

    private fun block(path: String, name: String, vendor: String, product: String, buttons: String, axes: String) = """
add device 1: $path
  bus:      0005
  vendor    $vendor
  product   $product
  version   0001
  name:     "$name"
  events:
    KEY (0001): $buttons
    ABS (0003): $axes
"""
    private val stick = "ABS_X : value 128, min 0, max 255, fuzz 0, flat 15, resolution 0\nABS_Y : value 128, min 0, max 255, fuzz 0, flat 15, resolution 0\n"
    private fun axis(name: String, max: Int = 255) = "$name : value 0, min 0, max $max, fuzz 0, flat 0, resolution 0\n"

    @Test fun joyConsAsAPair() {
        val state = Nintendo.parse("N RIGHT ${0x08 or 0x80 or 0x1000} 0.0 0.0 0.5 -1.0")!!
        assertEquals(setOf(Key.A, Key.R2, Key.HOME), state.keys)
        assertEquals(0.5f, state.rightX, 0f)
        assertNull(Nintendo.parse("N RIGHT x 0 0 0 0"))
        assertNull(Nintendo.parse("Z RIGHT 0 0 0 0 0"))
    }

    @Test fun joyConBeforeMotion() {
        val pad = Pad.parse(block("/dev/input/event7", "Joy-Con (L)", "057e", "2006", "BTN_GAMEPAD BTN_EAST", "ABS_HAT0X : value 0, min 0, max 7")).single()
        assertEquals(JoyCon.LEFT, pad.kind)
        val reader = PadReader(pad)
        assertEquals(setOf(Key.L2), reader.event(1, 319, 1)!!.keys)
        // Held upright, a push away from the user is the hat's left.
        assertEquals(-1f, reader.event(3, 16, -1)!!.leftY, 0f)
    }

    @Test fun xboxPad() {
        val pad = Pad.parse(block("/dev/input/event3", "Xbox", "045e", "02e0", "BTN_GAMEPAD BTN_EAST",
            stick + axis("ABS_Z", 1023) + axis("ABS_RX") + axis("ABS_RY") + axis("ABS_RZ", 1023))).single()
        val reader = PadReader(pad)
        assertEquals(1f, reader.event(3, 3, 255)!!.rightX, 0f)
        assertEquals(setOf(Key.R2), reader.event(3, 5, 1000)!!.keys)
        assertNull(reader.event(3, 5, 1010))
        assertEquals(emptySet<Key>(), reader.event(3, 5, 0)!!.keys)
        assertEquals(setOf(Key.A), reader.event(1, 304, 1)!!.keys)
        assertEquals(setOf(Key.A, Key.UP), reader.event(3, 17, -1)!!.keys)
        assertNull(reader.event(1, 999, 1))
    }

    @Test fun dualSense() {
        val axes = stick + axis("ABS_Z") + axis("ABS_RX") + axis("ABS_RY") + axis("ABS_RZ") + axis("ABS_HAT0X")
        val generic = Pad.parse(block("/dev/input/event3", "DualSense Wireless Controller", "054c", "0ce6", "BTN_GAMEPAD BTN_EAST BTN_C", axes)).single()
        assertEquals(setOf(Key.A), PadReader(generic).event(1, 305, 1)!!.keys)
        assertEquals(1f, PadReader(generic).event(3, 5, 255)!!.rightY, 0f)
        val sony = Pad.parse(block("/dev/input/event3", "Wireless Controller", "054c", "09cc", "BTN_GAMEPAD BTN_EAST", axes)).single()
        assertEquals(setOf(Key.X), PadReader(sony).event(1, 308, 1)!!.keys)
        assertEquals(1f, PadReader(sony).event(3, 3, 255)!!.rightX, 0f)
    }

    @Test fun othersAreLeftAlone() {
        assertTrue(Pad.parse(block("/dev/input/event3", Pad.OWN, "045e", "028e", "BTN_GAMEPAD", stick)).isEmpty())
        assertTrue(Pad.parse(block("/dev/input/event3", "sec_touchscreen", "0000", "0000", "BTN_TOUCH", stick)).isEmpty())
        assertTrue(Pad.parse(block("/dev/input/event3", "gpio-keys", "0000", "0000", "KEY_POWER", "")).isEmpty())
    }

    @Test fun turnsInStepsWhileTheGameAims() {
        val told = ArrayList<String>()
        val mixer = Mixer(options(), {}, told::add)
        mixer.pad("a", PadState(rightX = 1f, leftY = -1f))
        told.clear()
        assertEquals(1f, mixer.mix(1000).rightX, 0f) // a menu gets the stick as it is
        assertTrue(told.isEmpty())
        mixer.aim("L 0.5 0.25 1 0", 1000)
        assertEquals(0.5f, mixer.mix(1010).rightX, 0f)
        assertEquals(-0.25f, mixer.mix(1020).rightY, 0f)
        assertTrue(told.isEmpty()) // it was held since the menu
        mixer.pad("a", PadState()); mixer.mix(1030)
        mixer.pad("a", PadState(rightX = -1f)); mixer.mix(1040); mixer.mix(1050)
        assertEquals(1, told.count { it.startsWith("T") })
        assertEquals(-Math.PI / 4, told.first { it.startsWith("T") }.drop(2).toDouble(), 1e-4)
        assertEquals(-1f, mixer.mix(1400).rightX, 0f) // the game's side is silent
        mixer.aim("L nan 0 1 0", 1500); mixer.aim("L 9 0 0", 1500)
        assertEquals(-1f, mixer.mix(1510).rightX, 0f)
    }

    @Test fun swingHitsOnce() {
        val told = ArrayList<String>()
        val mixer = Mixer(options(), {}, told::add)
        fun hits(at: Long): Boolean { mixer.aim("L 0 0 1 0", at); return Key.R2 in mixer.mix(at).keys }
        var t = 1000L
        var pitch = 0f
        fun move(by: Float) { t += 15; pitch += by; mixer.motion("Z RIGHT 0.1 $pitch 0", t) }
        repeat(5) { move(0.02f) }
        assertFalse(hits(t))
        repeat(4) { move(-0.2f) }
        assertTrue(hits(t))
        repeat(12) { move(-0.12f) } // still in the same swing
        assertFalse(hits(t))
        assertTrue(told.last().startsWith("A 0.1 "))
        mixer.motion("Z RIGHT", t)
        assertEquals("A", told.last())
    }

    @Test fun oneHandAims() {
        val told = ArrayList<String>()
        val mixer = Mixer(options(), {}, told::add)
        mixer.motion("Z LEFT 1 0 0", 10)
        assertEquals("A 1.0 0.0", told.last()) // the only one there is
        mixer.motion("Z RIGHT 0.5 0 0", 20)
        mixer.motion("Z LEFT 1 0 0", 30)
        assertEquals("A 0.5 0.0", told.last())
    }

    @Test fun homeLeavesOnRelease() {
        var left = 0
        val mixer = Mixer(options(), { left++ }, {})
        mixer.pad("a", PadState(setOf(Key.HOME)))
        assertEquals(0, left)
        assertTrue(mixer.mix(10).keys.isEmpty())
        mixer.pad("a", PadState())
        assertEquals(1, left)
    }

    @Test fun onlyChangesAreSent() {
        val events = XboxEvents()
        assertEquals(0, events.of(PadState()).size)
        assertArrayEquals(intArrayOf(1, 304, 1, 3, 5, 255, 3, 17, -1), events.of(PadState(setOf(Key.A, Key.R2, Key.UP))))
        assertEquals(0, events.of(PadState(setOf(Key.A, Key.R2, Key.UP))).size)
        assertArrayEquals(intArrayOf(1, 304, 0, 3, 5, 0, 3, 17, 0), events.of(PadState()))
    }

    /** A right Joy-Con that answers as a real one, up to the full reports that make lines. */
    @Test fun joyConIsSwitchedOn() {
        val link = JoyConLink(JoyCon.RIGHT)
        val lines = ArrayList<String>()
        val commands = ArrayList<Int>()
        var now = 1_000_000_000L
        repeat(400) {
            now += 15_000_000
            link.write(now)?.let { sent ->
                val command = sent[10].toInt()
                commands += command
                val reply = ByteArray(49)
                reply[0] = 0x21; reply[13] = 0x80.toByte(); reply[14] = command.toByte()
                if (command == 0x10) for (i in 0..4) reply[15 + i] = sent[11 + i]
                if (command == 0x10) for (i in 0 until sent[15]) reply[20 + i] = 0xff.toByte() // erased memory
                link.read(reply, 49, now, lines::add)
            }
            if (0x03 in commands) {
                val report = ByteArray(49)
                report[0] = 0x30
                report[3] = 0x08 // A
                report[9] = 0xd0.toByte(); report[10] = 0x07; report[11] = 0x7d // the stick's middle, 2000 and 2000
                for (at in 13 until 49 step 12) report[at + 5] = 0xf0.toByte() // gravity: lies with its buttons up, sensor turned
                link.read(report, 49, now, lines::add)
            }
        }
        assertNull(link.failure)
        assertTrue(link.ready)
        assertTrue(0x40 in commands)
        assertEquals("N RIGHT 8 0.0 0.0 0.0 0.0", lines.first { it.startsWith("N ") })
        val ray = lines.last { it.startsWith("Z RIGHT ") }.split(" ")
        assertEquals(0f, ray[3].toFloat(), 0.05f)
    }

    /** Axes in the order of input_game.cpp. */
    private fun axes(vararg set: Pair<Int, Float>) = "J 5 " + (0 until 12).joinToString(" ") { i -> "${set.toMap()[i] ?: 0f}" }

    @Test fun padsWithoutRoot() {
        // Android knows an Xbox controller by name: a trigger, and the right stick on Z and RZ.
        val xbox = WindowPad("X", 0x045e, 0x028e, false)
        assertEquals(setOf(Key.A), xbox.line("K 5 304 96 1")!!.keys)
        assertNull(xbox.line("K 5 304 96 1"))
        val state = xbox.line(axes(2 to 0.5f, 9 to 1f, 0 to 0.05f))!!
        assertEquals(PadState(setOf(Key.A, Key.R2), 0f, 0f, 0.5f, 0f), state)
        // One that it does not know: triggers on Z and RZ rest at -1, and the stick is on RX and RY.
        val other = WindowPad("Y", 1, 1, false)
        assertEquals(PadState(emptySet(), 0f, 0f, 0f, -0.8f), other.line(axes(2 to -1f, 3 to -1f, 5 to -0.8f)))
        assertEquals(setOf(Key.L2), other.line(axes(2 to 1f, 3 to -1f))!!.keys)
        // A DualSense with the generic driver: buttons in Sony's order, and the triggers on RX and RY.
        val sony = WindowPad("Z", 0x054c, 0x0ce6, true)
        assertEquals(setOf(Key.A), sony.line("K 5 305 97 1")!!.keys)
        assertEquals(PadState(setOf(Key.A), 0f, 0f, 1f, 0f), sony.line(axes(2 to 1f, 4 to -1f, 5 to -1f)))
        for (bad in listOf("", "K", "K 5 a b c", "J 5 1", axes(0 to Float.NaN))) assertNull(bad, sony.line(bad))
    }

    @Test fun joyConsWithoutRoot() {
        val left = WindowPad("Joy-Con (L)", 0x057e, 0x2006, true)
        assertEquals(setOf(Key.L2), left.line("K 5 319 0 1")!!.keys)
        // Same directions as the reader of the kernel's events gives.
        val pad = Pad.parse(block("/dev/input/event5", "Joy-Con (L)", "057e", "2006", "BTN_GAMEPAD", "")).single()
        for ((axis, value) in listOf(16 to 1, 17 to 1, 16 to -1, 17 to -1)) {
            val want = PadReader(pad).event(3, axis, value)!!
            val got = WindowPad("Joy-Con (L)", 0x057e, 0x2006, true).line(axes(axis - 10 to value.toFloat()))!!
            assertEquals(want.leftX, got.leftX, 0f); assertEquals(want.leftY, got.leftY, 0f)
        }
    }

    @Test fun walksWhereTheUserLooks() {
        val mixer = Mixer(options(), {}) {}
        mixer.pad("a", PadState(leftY = -1f)) // forward
        fun walk(ahead: Double, on: Int = 1) = mixer.apply { aim("L 0 0 $on $ahead", 1000) }.mix(1000).let { it.leftX to it.leftY }
        fun near(x: Float, y: Float, got: Pair<Float, Float>) { assertEquals(x, got.first, 0.001f); assertEquals(y, got.second, 0.001f) }
        near(0f, -1f, walk(0.0))
        near(-1f, 0f, walk(-Math.PI / 2)) // the hand points right of the head, so ahead is to the game's left
        near(1f, 0f, walk(Math.PI / 2))
        near(0f, 1f, walk(Math.PI))
        near(0f, -1f, walk(1.0, on = 0)) // menus
        mixer.pad("a", PadState(leftX = 1f))
        near(0f, 1f, walk(Math.PI / 2)) // to the user's right is behind the game
    }
}
