package org.opencardboardlink.mcvr

import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.*
import java.net.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.system.exitProcess

/**
 * Runs as root through app_process while the game is played. Starts the game with the VR library, reads all controllers, and is
 * the one controller that the game sees. Joy-Cons are handled as in OpenCardboardLink's Helper.kt.
 */
object Helper {
    private lateinit var options: Options
    private lateinit var mixer: Mixer // under its own lock
    @Volatile private var game: PrintWriter? = null
    @Volatile private var app: PrintWriter? = null
    @Volatile private var ending = false

    private val open = HashMap<String, Thread>() // devices being read, by path; under its own lock
    private val ordinary = HashMap<JoyCon, String>() // the kernel's devices of Nintendo controllers, under [open]
    private val refused = HashMap<String, Long>() // raw devices without motion, and when to try again; used by the scanner and readers, under [open]
    private val kept = HashMap<String, FileDescriptor>() // raw devices, open as long as they exist; the scanner's

    @JvmStatic fun main(args: Array<String>) {
        options = Options.parse(args)
        System.load("${options.libraries}/libmcvrinput.so")
        mixer = Mixer(options, ::leave) { game?.println(it) }
        val server = listen()
        Thread { serve(server) }.start()
        // The app connects first, so that it hears about problems.
        for (i in 0 until 30) { if (app != null) break; Thread.sleep(100) }
        val pad = Native.createPad(Pad.OWN)
        if (pad < 0) { report("Could not make a controller for the game (error ${-pad})"); end() }
        Thread { while (!ending) { attempt("Looking for controllers") { scan() }; Thread.sleep(2000) } }.start()
        Thread { play(pad) }.start()
        startGame()
        watchGame()
        end()
    }

    private val folder get() = File(options.gameLibraries)

    private fun allow(file: File) {
        try {
            Os.chown(file.path, Process.SYSTEM_UID, Process.SYSTEM_UID)
            Os.chmod(file.path, 493) // rwxr-xr-x
        } catch (e: ErrnoException) { throw IOException("$file: $e") }
        sh("restorecon ${Options.quote(file.path)}")
    }

    private fun startGame() {
        sh("am force-stop ${Game.PACKAGE}")
        try { InPlace.put(folder, File(options.libraries), ::allow) }
        catch (e: IOException) { report("VR could not be added to the game: ${e.message}"); end() }
        val result = sh("am start -n ${Options.quote(options.component)}")
        if ("Error" in result) { report(result.lines().first { "Error" in it }); end() }
    }

    /** Waits until the game has ended. */
    private fun watchGame() {
        val from = SystemClock.elapsedRealtime()
        var seen = false
        var told = false
        var missing = 0
        var connected = false
        while (!ending) {
            Thread.sleep(1000)
            // By its user, as a process that Android starts through a shell may have another name.
            val runs = game != null || File("/proc").listFiles().orEmpty().any {
                it.name.toIntOrNull() != null && try { Os.stat(it.path).st_uid == options.gameUid } catch (e: ErrnoException) { false }
            }
            val waited = SystemClock.elapsedRealtime() - from
            if (runs) { seen = true; missing = 0 } else missing++
            if (game != null) connected = true
            if (!connected && waited > 40_000 && !told) { told = true; saveLog(); report("The game runs, but VR did not start in it. See the guide's section on problems") }
            if (seen && missing >= 3 || !seen && waited > 30_000) {
                saveLog()
                if (!seen) report("The game did not start") else if (!connected) report("The game stopped before VR came on. Press Share the log")
                return
            }
        }
    }

    /** Home was pressed: back to OpenCardboardLink if that is there, or else to the phone's home screen. */
    private fun leave() {
        Thread {
            val vr = "org.opencardboardlink"
            if (sh("pm path $vr").startsWith("package:")) sh("am start -n $vr/.MainActivity") else sh("input keyevent 3")
        }.start()
    }

    private fun end() {
        ending = true
        sh("am force-stop ${Game.PACKAGE}") // it has ended or not started. Its library is exchanged now
        attempt("Putting the game's own library back") { InPlace.restore(folder) }
        val readers = synchronized(open) { open.values.toList() }
        readers.forEach { it.join(800) } // Joy-Cons go back to what Android understands
        app?.println("Q")
        exitProcess(0)
    }

    /** Gives the app what Android has logged about the start. */
    private fun saveLog() = attempt("Reading the log") {
        val lines = StartLog.of(sh("logcat -d -v time -t 5000").lines())
        app?.let { out -> out.println("L"); lines.forEach { out.println("L $it") } }
    }

    private fun report(text: String) { println(text); app?.println("S $text") }

    private fun attempt(what: String, run: () -> Unit) { try { run() } catch (e: Exception) { report("$what failed: $e") } }

