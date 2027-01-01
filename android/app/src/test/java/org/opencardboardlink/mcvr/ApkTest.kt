package org.opencardboardlink.mcvr

import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.jar.JarFile
import java.util.zip.*

class ApkTest {
    @get:Rule val folder = TemporaryFolder()

    /** The smallest library that asks for others: a head, two segments, a dynamic part and names. */
    private fun library(vararg needed: String, machine: Int = 40): ByteArray {
        val names = "\u0000" + needed.joinToString("") { it + "\u0000" }
        val out = ByteBuffer.allocate(400 + names.length).order(ByteOrder.LITTLE_ENDIAN)
        out.putInt(0, 0x464c457f); out.put(4, 1); out.put(5, 1)
        out.putShort(18, machine.toShort()); out.putInt(28, 52); out.putShort(44, 2)
        // Loaded at 0x1000 and up, to see that addresses are not taken for places in the file.
        for ((i, v) in listOf(1, 0, 0x1000, 0, 400 + names.length).withIndex()) out.putInt(52 + i * 4, v)
        for ((i, v) in listOf(2, 200, 0x1000 + 200, 0, 8 * (needed.size + 2)).withIndex()) out.putInt(84 + i * 4, v)
        var at = 200
        var name = 1
        for (n in needed) { out.putInt(at, 1); out.putInt(at + 4, name); at += 8; name += n.length + 1 }
        out.putInt(at, 5); out.putInt(at + 4, 0x1000 + 400)
        out.position(400); out.put(names.toByteArray())
        return out.array()
    }

    @Test fun libraryAsksForOurs() {
        val bytes = library("liblog.so", "libEGL.so", "libGLESv2.so", "libandroid.so", "libc.so")
        val before = bytes.copyOf()
        val elf = Elf(bytes)
        assertEquals(setOf("libEGL.so", "libGLESv2.so", "libandroid.so"), elf.rename(Apk.NAMES))
        assertEquals(listOf("liblog.so", "libEGv.so", "libGLESvr.so", "libandroiv.so", "libc.so"), Elf(bytes).needed)
        assertEquals(before.size, bytes.size)
        assertEquals(3, bytes.indices.count { bytes[it] != before[it] }) // L, 2 and d
    }

    @Test fun minecraft115() {
        // What its library asks for, as read on a Galaxy Note 4.
        val elf = Elf(library("libfmod.so", "liblog.so", "libandroid.so", "libEGL.so", "libOpenSLES.so", "libm.so", "libdl.so", "libc.so"))
        Apk.change(elf)
        assertEquals(listOf("libfmod.so", "liblog.so", "libandroiv.so", "libEGv.so", "libOpenSLES.so", "libm.so", "libdl.so", "libc.so"), elf.needed)
    }

