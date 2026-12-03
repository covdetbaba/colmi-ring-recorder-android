package colmi.recorder

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.concurrent.thread

/** Recording settings: cards of choices in the app's dark look. */
class SettingsActivity : Activity() {

    private lateinit var kit: Kit
    private lateinit var s: RingSettings
    private lateinit var rate: Segmented
    private lateinit var editDuration: EditText
    private lateinit var editFolder: EditText
    private lateinit var swOptical: Switch
    private lateinit var swPackets: Switch
    private lateinit var swAlerts: Switch
    private lateinit var swPauseHr: Switch
    private lateinit var editWatchdog: EditText
    private lateinit var editSilent: EditText
    private lateinit var packing: Segmented
    private lateinit var editCounts: EditText
    private val rates = Protocol.RATE_CODES.keys.toList()
    private val layouts = listOf("auto", "int16", "r02")
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
    private val match = ViewGroup.LayoutParams.MATCH_PARENT

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit(this)
        s = RingSettings.load(this)
        val px = { v: Number -> kit.px(v) }
        val root = kit.column().apply { setPadding(px(16), px(14), px(16), px(28)) }

        //header
        val header = kit.row()
        header.addView(IconView(this, kit, IconView.Kind.BACK).apply { setOnClickListener { done() } },
            LinearLayout.LayoutParams(px(46), px(46)))
        header.addView(kit.text(24f, Pal.TEXT, "sans-serif-medium").apply { text = "Settings"; setPadding(px(14), 0, 0, 0) })
        root.addView(header)
        root.addView(kit.gap(18))

        //sampling rate
        root.addView(kit.card().apply {
            addView(title("Sampling rate"))
            rate = Segmented(this@SettingsActivity, kit, rates.map { RingSettings.fmt(it) + " Hz" }, maxOf(0, rates.indexOf(s.rateHz))) { store() }
            addView(rate, LinearLayout.LayoutParams(match, wrap).apply { topMargin = px(12) })
            addView(help("Sent to the ring at Record. Used only by patched ring firmware 1.00.99 or an odd 1.01.NN version. The chip passes motion " +
                "up to a quarter of the rate: 100 Hz keeps up to 25 Hz. Older firmware: 1.00.95/97 always 100 Hz, " +
                "1.00.93 25 Hz, stock about 1 Hz. The measured rate is in each recording's info.txt."))
        })

        //recording
        root.addView(kit.card().apply {
            addView(title("Recording"))
            editDuration = kit.input(RingSettings.fmt(s.durationS), true)
            addView(field("Duration", editDuration, "s"))
            val presets = kit.row().apply { setPadding(0, px(10), 0, 0) }
            for ((i, p) in listOf(0.0 to "until Stop", 30.0 to "30 s", 60.0 to "1 min", 300.0 to "5 min").withIndex())
                presets.addView(kit.tagChip(p.second) { editDuration.setText(RingSettings.fmt(p.first)) },
                    LinearLayout.LayoutParams(wrap, wrap).apply { if (i > 0) marginStart = px(8) })
            addView(presets)
            addView(help("Seconds of data, not counting dropouts. 0 records until you press Stop."))
            editFolder = kit.input(s.folder, false)
            addView(field("Save to", editFolder, null, "Documents/"))
        })

        //files
        root.addView(kit.card().apply {
            addView(title("Files"))
            addView(toggle("accel.csv", "Always written: acceleration, tilt, timing", true, false).parent as View)
            swOptical = toggle("optical.csv", "Raw PPG and SpO2 values (stock firmware only)", s.saveOptical, true)
            addView(swOptical.parent as View)
            swPackets = toggle("packets.csv", "Every packet as hex, for checking", s.savePackets, true)
            addView(swPackets.parent as View)
        })

        //ring handling
        root.addView(kit.card().apply {
            addView(title("Ring handling"))
            swAlerts = toggle("Beep and vibrate", "When the ring must be lifted off or touched to its charger", s.alerts, true)
            addView(swAlerts.parent as View)
            swPauseHr = toggle("Pause heart-rate log while recording", "The ring's own heart-rate measurements cost samples at 100 Hz. Put back at Stop.", s.pauseHr, true)
            addView(swPauseHr.parent as View)
            editWatchdog = kit.input(RingSettings.fmt(s.watchdogS), true)
            addView(field("Restart stream after", editWatchdog, "s"))
            addView(help("No data for this long: send the start command again (2 to 60 s)."))
            editSilent = kit.input(RingSettings.fmt(s.silentAlertS), true)
            addView(field("Charger alert after", editSilent, "s"))
            addView(help("Ring unreachable this long: ask to touch it to its charger (5 to 600 s). With odd 1.01.NN firmware the app waits at least 90 s."))
        })

