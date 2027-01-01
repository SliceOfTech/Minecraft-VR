package org.opencardboardlink.mcvr

import java.io.*
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.X509Certificate
import java.util.zip.*

/**
 * Makes the VR copy of the user's own game: the same files, with our libraries added and the game's library asking for them. The
 * purchase check, the sign-in and everything else stay as they are. The copy needs a signature, which cannot be Mojang's.
 * No Android dependencies, so it is unit tested.
 */
object Apk {
    const val GAME_LIBRARY = "lib/armeabi-v7a/libminecraftpe.so"
    /** What stands in for what. See CMakeLists.txt. */
    val NAMES = mapOf("libGLESv2.so" to "libGLESvr.so", "libGLESv3.so" to "libGLESvr.so", "libEGL.so" to "libEGv.so", "libandroid.so" to "libandroiv.so")
    val LIBRARIES = listOf("libGLESvr.so", "libEGv.so", "libandroiv.so")
    private const val LARGEST_LIBRARY = 200_000_000L

    /** Signs with [key]. [ours] gives our libraries by name. [progress] goes from 0 to 1. */
    fun patch(from: File, to: File, ours: (String) -> ByteArray, key: PrivateKey, certificate: X509Certificate, progress: (Float) -> Unit = {}) {
        ZipFile(from).use { zip ->
            val entries = zip.entries().toList().filter { !it.isDirectory }
            val again = isCopy(entries.map { it.name }) // an update of our libraries
            if (entries.map { it.name }.toSet().size != entries.size) throw IOException("the APK has two files of one name")
            val library = zip.getEntry(GAME_LIBRARY) ?: throw IOException("this APK has no $GAME_LIBRARY")
            if (library.size !in 1..LARGEST_LIBRARY) throw IOException("the game's library is too large")
            val game = ByteArray(library.size.toInt()).also { bytes -> zip.getInputStream(library).use { DataInputStream(it).readFully(bytes) } }
            val elf = Elf(game)
            if (!again) change(elf) else if (LIBRARIES[0] !in elf.needed) throw IOException("this VR copy is damaged")
            val sums = LinkedHashMap<String, String>()
            FileOutputStream(to).use { file ->
                val out = Writer(file)
                val total = entries.sumOf { it.size.coerceAtLeast(0) }.coerceAtLeast(1).toFloat()
                var done = 0L
                for (entry in entries) {
                    done += entry.size.coerceAtLeast(0)
                    // Without the other kinds of processors, Android takes this one.
                    if (isSignature(entry.name) || entry.name in OURS || entry.name.startsWith("lib/") && !entry.name.startsWith("lib/armeabi-v7a/")) continue
                    val stored = entry.method == ZipEntry.STORED
                    sums[entry.name] = if (entry.name == GAME_LIBRARY) out.add(entry.name, game.inputStream(), stored, game.size.toLong(), crc(game))
                        else zip.getInputStream(entry).use { out.add(entry.name, it, stored, entry.size, entry.crc) }
                    progress(done / total)
                }
                for (name in LIBRARIES) {
                    val content = ours(name)
                    sums["lib/armeabi-v7a/$name"] = out.add("lib/armeabi-v7a/$name", content.inputStream(), false, content.size.toLong(), crc(content))
                }
                for ((name, content) in Signing.files(sums, key, certificate)) out.add(name, content.inputStream(), false, content.size.toLong(), crc(content))
                out.finish()
            }
        }
    }

    /** Has the game's library ask for ours. */
    fun change(game: Elf) {
        // Some versions do not name OpenGL, such as 1.1.5: they ask EGL for its functions.
        if ("libEGL.so" !in game.needed) throw IOException("this version draws in another way. It asks for " + game.needed.joinToString())
        game.rename(NAMES)
    }

    private val OURS = LIBRARIES.map { "lib/armeabi-v7a/$it" }.toSet()
    private fun isCopy(names: List<String>) = names.any { it in OURS }
    /** Whether it has been through [patch] before. */
    fun isCopy(apk: File) = ZipFile(apk).use { zip -> isCopy(zip.entries().toList().map { it.name }) }

    private fun isSignature(name: String) = Regex("META-INF/(MANIFEST\\.MF|SIG-.*|.*\\.(SF|RSA|DSA|EC))", RegexOption.IGNORE_CASE).matches(name)

    private fun crc(bytes: ByteArray) = CRC32().apply { update(bytes) }.value

    /** Writes a ZIP file. Files that are not compressed start at multiples of 4, so that Android can use them in place. */
    private class Writer(file: OutputStream) {
        private var written = 0L
        private val counter = object : FilterOutputStream(BufferedOutputStream(file, 1 shl 16)) {
            override fun write(b: Int) { out.write(b); written++ }
            override fun write(b: ByteArray, from: Int, count: Int) { out.write(b, from, count); written += count }
        }
        private val zip = ZipOutputStream(counter).apply { setLevel(Deflater.BEST_SPEED) }

