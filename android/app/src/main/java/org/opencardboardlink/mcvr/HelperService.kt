package org.opencardboardlink.mcvr

import android.app.*
import android.content.Context
import android.content.Intent
import android.os.*
import android.util.Log
import android.widget.Toast
import java.io.IOException
import java.io.PrintWriter
import java.net.Socket

/**
 * Runs [Host] for a VR copy of the game, or else starts the helper as root. Stays while the game runs: up to Android 11 only an app can give a Joy-Con the command that switches its
 * motion on ([JoyConRadio]), and the game covers this one meanwhile.
 */
class HelperService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var radio: JoyConRadio
    private var worker: Thread? = null
    private var host: Host? = null // main thread only
    private var alone = 0 // seconds with one Joy-Con of the pair
    private val check = object : Runnable { override fun run() { radio.check(); pair(); main.postDelayed(this, 1000) } }

    /** Half of the buttons are on each, and a missing one looks like a fault of the game. Says so once each time. */
    private fun pair() {
        val present = radio.present()
        val one = (present - JoyCon.PRO).singleOrNull()
        alone = if (one == null) 0 else alone + 1
        if (alone == 8) say(if (one == JoyCon.LEFT) "Only the left Joy-Con is connected. A and B are on the right one: press a button on it"
            else "Only the right Joy-Con is connected. The stick for walking is on the left one: press a button on it")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        radio = JoyConRadio(applicationContext) { Log.i(TAG, "${it.title} is connected") }
        val open = PendingIntent.getActivity(this, 0, Intent(this, StartActivity::class.java), 0)
        @Suppress("DEPRECATION")
        val note = Notification.Builder(this).setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(getString(R.string.app_name))
            .setContentText("The game runs in VR").setContentIntent(open).build()
        startForeground(1, note)
        check.run()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        val arguments = intent?.getStringArrayExtra(ARGUMENTS)
        if (arguments == null) { stopSelf(); return START_NOT_STICKY }
        host?.stop()
        val host = if (intent.getBooleanExtra(ROOT, false)) null else Host(this, Options.parse(arguments), ::say)
        this.host = host
        worker = Thread { // an earlier one ends when the new helper ends the old one
            val self = Thread.currentThread()
            val problem = try { if (host != null) { host.run(); null } else run(arguments) } catch (e: IOException) { "VR could not start: ${e.message}" }
            if (problem != null) say(problem)
            main.post { if (worker === self) stopSelf() }
        }.apply { start() }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacks(check)
        host?.stop()
        radio.stop()
    }

    /** Starts the helper and listens to it until it ends. Returns a problem, or null. */
    private fun run(arguments: Array<String>): String? {
        val command = "CLASSPATH=${Options.quote(packageCodePath)} app_process /system/bin ${Helper::class.java.name} " +
            arguments.joinToString(" ") { Options.quote(it) } + " 2>&1"
        val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
        // Its input stays open: some versions of su end when it closes.
        val said = StringBuilder()
        val reader = Thread {
            try { process.inputStream.bufferedReader().forEachLine { Log.i(TAG, it); if (said.length < 500) said.append(it).append(' ') } } catch (e: IOException) { Log.i(TAG, "$e") }
        }.apply { start() }
        var socket: Socket? = null
        for (i in 0 until 300) { // the user may have to allow root first
            socket = connect(arguments[0])
            if (socket != null) break
            if (!reader.isAlive) return "Root was refused, or the helper stopped: $said"
            Thread.sleep(100)
        }
        if (socket == null) return "The helper did not answer"
        socket.use {
            try {
                it.getInputStream().bufferedReader().forEachLine { line ->
                    when {
                        line.startsWith("H ") -> main.post { radio.send(line) }
                        line == "L" -> logFile().writeText("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${Build.DISPLAY}, started with root\n")
                        line.startsWith("L ") -> logFile().appendText(line.drop(2) + "\n")
                        line.startsWith("S ") -> say(line.drop(2))
                    }
                }
            } catch (e: IOException) { Log.i(TAG, "$e") } // the helper has ended
        }
        return null
    }

    /** Connects to the helper of this [session], or returns null: an earlier one may still be ending. */
    private fun connect(session: String): Socket? {
        val socket = try { Socket("127.0.0.1", PORT) } catch (e: IOException) { return null }
        try {
            socket.soTimeout = 2000
            PrintWriter(socket.getOutputStream(), true).println(FROM_APP)
            // Byte by byte, so that nothing of what follows is lost in a buffer.
            val line = StringBuilder()
            while (line.length < 100) { val c = socket.getInputStream().read(); if (c < 0 || c == '\n'.code) break; line.append(c.toChar()) }
            socket.soTimeout = 0
            if (line.toString() == "V $session") return socket
        } catch (e: IOException) { Log.i(TAG, "$e") }
        socket.close()
        return null
    }

    private fun logFile() = logFile(this)

    private fun say(text: String) {
        Log.i(TAG, text)
        main.post { last = text; Toast.makeText(this, text, Toast.LENGTH_LONG).show() }
    }

    companion object {
        private const val TAG = "MinecraftVR"
        private const val ARGUMENTS = "arguments"
        private const val ROOT = "root"
        /** The last message, for the start screen. Main thread only. */
        var last: String? = null
            private set

        /** What Android logged about the last start with root. */
        fun logFile(context: Context) = java.io.File(context.filesDir, "start.log")

        fun start(context: Context, options: Options, root: Boolean) {
            context.startService(Intent(context, HelperService::class.java).putExtra(ARGUMENTS, options.arguments().toTypedArray()).putExtra(ROOT, root))
        }
    }
}