        //decoding
        root.addView(kit.card().apply {
            addView(title("Decoding"))
            packing = Segmented(this@SettingsActivity, kit, listOf("Auto", "int16", "12-bit"), maxOf(0, layouts.indexOf(s.layout))) { store() }
            addView(packing, LinearLayout.LayoutParams(match, wrap).apply { topMargin = px(12) })
            addView(help("Auto picks int16 when the ring's firmware or hardware version contains RT12 (COLMI Ring 2), otherwise 12-bit (R02)."))
            editCounts = kit.input(if (s.countsPerG > 0) RingSettings.fmt(s.countsPerG) else "", true).apply { hint = "auto" }
            addView(field("Counts per g", editCounts, null))
            addView(help("Empty = 8192 (RT12) or 512 (R02). Change only after a calibration."))
        })

        //about and license
        root.addView(kit.card().apply {
            addView(title("About and license"))
            addView(help("Modal Ring ${BuildConfig.VERSION_NAME}\n" +
                "Copyright (c) 2026 Jovdat Babazade. All rights reserved.\n" +
                "Contributions are copyright their contributors, listed in CONTRIBUTORS.md.\n\n" +
                "Attribution-required, ownership-retained license. The source is public at " +
                "github.com/covdetbaba/modal-ring-android: anyone may read it, build, run and modify it " +
                "for their own research, teaching or learning, and publish results with the credit \"Modal Ring, " +
                "developed by Jovdat Babazade\". No redistribution of the code outside GitHub forks, no " +
                "redistribution of the APK or firmware images, no commercial use and no claim of authorship " +
                "without written permission.\n\n" +
                "Built on the work of:\n" +
                "• Wesley Ellis, colmi_r02_client (MIT): the ring's packet format and commands\n" +
                "• Edge Impulse Inc., example-data-collection-colmi-r02 (Clear BSD): the raw-sensor stream\n" +
                "• Devan Metz, colmi-r12-zwift (MIT): the firmware image layout\n" +
                "• atc1441, ATC_RF03_Ring (GPL-3.0): findings on the ring firmware\n" +
                "Their work remains theirs.\n\n" +
                "Contributors keep the copyright in their own contributions and are credited in CONTRIBUTORS.md " +
                "(shown with the license and notices below). " +
                "Modal Ring as a whole stays the owner's (LICENSE Section 6).\n\n" +
                "The app carries the Kotlin standard library and the JetBrains Java Annotations it brings in " +
                "(JetBrains, Apache License 2.0). The ring's firmware belongs to its maker. COLMI is a name of " +
                "its owner, who does not make or endorse this app."))
            addView(kit.pill("Read the license and notices", Pal.MINT) { showLicense() },
                LinearLayout.LayoutParams(wrap, wrap).apply { topMargin = px(14) })
        })

        //buttons
        val buttons = kit.row().apply { setPadding(0, px(6), 0, 0) }
        buttons.addView(kit.weighted(kit.pill("Defaults") { defaults() }, 10))
        buttons.addView(kit.weighted(kit.pill("Done", Pal.MINT, filled = true) { done() }))
        root.addView(buttons, LinearLayout.LayoutParams(match, wrap))
        root.addView(kit.text(12.5f, Pal.MUTED).apply {
            text = "Changes are saved as you make them."; gravity = Gravity.CENTER; setPadding(0, px(12), 0, 0)
        }, LinearLayout.LayoutParams(match, wrap))
        //switches and choices save at once
        for (sw in listOf(swOptical, swPackets, swAlerts, swPauseHr)) sw.setOnCheckedChangeListener { _, _ -> store() }