    private fun sh(command: String): String {
        val p = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
        return p.inputStream.bufferedReader().readText().also { p.waitFor() }
    }

    // Connections

    /** Takes the port, ending a helper that is still running. */
    private fun listen(): ServerSocket {
        for (process in File("/proc").listFiles().orEmpty()) {
            val pid = process.name.toIntOrNull() ?: continue
            val command = try { File(process, "cmdline").readText() } catch (e: IOException) { continue }
            if (pid != Process.myPid() && command.startsWith("app_process") && Helper::class.java.name in command) Process.killProcess(pid)
        }
        val here = InetAddress.getByName("127.0.0.1")
        for (attempt in 1..20) try { return ServerSocket(PORT, 4, here) } catch (e: BindException) { Thread.sleep(100) }
        return ServerSocket(PORT, 4, here)
    }

    private fun serve(server: ServerSocket) {
        while (true) {
            val client = server.accept()
            val uid = uidOf(client.port)
            if (uid != options.gameUid && uid != options.appUid) { client.close(); continue }
            Thread { try { client.use { talk(it, uid) } } catch (e: IOException) { println(e) } }.start()
        }
    }

    private fun talk(client: Socket, uid: Int) {
        client.tcpNoDelay = true
        val lines = client.getInputStream().bufferedReader()
        val out = PrintWriter(client.getOutputStream(), true)
        val who = lines.readLine()
        if (who == FROM_APP && uid == options.appUid) {
            out.println("V ${options.session}")
            app = out
            try { while (lines.readLine() != null) {} } finally { if (app === out) app = null }
        } else if (who == FROM_GAME && uid == options.gameUid) {
            for (setting in options.settings) out.println("S $setting")
            game = out
            report("VR is on")
            try {
                while (true) {
                    val line = lines.readLine() ?: break
                    if (line.startsWith("L ")) synchronized(mixer) { mixer.aim(line, SystemClock.uptimeMillis()) }
                }
            } finally { if (game === out) game = null }
        }
    }

    // Controllers

    private fun play(pad: Int) {
        val events = XboxEvents()
        while (true) {
            val state = synchronized(mixer) { mixer.mix(SystemClock.uptimeMillis()) }
            val changes = events.of(state)
            if (changes.isNotEmpty() && !Native.emit(pad, changes)) { report("The game's controller stopped working"); return }
            Thread.sleep(8)
        }
    }

    private fun update(name: String, state: PadState?) = synchronized(mixer) { mixer.pad(name, state) }

    private fun scan() {
        val info = sh("getevent -pil")
        val pads = Pad.parse(info)
        for (sensor in MotionDevice.parse(info)) synchronized(open) {
            if (sensor.path !in open && !ending) open[sensor.path] = Thread { readSensor(sensor) }.apply { start() }
        }
        synchronized(open) { ordinary.clear(); for (pad in pads) if (pad.kind != null) ordinary[pad.kind] = pad.path }
        for (pad in pads) synchronized(open) { if (pad.path !in open && !ending) open[pad.path] = Thread { read(pad) }.apply { start() } }
        val raw = rawDevices()
        for (gone in kept.keys - raw.map { it.path }.toSet()) kept.remove(gone)?.let { try { Os.close(it) } catch (e: ErrnoException) { println(e) } }
        // When the last user closes one, older kernels tell Android that nobody reads the controller, and Android drops its input.
        for (device in raw) if (device.path !in kept)
            try { kept[device.path] = Os.open(device.path, OsConstants.O_RDWR, 0) } catch (e: ErrnoException) { println(e) }
        synchronized(open) {
            refused.keys.retainAll(raw.map { it.path })
            refused.values.removeAll { it < SystemClock.uptimeMillis() }
            for (device in raw) if (device.path !in open && device.path !in refused && !ending)
                open[device.path] = Thread { readRaw(device) }.apply { start() }
        }
    }

    /** Reads what the kernel makes of a controller. */
    private fun read(pad: Pad) {
        val reader = PadReader(pad)
        report("${pad.name} is connected")
        events(pad.path, true) { type, code, value -> reader.event(type, code, value)?.let { update(pad.path, it) } }
        update(pad.path, null)
        synchronized(open) { open.remove(pad.path) }
    }

    /** Reads the motion that the kernel's own driver for Nintendo controllers gives. */
    private fun readSensor(sensor: MotionDevice) {
        val kind = JoyCon.named(sensor.name.replace('_', ' '))
        val reader = MotionReader(sensor)
        fun send(line: String) = synchronized(mixer) { mixer.motion(line, SystemClock.uptimeMillis()) }
        if (kind != null) {
            events(sensor.path, false) { type, code, value ->
                reader.event(type, code, value)?.let { send(it.replaceFirst(sensor.name, kind.name)) }
            }
            send("Z ${kind.name}")
        } else while (!ending && File(sensor.path).exists()) Thread.sleep(500)
        synchronized(open) { open.remove(sensor.path) }
    }

