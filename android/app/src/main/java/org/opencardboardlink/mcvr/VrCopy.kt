package org.opencardboardlink.mcvr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.*
import java.util.zip.ZipFile
import javax.security.auth.x500.X500Principal

/** Makes and installs the VR copy of the user's game, for phones without root. See [Apk]. Not on the main thread, except [remove] and [install]. */
@Suppress("DEPRECATION")
class VrCopy(private val context: Context) {
    private val storage = Environment.getExternalStorageDirectory()
    private val folder = File(storage, "MinecraftVR")
    val copy = File(folder, "Minecraft-VR.apk")

    enum class State { NONE, ORIGINAL, COPY, OLD_COPY }

    /** What is installed. */
    fun installed(): State {
        val app = try { context.packageManager.getApplicationInfo(Game.PACKAGE, 0) } catch (e: PackageManager.NameNotFoundException) { return State.NONE }
        val theirs = File(app.nativeLibraryDir, Apk.LIBRARIES[0])
        if (!theirs.exists() || InPlace.original(File(app.nativeLibraryDir)).exists()) return State.ORIGINAL // the second while played with root
        val current = Apk.LIBRARIES.all { val file = File(app.nativeLibraryDir, it); file.length() == ours(it).length() && file.readBytes().contentEquals(ours(it).readBytes()) }
        return if (current) State.COPY else State.OLD_COPY
    }

    private fun ours(name: String) = File(context.applicationInfo.nativeLibraryDir, name)

    /** Saves the worlds and the original, and makes the copy from [picked] or else from the installed game. Returns what it did. */
    fun make(picked: Uri?, tell: (String) -> Unit): String {
        if (!folder.isDirectory && !folder.mkdirs()) throw IOException("the folder MinecraftVR cannot be made. Allow storage")
        copy.delete()
        val packages = context.packageManager
        val temporary = File(folder, "original.part")
        try {
            tell("Saving the original…")
            if (picked != null) (context.contentResolver.openInputStream(picked) ?: throw IOException("the file cannot be read")).use { from -> temporary.outputStream().use { from.copyTo(it) } }
            else {
                val app = try { packages.getApplicationInfo(Game.PACKAGE, 0) } catch (e: PackageManager.NameNotFoundException) { throw IOException("Minecraft is not installed. Choose its APK file") }
                if (app.splitSourceDirs?.isNotEmpty() == true) throw IOException("this Minecraft is installed in parts, which is not supported")
                room(File(app.sourceDir).length() * 3)
                File(app.sourceDir).copyTo(temporary, true)
            }
            val info = packages.getPackageArchiveInfo(temporary.path, 0) ?: throw IOException("this is not an app")
            if (info.packageName != Game.PACKAGE) throw IOException("this is not Minecraft but ${info.packageName}")
            val fit = Game.fit(info.versionName)
            if (fit == Game.Fit.NEW_RENDERER || fit == Game.Fit.NO_CONTROLLERS)
                throw IOException("version ${info.versionName} does not fit. It must be 0.12.1 to 1.18.12")
            room(temporary.length() * 2)
            var source = temporary
            if (!Apk.isCopy(temporary)) {
                source = File(folder, "Minecraft-original-${info.versionName.orEmpty().replace(Regex("[^0-9A-Za-z.]"), "_")}.apk")
                if (!temporary.renameTo(source)) throw IOException("the original could not be saved")
            }
            tell("Saving your worlds…")
            val worlds = backUp()
            val (key, certificate) = key()
            val part = File(folder, "copy.part")
            var told = -1
            try {
                Apk.patch(source, part, { ours(it).readBytes() }, key, certificate) { done ->
                    val percent = (done * 100).toInt()
                    if (percent / 5 != told / 5 || told < 0) { told = percent; tell("Making the VR copy: $percent%") }
                }
                if (!part.renameTo(copy)) throw IOException("the VR copy could not be saved")
            } finally { part.delete() }
            return "The VR copy of ${info.versionName} is ready. " + if (worlds > 0) "$worlds files of your worlds and settings are saved in MinecraftVR." else "No worlds were found on the shared storage, so none are saved."
        } finally { temporary.delete() }
    }

    private fun room(bytes: Long) { if (folder.usableSpace < bytes) throw IOException("the storage is too full: ${bytes / 1_000_000} MB are needed") }

    /** Copies the game's folders to a new one. Returns how many files. An original in the game's private storage is out of reach. */
    private fun backUp(): Int {
        val from = listOf(File(storage, "games/com.mojang"), File(storage, "Android/data/${Game.PACKAGE}/files"))
        val files = from.map { root -> root to root.walkTopDown().filter { it.isFile }.toList() }
        val all = files.sumOf { it.second.size }
        if (all == 0) return 0
        room(files.sumOf { (_, list) -> list.sumOf { it.length() } } + 50_000_000)
        val to = File(folder, "worlds-" + SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.US).format(Date()))
        for ((root, list) in files) for (file in list) {
            val target = File(to, "${if (root === from[0]) "shared" else "app"}/${file.relativeTo(root).path}")
            file.copyTo(target)
            if (target.length() != file.length()) throw IOException("a file of your worlds could not be saved: ${file.name}. Close Minecraft first")
        }
        return all
    }

    /** This phone's own key. Android keeps it as long as this app is installed. */
    private fun key(): Pair<PrivateKey, X509Certificate> {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(ALIAS)) {
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 30) }.time
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore").apply {
                initialize(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN).setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256)
                    .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).setCertificateSubject(X500Principal("CN=Minecraft VR copy"))
                    .setCertificateSerialNumber(BigInteger.ONE).setCertificateNotBefore(Date(0)).setCertificateNotAfter(end).build())
            }.generateKeyPair()
        }
        return store.getKey(ALIAS, null) as PrivateKey to store.getCertificate(ALIAS) as X509Certificate
    }

    /** Android asks the user in both. */
    fun remove() = context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${Game.PACKAGE}")))
    fun install() = context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.fromFile(copy), "application/vnd.android.package-archive"))

    private companion object { const val ALIAS = "copy" }
}
