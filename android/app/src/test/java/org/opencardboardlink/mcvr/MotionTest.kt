package org.opencardboardlink.mcvr

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

/** From OpenCardboardLink, as Motion.kt: that the aim does not drift on a poor connection. */
class MotionTest {
    private val ms = 1_000_000L
    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
    private fun pack(a: Int, b: Int) = bytes(a and 0xff, (a shr 8) or ((b and 0xf) shl 4), b shr 4)
    private fun ByteArray.put16(at: Int, value: Int) { this[at] = value.toByte(); this[at + 1] = (value shr 8).toByte() }

    /** Yaw and pitch of a "Z" line. */
    private fun aim(line: String) = line.split(" ").let { it[2].toFloat() to it[3].toFloat() }

    /** Feeds a steady rotation and gravity, and returns the last line. */
    private fun MotionRay.run(seconds: Double, spin: List<Double>, gravity: (Double) -> List<Double> = { listOf(0.0, 0.0, 1.0) }): String? {
        var last: String? = null
        val count = Math.round(seconds / 0.005).toInt()
        for (i in 1..count) {
            val (ax, ay, az) = gravity(i * 0.005)
            sample(spin[0], spin[1], spin[2], ax, ay, az, 0.005)
            line()?.let { last = it }
        }
        return last
    }

    /** A full report with centered sticks. */
    private fun report(buttons: Int = 0, x: Int = 2000, y: Int = 2000): ByteArray {
        val report = ByteArray(49)
        report[0] = 0x30
        for (i in 0..2) report[3 + i] = (buttons shr (8 * i)).toByte()
        pack(x, y).copyInto(report, 6)
        pack(x, y).copyInto(report, 9)
        return report
    }

    /** Plays a controller, with sensors that report [motion] steps for every value. */
    private class Player(val link: JoyConLink, val flash: Map<Int, ByteArray> = emptyMap(), val refuses: Int = -1, val silent: Boolean = false,
                         val hears: (Boolean) -> Boolean = { true }) {
        val asked = ArrayList<Int>()
        val lines = ArrayList<String>()
        var mode = 0x3f
        var sensors = false
        var motion = ShortArray(6)
        var time = 1_000_000_000L

        fun run(millis: Int) {
            repeat(millis / 5) { tick ->
                time += 5_000_000
                link.write(time)?.let { answer(it) }
                if (mode == 0x30 && tick % 3 == 0) {
                    val report = ByteArray(49)
                    report[0] = 0x30
                    if (sensors) for (i in 0 until 18) {
                        report[13 + i * 2] = motion[i % 6].toByte()
                        report[14 + i * 2] = (motion[i % 6].toInt() shr 8).toByte()
                    }
                    center(report)
                    link.read(report, 49, time) { lines.add(it) }
                }
            }
        }

        private fun center(report: ByteArray) {
            for (at in listOf(6, 9)) { report[at] = 0xd0.toByte(); report[at + 1] = 0x07; report[at + 2] = 0x7d } // 2000, 2000
        }

        private fun answer(command: ByteArray) {
            assertEquals(1, command[0].toInt())
            val id = command[10].toInt()
            asked.add(id)
            if (silent || id == refuses || !hears(link.remote)) return
            val reply = ByteArray(49)
            reply[0] = 0x21
            center(reply)
            reply[13] = 0x80.toByte()
            reply[14] = id.toByte()
            if (id == 0x10) {
                command.copyInto(reply, 15, 11, 16)
                val address = (command[11].toInt() and 0xff) or ((command[12].toInt() and 0xff) shl 8)
                (flash[address] ?: ByteArray(29) { -1 }).copyInto(reply, 20, 0, command[15].toInt())
            }
            if (id == 0x40) sensors = command[11].toInt() == 1
            if (id == 0x03) mode = command[11].toInt()
            link.read(reply, 49, time) { lines.add(it) }
        }
    }

