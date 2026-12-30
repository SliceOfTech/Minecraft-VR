package org.opencardboardlink.mcvr

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.View
import android.widget.*

/** The screen on the phone: whether the game fits, the settings, and Start. */
class StartActivity : Activity() {
    private lateinit var launch: Launch
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 1)
    }

    override fun onResume() { super.onResume(); show() }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) = show()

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
        column.addView(Button(this).apply {
            text = "Start in VR"
            isEnabled = launch.problem == null
            setOnClickListener {
                val now = Launch(this@StartActivity) // with the settings as they are now
                now.options?.let { HelperService.start(this@StartActivity, it) }
            }
        })
        text("If the game is open, this closes it first. Leave your world before.", 14f)
        val saved = launch.savedViewer()
        choice("Viewer", "viewer", listOf("v2" to "Cardboard v2", "v1" to "Cardboard v1") +
            (if (saved != null) listOf("file" to "From Cardboard: ${saved.name}") else emptyList()), "v2")
        slider("Lens correction", "lens", 100, 0, 150)
        slider("Sharpness (lower is faster)", "sharpness", 60, 30, 100)
        switch("Aim with a Joy-Con (off: with your head)", "handAim", true)
        switch("Swing the Joy-Con to hit", "swing", true)
        switch("Aim with the left hand", "leftHanded", false)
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
        if (options == null) Toast.makeText(this, launch.problem, Toast.LENGTH_LONG).show() else HelperService.start(this, options)
        finish()
    }
}
