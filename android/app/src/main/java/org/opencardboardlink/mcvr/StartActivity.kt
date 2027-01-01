package org.opencardboardlink.mcvr

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.*
import java.io.IOException
import java.security.GeneralSecurityException

/** The screen on the phone: the VR copy of the game, the settings, and Start. */
class StartActivity : Activity() {
    private lateinit var launch: Launch
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
    }

    override fun onResume() { super.onResume(); show() }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) = show()

    /** One at a time, also when this screen is made anew. */
    private fun make(picked: Uri?) {
        if (making != null) return
        val copy = VrCopy(applicationContext)
        fun tell(text: String, done: Boolean) = runOnUiThread { making = if (done) null else text; made = text; screen?.show() }
        making = "Starting…"
        show()
        Thread {
            val result = try { copy.make(picked) { tell(it, false) } }
                catch (e: IOException) { "The VR copy was not made: ${e.message}" } catch (e: SecurityException) { "The VR copy was not made: ${e.message}" }
                catch (e: GeneralSecurityException) { "The VR copy could not be signed: ${e.message}" } catch (e: OutOfMemoryError) { "The VR copy was not made: too little memory" }
            tell(result, true)
        }.start()
    }

    private fun choose() = startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), PICK)

    override fun onActivityResult(code: Int, result: Int, data: Intent?) { if (code == PICK && result == RESULT_OK) data?.data?.let { make(it) } }

    private fun askToRemove() {
        AlertDialog.Builder(this).setTitle("Remove the original Minecraft?").setMessage("Android only installs the VR copy once the original is gone. " +
            "Removing it also deletes what it keeps in its private storage, such as the sign-in, and worlds if its settings say that they are stored in the app. " +
            "What is on the shared storage was saved in the folder MinecraftVR. Look there first if your worlds matter to you. " +
            "Afterwards come back here and press Install.")
            .setPositiveButton("Remove") { _, _ -> launch.copy.remove() }.setNegativeButton("Cancel", null).show()
    }

    override fun onStart() { super.onStart(); screen = this }
    override fun onStop() { super.onStop(); if (screen === this) screen = null }

    private companion object {
        const val PICK = 1
        // Main thread only.
        var screen: StartActivity? = null
        var making: String? = null
        var made: String? = null
    }

    private fun show() {
        launch = Launch(this)
        val settings = launch.settings
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val space = (16 * dp).toInt()
            setPadding(space, space, space, space)
        }
        fun text(words: String, size: Float = 16f) = column.addView(TextView(this).apply { text = words; textSize = size; setPadding(0, (8 * dp).toInt(), 0, 0) })
        fun choice(title: String, name: String, options: List<Pair<String, String>>, default: String) {
            text(title)
            column.addView(Spinner(this).apply {
                adapter = ArrayAdapter(context, android.R.layout.simple_spinner_dropdown_item, options.map { it.second })
                setSelection(options.indexOfFirst { it.first == settings.getString(name, default) }.coerceAtLeast(0))
                onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, at: Int, id: Long) { settings.edit().putString(name, options[at].first).apply() }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
            })
        }
        fun switch(title: String, name: String, default: Boolean) = column.addView(Switch(this).apply {
            text = title
            textSize = 16f
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
            isChecked = settings.getBoolean(name, default)
            setOnCheckedChangeListener { _, on -> settings.edit().putBoolean(name, on).apply() }
        })
        fun slider(title: String, name: String, default: Int, low: Int, high: Int) {
            val label = TextView(this).apply { textSize = 16f; setPadding(0, (12 * dp).toInt(), 0, 0) }
            fun name(value: Int) { label.text = "$title: $value%" }
            val now = settings.getInt(name, default)
            name(now)
            column.addView(label)
            column.addView(SeekBar(this).apply {
                max = high - low
                progress = now - low
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(bar: SeekBar?, value: Int, user: Boolean) { name(value + low); settings.edit().putInt(name, value + low).apply() }
                    override fun onStartTrackingTouch(bar: SeekBar?) {}
                    override fun onStopTrackingTouch(bar: SeekBar?) {}
                })
            })
        }

        text("Minecraft VR", 26f)
        text(launch.about)
        HelperService.last?.let { text("Last message: $it", 14f) }
        val log = HelperService.logFile(this)
        if (log.exists()) column.addView(Button(this).apply {
            text = "Share the log of the last start"
            setOnClickListener {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, log.readText().takeLast(80_000)), "Share the log"))
            }
        })
        fun button(title: String, on: Boolean = true, press: () -> Unit) =
            column.addView(Button(this).apply { text = title; isEnabled = on && making == null; setOnClickListener { press() } })
        fun start(root: Boolean) {
            val now = Launch(this) // with the settings as they are now
            now.options?.let { HelperService.start(this, it, root) }
        }
        made?.let { text(it) }
        val installed = launch.installed
        if (installed == VrCopy.State.COPY) button("Start in VR", launch.problem == null) { start(false) }
        else {
            text("Without root, VR needs a copy of your own Minecraft with VR added. It is made on this phone, and the original is saved.", 14f)
            button("1. Make the VR copy from the installed game", installed != VrCopy.State.NONE) { make(null) }
            button("1. Or from an APK file of yours") { choose() }
            val ready = launch.copy.copy.exists()
            // A copy made with this phone's key can be installed over an older one.
            if (installed == VrCopy.State.ORIGINAL) button("2. Remove the original", ready) { askToRemove() }
            button("3. Install the VR copy", ready && installed != VrCopy.State.ORIGINAL) { launch.copy.install() }
            if (installed == VrCopy.State.ORIGINAL) {
                button("With root: start the original in VR", launch.problem == null) { start(true) }
                text("If the game is open, this closes it first. Leave your world before.", 14f)
            }
        }
        val saved = launch.savedViewer()
        choice("Viewer", "viewer", listOf("v2" to "Cardboard v2", "v1" to "Cardboard v1") +
            (if (saved != null) listOf("file" to "From Cardboard: ${saved.name}") else emptyList()), "v2")
        slider("Lens correction", "lens", 100, 0, 150)
        slider("Sharpness (lower is faster)", "sharpness", 60, 30, 100)
        if (installed != VrCopy.State.COPY) { // needs the motion of Joy-Cons, which only root can read
            switch("Aim with a Joy-Con (off: with your head)", "handAim", true)
            switch("Swing the Joy-Con to hit", "swing", true)
            switch("Aim with the left hand", "leftHanded", false)
        }
        column.addView(Switch(this).apply {
            text = "Turn in steps of 45 degrees (off: smoothly)"
            textSize = 16f
            setPadding(0, (12 * dp).toInt(), 0, (4 * dp).toInt())
            isChecked = settings.getInt("snap", 45) != 0
            setOnCheckedChangeListener { _, on -> settings.edit().putInt("snap", if (on) 45 else 0).apply() }
        })
        text("In Minecraft's settings: turn View Bobbing off, set the field of view as wide as it goes, and leave the controller's look direction uninverted.", 14f)
        setContentView(ScrollView(this).apply { addView(column) })
    }
}

/** Starts the game at once, for launchers inside VR. */
class PlayActivity : Activity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val launch = Launch(this)
        val options = launch.options
        if (options == null) Toast.makeText(this, launch.problem, Toast.LENGTH_LONG).show() 
        else if (launch.installed == VrCopy.State.OLD_COPY) Toast.makeText(this, launch.about, Toast.LENGTH_LONG).show()
        else HelperService.start(this, options, launch.installed != VrCopy.State.COPY)
        finish()
    }
}