        /** Returns the content's SHA-256 for the signature. */
        fun add(name: String, content: InputStream, stored: Boolean, size: Long, crc: Long): String {
            val entry = ZipEntry(name)
            entry.time = 315_619_200_000L + 86_400_000L * 366 // the same for all, after 1980 in all time zones
            if (stored) {
                entry.method = ZipEntry.STORED
                entry.size = size
                entry.compressedSize = size
                entry.crc = crc
                val start = written + 30 + name.toByteArray().size
                // An extra field has a head of 4 bytes. The number is the one that Android's own tool uses for this.
                val padding = ((4 - (start + 6) % 4) % 4).toInt()
                entry.extra = ByteArray(6 + padding).also { it[0] = 0x35; it[1] = 0xd9.toByte(); it[2] = (2 + padding).toByte(); it[4] = 4 }
            }
            zip.putNextEntry(entry)
            val sum = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(1 shl 16)
            while (true) { val n = content.read(buffer); if (n < 0) break; sum.update(buffer, 0, n); zip.write(buffer, 0, n) }
            zip.closeEntry()
            zip.flush()
            return base64(sum.digest())
        }

        fun finish() { zip.finish(); zip.flush() }
    }
}

/** java.util.Base64 is not there before Android 8, and android.util.Base64 not in unit tests. */
internal fun base64(bytes: ByteArray): String {
    val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    val out = StringBuilder()
    for (i in bytes.indices step 3) {
        fun at(n: Int) = if (i + n < bytes.size) bytes[i + n].toInt() and 0xff else 0
        val value = at(0) shl 16 or (at(1) shl 8) or at(2)
        for (n in 0..3) out.append(if (i + n > bytes.size) '=' else letters[value shr (18 - 6 * n) and 63])
    }
    return out.toString()
}

/** The signature of a JAR file, which Android takes for apps that target up to Android 10. */
object Signing {
    /** The three files to add. [sums] are the base64 SHA-256 of the others. */
    fun files(sums: Map<String, String>, key: PrivateKey, certificate: X509Certificate): Map<String, ByteArray> {
        fun sum(text: String) = base64(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
        val head = "Manifest-Version: 1.0\r\nCreated-By: Minecraft VR\r\n\r\n"
        val sections = sums.map { (name, sum) -> name to line("Name: $name") + "SHA-256-Digest: $sum\r\n\r\n" }
        val manifest = head + sections.joinToString("") { it.second }
        val signed = ("Signature-Version: 1.0\r\nCreated-By: Minecraft VR\r\nSHA-256-Digest-Manifest: ${sum(manifest)}\r\n\r\n" +
            sections.joinToString("") { (name, text) -> line("Name: $name") + "SHA-256-Digest: ${sum(text)}\r\n\r\n" }).toByteArray()
        val signature = Signature.getInstance("SHA256withRSA").run { initSign(key); update(signed); sign() }
        return linkedMapOf("META-INF/MANIFEST.MF" to manifest.toByteArray(), "META-INF/CERT.SF" to signed, "META-INF/CERT.RSA" to pkcs7(signature, certificate))
    }

    /** At most 72 bytes in a line; the next one goes on after a space. */
    private fun line(text: String): String {
        val bytes = text.toByteArray()
        val out = ByteArrayOutputStream()
        var at = 0
        while (at < bytes.size) {
            if (at > 0) out.write("\r\n ".toByteArray())
            val count = minOf(if (at == 0) 70 else 69, bytes.size - at)
            out.write(bytes, at, count)
            at += count
        }
        return out.toString("UTF-8") + "\r\n"
    }

    /** A SignedData message (RFC 2315) without the signed data itself. */
    private fun pkcs7(signature: ByteArray, certificate: X509Certificate): ByteArray {
        fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val size = parts.sumOf { it.size }
            val length = when {
                size < 0x80 -> byteArrayOf(size.toByte())
                size < 0x100 -> byteArrayOf(0x81.toByte(), size.toByte())
                size < 0x10000 -> byteArrayOf(0x82.toByte(), (size shr 8).toByte(), size.toByte())
                else -> byteArrayOf(0x83.toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte())
            }
            return parts.fold(byteArrayOf(tag.toByte()) + length) { all, part -> all + part }
        }
        fun id(vararg bytes: Int) = der(6, ByteArray(bytes.size) { bytes[it].toByte() })
        val none = der(5)
        val sha256 = der(0x30, id(0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x02, 0x01), none)
        val rsa = der(0x30, id(0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x01), none)
        val data = id(0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x07, 0x01)
        val signedData = id(0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x07, 0x02)
        val one = der(2, byteArrayOf(1))
        val signer = der(0x30, one, der(0x30, certificate.issuerX500Principal.encoded, der(2, certificate.serialNumber.toByteArray())), sha256, rsa, der(4, signature))
        return der(0x30, signedData, der(0xa0, der(0x30, one, der(0x31, sha256), der(0x30, data), der(0xa0, certificate.encoded), der(0x31, signer))))
    }
}