        setContentView(ScrollView(this).apply { isFillViewport = true; addView(root) })
        loadLicense()
    }

    /** The full LICENSE, CONTRIBUTORS.md and THIRD_PARTY_NOTICES.md (copies in res/raw), read once off the main thread. */
    @Volatile private var licenseText = ""

    private fun loadLicense() {
        val res = resources
        thread(name = "license") {
            fun raw(id: Int) = try { res.openRawResource(id).bufferedReader().use { it.readText() } } catch (_: Exception) { "" }
            val license = Notices.unwrap(raw(R.raw.license))
            val contributors = Notices.plain(raw(R.raw.contributors))
            val notices = Notices.plain(raw(R.raw.third_party_notices))
            licenseText = if (license.isEmpty() && notices.isEmpty())
                "See LICENSE, CONTRIBUTORS.md and THIRD_PARTY_NOTICES.md at github.com/covdetbaba/modal-ring-android."
            else listOf(license, contributors, notices).filter { it.isNotEmpty() }.joinToString("\n\n* * *\n\n")
        }
    }

    /** The license and notices in a scrollable dialog. */
    private fun showLicense() {
        val body = licenseText
        if (body.isEmpty()) {
            Toast.makeText(this, "Still reading the text. Try again in a moment.", Toast.LENGTH_SHORT).show()
            return
        }
        val t = kit.text(13f, Pal.TEXT2).apply {
            text = body
            setLineSpacing(kit.px(3).toFloat(), 1f)
            setTextIsSelectable(true)
            setPadding(kit.px(22), kit.px(8), kit.px(22), kit.px(12))
        }
        AlertDialog.Builder(this).setTitle("License and notices")
            .setView(ScrollView(this).apply { addView(t) })
            .setPositiveButton("Close", null).show()
    }

    private fun defaults() {
        val d = RingSettings()
        rate.select(maxOf(0, rates.indexOf(d.rateHz)))
        editDuration.setText(RingSettings.fmt(d.durationS)); editFolder.setText(d.folder)
        swOptical.isChecked = d.saveOptical; swPackets.isChecked = d.savePackets; swAlerts.isChecked = d.alerts; swPauseHr.isChecked = d.pauseHr
        editWatchdog.setText(RingSettings.fmt(d.watchdogS)); editSilent.setText(RingSettings.fmt(d.silentAlertS))
        packing.select(0); editCounts.setText("")
    }

    /**
     * Keep what is on screen. Every switch and choice is saved the moment it changes, and everything
     * again when the screen closes (back arrow, phone Back, Done), so nothing is lost by leaving
     * without a Save. A number that is out of range keeps its old value and is reported.
     */
    private fun store(): List<String> {
        val problems = ArrayList<String>()
        s.rateHz = rates[rate.selected]
        s.saveOptical = swOptical.isChecked; s.savePackets = swPackets.isChecked; s.alerts = swAlerts.isChecked; s.pauseHr = swPauseHr.isChecked
        s.layout = layouts[packing.selected]
        s.folder = RingSettings.cleanFolder(editFolder.text.toString())
        val dur = editDuration.text.toString().toDoubleOrNull()
        if (dur == null || dur < 0 || dur > 604800) problems.add("Duration must be between 0 and 604800 s (one week).") else s.durationS = dur
        val wd = editWatchdog.text.toString().toDoubleOrNull()
        if (wd == null || wd < 2 || wd > 60) problems.add("Restart stream after must be between 2 and 60 s.") else s.watchdogS = wd
        val sil = editSilent.text.toString().toDoubleOrNull()
        if (sil == null || sil < 5 || sil > 600) problems.add("Charger alert after must be between 5 and 600 s.") else s.silentAlertS = sil
        val cpgText = editCounts.text.toString().trim()
        val cpg = if (cpgText.isEmpty()) 0.0 else cpgText.toDoubleOrNull()
        if (cpg == null || cpg < 0 || cpg > 100000) problems.add("Counts per g must be empty or a number up to 100000.") else s.countsPerG = cpg
        RingSettings.save(this, s)
        return problems
    }

    /** Done: save, report any number that was not taken, close. */
    private fun done() {
        val problems = store()
        if (problems.isNotEmpty()) {
            AlertDialog.Builder(this).setTitle("Kept the old value").setMessage(problems.joinToString("\n"))
                .setPositiveButton("Fix it", null).setNegativeButton("Close anyway") { _, _ -> closing = true; finish() }.show()
            return
        }
        closing = true
        finish()
    }

    private var closing = false

    override fun onPause() {
        super.onPause()
        val problems = store()
        if (problems.isNotEmpty() && !closing) Toast.makeText(this, problems.first(), Toast.LENGTH_LONG).show()
    }

    @Deprecated("Android 13 and older")
    override fun onBackPressed() = done()

    //---------------------------------------------------------------- small helpers
    private fun title(t: String) = kit.text(17f, Pal.TEXT, "sans-serif-medium").apply { text = t }

    private fun help(t: String) = kit.text(13f, Pal.MUTED).apply {
        text = t
        setPadding(0, kit.px(8), 0, 0)
        setLineSpacing(kit.px(2).toFloat(), 1f)
    }

    /** Label on the left; the input (with an optional prefix and unit) on the right. */
    private fun field(label: String, input: EditText, unit: String?, prefix: String? = null): View {
        val row = kit.row().apply { setPadding(0, kit.px(14), 0, 0) }
        row.addView(kit.text(15f, Pal.TEXT2).apply { text = label }, LinearLayout.LayoutParams(0, wrap, 1f))
        if (prefix != null) row.addView(kit.text(15f, Pal.MUTED).apply { text = prefix; setPadding(0, 0, kit.px(6), 0) })
        row.addView(input, LinearLayout.LayoutParams(kit.px(if (prefix != null) 150 else 110), wrap))
        if (unit != null) row.addView(kit.text(15f, Pal.MUTED).apply { text = unit; setPadding(kit.px(8), 0, 0, 0); gravity = Gravity.START })
        return row
    }

    /** A switch with a title and a line of explanation. The returned Switch's parent is the row. */
    private fun toggle(name: String, detail: String, on: Boolean, enabled: Boolean): Switch {
        val row = kit.row().apply { setPadding(0, kit.px(14), 0, 0) }
        val col = kit.column()
        col.addView(kit.text(15.5f, if (enabled) Pal.TEXT else Pal.TEXT2).apply { text = name })
        col.addView(kit.text(12.5f, Pal.MUTED).apply { text = detail; setPadding(0, kit.px(4), 0, 0) })
        row.addView(col, LinearLayout.LayoutParams(0, wrap, 1f))
        val sw = Switch(this).apply { isChecked = on; isEnabled = enabled }
        row.addView(sw)
        return sw
    }
}