    /**
     * Sends reports of quick turns to the side and back over a poor connection, and returns how far off the ray is afterwards, in degrees.
     * [arrives] tells for the number of a report how many milliseconds late it is, or null if it is lost.
     */
    private fun driftAfterSwings(arrives: (Int) -> Int?): Double {
        val swings = 20
        val player = Player(JoyConLink(JoyCon.LEFT))
        player.motion = shortArrayOf(0, 0, 4096, 0, 0, 0)
        player.run(1000)
        val scale = Math.toRadians(936.0 / 13371)
        // Out within 0.15 seconds, a short stop, back a little slower, and a pause.
        fun speed(time: Double): Double {
            val at = time % 1.0
            fun bump(from: Double, length: Double) = if (at in from..from + length) (1 - cos(2 * PI * (at - from) / length)) / length else 0.0
            return Math.toRadians(40.0) * (bump(0.1, 0.15) - bump(0.3, 0.25))
        }
        val tremor = java.util.Random(5)
        val queue = ArrayList<Pair<Long, ByteArray>>()
        val start = player.time
        val count = (swings * 1000 + 1000) / 15
        for (i in 0 until count) {
            val report = report()
            report[1] = (i * 3).toByte()
            for (k in 0..2) {
                val time = (i * 3 + k) * 0.005
                val moving = if (time < swings) speed(time) + tremor.nextGaussian() * 0.02 else 0.0
                report.put16(13 + 12 * k + 4, 4096)
                report.put16(13 + 12 * k + 10, Math.round(moving / scale).toInt())
            }
            arrives(i)?.let { late -> queue.add(start + (i * 15L + 15 + late) * ms to report) }
        }
        var newest = 0L
        val first = aim(player.lines.last { it.startsWith("Z") }).first
        for ((time, report) in queue) { // in order, as Bluetooth keeps it
            newest = maxOf(newest + 100_000, time)
            player.link.read(report, 49, newest) { player.lines.add(it) }
        }
        return abs(Math.toDegrees((aim(player.lines.last { it.startsWith("Z") }).first - first).toDouble()))
    }

    @Test fun paceFollowsBursts() {
        val pace = ReportPace()
        var now = 5_000 * ms
        pace.next(0, now)
        for (i in 1..1000) { // 11 ms on average, but two at a time
            if (i % 2 == 0) now += 22 * ms
            pace.next(i * 3 and 0xff, now)
            assertEquals(0.0, pace.lost, 0.0)
            assertEquals(if (i >= 300) 0.011 else 0.015, pace.covered, 0.0002)
        }
        pace.next(7, now + 2000 * ms) // after a long pause nothing is known about it
        assertEquals(0.0, pace.lost, 0.0)
    }

    @Test fun lostReportsAreCounted() {
        for (each in listOf(1, 3, 8)) {
            val pace = ReportPace()
            var count = 0
            var now = 5_000 * ms
            fun send(reports: Int) { count += reports * each; now += reports * 15 * ms; pace.next(count and 0xff, now) }
            repeat(20) { send(1) }
            send(5)
            assertEquals(0.06, pace.lost, 1e-6)
            send(1)
            assertEquals(0.0, pace.lost, 0.0)
        }
        // A counter that stands still is no reason to make up motion.
        val pace = ReportPace()
        for (i in 1..50) { pace.next(9, i * 40L * ms); assertEquals(0.0, pace.lost, 0.0) }
    }

    @Test fun longGapsAreNotMadeUp() {
        val ray = MotionRay("n")
        ray.run(0.5, listOf(0.0, 0.0, 0.0))
        val before = aim(ray.run(0.5, listOf(0.0, 0.0, 2.0))!!).first
        ray.bridge(0.0, 0.0, 2.0, 0.5)
        val after = aim(ray.run(0.1, listOf(0.0, 0.0, 2.0))!!).first
        assertTrue("${after - before}", after - before in -0.5f..-0.4f) // not 1.2
    }

    @Test fun learnsTheErrorInAHand() {
        val ray = MotionRay("n")
        val tremor = java.util.Random(1)
        fun hold(seconds: Int): Float {
            var last = 0f
            repeat(seconds * 200) {
                fun shake() = tremor.nextGaussian() * 0.02
                ray.sample(shake(), shake(), 0.05 + shake(), 0.0, 0.0, 1.0, 0.005)
                ray.line()?.let { last = aim(it).first }
            }
            return last
        }
        val before = hold(25)
        assertEquals(before, hold(10), 0.05f) // it would have been half a radian
    }

    @Test fun findsALargeErrorOnATable() {
        val ray = MotionRay("n")
        ray.run(8.0, listOf(0.0, 0.0, 0.2))
        assertNull(ray.run(20.0, listOf(0.0, 0.0, 0.2)))
        assertNotNull(ray.run(3.0, listOf(0.0, 0.0, 0.4))) // but later that is movement
    }

    @Test fun swingsEndWhereTheyBegan() {
        val random = java.util.Random(3)
        val far = ArrayList<String>()
        fun check(name: String, most: Double, arrives: (Int) -> Int?) {
            val drift = driftAfterSwings(arrives = arrives)
            if (drift > most) far.add("$name: $drift")
        }
        check("steady", 1.0) { 0 }
        check("late", 1.0) { random.nextInt(25) }
        check("bursts", 1.0) { i -> (7 - i % 8) * 15 }
        check("a stall each second", 1.0) { i -> if (i % 66 in 5..20) (20 - i % 66) * 15 else 0 }
        check("one in ten lost", 8.0) { if (random.nextInt(10) == 0) null else random.nextInt(20) }
        check("one in three lost", 15.0) { if (random.nextInt(3) == 0) null else random.nextInt(20) }
        check("runs of losses", 25.0) { i -> if (i % 9 in 3..7) null else 0 }
        assertEquals(emptyList<String>(), far)
    }
}
