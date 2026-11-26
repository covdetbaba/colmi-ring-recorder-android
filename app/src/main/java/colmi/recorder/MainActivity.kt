package colmi.recorder

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Main screen: one card per ring (its state drawn as a coloured circle), one big Record/Stop button,
 * the live signal while recording, the settings as chips, and the activity log.
 */
class MainActivity : Activity(), CoreListener {

    private enum class Phase { IDLE, SCANNING, CHECKING }

    private class Found(val address: String, val name: String, var rssi: Int?) {
        var include = true
        var check = ""
        lateinit var card: RingCard
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var kit: Kit
    private lateinit var scanner: RingScanner
    private val found = LinkedHashMap<String, Found>()
    private var phase = Phase.IDLE

    private lateinit var statusText: TextView
    private lateinit var ringsBox: LinearLayout
    private lateinit var emptyCard: LinearLayout
    private lateinit var recordBtn: RecordButton
    private lateinit var recordLabel: TextView
    private lateinit var timerText: TextView
    private lateinit var timerSub: TextView
    private lateinit var chipsRow: LinearLayout
    private lateinit var liveCard: LinearLayout
    private lateinit var wave: WaveView
    private lateinit var legend: TextView
    private lateinit var statValues: List<TextView>
    private lateinit var btnScan: TextView
    private lateinit var btnConnect: TextView
    private lateinit var btnShare: TextView
    private lateinit var lastText: TextView
    private lateinit var logText: TextView
    private lateinit var logToggle: TextView
    private var logOpen = false
    private var settings = RingSettings()
    private var durationOverride: Double? = null      //debug test hook only, never saved
    private var rateOverride: Double? = null          //debug test hook only, never saved
    private val logBuffer = SpannableStringBuilder()

    //================================================================= layout
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        kit = Kit(this)
        scanner = RingScanner(this)
        val px = { v: Number -> kit.px(v) }
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val root = kit.column().apply { setPadding(px(16), px(14), px(16), px(28)) }

        //header: title, status line, settings
        val header = kit.row()
        val titles = kit.column()
        titles.addView(kit.text(25f, Pal.TEXT, "sans-serif-medium").apply { text = "Modal Ring" })
        statusText = kit.text(14.5f, Pal.TEXT2).apply { text = "Starting…"; setPadding(0, px(7), 0, 0) }
        titles.addView(statusText)
        header.addView(titles, LinearLayout.LayoutParams(0, wrap, 1f))
        header.addView(IconView(this, kit, IconView.Kind.SLIDERS).apply { setOnClickListener { openSettings() } },
            LinearLayout.LayoutParams(px(46), px(46)))
        root.addView(header)
        root.addView(kit.gap(18))

        //rings
        ringsBox = kit.column()
        emptyCard = kit.card().apply {
            addView(kit.text(17f, Pal.TEXT, "sans-serif-medium").apply { text = "No ring yet" })
            addView(kit.text(14f, Pal.TEXT2).apply {
                text = "Pair the ring with QRing once, or put it on its charger near the phone and press Scan."
                setPadding(0, px(8), 0, 0); setLineSpacing(px(2).toFloat(), 1f)
            })
        }
        ringsBox.addView(emptyCard)
        root.addView(ringsBox)

