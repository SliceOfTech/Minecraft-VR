package org.opencardboardlink.mcvr

import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * With root: has the installed game ask for our libraries, as in a VR copy ([Apk]), by exchanging the file of its library while it is played. The
 * APK and its signature stay as they are. Stopped at any point, the game still starts, or [restore] puts it right.
 * No Android dependencies, so it is unit tested.
 */
object InPlace {
    private const val GAME = "libminecraftpe.so"
    /** The game's own file, while ours is in its place. */
    fun original(folder: File) = File(folder, "$GAME.original")

    /** [folder] is the game's, and [ours] has our libraries. [allow] makes a new file readable for the game. */
    fun put(folder: File, ours: File, allow: (File) -> Unit) {
        restore(folder)
        val game = File(folder, GAME)
        if (!game.isFile) throw IOException("the game's library is not in $folder")
        val bytes = game.readBytes()
        val elf = Elf(bytes)
        if (elf.needed.any { it in Apk.LIBRARIES }) throw IOException("this is a VR copy already")
        Apk.change(elf)
        try {
            for (name in Apk.LIBRARIES) write(File(folder, name), File(ours, name).readBytes(), allow)
            val changed = File(folder, "$GAME.vr")
            write(changed, bytes, allow)
            rename(game, original(folder))
            rename(changed, game)
        } catch (e: IOException) { restore(folder); throw e }
    }

    /** Puts the game's own file back. The game must not run. */
    fun restore(folder: File) {
        val original = original(folder)
        val game = File(folder, GAME)
        if (original.isFile) rename(original, game)
        else if (game.isFile && Elf(game.readBytes()).needed.any { it in Apk.LIBRARIES }) return // a VR copy
        for (name in Apk.LIBRARIES + "$GAME.vr") File(folder, name).let { if (it.exists() && !it.delete()) throw IOException("$it cannot be removed") }
    }

    private fun write(file: File, bytes: ByteArray, allow: (File) -> Unit) {
        FileOutputStream(file).use { it.write(bytes); it.fd.sync() }
        allow(file)
    }

    private fun rename(from: File, to: File) { if (!from.renameTo(to)) throw IOException("$from cannot be renamed") }
}
