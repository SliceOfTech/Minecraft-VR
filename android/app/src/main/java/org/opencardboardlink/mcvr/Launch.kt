package org.opencardboardlink.mcvr

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Environment
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

/** The user's choices and what the phone has, put together for the helper. */
class Launch(private val context: Context) {
    val settings: SharedPreferences = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var problem: String? = null
        private set
    /** What the start screen says about the game. */
    var about = ""
        private set
    var options: Options? = null
        private set
    val copy = VrCopy(context)
    /** Which game is installed: only a VR copy can be played without root. */
    val installed = copy.installed()

    init { options = prepare() }

    private fun prepare(): Options? {
        val packages = context.packageManager
        val info = try { packages.getPackageInfo(Game.PACKAGE, 0) } catch (e: PackageManager.NameNotFoundException) {
            about = "Minecraft is not installed. Install an old version that you bought: see the guide."
            problem = about
            return null
        }
        val app = info.applicationInfo
        val fit = Game.fit(info.versionName)
        about = Game.explain(fit, info.versionName) + when (installed) {
            VrCopy.State.COPY -> " It is your VR copy."
            VrCopy.State.OLD_COPY -> " It is a VR copy from another version of this app. Make and install it again."
            else -> ""
        }
        val folder = app?.nativeLibraryDir
        val component = packages.getLaunchIntentForPackage(Game.PACKAGE)?.component?.flattenToString()
        problem = when {
            fit == Game.Fit.NEW_RENDERER || fit == Game.Fit.NO_CONTROLLERS -> about
            app == null || component == null -> "Android cannot start Minecraft"
            folder == null || File(folder).name != "arm" -> "This Minecraft is not for 32-bit ARM. Install the armeabi-v7a one."
            else -> null
        }
        if (problem != null) { if (problem != about) about += " $problem"; return null }
        return Options("${SystemClock.elapsedRealtimeNanos()}", component!!, app!!.uid, context.applicationInfo.uid, context.applicationInfo.nativeLibraryDir, folder!!,
            settings.getInt("snap", 45), settings.getBoolean("swing", true), settings.getBoolean("leftHanded", false), values())
    }

    fun viewer(): Viewer = when (settings.getString("viewer", "v2")) {
        "v1" -> Viewer.CARDBOARD_V1
        "file" -> savedViewer() ?: Viewer.CARDBOARD_V2
        else -> Viewer.CARDBOARD_V2
    }

    /** The viewer that Cardboard apps have set up on this phone, or null. */
    @Suppress("DEPRECATION")
    fun savedViewer(): Viewer? = try {
        val file = File(Environment.getExternalStorageDirectory(), Viewer.FILE)
        if (file.length() in 1..Viewer.MAX_FILE.toLong()) Viewer.fromFile(file.readBytes()) else null
    } catch (e: IOException) { null } catch (e: SecurityException) { null }

    @Suppress("DEPRECATION")
    private fun values(): List<String> {
        val metrics = DisplayMetrics()
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val upright = metrics.widthPixels < metrics.heightPixels
        val screen = ScreenSize.of(max(metrics.widthPixels, metrics.heightPixels), min(metrics.widthPixels, metrics.heightPixels),
            if (upright) metrics.ydpi else metrics.xdpi, if (upright) metrics.xdpi else metrics.ydpi, metrics.densityDpi)
        return Settings.values(screen, viewer(), settings.getInt("lens", 100) / 100f, settings.getInt("sharpness", 60) / 100f,
            settings.getBoolean("handAim", true))
    }
}

/** No Android dependencies, so it is unit tested. The names are those of config.h. */
object Settings {
    private const val BORDER = 0.003f // from the phone's edge to the lit screen, as Cardboard assumes

    /** [lens] is how much of the viewer's lens correction to apply, and [scale] the resolution, both 0 to 1. */
    fun values(screen: ScreenSize?, viewer: Viewer, lens: Float, scale: Float, handAim: Boolean): List<String> {
        val values = ArrayList<String>()
        if (screen != null) { values += "screenWidth=${screen.width}"; values += "screenHeight=${screen.height}" }
        val height = screen?.height ?: 0.0706f
        val lensHeight = when (viewer.alignment) {
            Viewer.Alignment.BOTTOM -> viewer.trayToLens - BORDER
            Viewer.Alignment.CENTER -> height / 2
            Viewer.Alignment.TOP -> height - viewer.trayToLens + BORDER
        }
        values += "screenToLens=${viewer.screenToLens}"
        values += "betweenLenses=${viewer.betweenLenses}"
        values += "lensHeight=$lensHeight"
        values += "fov=${viewer.fov.max()}"
        values += "k1=${(viewer.distortion.getOrNull(0) ?: 0f) * lens}"
        values += "k2=${(viewer.distortion.getOrNull(1) ?: 0f) * lens}"
        values += "scale=$scale"
        values += "handAim=${if (handAim) 1 else 0}"
        return values
    }
}