        //record / stop
        val rec = kit.column().apply { gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, px(8), 0, px(12)) }
        recordBtn = RecordButton(this).apply { setOnClickListener { onRecordPressed() } }
        rec.addView(recordBtn, LinearLayout.LayoutParams(px(116), px(116)))
        timerText = kit.text(42f, Pal.TEXT, "sans-serif-light").apply { gravity = Gravity.CENTER; setPadding(0, px(12), 0, 0) }
        rec.addView(timerText)
        recordLabel = kit.text(15f, Pal.TEXT2, "sans-serif-medium").apply { gravity = Gravity.CENTER; setPadding(0, px(12), 0, 0) }
        rec.addView(recordLabel)
        timerSub = kit.text(13f, Pal.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, px(5), 0, 0) }
        rec.addView(timerSub)
        root.addView(rec, LinearLayout.LayoutParams(match, wrap))

        //settings as chips
        chipsRow = kit.column()
        root.addView(chipsRow, LinearLayout.LayoutParams(match, wrap))
        root.addView(kit.gap(18))

        //live signal (while recording)
        liveCard = kit.card()
        val liveHead = kit.row()
        liveHead.addView(kit.weighted(kit.text(17f, Pal.TEXT, "sans-serif-medium").apply { text = "Live signal" }))
        liveHead.addView(kit.text(12f, Pal.MUTED).apply { text = "last 5 s · g" })
        liveCard.addView(liveHead)
        wave = WaveView(this, kit)
        liveCard.addView(wave, LinearLayout.LayoutParams(match, px(150)).apply { topMargin = px(12) })
        legend = kit.text(13f, Pal.TEXT2, "monospace").apply { setPadding(0, px(10), 0, 0) }
        liveCard.addView(legend)
        val stats = kit.row().apply { setPadding(0, px(12), 0, 0) }
        val names = listOf("samples", "rate Hz", "missed", "|a| g")
        statValues = names.mapIndexed { i, n ->
            val tile = kit.column().apply { background = kit.rounded(Pal.SURFACE2, 14); setPadding(px(10), px(10), px(8), px(10)) }
            val v = kit.text(17f, Pal.TEXT, "sans-serif-medium").apply { text = "–"; maxLines = 1 }
            tile.addView(v)
            tile.addView(kit.text(11f, Pal.MUTED).apply { text = n; setPadding(0, px(5), 0, 0) })
            stats.addView(kit.weighted(tile, if (i < names.size - 1) 8 else 0))
            v
        }
        liveCard.addView(stats)
        liveCard.visibility = View.GONE
        root.addView(liveCard)

        //ring actions and sharing
        val actions = kit.row()
        btnScan = kit.weighted(kit.pill("Scan") { scan(10) }, 10)
        btnConnect = kit.weighted(kit.pill("Connect", Pal.MINT) { if (Core.connected) disconnect() else connect() })
        actions.addView(btnScan)
        actions.addView(btnConnect)
        root.addView(actions, LinearLayout.LayoutParams(match, wrap))
        lastText = kit.text(13f, Pal.MUTED).apply { setPadding(px(4), px(14), px(4), 0) }
        root.addView(lastText)
        root.addView(kit.gap(10))
        btnShare = kit.pill("Share last recording") { share() }
        root.addView(btnShare, LinearLayout.LayoutParams(match, wrap))
        root.addView(kit.gap(16))

        //activity log
        val logCard = kit.card()
        val logHead = kit.row()
        logHead.addView(kit.weighted(kit.text(17f, Pal.TEXT, "sans-serif-medium").apply { text = "Activity" }))
        logToggle = kit.text(13.5f, Pal.MINT, "sans-serif-medium").apply {
            text = "Show all"; setPadding(px(10), px(6), px(2), px(6))
            setOnClickListener { logOpen = !logOpen; showLog() }
        }
        logHead.addView(logToggle)
        logCard.addView(logHead)
        logText = kit.text(11.5f, Pal.TEXT2, "monospace").apply {
            setTextIsSelectable(true); setPadding(0, px(10), 0, 0); setLineSpacing(px(3).toFloat(), 1f)
        }
        logCard.addView(logText)
        root.addView(logCard)

        setContentView(ScrollView(this).apply { isFillViewport = true; addView(root) })

        settings = RingSettings.load(this)
        showSettings()
        Core.listener = this
        if (Core.recording || Core.saving || Core.connected) {
            //Screen rebuilt while rings are held or recording: show what is running
            for (k in Core.keepers) addRow(Found(k.ref.address, k.ref.name, k.rssi))
            for (s in Core.sessions) if (s.ref.address !in found) addRow(Found(s.ref.address, s.ref.name, s.rssi))
            for (line in Core.logSnapshot()) appendLog(line, line.contains("[WARN]"))
            refreshLoop()
        } else {
            Core.info("Modal Ring ${BuildConfig.VERSION_NAME}. Close the QRing app. The app connects to the paired " +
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

    /** The settings as tappable chips under the Record button. */
    private fun showSettings() {
        val shown = durationOverride?.let { d -> RingSettings.load(this).also { it.durationS = d } } ?: settings
        rateOverride?.let { shown.rateHz = it }
        val files = listOfNotNull("accel", if (shown.saveOptical) "optical" else null, if (shown.savePackets) "packets" else null)
        val rows = listOf(
            listOf("${RingSettings.fmt(shown.rateHz)} Hz",
                   if (shown.durationS > 0) "${RingSettings.fmt(shown.durationS)} s" else "until Stop",
                   shown.folder),
            listOfNotNull("files: " + files.joinToString(" + "),
                   if (durationOverride != null || rateOverride != null) "test run" else null))
        chipsRow.removeAllViews()
        for ((r, tags) in rows.withIndex()) {
            val row = kit.row().apply { gravity = Gravity.CENTER; if (r > 0) setPadding(0, kit.px(8), 0, 0) }
            for ((i, t) in tags.withIndex()) row.addView(kit.tagChip(t) { openSettings() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { if (i > 0) marginStart = kit.px(8) })
            chipsRow.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun openSettings() {
        if (busy()) { Toast.makeText(this, "Settings open again after the recording.", Toast.LENGTH_SHORT).show(); return }
        startActivity(Intent(this, SettingsActivity::class.java))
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
        i.getStringExtra("rate")?.toDoubleOrNull()?.takeIf { it in Protocol.RATE_CODES }?.let { rateOverride = it; showSettings() }
        when (i.getStringExtra("cmd")) {
            "scan" -> scan(i.getStringExtra("seconds")?.toIntOrNull() ?: 10)
            "connect", "check" -> connect()
            "disconnect" -> disconnect()
            "record", "start" -> startRecording()
            "ota" -> firmwareUpdate(i.getStringExtra("file"), i.getStringExtra("sha256"))
            "stop" -> stopRecording()
            "log" -> { logOpen = i.getStringExtra("open") != "0"; showLog() }
            "send" -> {          //--es hex 1601 = command 0x16, data 01 (the checksum is added)
                val b = Protocol.unhex(i.getStringExtra("hex") ?: "")
                if (b.isNotEmpty()) {
                    val p = Protocol.packet(*IntArray(b.size) { b[it].toInt() and 0xFF })
                    val ok = if (Core.recording) Core.sessions.firstOrNull()?.send(p) == true else Core.keepers.firstOrNull()?.send(p) == true
                    Core.info("debug send ${Protocol.hex(p)}: " + (if (ok) "sent" else "not connected"))
                }
            }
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
                     "Allow it in Settings > Apps > Modal Ring > Permissions.")
    }

    private fun bluetoothOn(): Boolean {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null) { Core.warning("This phone has no Bluetooth."); return false }
        if (!adapter.isEnabled) {
            Core.warning("Bluetooth is off. Turn it on, then press Connect.")
            status("Bluetooth is off")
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
        status("Connecting…")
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
        status("Scanning for rings…")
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
        if (f != null) { f.rssi = rssi; if (!Core.connected) refreshIdle(f); return }
        addRow(Found(address, name, rssi))
    }

    private fun addRow(f: Found) {
        found[f.address] = f
        f.card = RingCard(this, kit, f.name, f.address, f.include) { c -> f.include = c; updateButtons() }
        if (emptyCard.parent != null) ringsBox.removeView(emptyCard)
        ringsBox.addView(f.card)
        refreshIdle(f)
        updateButtons()
    }

    /** A ring that is listed but not held. */
    private fun refreshIdle(f: Found) {
        f.card.box.visibility = View.VISIBLE
        val paired = f.check.startsWith("paired")
        f.card.show(RingView.Look.OFF, if (paired) "PAIRED" else "FOUND", Pal.TEXT2, "–", "battery",
            f.rssi?.let { "signal $it dBm" } ?: (if (paired) "paired with this phone" else ""), "",
            "Press Connect to keep it ready to record.")
    }

    private fun selected() = found.values.filter { it.include }.map { RingRef(it.address, it.name) }

    private fun onRecordPressed() {
        when {
            Core.saving -> {}
            Core.recording -> stopRecording()
            else -> startRecording()
        }
    }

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
        for (f in found.values.filter { f -> refs.none { it.address == f.address } }.toList()) {
            ringsBox.removeView(f.card)
            found.remove(f.address)
        }
        status("Recording")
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
        status("Updating ${ref.name} firmware… keep it near the phone")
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
        status("Stopping and saving…")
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
            if (!(Core.recording || Core.saving || Core.connected) || isDestroyed) { looping = false; updateButtons(); return }
            refreshLive()
            ui.postDelayed({ tick() }, 500)
        }
        tick()
    }

    /** Between recordings: each held ring's state, and what Record would do now. */
    private fun refreshHeld() {
        liveCard.visibility = View.GONE
        wave.running = false
        for (k in Core.keepers) {
            val f = found[k.ref.address] ?: continue
            f.card.box.visibility = View.GONE
            val look: RingView.Look; val chip: String; val col: Int; val hint: String; var hintCol = Pal.TEXT2
            when (k.state) {
                RingKeeper.State.READY -> { look = RingView.Look.READY; chip = "READY"; col = Pal.MINT; hint = "" }
                RingKeeper.State.ON_CHARGER -> { look = RingView.Look.CHARGING; chip = "ON CHARGER"; col = Pal.AMBER
                    hint = "Lift it off the charger to record."; hintCol = Pal.AMBER }
                RingKeeper.State.CONNECTING -> { look = RingView.Look.CONNECTING; chip = "CONNECTING"; col = Pal.BLUE; hint = "Connecting to the ring…" }
                RingKeeper.State.UNREACHABLE -> { look = RingView.Look.UNREACHABLE; chip = "NOT REACHABLE"; col = Pal.RED
                    hint = "Touch it to its charger for a moment; the app reconnects by itself."; hintCol = Pal.RED }
                RingKeeper.State.RECORDING -> { look = RingView.Look.SAVING; chip = "SAVING"; col = Pal.BLUE; hint = "" }
                RingKeeper.State.RELEASED -> { look = RingView.Look.OFF; chip = "NOT CONNECTED"; col = Pal.TEXT2; hint = "Press Connect." }
            }
            f.card.show(look, chip, col, k.battery?.let { "$it%" } ?: "–", if (k.charging == true) "charging" else "battery",
                k.rssi?.let { "signal $it dBm" } ?: "", k.firmware ?: "", hint, hintCol)
        }
        val why = Core.notReadyReason(Core.keepers.map { it.ref })
        status(when {
            Core.keepers.isEmpty() -> "Disconnected"
            why == null -> "Ready: press Record"
            Core.keepers.any { it.state == RingKeeper.State.ON_CHARGER } -> "On the charger: lift it off to record"
            Core.keepers.any { it.state == RingKeeper.State.UNREACHABLE } -> "Not reachable: touch the ring to its charger"
            else -> "Connecting…"
        })
        refreshRecordArea()
    }

    private fun refreshLive() {
        if (!Core.recording && !Core.saving) { refreshHeld(); return }
        var lift: String? = null
        var wake: String? = null
        for (s in Core.sessions) {
            val f = found[s.ref.address] ?: continue
            f.card.box.visibility = View.GONE
            val onCharger = s.state.startsWith("ON CHARGER")
            val silent = s.state.startsWith("SILENT")
            val streaming = s.state == "recording"
            val look = when {
                Core.saving -> RingView.Look.SAVING
                onCharger -> RingView.Look.CHARGING
                silent -> RingView.Look.UNREACHABLE
                streaming -> RingView.Look.RECORDING
                else -> RingView.Look.CONNECTING
            }
            val (chip, col) = when {
                Core.saving -> "SAVING" to Pal.BLUE
                onCharger -> "ON CHARGER" to Pal.AMBER
                silent -> "NOT REACHABLE" to Pal.RED
                streaming -> "RECORDING" to Pal.RED
                s.samples > 0 -> "RECONNECTING" to Pal.BLUE
                else -> "STARTING" to Pal.BLUE
            }
            val hint = when {
                onCharger -> "Lift it off the charger: the recording goes on."
                silent -> "Touch it to its charger for a moment; the app reconnects by itself."
                else -> ""
            }
            f.card.show(look, chip, col, s.battery?.let { "$it%" } ?: "–", "battery",
                String.format(Locale.US, "%d samples · %.1f Hz", s.samples, if (s.batchStream) s.odrHz else s.rateHz),
                "link ${s.link}" + (if (s.drops > 0) " · ${s.drops} drop(s)" else "") + (s.rssi?.let { " · $it dBm" } ?: ""),
                hint, if (onCharger) Pal.AMBER else Pal.RED)
            if (onCharger) lift = s.ref.name
            if (silent) wake = s.ref.name
        }
        //live signal of the first ring
        val s = Core.sessions.firstOrNull()
        if (s != null) {
            liveCard.visibility = View.VISIBLE
            if (wave.source !== s.live) wave.source = s.live
            wave.window = (5 * s.streamHz).toInt().coerceIn(20, LiveTrace.CAPACITY)
            wave.running = Core.recording
            statValues[0].text = s.samples.toString()
            statValues[1].text = (if (s.batchStream) s.odrHz else s.rateHz).let { if (it > 0) String.format(Locale.US, "%.1f", it) else "–" }
            statValues[2].text = if (s.batchStream) s.missed.toString() else "–"
            val m = s.lastMotion
            statValues[3].text = m?.let { String.format(Locale.US, "%.3f", it.mag) } ?: "–"
            legend.text = if (m == null) "" else SpannableStringBuilder().apply {
                for ((k, pair) in listOf("x" to m.xg, "y" to m.yg, "z" to m.zg).withIndex()) {
                    if (k > 0) append("   ")
                    val st = length
                    append("● ")
                    setSpan(ForegroundColorSpan(Pal.AXES[k]), st, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    append(String.format(Locale.US, "%s %+.3f", pair.first, pair.second))
                }
            }
        }
        when {
            Core.saving -> status("Saving…")
            lift != null -> status("Lift $lift off the charger")
            wake != null -> status("Touch $wake to its charger")
            else -> status(if (Core.sessions.any { it.state == "recording" }) "Recording" else "Starting the stream…")
        }
        refreshRecordArea()
    }

    /** The big button, its label and the timer. */
    private fun refreshRecordArea() {
        val now = System.currentTimeMillis()
        when {
            Core.saving -> {
                recordBtn.mode = RecordButton.Mode.SAVING
                recordLabel.text = "Saving…"
                timerSub.text = ""
            }
            Core.recording -> {
                recordBtn.mode = RecordButton.Mode.RECORDING
                val t = (now - Core.startWallMs) / 1000
                timerText.text = String.format(Locale.US, "%02d:%02d", t / 60, t % 60)
                timerText.visibility = View.VISIBLE
                recordLabel.text = "Tap to stop"
                val d = Core.durationS
                val data = Core.sessions.filter { it.samples > 0 }.minOfOrNull { it.dataSeconds }
                timerSub.text = if (d > 0) String.format(Locale.US, "%d of %d s of data", (data ?: 0.0).toLong(), d.toLong())
                                else "until Stop"
            }
            Core.connected -> {
                val held = Core.keepers
                val ready = Core.notReadyReason(held.map { it.ref }) == null
                recordBtn.mode = if (ready) RecordButton.Mode.IDLE else RecordButton.Mode.WAITING
                timerText.visibility = View.GONE
                recordLabel.text = when {
                    ready -> "Tap to record"
                    held.any { it.state == RingKeeper.State.ON_CHARGER } -> "Lift the ring off its charger"
                    held.any { it.state == RingKeeper.State.UNREACHABLE } -> "Touch the ring to its charger"
                    else -> "Connecting…"
                }
                timerSub.text = ""
            }
            else -> {
                recordBtn.mode = RecordButton.Mode.OFF
                timerText.visibility = View.GONE
                recordLabel.text = "Connect a ring to record"
                timerSub.text = ""
            }
        }
        recordLabel.setTextColor(if (recordBtn.mode == RecordButton.Mode.WAITING) Pal.AMBER else Pal.TEXT2)
        timerSub.visibility = if (timerSub.text.isEmpty()) View.GONE else View.VISIBLE
        //while recording the stop square says enough and the settings cannot change: room for the live chart
        val rec = Core.recording
        recordLabel.visibility = if (rec) View.GONE else View.VISIBLE
        chipsRow.visibility = if (rec || Core.saving) View.GONE else View.VISIBLE
    }

    //================================================================= state
    private fun enable(v: View, on: Boolean) {
        v.isEnabled = on
        v.alpha = if (on) 1f else 0.38f
    }

    private fun updateButtons() {
        val idle = !busy()
        enable(btnScan, idle && !Core.connected)
        btnConnect.text = if (Core.connected) "Disconnect" else "Connect"
        btnConnect.setTextColor(if (Core.connected) Pal.TEXT2 else Pal.MINT)
        enable(btnConnect, idle && (Core.connected || found.values.any { it.include }))
        enable(btnShare, idle && Core.lastFiles.isNotEmpty())
        recordBtn.isEnabled = !Core.saving && phase == Phase.IDLE
        for (f in found.values) f.card.box.isEnabled = idle && !Core.connected
        if (Core.lastSession.isNotEmpty()) {
            lastText.text = "Last recording: Documents/${Core.folder}/${Core.lastSession}"
            lastText.visibility = View.VISIBLE
        } else lastText.visibility = View.GONE
        if (Core.recording || Core.saving) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (!Core.recording && !Core.saving && !Core.connected) { liveCard.visibility = View.GONE; wave.running = false }
        refreshRecordArea()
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
            val where = if (ok) "Saved to Documents/${Core.folder}/$session" else "Saving had problems; see the log"
            if (Core.connected) Toast.makeText(this, where, Toast.LENGTH_LONG).show() else status(where)
            updateButtons()
        }
    }

    private fun status(text: String) { ui.post { if (statusText.text.toString() != text) statusText.text = text } }

    private fun log(level: String, text: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        appendLog("$stamp [$level] $text", level == "WARN")
    }

    private fun appendLog(line: String, warn: Boolean) {
        ui.post {
            val start = logBuffer.length
            logBuffer.append(line).append('\n')
            if (warn) logBuffer.setSpan(ForegroundColorSpan(Pal.AMBER), start, logBuffer.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (logBuffer.length > 60_000) logBuffer.delete(0, logBuffer.length - 50_000)
            showLog()
        }
    }

    /** The log card: the last few lines, or everything. */
    private fun showLog() {
        logToggle.text = if (logOpen) "Show less" else "Show all"
        if (logOpen) { logText.text = logBuffer; return }
        var cut = logBuffer.length
        var lines = 0
        //the first step passes the trailing newline, the next four take one line each
        while (cut > 0 && lines <= 5) { cut = logBuffer.lastIndexOf("\n", cut - 1).let { if (it < 0) 0 else it }; lines++ }
        val from = if (cut == 0) 0 else cut + 1
        logText.text = logBuffer.subSequence(from, maxOf(from, logBuffer.length - 1))
    }
}
