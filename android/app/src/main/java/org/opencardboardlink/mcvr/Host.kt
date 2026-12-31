package org.opencardboardlink.mcvr

import android.content.*
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import java.io.IOException
import java.io.PrintWriter
import java.net.*

/**
 * Does the helper's work without root, for a VR copy of the game ([Apk]): waits for the game's side, gives it the settings, and
 * makes one controller of all. The events come from the game's side and go back to it, as only the window in front gets any.
 */
class Host(private val context: Context, private val options: Options, private val say: (String) -> Unit) : InputManager.InputDeviceListener {
    private val mixer = Mixer(options, ::leave) { game?.println(it) } // under its own lock, as are the next three
    private val pads = LinkedHashMap<Int, WindowPad>()
    private var shown = 0 // the controller whose number the game sees
    private var events = XboxEvents()
    @Volatile private var game: PrintWriter? = null
    @Volatile private var ended = false
    @Volatile private var connection: Socket? = null
    @Volatile private var server: ServerSocket? = null
    private val main = Handler(Looper.getMainLooper())

    /** Opens the game and stays until it has ended. */
    fun run() {
        val input = context.getSystemService(Context.INPUT_SERVICE) as InputManager
        val server = listen() ?: throw IOException("another copy of it is still running. Try again")
        this.server = server
        input.registerInputDeviceListener(this, main)
        val player = Thread { play() }.apply { start() }
        try {
            val started = SystemClock.elapsedRealtime()
            main.post { open(Intent().setComponent(ComponentName.unflattenFromString(options.component))) }
            server.soTimeout = 1000
            var seen = 0L // when the game was last connected
            while (!ended) {
                val now = SystemClock.elapsedRealtime()
                if (game != null) seen = now
                if (seen == 0L && now - started > 60_000) throw IOException("the game runs, but VR did not start in it. See the guide's section on problems")
                if (seen != 0L && now - seen > 5000) break
                val client = try { server.accept() } catch (e: SocketTimeoutException) { continue } catch (e: SocketException) { break }
                if (uidOf(client.port) != options.gameUid) { client.close(); continue }
                Thread { try { client.use(::talk) } catch (e: IOException) { android.util.Log.i("MinecraftVR", "$e") } }.start()
            }
        } finally {
            ended = true
            input.unregisterInputDeviceListener(this)
            server.close()
            connection?.close() // the game gets its controllers back
            player.join()
        }
    }

    fun stop() { ended = true; try { server?.close() } catch (e: IOException) { android.util.Log.i("MinecraftVR", "$e") } }

    private fun listen(): ServerSocket? {
        for (attempt in 1..20) try { return ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress("127.0.0.1", PORT), 4) } } catch (e: BindException) { Thread.sleep(100) }
        return null
    }

    private fun talk(client: Socket) {
        client.tcpNoDelay = true
        val lines = client.getInputStream().bufferedReader()
        if (lines.readLine() != FROM_GAME) return
        connection = client
        if (ended) return
        val out = PrintWriter(client.getOutputStream(), true)
        for (setting in options.settings) out.println("S $setting")
        out.println("I")
        synchronized(mixer) { events = XboxEvents(); out.println("D $shown"); game = out }
        say("VR is on")
        try {
            while (true) {
                val line = lines.readLine() ?: break
                if (line.startsWith("L ")) synchronized(mixer) { mixer.aim(line, SystemClock.uptimeMillis()) } else controller(line)
            }
        } finally { synchronized(mixer) { if (game === out) { game = null; pads.keys.toList().forEach(::remove) } } }
    }

    private fun controller(line: String) {
        val id = line.split(" ").getOrNull(1)?.toIntOrNull() ?: return
        synchronized(mixer) {
            val pad = pads.getOrPut(id) {
                val device = InputDevice.getDevice(id)
                if (pads.isEmpty()) show(id)
                WindowPad(device?.name ?: "", device?.vendorId ?: 0, device?.productId ?: 0, device?.hasKeys(KeyEvent.KEYCODE_BUTTON_C)?.get(0) == true)
            }
            pad.line(line)?.let { mixer.pad("$id", it) }
        }
    }

    /** From now on the game's controller has the number of this real one, so that the game finds it among Android's. */
    private fun show(id: Int) { shown = id; events = XboxEvents(); game?.println("D $id") }

    private fun remove(id: Int) {
        if (pads.remove(id) == null) return
        mixer.pad("$id", null)
        if (id == shown) show(pads.keys.firstOrNull() ?: 0) // also lets go of all buttons
    }

    private fun play() {
        while (!ended) {
            synchronized(mixer) {
                val state = mixer.mix(SystemClock.uptimeMillis())
                val out = game
                if (out != null && pads.isNotEmpty()) {
                    val changes = events.of(state)
                    if (changes.isNotEmpty()) out.println("E " + changes.joinToString(" "))
                }
            }
            Thread.sleep(8)
        }
    }

    private fun leave() {
        main.post {
            open(context.packageManager.getLaunchIntentForPackage("org.opencardboardlink") ?: Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        }
    }

    private fun open(intent: Intent) {
        try { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (e: ActivityNotFoundException) { say("Android could not open it: ${e.message}") } catch (e: SecurityException) { say("Android could not open it: ${e.message}") }
    }

    override fun onInputDeviceAdded(id: Int) {}
    override fun onInputDeviceChanged(id: Int) {}
    override fun onInputDeviceRemoved(id: Int) { Thread { synchronized(mixer) { remove(id) } }.start() } // may write to the game's side
}
