package org.opencardboardlink.mcvr

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log

/**
 * Sends commands to Joy-Cons through Android's own Bluetooth connection, without root. Up to Android 11, what is written to
 * a raw HID device goes out as a SET_REPORT request on the control channel. The Switch, and later versions of Android, use the
 * interrupt channel instead, which a hidden method of Android's HID profile reaches. Also stops the blinking: a
 * Joy-Con blinks until it is told which player it is. Later versions of Android do not let apps do this, and do not need it.
 *
 * It also writes every other second, as Android slows a connection down that it has not written to for 30 seconds.
 * From OpenCardboardLink's Android client.
 *
 * Main thread only. If Android refuses anything here, the helper goes on by itself.
 */
@SuppressLint("MissingPermission") // granted at installation on the versions that use this
class JoyConRadio(private val context: Context, private val found: (JoyCon) -> Unit) {
    private val adapter: BluetoothAdapter? = if (Build.VERSION.SDK_INT > LAST) null else BluetoothAdapter.getDefaultAdapter()
    private val main = Handler(Looper.getMainLooper())
    private var profile: BluetoothProfile? = null
    private var asked = false
    private var checks = 0
    private val connected = HashMap<String, PlayerLights>() // by address
    private val switched = HashSet<JoyCon>() // may send full reports
    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(id: Int, proxy: BluetoothProfile) {
            if (asked) profile = proxy else adapter?.closeProfileProxy(id, proxy)
        }
        override fun onServiceDisconnected(id: Int) { profile = null; connected.clear() }
    }

    /** Looks for Joy-Cons. Call once a second. */
    fun check() {
        val adapter = adapter ?: return
        attempt {
            if (!asked) { asked = true; adapter.getProfileProxy(context, listener, HID_HOST) }
            val devices = devices()
            connected.keys.retainAll(devices.map { it.first.address })
            checks++
            for ((device, kind) in devices) {
                val lights = connected.getOrPut(device.address) { found(kind); PlayerLights() }
                if (lights.due()) write(device, JoyConLink.lights(kind))
                else if (checks % 2 == 0) write(device, JoyConLink.AWAKE)
            }
        }
    }

    /** The Joy-Cons that Android is connected to now. */
    fun present(): Set<JoyCon> { var kinds = emptySet<JoyCon>(); attempt { kinds = devices().map { it.second }.toSet() }; return kinds }

    private fun devices(): List<Pair<BluetoothDevice, JoyCon>> =
        profile?.connectedDevices.orEmpty().mapNotNull { device -> JoyCon.named(device.name)?.let { device to it } }

    /** A line of the helper about a command to send: "H", the kind of controller and the bytes. */
    fun send(line: String) {
        val (kind, bytes) = JoyConCommand.parse(line) ?: return
        if (JoyConLink.switchesOn(bytes)) switched.add(kind)
        attempt { for ((device, its) in devices()) if (its == kind) write(device, bytes) }
    }

    /** VR closes. Joy-Cons go back to the reports that Android understands. */
    fun stop() {
        if (!asked) return
        asked = false
        attempt {
            val left = devices().filter { it.second in switched }
            for ((i, command) in JoyConLink.RESTORE.withIndex())
                main.postDelayed({ attempt { for ((device, _) in left) write(device, command) } }, 60L * i)
        }
        switched.clear()
        connected.clear()
        main.postDelayed({
            // VR may have been opened again meanwhile, which uses the same connection.
            if (!asked) { profile?.let { adapter?.closeProfileProxy(HID_HOST, it) }; profile = null }
        }, 500)
    }

    private fun write(device: BluetoothDevice, bytes: ByteArray) {
        val profile = profile ?: return
        val method = profile.javaClass.getMethod("sendData", BluetoothDevice::class.java, String::class.java)
        if (method.invoke(profile, device, JoyConCommand.hex(bytes)) != true) Log.w(TAG, "Android did not send a command to a controller")
    }

    private fun attempt(run: () -> Unit) {
        try { run() } catch (e: ReflectiveOperationException) { Log.w(TAG, "No access to the controller", e) }
        catch (e: SecurityException) { Log.w(TAG, "No access to the controller", e) }
    }

    companion object {
        private const val TAG = "JoyConRadio"
        private const val HID_HOST = 4 // BluetoothProfile.INPUT_DEVICE, later HID_HOST, which is hidden
        /** The last version of Android that needs and allows this: 11. */
        const val LAST = 30
    }
}