    /** Reads an input device until it is disconnected. */
    private fun events(path: String, alone: Boolean, event: (Int, Int, Int) -> Unit) {
        try {
            FileInputStream(path).use { input ->
                if (alone && !Native.grab(number(input.fd))) report("Another app uses the controller too")
                val timeSize = if (Process.is64Bit()) 16 else 8
                val bytes = ByteArray(timeSize + 8)
                val data = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
                val stream = DataInputStream(input)
                val poll = pollFor(input.fd)
                while (!ending) {
                    if (Os.poll(poll, 200) == 0) continue
                    stream.readFully(bytes)
                    event(data.getShort(timeSize).toInt(), data.getShort(timeSize + 2).toInt(), data.getInt(timeSize + 4))
                }
            }
        } catch (e: Exception) { println(e) }
    }

    private fun number(fd: FileDescriptor) =
        FileDescriptor::class.java.getDeclaredField("descriptor").apply { isAccessible = true }.getInt(fd)

    private fun pollFor(fd: FileDescriptor) =
        arrayOf(StructPollfd().apply { this.fd = fd; events = OsConstants.POLLIN.toShort() })

    private class RawDevice(val path: String, val folder: File, val kind: JoyCon)

    /** Nintendo controllers that the kernel's own driver does not have. */
    private fun rawDevices(): List<RawDevice> = File("/sys/class/hidraw").listFiles().orEmpty().mapNotNull { folder ->
        val uevent = try { File(folder, "device/uevent").readText() } catch (e: IOException) { return@mapNotNull null }
        JoyCon.of(uevent)?.takeIf { !JoyCon.hasDriver(uevent) }?.let { RawDevice("/dev/${folder.name}", folder, it) }
    }

    /** Switches a controller's motion on and reads all of it. The kernel's device is silent meanwhile. */
    private fun readRaw(device: RawDevice) {
        var problem: String? = null
        try {
            val fd = Os.open(device.path, OsConstants.O_RDWR, 0)
            try {
                // What was opened may be another controller than what was listed.
                if (JoyCon.of(File(device.folder, "device/uevent").readText()) != device.kind) throw IOException("it has changed")
                problem = follow(device, fd)
            } finally { Os.close(fd) }
        } catch (e: Exception) { problem = e.message ?: "$e" }
        update(device.path, null)
        synchronized(mixer) { mixer.motion("Z ${device.kind.name}", SystemClock.uptimeMillis()) }
        // Mostly it was disconnected, and is gone a moment later. Only one that stays has a problem.
        if (problem != null) Thread.sleep(500)
        synchronized(open) {
            open.remove(device.path)
            if (problem != null && device.folder.exists()) {
                refused[device.path] = SystemClock.uptimeMillis() + 30_000
                report("No motion from the ${device.kind.title}: $problem. Its buttons still work, and you aim with your head")
            }
        }
    }

    /** Returns why it ended, or null. */
    private fun follow(device: RawDevice, fd: FileDescriptor): String? {
        val link = JoyConLink(device.kind, remote = Build.VERSION.SDK_INT <= JoyConRadio.LAST)
        var told = false
        val poll = pollFor(fd)
        val bytes = ByteArray(512)
        fun write(command: ByteArray) {
            if (link.remote) app?.println(JoyConCommand.line(device.kind, command)) else Os.write(fd, command, 0, command.size)
        }
        fun line(text: String) {
            val state = Nintendo.parse(text)
            if (state != null) update(device.path, state)
            else synchronized(mixer) { mixer.motion(text, SystemClock.uptimeMillis()) }
        }
        try {
            while (!ending && link.failure == null) {
                link.write(SystemClock.elapsedRealtimeNanos())?.let(::write)
                if (link.ready && !told) {
                    told = true
                    // The kernel's device is silent from now on, so what was held there would stay held.
                    synchronized(open) { ordinary[device.kind] }?.let { update(it, PadState()) }
                    report("${device.kind.title} is ready to aim" + if (link.calibrated) "" else ". Lay it down for a few seconds first")
                }
                if (Os.poll(poll, 50) != 0) link.read(bytes, Os.read(fd, bytes, 0, bytes.size), SystemClock.elapsedRealtimeNanos(), ::line)
            }
        } finally {
            for (command in link.end()) try { write(command); Thread.sleep(60) } catch (e: ErrnoException) { println(e) }
        }
        return link.failure
    }
}
