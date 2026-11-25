package colmi.recorder

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

/** Recording settings, laid out like TSS-3 Recorder's. */
class SettingsActivity : Activity() {

    private lateinit var s: RingSettings
    private lateinit var editDuration: EditText
    private lateinit var editFolder: EditText
    private lateinit var boxOptical: CheckBox
    private lateinit var boxPackets: CheckBox
    private lateinit var boxAlerts: CheckBox
    private lateinit var editWatchdog: EditText
    private lateinit var editSilent: EditText
    private lateinit var spinLayout: Spinner
    private lateinit var spinRate: Spinner
    private val rates = Protocol.RATE_CODES.keys.toList()
    private lateinit var editCounts: EditText
    private val layouts = listOf("auto", "int16", "r02")
    private val layoutNames = listOf("Auto (from the ring's firmware)", "int16 (COLMI Ring 2, RT12)", "12-bit (R02)")
    private val dp by lazy { resources.displayMetrics.density }
    private fun px(v: Int) = (v * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Recording settings"
        s = RingSettings.load(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(14), px(10), px(14), px(14)) }

        root.addView(heading("Recording"))
        spinRate = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_item, rates.map { "${RingSettings.fmt(it)} Hz" })
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(maxOf(0, rates.indexOf(s.rateHz)), false)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        root.addView(field("Sampling rate", spinRate,
            "Sent to the ring at Start. Needs the patched ring firmware 1.00.99. The chip's filter passes up to a " +
            "quarter of the rate (100 Hz: 25 Hz). Older firmware: 1.00.95/1.00.97 always 100 Hz, 1.00.93 25 Hz, " +
            "stock 1 Hz. The rate measured from the data is in each recording's info.txt."))
        editDuration = number(RingSettings.fmt(s.durationS), true)
        root.addView(field("Duration (s)", editDuration, "Seconds of data, not counting dropouts. 0 records until you press Stop."))
        editFolder = EditText(this).apply { setText(s.folder); setSingleLine(); layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        root.addView(field("Save folder  Documents/", editFolder, null))

        root.addView(heading("Files"))
        root.addView(check("accel.csv (always)", true, false))
        boxOptical = check("optical.csv: raw PPG and SpO2 values", s.saveOptical, true)
        root.addView(boxOptical)
        boxPackets = check("packets.csv: every packet as hex, for checking", s.savePackets, true)
        root.addView(boxPackets)

        root.addView(heading("Ring handling"))
        boxAlerts = check("Beep and vibrate when the ring must be lifted or touched to its charger", s.alerts, true)
        root.addView(boxAlerts)
        editWatchdog = number(RingSettings.fmt(s.watchdogS), true)
        root.addView(field("Restart stream after (s)", editWatchdog, "No data for this long: send the start command again (2 to 60)."))
        editSilent = number(RingSettings.fmt(s.silentAlertS), true)
        root.addView(field("Charger alert after (s)", editSilent, "Ring unreachable this long: ask to touch it to its charger (5 to 600)."))

        root.addView(heading("Decoding"))
        spinLayout = Spinner(this).apply {
            adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_item, layoutNames)
                .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            setSelection(maxOf(0, layouts.indexOf(s.layout)), false)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        root.addView(field("Accelerometer packing", spinLayout, null))
        editCounts = number(if (s.countsPerG > 0) RingSettings.fmt(s.countsPerG) else "", true).apply { hint = "auto" }
        root.addView(field("Counts per g", editCounts, "Leave empty for 8192 (RT12) or 512 (R02). Change only after a calibration."))

        root.addView(LinearLayout(this).apply {
            setPadding(0, px(16), 0, 0)
            addView(Button(this@SettingsActivity).apply {
                text = "Defaults"; isAllCaps = false; setOnClickListener { defaults() }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Button(this@SettingsActivity).apply {
                text = "Cancel"; isAllCaps = false; setOnClickListener { finish() }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Button(this@SettingsActivity).apply {
                text = "Save"; isAllCaps = false; setOnClickListener { save() }
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
        })
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun defaults() {
        val d = RingSettings()
        spinRate.setSelection(maxOf(0, rates.indexOf(d.rateHz)))
        editDuration.setText(RingSettings.fmt(d.durationS)); editFolder.setText(d.folder)
        boxOptical.isChecked = d.saveOptical; boxPackets.isChecked = d.savePackets; boxAlerts.isChecked = d.alerts
        editWatchdog.setText(RingSettings.fmt(d.watchdogS)); editSilent.setText(RingSettings.fmt(d.silentAlertS))
        spinLayout.setSelection(0); editCounts.setText("")
    }

    private fun save() {
        val dur = editDuration.text.toString().toDoubleOrNull()
        val wd = editWatchdog.text.toString().toDoubleOrNull()
        val sil = editSilent.text.toString().toDoubleOrNull()
        val cpgText = editCounts.text.toString().trim()
        val cpg = if (cpgText.isEmpty()) 0.0 else cpgText.toDoubleOrNull()
        val problems = ArrayList<String>()
        if (dur == null || dur < 0 || dur > 604800) problems.add("Duration must be between 0 and 604800 s (one week).")
        if (wd == null || wd < 2 || wd > 60) problems.add("Restart stream after must be between 2 and 60 s.")
        if (sil == null || sil < 5 || sil > 600) problems.add("Charger alert after must be between 5 and 600 s.")
        if (cpg == null || cpg < 0 || cpg > 100000) problems.add("Counts per g must be empty or a number up to 100000.")
        if (problems.isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("Not saved").setMessage(problems.joinToString("\n")).setPositiveButton("OK", null).show()
            return
        }
        s.rateHz = rates[spinRate.selectedItemPosition]
        s.durationS = dur!!; s.folder = RingSettings.cleanFolder(editFolder.text.toString())
        s.saveOptical = boxOptical.isChecked; s.savePackets = boxPackets.isChecked; s.alerts = boxAlerts.isChecked
        s.watchdogS = wd!!; s.silentAlertS = sil!!
        s.layout = layouts[spinLayout.selectedItemPosition]; s.countsPerG = cpg!!
        RingSettings.save(this, s)
        Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    //---------------------------------------------------------------- small helpers
    private fun number(value: String, decimal: Boolean) = EditText(this).apply {
        setText(value); setSelectAllOnFocus(true); setSingleLine()
        inputType = InputType.TYPE_CLASS_NUMBER or (if (decimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
        layoutParams = LinearLayout.LayoutParams(px(110), LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun check(label: String, on: Boolean, enabled: Boolean) = CheckBox(this).apply {
        text = label; isChecked = on; isEnabled = enabled
    }

    private fun field(label: String, input: View, help: String?): View {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(6), 0, 0) }
        col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@SettingsActivity).apply { text = label; setPadding(0, 0, px(8), 0) })
            addView(input)
        })
        if (help != null) col.addView(TextView(this).apply { text = help; textSize = 12f; setTextColor(Color.GRAY) })
        return col
    }

    private fun heading(t: String) = TextView(this).apply { text = t; textSize = 16f; setTypeface(null, Typeface.BOLD); setPadding(0, px(18), 0, px(4)) }
}
