package org.opencardboardlink.mcvr

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Changes which libraries a 32-bit ARM library asks for. The new names are as long as the old ones, so nothing in the file moves and
 * none of its code changes. No Android dependencies, so it is unit tested. The file comes from outside, so all is checked.
 */
class Elf(private val bytes: ByteArray) {
    private val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private class Segment(val type: Int, val offset: Int, val address: Int, val size: Int)
    private val segments: List<Segment>
    private val dynamic: List<Pair<Int, Int>>
    private val strings: Int // where the names are

    init {
        if (bytes.size < 52 || int(0) != 0x464c457f || bytes[4].toInt() != 1 || bytes[5].toInt() != 1 || short(18) != 40)
            throw IOException("the game's library is not for 32-bit ARM")
        val table = int(28)
        segments = (0 until short(44)).map { val at = table + it * 32; Segment(int(at), int(at + 4), int(at + 8), int(at + 16)) }
        val part = segments.firstOrNull { it.type == 2 } ?: throw IOException("the game's library is incomplete")
        dynamic = (0 until part.size / 8).map { int(part.offset + it * 8) to int(part.offset + it * 8 + 4) }.takeWhile { it.first != 0 }
        strings = offset(value(5) ?: throw IOException("the game's library has no names"))
    }

    private fun int(at: Int): Int { check(at, 4); return data.getInt(at) }
    private fun short(at: Int): Int { check(at, 2); return data.getShort(at).toInt() and 0xffff }
    private fun check(at: Int, size: Int) { if (at < 0 || at > bytes.size - size) throw IOException("the game's library is damaged") }
    private fun value(tag: Int) = dynamic.firstOrNull { it.first == tag }?.second

    /** From an address in memory to a place in the file. */
    private fun offset(address: Int): Int {
        val part = segments.firstOrNull { it.type == 1 && address >= it.address && address - it.address < it.size } ?: throw IOException("the game's library is damaged")
        return address - part.address + part.offset
    }

    private fun name(offset: Int): String {
        val from = strings + offset
        check(from, 1)
        var end = from
        while (end < bytes.size && bytes[end].toInt() != 0) end++
        return String(bytes, from, end - from, Charsets.ISO_8859_1)
    }

    /** The libraries that it asks for. */
    val needed: List<String> get() = dynamic.filter { it.first == 1 }.map { name(it.second) }

    /** Changes names in [bytes]. Returns the ones that were found. */
    fun rename(names: Map<String, String>): Set<String> {
        // Versions of a system library's functions would be missed in ours. Libraries of that time have none.
        var at = value(0x6ffffffe)?.let(::offset)
        repeat(value(0x6fffffff) ?: 0) {
            val from = at ?: return@repeat
            if (name(int(from + 4)) in names) throw IOException("the game's library asks for versions of ${name(int(from + 4))}")
            val next = int(from + 12)
            at = if (next == 0) null else from + next
        }
        val done = HashSet<String>()
        for ((tag, offset) in dynamic) {
            if (tag != 1) continue
            val old = name(offset)
            val new = names[old] ?: continue
            require(new.length == old.length)
            new.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, strings + offset)
            done += old
        }
        return done
    }
}