    @Test fun damagedLibrariesAreRefused() {
        fun refused(bytes: ByteArray) = try { Elf(bytes).rename(Apk.NAMES); false } catch (e: IOException) { true }
        assertTrue(refused(ByteArray(10)))
        assertTrue(refused(library("libEGL.so", machine = 62)))
        val good = library("libEGL.so", "libGLESv2.so")
        for (at in listOf(28, 56, 60, 88, 204, 212, 220)) for (value in listOf(-1, Int.MAX_VALUE, Int.MIN_VALUE))
            try { Elf(good.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(at, value) }).rename(Apk.NAMES) } catch (e: IOException) {} // and nothing else
    }

    private fun key(): Pair<PrivateKey, X509Certificate> {
        val file = File(folder.root, "keys")
        val made = ProcessBuilder(File(System.getProperty("java.home"), "bin/keytool").path, "-genkeypair", "-keystore", file.path, "-storetype", "PKCS12",
            "-storepass", "secret", "-alias", "a", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Test", "-validity", "9999").redirectErrorStream(true).start()
        made.inputStream.readBytes()
        assumeTrue(made.waitFor() == 0)
        val store = KeyStore.getInstance("PKCS12").apply { file.inputStream().use { load(it, "secret".toCharArray()) } }
        return store.getKey("a", "secret".toCharArray()) as PrivateKey to store.getCertificate("a") as X509Certificate
    }

    private fun game(library: ByteArray): File {
        val file = File(folder.root, "game.apk")
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(name: String, content: ByteArray, stored: Boolean = false) {
                zip.putNextEntry(ZipEntry(name).apply {
                    if (stored) { method = ZipEntry.STORED; size = content.size.toLong(); crc = CRC32().apply { update(content) }.value }
                })
                zip.write(content); zip.closeEntry()
            }
            add("META-INF/MANIFEST.MF", "old".toByteArray()); add("META-INF/MOJANG.RSA", "old".toByteArray()); add("META-INF/services/x", "kept".toByteArray())
            add("AndroidManifest.xml", "manifest".toByteArray()); add("classes.dex", ByteArray(3000) { it.toByte() })
            add("resources.arsc", ByteArray(1001) { it.toByte() }, true); add("assets/a", ByteArray(3), true); add("assets/sound.ogg", ByteArray(777) { 7 }, true)
            add("assets/" + "a very long name with \u00e4 ".repeat(6), byteArrayOf(1))
            add(Apk.GAME_LIBRARY, library); add("lib/x86/libminecraftpe.so", byteArrayOf(1))
        }
        return file
    }

    @Test fun copyIsTheSameGameWithOurLibraries() {
        val (key, certificate) = key()
        val from = game(library("libEGL.so", "libGLESv2.so", "libandroid.so"))
        val to = File(folder.root, "vr.apk")
        Apk.patch(from, to, { it.toByteArray() }, key, certificate)
        System.getenv("KEEP_APK")?.let { to.copyTo(File(it), true) }
        ZipFile(from).use { old -> ZipFile(to).use { new ->
            fun content(zip: ZipFile, name: String) = zip.getEntry(name)?.let { zip.getInputStream(it).readBytes() }
            for (entry in old.entries()) when {
                entry.name == "META-INF/MOJANG.RSA" || entry.name.startsWith("lib/x86") -> assertNull(new.getEntry(entry.name))
                entry.name == "META-INF/MANIFEST.MF" || entry.name == Apk.GAME_LIBRARY -> {}
                else -> { assertArrayEquals(entry.name, content(old, entry.name), content(new, entry.name)); assertEquals(entry.method, new.getEntry(entry.name).method) }
            }
            assertEquals(listOf("libEGv.so", "libGLESvr.so", "libandroiv.so"), Elf(content(new, Apk.GAME_LIBRARY)!!).needed)
            for (name in Apk.LIBRARIES) assertEquals(name, String(content(new, "lib/armeabi-v7a/$name")!!))
        } }
        // Java checks a file's signature while it is read.
        JarFile(to, true).use { jar -> for (entry in jar.entries()) {
            jar.getInputStream(entry).readBytes()
            if (!entry.name.startsWith("META-INF/")) assertArrayEquals(entry.name, certificate.encoded, entry.certificates.single().encoded)
        } }
        // Our libraries can be renewed in a copy. Other games are refused.
        val again = File(folder.root, "again.apk")
        assertTrue(Apk.isCopy(to) && !Apk.isCopy(from))
        Apk.patch(to, again, { "new $it".toByteArray() }, key, certificate)
        ZipFile(again).use { assertEquals("new libEGv.so", String(it.getInputStream(it.getEntry("lib/armeabi-v7a/libEGv.so")).readBytes())) }
        fun refused(file: File) = try { Apk.patch(file, File(folder.root, "no.apk"), { ByteArray(1) }, key, certificate); false } catch (e: IOException) { true }
        assertTrue(refused(game(library("libc.so"))))
    }

    @Test fun base64AsJava() {
        for (n in 0..40) { val b = ByteArray(n) { (it * 37 - 5).toByte() }; assertEquals(java.util.Base64.getEncoder().encodeToString(b), base64(b)) }
    }

    @Test fun installedGameIsChangedAndPutBack() {
        val ours = folder.newFolder("ours")
        for (name in Apk.LIBRARIES) File(ours, name).writeText(name)
        val game = folder.newFolder("game")
        val file = File(game, "libminecraftpe.so")
        val before = library("libEGL.so", "libGLESv2.so", "libandroid.so")
        file.writeBytes(before)
        File(game, "libfmod.so").writeText("other")
        val allowed = ArrayList<String>()
        for (round in 0..1) { // the second as after a helper that was killed
            InPlace.put(game, ours) { allowed += it.name }
            assertEquals(listOf("libEGv.so", "libGLESvr.so", "libandroiv.so"), Elf(file.readBytes()).needed)
            assertArrayEquals(before, InPlace.original(game).readBytes())
        }
        assertEquals(4, allowed.toSet().size)
        // Stopped between the two renames.
        file.delete()
        InPlace.restore(game)
        assertArrayEquals(before, file.readBytes())
        assertEquals(setOf("libminecraftpe.so", "libfmod.so"), game.list()!!.toSet())
        // One that does not fit stays as it is, and so does a VR copy.
        for (other in listOf(library("libc.so"), library("libGLESvr.so"))) {
            file.writeBytes(other)
            try { InPlace.put(game, ours) {}; fail() } catch (e: IOException) {}
            InPlace.restore(game)
            assertArrayEquals(other, file.readBytes())
        }
        assertEquals(2, game.list()!!.size)
    }
}
