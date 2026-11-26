package colmi.recorder

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity(), CoreListener {

    private enum class Phase { IDLE, SCANNING, CHECKING }

    private class Found(val address: String, val name: String, var rssi: Int?) {
        var include = true
        var check = ""
        lateinit var box: CheckBox
        lateinit var detail: TextView
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var scanner: RingScanner
    private val found = LinkedHashMap<String, Found>()
    private var phase = Phase.IDLE

    private lateinit var statusText: TextView
    private lateinit var btnScan: Button
    private lateinit var btnConnect: Button
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var btnShare: Button
    private lateinit var btnSettings: Button
    private lateinit var summaryText: TextView
    private var settings = RingSettings()
    private var durationOverride: Double? = null      //debug test hook only, never saved
    private var rateOverride: Double? = null          //debug test hook only, never saved
    private lateinit var listBox: LinearLayout
    private lateinit var logText: TextView
    private lateinit var logScroll: ScrollView
    private val logBuffer = SpannableStringBuilder()

    //================================================================= layout
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scanner = RingScanner(this)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fun button(label: String, onClick: () -> Unit) = Button(this).apply {
            text = label; isAllCaps = false; setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), px(8), px(12), px(8)) }
        statusText = TextView(this).apply { textSize = 18f; setTypeface(null, Typeface.BOLD); text = "Ready"; setPadding(0, 0, 0, px(6)) }
        root.addView(statusText)

        btnScan = button("Scan") { scan(10) }
        btnConnect = button("Connect") { if (Core.connected) disconnect() else connect() }
        root.addView(row().apply { addView(btnScan); addView(btnConnect) })
        btnStart = button("Record") { startRecording() }
        btnStop = button("Stop") { stopRecording() }
        root.addView(row().apply { addView(btnStart); addView(btnStop) })

        settings = RingSettings.load(this)
        btnSettings = Button(this).apply {
            text = "Settings"; isAllCaps = false
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        summaryText = TextView(this).apply { textSize = 12f; setTextColor(Color.DKGRAY); setPadding(px(4), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        root.addView(row().apply { addView(summaryText); addView(btnSettings) })
        showSettings()

        root.addView(TextView(this).apply { text = "Rings"; setTypeface(null, Typeface.BOLD); setPadding(0, px(8), 0, 0) })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(ScrollView(this).apply {
            addView(listBox)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1.1f)
        })

        btnShare = Button(this).apply { text = "Share last recording"; isAllCaps = false; setOnClickListener { share() } }
        root.addView(btnShare)

        logText = TextView(this).apply { typeface = Typeface.MONOSPACE; textSize = 11f; setTextIsSelectable(true) }
        logScroll = ScrollView(this).apply {
            addView(logText)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        root.addView(logScroll)
        setContentView(root)

        Core.listener = this
        if (Core.recording || Core.saving || Core.connected) {
            //Screen rebuilt while rings are held or recording: show what is running
            for (k in Core.keepers) addRow(Found(k.ref.address, k.ref.name, k.rssi))
            for (s in Core.sessions) if (s.ref.address !in found) addRow(Found(s.ref.address, s.ref.name, s.rssi))
            for (line in Core.logSnapshot()) appendLog(line, line.contains("[WARN]"))
            refreshLoop()
        } else {
            Core.info("Ring Recorder ${BuildConfig.VERSION_NAME}. Close the QRing app. The app connects to the paired " +
                 "ring and keeps it connected; press Record whenever you are ready.")
            val into = settings.folder
            thread(name = "recover") { Core.recoverLeftovers(this, into); ui.post { updateButtons() } }
        }
        updateButtons()
        if (ensurePermissions() && bluetoothOn()) autoConnect()
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (!busy()) { settings = RingSettings.load(this); showSettings() }
    }

    private fun showSettings() {
        val shown = durationOverride?.let { d -> RingSettings.load(this).also { it.durationS = d } } ?: settings
        summaryText.text = shown.summary() + if (durationOverride != null) "  (test run)" else ""
    }

    override fun onDestroy() {
        if (Core.listener === this) Core.listener = null
        scanner.stop()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** Test hook for driving the app over USB (debug builds only). */
    private fun handleIntent(i: Intent?) {
        if (!BuildConfig.DEBUG || i == null) return
        i.getStringExtra("duration")?.toDoubleOrNull()?.let { durationOverride = it; showSettings() }
        i.getStringExtra("rate")?.toDoubleOrNull()?.takeIf { it in Protocol.RATE_CODES }?.let { rateOverride = it }
        when (i.getStringExtra("cmd")) {
            "scan" -> scan(i.getStringExtra("seconds")?.toIntOrNull() ?: 10)
            "connect", "check" -> connect()
            "disconnect" -> disconnect()
            "record", "start" -> startRecording()
            "ota" -> firmwareUpdate(i.getStringExtra("file"), i.getStringExtra("sha256"))
            "stop" -> stopRecording()
        }
    }

    @Deprecated("Android 13 and older")
    override fun onBackPressed() {
        if (Core.recording || Core.saving || Core.connected) {
            Toast.makeText(this, if (Core.connected && !Core.recording && !Core.saving)
                "The ring stays connected. Press Disconnect to let it go." else "Recording runs on. Press Stop first to end it.",
                Toast.LENGTH_SHORT).show()
            moveTaskToBack(true)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    //================================================================= permissions
    private fun neededPermissions(): Array<String> {
        val list = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= 31) { list.add(Manifest.permission.BLUETOOTH_SCAN); list.add(Manifest.permission.BLUETOOTH_CONNECT) }
        else list.add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) list.add(Manifest.permission.POST_NOTIFICATIONS)
        return list.toTypedArray()
    }

    private fun bluetoothGranted(): Boolean {
        val bt = if (Build.VERSION.SDK_INT >= 31) listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                 else listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        return bt.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    }

    private fun ensurePermissions(): Boolean {
        val missing = neededPermissions().filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return true
        requestPermissions(missing.toTypedArray(), 1)
        return bluetoothGranted()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (bluetoothGranted()) { Core.info("Bluetooth permission granted."); if (bluetoothOn()) autoConnect() }
        else Core.warning("The app needs the Nearby devices (Bluetooth) permission to find the ring. " +
                     "Allow it in Settings > Apps > Ring Recorder > Permissions.")
    }

    private fun bluetoothOn(): Boolean {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null) { Core.warning("This phone has no Bluetooth."); return false }
        if (!adapter.isEnabled) {
            Core.warning("Bluetooth is off. Turn it on, then press Scan.")
            try { @Suppress("MissingPermission") startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: Exception) {}
            return false
        }
        return true
    }

    //================================================================= actions
    private fun busy() = Core.recording || Core.saving || phase != Phase.IDLE

    /** At app start: list the rings paired with this phone and connect them, so Record is ready. */
    private fun autoConnect() {
        if (busy() || Core.connected) return
        for (r in scanner.paired()) if (r.address !in found) addRow(Found(r.address, r.name, null).apply { check = "paired with this phone" })
        if (found.isEmpty()) {
            Core.info("No ring is paired with this phone. Put the ring on its charger near the phone and press Scan.")
            status("No paired ring: press Scan")
            return
        }
        connect()
    }

    private fun connect() {
        if (busy() || Core.connected || !ensurePermissions() || !bluetoothOn()) return
        if (found.isEmpty()) for (r in scanner.paired()) addRow(Found(r.address, r.name, null).apply { check = "paired with this phone" })
        val refs = selected()
        if (refs.isEmpty()) { status("No ring selected: press Scan"); return }
        scanner.stop()
        Core.connect(this, refs, RingSettings.load(this))
        status("Connecting...")
        updateButtons()
        refreshLoop()
    }

    private fun disconnect() {
        if (busy() || !Core.connected) return
        Core.disconnect(this)
        status("Disconnected")
        for (f in found.values) refreshIdle(f)
        updateButtons()
    }

    private fun scan(seconds: Int) {
        if (busy() || Core.connected || !ensurePermissions() || !bluetoothOn()) return
        phase = Phase.SCANNING; updateButtons()
        status("Scanning for rings...")
        for (r in scanner.paired()) if (r.address !in found) {
            Core.info("${r.name} is paired with this phone, so it is listed without a scan.")
            addRow(Found(r.address, r.name, null).apply { check = "paired with this phone" })
        }
        try {
            scanner.start { address, name, rssi -> ui.post { onFound(address, name, rssi) } }
        } catch (e: Exception) {
            Core.warning("Could not scan: ${e.message}"); phase = Phase.IDLE; updateButtons(); return
        }
        ui.postDelayed({
            scanner.stop()
            if (phase == Phase.SCANNING) { phase = Phase.IDLE; updateButtons() }
            if (found.isEmpty()) {
                Core.warning("No ring found. Put it on its charger next to the phone (it advertises best there), " +
                        "and close the QRing app or turn off Bluetooth on any other phone that knows the ring.")
                status("No ring found")
            } else {
                Core.info("Found ${found.size} ring(s). Press Connect.")
                status("${found.size} ring(s) found: press Connect")
            }
        }, seconds * 1000L)
    }

    private fun onFound(address: String, name: String, rssi: Int) {
        val f = found[address]
        if (f != null) { f.rssi = rssi; refreshIdle(f); return }
        addRow(Found(address, name, rssi))
    }

    private fun addRow(f: Found) {
        found[f.address] = f
        val dp = resources.displayMetrics.density
        val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, (4 * dp).toInt(), 0, (6 * dp).toInt()) }
        f.box = CheckBox(this).apply {
            text = "${f.name}   ${f.address.takeLast(5)}"; isChecked = f.include
            setOnCheckedChangeListener { _, c -> f.include = c; updateButtons() }
        }
        f.detail = TextView(this).apply { textSize = 12.5f; typeface = Typeface.MONOSPACE; setPadding((32 * dp).toInt(), 0, 0, 0) }
        r.addView(f.box); r.addView(f.detail)
        listBox.addView(r)
        refreshIdle(f)
        updateButtons()
    }

    private fun refreshIdle(f: Found) {
        val parts = ArrayList<String>()
        f.rssi?.let { parts.add("$it dBm") }
        if (f.check.isNotEmpty()) parts.add(f.check)
        f.detail.text = parts.joinToString("   ")
        f.detail.setTextColor(if (f.check.startsWith("failed")) Color.rgb(200, 0, 0) else Color.DKGRAY)
    }

    private fun selected() = found.values.filter { it.include }.map { RingRef(it.address, it.name) }

    /** Record: starts the stream at once on the connected rings, or says why it cannot. Never waits for a lift. */
    private fun startRecording() {
        if (busy() || !bluetoothOn()) return
        if (!Core.connected) {
            say("The ring is not connected. Press Connect first.")
            return
        }
        val refs = Core.keepers.map { it.ref }
        val run = RingSettings.load(this).also { s -> durationOverride?.let { s.durationS = it }; rateOverride?.let { s.rateHz = it } }
        val why = Core.start(this, refs, run)
        if (why != null) { say(why); return }
        //only the recorded rings stay on screen
        for (f in found.values.filter { f -> refs.none { it.address == f.address } }.toList()) found.remove(f.address)
        listBox.removeAllViews()
        val keep = found.values.toList(); found.clear()
        keep.forEach { addRow(it) }
        status("Recording...")
        refreshLoop()
    }

    /** A reason Record did not start: in the log, on the status line and as a short message. */
    private fun say(why: String) {
        Core.warning("Not recording: $why")
        status(why)
        Toast.makeText(this, why, Toast.LENGTH_LONG).show()
    }

    /**
     * Firmware study only (debug builds, started over USB): flash an image file to the first listed ring.
     * The file's SHA-256 must match the one given, so only the intended image can be sent.
     */
    private fun firmwareUpdate(path: String?, sha: String?) {
        if (!BuildConfig.DEBUG || busy()) return
        if (Core.connected) return Core.warning("OTA: press Disconnect first (the held link would get in the way).")
        val ref = found.values.firstOrNull()?.let { RingRef(it.address, it.name) } ?: scanner.paired().firstOrNull()
            ?: return Core.warning("OTA: no ring listed; press Scan first.")
        val file = java.io.File(path ?: java.io.File(getExternalFilesDir(null), "ota.bin").path)
        val image = try { file.readBytes() } catch (e: Exception) { return Core.warning("OTA: cannot read ${file.path}: ${e.message}") }
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(image).joinToString("") { "%02x".format(it) }
        if (sha == null || !digest.equals(sha, ignoreCase = true)) return Core.warning("OTA: file SHA-256 $digest does not match $sha: nothing sent.")
        scanner.stop()
        phase = Phase.CHECKING; updateButtons()
        status("Updating ${ref.name} firmware... keep it near the phone")
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        thread(name = "ota") {
            Thread.sleep(500)
            Core.info("OTA: flashing ${file.name} ($digest) to ${ref.name} ${ref.address}")
            val err = OtaFlasher(this, ref.address) { Core.info(it) }.flash(image)
            if (err == null) Core.info("OTA: finished; the ring is restarting.") else Core.warning("OTA: stopped: $err")
            ui.post {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                phase = Phase.IDLE; updateButtons()
                status(if (err == null) "Firmware sent; ring restarting" else "Firmware update stopped")
            }
        }
    }

    private fun stopRecording() {
        if (!Core.recording) return
        status("Stopping and saving...")
        Core.stop(this)
    }

    private fun share() {
        val files = ArrayList<Uri>(Core.lastFiles)
        if (files.isEmpty()) return
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "text/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, files)
            putExtra(Intent.EXTRA_SUBJECT, "Ring recording ${Core.lastSession}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Share recording ${Core.lastSession}"))
    }

    //================================================================= live view
    private var looping = false

    private fun refreshLoop() {
        if (looping) return
        looping = true
        fun tick() {
            if (!(Core.recording || Core.saving || Core.connected) || isDestroyed) { looping = false; return }
            refreshLive()
            ui.postDelayed({ tick() }, 500)
        }
        tick()
    }

    /** Between recordings: each held ring's state, and what Record would do now. */
    private fun refreshHeld() {
        for (k in Core.keepers) {
            val f = found[k.ref.address] ?: continue
            f.detail.text = k.describe() + (k.firmware?.let { "\n$it" } ?: "")
            f.detail.setTextColor(when (k.state) {
                RingKeeper.State.READY -> Color.rgb(0, 110, 40)
                RingKeeper.State.ON_CHARGER, RingKeeper.State.UNREACHABLE -> Color.rgb(210, 100, 0)
                else -> Color.DKGRAY
            })
        }
        val why = Core.notReadyReason(Core.keepers.map { it.ref })
        status(when {
            Core.keepers.isEmpty() -> "Disconnected"
            why == null -> "Ready: press Record"
            Core.keepers.any { it.state == RingKeeper.State.ON_CHARGER } -> "On the charger: lift it off to record"
            Core.keepers.any { it.state == RingKeeper.State.UNREACHABLE } -> "Not reachable: touch the ring to its charger"
            else -> "Connecting..."
        })
    }

    private fun refreshLive() {
        if (!Core.recording && !Core.saving) { refreshHeld(); return }
        var lift: String? = null
        var wake: String? = null
        for (s in Core.sessions) {
            val f = found[s.ref.address] ?: continue
            val m = s.lastMotion
            val lines = ArrayList<String>()
            lines.add(s.state + "   " + (s.rssi?.let { "$it dBm" } ?: "") + (s.battery?.let { "   battery $it%" } ?: ""))
            lines.add(String.format(Locale.US, "%d samples   %.2f Hz   link %d%s%s", s.samples, s.rateHz, s.link,
                if (s.drops > 0) "   ${s.drops} drop(s)" else "",
                if (s.batchStream && s.missed > 0) "   ${s.missed} missed" else ""))
            if (m != null) {
                lines.add(String.format(Locale.US, "x %+.3f  y %+.3f  z %+.3f g  |a| %.3f", m.xg, m.yg, m.zg, m.mag))
                lines.add(if (m.still) String.format(Locale.US, "roll %+6.1f  pitch %+6.1f deg", m.rollDeg, m.pitchDeg)
                          else "moving (tilt not shown)")
            }
            f.detail.text = lines.joinToString("\n")
            val onCharger = s.state.startsWith("ON CHARGER")
            val silent = s.state.startsWith("SILENT")
            f.detail.setTextColor(if (onCharger || silent) Color.rgb(210, 100, 0) else if (s.state == "recording") Color.rgb(0, 110, 40) else Color.DKGRAY)
            if (onCharger) lift = s.ref.name
            if (silent) wake = s.ref.name
        }
        when {
            Core.saving -> status("Saving...")
            lift != null -> status("Lift $lift off the charger")
            wake != null -> status("Touch $wake to its charger")
            Core.recording -> {
                val s = (System.currentTimeMillis() - Core.startWallMs) / 1000
                val d = Core.durationS
                val running = Core.sessions.any { it.state == "recording" }
                val data = Core.sessions.filter { it.samples > 0 }.minOfOrNull { it.dataSeconds }
                status(String.format(Locale.US, "%s %d:%02d", if (running) "Recording" else if (data != null) "Reconnecting" else "Connecting", s / 60, s % 60) +
                       if (d > 0 && data != null) String.format(Locale.US, "  (data %d of %d s)", data.toLong(), d.toLong()) else "")
            }
        }
    }

    //================================================================= state
    private fun updateButtons() {
        val idle = !busy()
        btnScan.isEnabled = idle && !Core.connected
        btnConnect.text = if (Core.connected) "Disconnect" else "Connect"
        btnConnect.isEnabled = idle && (Core.connected || found.values.any { it.include })
        btnStart.isEnabled = idle && Core.connected
        btnStop.isEnabled = Core.recording
        btnShare.isEnabled = idle && Core.lastFiles.isNotEmpty()
        btnSettings.isEnabled = idle
        for (f in found.values) f.box.isEnabled = idle && !Core.connected
        if (Core.recording || Core.saving) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    //================================================================= CoreListener
    override fun info(text: String) = log("INFO", text)
    override fun warning(text: String) = log("WARN", text)
    override fun ringChanged(s: RingSession) {}
    override fun liftNeeded(s: RingSession) { ui.post { refreshLive() } }
    override fun ringSilent(s: RingSession) { ui.post { refreshLive() } }
    override fun keeperSilent(k: RingKeeper) { ui.post { refreshLive() } }
    override fun phaseChanged() { ui.post { updateButtons(); if (Core.recording || Core.saving || Core.connected) refreshLoop() else refreshIdleAll() } }

    private fun refreshIdleAll() {
        for (f in found.values) refreshIdle(f)
        if (!Core.connected && phase == Phase.IDLE && statusText.text.startsWith("Ready")) status("Disconnected")
    }

    override fun saved(session: String, files: List<Uri>, ok: Boolean) {
        ui.post {
            refreshLive()
            val where = if (ok) "Saved: Documents/${Core.folder}/$session" else "Saving had problems; see the log"
            if (Core.connected) Toast.makeText(this, where, Toast.LENGTH_LONG).show() else status(where)
            updateButtons()
        }
    }

    private fun status(text: String) { ui.post { statusText.text = text } }

    private fun log(level: String, text: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        appendLog("$stamp [$level] $text", level == "WARN")
    }

    private fun appendLog(line: String, warn: Boolean) {
        ui.post {
            val start = logBuffer.length
            logBuffer.append(line).append('\n')
            if (warn) logBuffer.setSpan(ForegroundColorSpan(Color.rgb(200, 90, 0)), start, logBuffer.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (logBuffer.length > 60_000) logBuffer.delete(0, logBuffer.length - 50_000)
            logText.text = logBuffer
            logScroll.post { logScroll.scrollTo(0, maxOf(0, logText.height - logScroll.height)) }
        }
    }
}
