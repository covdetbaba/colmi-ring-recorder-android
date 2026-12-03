package colmi.recorder

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** What the screen needs to hear about. */
interface CoreListener : SessionEvents, KeeperEvents {
    fun phaseChanged()
    fun saved(session: String, files: List<android.net.Uri>, ok: Boolean)
}

/**
 * The recording itself lives here, not in the screen, so it keeps going when the screen
 * is off or the activity is rebuilt. The foreground service keeps the process alive.
 *
 * Connect: a [RingKeeper] per ring holds its link (the ring never loses it, so it never goes
 * silent). Record: each keeper hands its open link to a [RingSession], which starts the stream at
 * once. Stop: the session hands the link back and the keeper holds it again until Disconnect.
 */
object Core : SessionEvents, KeeperEvents {
    /** Documents/<folder> of the current or last session (from Settings). */
    @Volatile var folder = "Ring_logs"; private set
    @Volatile private var alertsOn = true

    @Volatile var listener: CoreListener? = null
    /** Rings held connected (between Connect and Disconnect). */
    val keepers = CopyOnWriteArrayList<RingKeeper>()
    val connected get() = keepers.isNotEmpty()
    val sessions = CopyOnWriteArrayList<RingSession>()
    @Volatile var sessionName = ""; private set
    @Volatile var recording = false; private set
    @Volatile var saving = false; private set
    @Volatile var startWallMs = 0L; private set
    @Volatile var durationS = 0.0; private set
    @Volatile var lastSession = ""; private set
    @Volatile var lastFiles: List<android.net.Uri> = emptyList(); private set
    private val logLines = ArrayList<String>()
    private val connectLock = Object()
    private var appCtx: Context? = null
    private var tone: ToneGenerator? = null

    private fun stamp() = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())

    //------------------------------------------------------------------ SessionEvents
    override fun info(text: String) { log("INFO", text); listener?.info(text) }
    override fun warning(text: String) { log("WARN", text); listener?.warning(text) }
    override fun ringChanged(s: RingSession) { listener?.ringChanged(s) }

    override fun liftNeeded(s: RingSession) {
        warning("${s.ref.name} is charging and will not stream. Lift it off the charger now.")
        alert()
        appCtx?.let { RecordingService.update(it, "Lift ${s.ref.name} off the charger") }
        listener?.liftNeeded(s)
    }

    override fun ringSilent(s: RingSession) {
        warning("${s.ref.name} cannot be reached. Unless its firmware is an odd 1.01.NN version, a ring that loses its " +
                "link while streaming stops advertising until it touches its charger. Put it on the charger for a few " +
                "seconds. The app reconnects by itself. Then lift it off.")
        alert()
        appCtx?.let { RecordingService.update(it, "Touch ${s.ref.name} to its charger") }
        listener?.ringSilent(s)
    }

    //------------------------------------------------------------------ KeeperEvents
    private var lastIdleNote = ""

    private val pendingHr = java.util.Collections.synchronizedSet(HashSet<String>())
    /** Rings whose heart-rate log the current/last recording paused. */
    val hrPaused = java.util.Collections.synchronizedSet(HashSet<String>())
    private fun hrPrefs() = appCtx?.getSharedPreferences("hr_restore", Context.MODE_PRIVATE)

    override fun keeperChanged(k: RingKeeper) {
        if (k.hrRestore == null && pendingHr.remove(k.ref.address)) hrPrefs()?.edit()?.remove(k.ref.address)?.apply()
        listener?.keeperChanged(k)
        if (recording || saving) return
        val note = keepers.joinToString("   ") { "${it.ref.name}: ${it.describe(signal = false)}" }
        if (note != lastIdleNote) { lastIdleNote = note; appCtx?.let { RecordingService.update(it, note) } }
    }

    override fun keeperSilent(k: RingKeeper) {
        warning("${k.ref.name} cannot be reached. Unless its firmware is an odd 1.01.NN version, a ring that lost its " +
                "link while streaming stops advertising until it touches its charger. Put it on the charger for a " +
                "moment. The app reconnects by itself.")
        alert()
        listener?.keeperSilent(k)
    }

    private fun log(level: String, text: String) {
        Log.i(TAG, "[$level] $text")
        synchronized(logLines) { logLines.add("${stamp()} [$level] $text") }
    }

    /** This session's log so far (for a screen that was rebuilt mid-recording). */
    fun logSnapshot(): List<String> = synchronized(logLines) { ArrayList(logLines) }

    fun alert() {
        if (!alertsOn) return
        try {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
        } catch (_: Exception) {}
        try {
            val v = appCtx?.getSystemService(Vibrator::class.java)
            v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 250, 150, 250), -1))
        } catch (_: Exception) {}
    }

    private fun folderName(r: RingRef) =
        (r.name + "_" + r.address.replace(":", "").takeLast(4)).replace(Regex("[^A-Za-z0-9_-]"), "_")

    //------------------------------------------------------------------ connect
    private var factory: TransportFactory? = null

    /** Hold these rings connected until [disconnect]. Rings already held are left as they are. */
    fun connect(ctx: Context, rings: List<RingRef>, settings: RingSettings) {
        if (recording || saving) return
        appCtx = ctx.applicationContext
        alertsOn = settings.alerts
        val f = factory ?: BleFactory(ctx.applicationContext).also { factory = it }
        val timing = settings.timing()
        val fresh = rings.filter { r -> keepers.none { it.ref.address == r.address } }
        if (fresh.isEmpty()) return
        RecordingService.start(ctx)
        for (r in fresh) {
            val k = RingKeeper(r, f, this, connectLock, timing)
            //a heart-rate log paused by a recording that never reached Stop (app killed) is put back now
            hrPrefs()?.getString(r.address, null)?.let { k.hrRestore = Protocol.unhex(it); pendingHr.add(r.address) }
            keepers.add(k)
            k.start()
        }
        info("Connecting ${fresh.joinToString { it.name }}. The app keeps the ring connected so Record starts at once.")
        listener?.phaseChanged()
    }

    /** Let all rings go. */
    fun disconnect(ctx: Context) {
        if (recording || saving || keepers.isEmpty()) return
        val list = keepers.toList()
        keepers.clear()
        thread(name = "disconnect") {
            list.forEach { it.release() }
            info("Disconnected ${list.joinToString { it.ref.name }}.")
            RecordingService.stop(ctx.applicationContext)
            listener?.phaseChanged()
        }
        listener?.phaseChanged()
    }

    /** Why Record cannot start for these rings now, or null when it can. */
    fun notReadyReason(rings: List<RingRef>): String? {
        if (recording || saving) return "A recording is running."
        if (rings.isEmpty()) return "No ring selected."
        for (r in rings) {
            val k = keepers.firstOrNull { it.ref.address == r.address } ?: return "${r.name} is not connected. Press Connect."
            k.notReadyReason()?.let { return it }
        }
        return null
    }

    //------------------------------------------------------------------ record
    /**
     * Start recording the held rings at once. Returns null when started, otherwise the reason it
     * could not start (ring on its charger, not connected yet...): Record never waits for a lift.
     */
    fun start(ctx: Context, rings: List<RingRef>, settings: RingSettings): String? {
        notReadyReason(rings)?.let { return it }
        for (r in rings) {
            val k = keepers.first { it.ref.address == r.address }
            if (!k.confirmReady()) return k.notReadyReason() ?: "${r.name} did not answer. Try Record again."
        }
        appCtx = ctx.applicationContext
        val base = factory ?: BleFactory(ctx.applicationContext).also { factory = it }
        synchronized(logLines) { logLines.clear() }
        sessions.clear()
        sessionName = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date())
        this.durationS = settings.durationS
        folder = settings.folder
        alertsOn = settings.alerts
        val timing = settings.timing()
        val t0 = SystemClock.elapsedRealtimeNanos()
        startWallMs = System.currentTimeMillis()
        val dir = File(ctx.filesDir, "active/$sessionName")
        recording = true
        hrPaused.clear()
        for (r in rings) {
            val keeper = keepers.first { it.ref.address == r.address }
            //the ring's own heart-rate measurements cost samples at 100 Hz: pause its log until Stop
            val hr = if (settings.pauseHr) keeper.pauseHeartRateLog() else null
            val files = RingFiles(File(dir, folderName(r)), t0, startWallMs, settings.saveOptical, settings.savePackets)
            val held = keeper.handOver()
            if (hr != null) {
                keeper.hrRestore = hr                      //put back by the keeper once it holds the ring again
                hrPaused.add(r.address)
                pendingHr.add(r.address)
                hrPrefs()?.edit()?.putString(r.address, Protocol.hex(hr))?.apply()   //survives an app kill
            }
            sessions.add(RingSession(r, HandoverFactory(base, held), files, this, connectLock,
                SystemClock::elapsedRealtimeNanos, timing, settings.layoutOverride(), settings.countsPerG.takeIf { it > 0 },
                settings.rateHz, keepLink = { t -> keeper.start(t as? Relay) }))
        }
        info("Session $sessionName: ${rings.size} ring(s) at ${RingSettings.fmt(settings.rateHz)} Hz" +
             (if (durationS > 0) ", stops by itself after ${durationS.toInt()} s of data." else ", until Stop."))
        RecordingService.start(ctx)
        RecordingService.setAwake(true)
        listener?.phaseChanged()
        for (s in sessions) s.start()
        thread(name = "watch") { watch(ctx.applicationContext) }
        return null
    }

    /** Auto-stop and the notification text. */
    private fun watch(ctx: Context) {
        var lastNote = 0L
        while (recording) {
            Thread.sleep(500)
            if (!recording) break
            val first = sessions.map { it.firstSampleNanos }.filter { it > 0 }.minOrNull()
            val now = SystemClock.elapsedRealtimeNanos()
            if (durationS > 0 && first != null) {
                //"N s of data": every ring that has streamed must have N s of data, so a dropout
                //does not shorten the recording. A ring that never comes back stops it 5 min later.
                val streaming = sessions.filter { it.samples > 0 }
                val wall = (now - first) / 1e9
                if (streaming.all { it.dataSeconds >= durationS - 0.5 }) {
                    info("Duration reached: ${durationS.toInt()} s of data.")
                    stop(ctx); break
                }
                if (wall >= durationS + 300) {
                    warning("Stopping: ${durationS.toInt()} s of data not reached ${wall.toInt()} s after the start (link problems).")
                    stop(ctx); break
                }
            }
            if (System.currentTimeMillis() - lastNote > 2000 &&
                sessions.none { it.state.startsWith("ON CHARGER") || it.state.startsWith("SILENT") }) {
                lastNote = System.currentTimeMillis()
                val s = (System.currentTimeMillis() - startWallMs) / 1000
                RecordingService.update(ctx, String.format(Locale.US, "%d:%02d  ", s / 60, s % 60) +
                    sessions.joinToString("   ") { "${it.ref.name}: ${it.samples} samples, ${it.state}" })
            }
        }
    }

    fun stop(ctx: Context) {
        if (!recording) return
        recording = false
        saving = true
        listener?.phaseChanged()
        val app = ctx.applicationContext
        thread(name = "stop") {
            sessions.forEach { it.requestStop() }
            sessions.forEach { it.join(10_000) }
            //each session gave its open link back to its keeper; a ring whose link was down reconnects now
            keepers.forEach { it.start() }
            val dir = File(app.filesDir, "active/$sessionName")
            for (s in sessions) {
                info(s.summary())
                s.files.close()
                //streaming re-timing (same fit as RingFiles.retime, little memory). An arrival pause over 1.3 s is a gap
                //only when the timeline after it is shifted or the shift cannot be judged, so a Bluetooth pause with the
                //samples queued and sent afterwards (firmware 1.01.15 catches up) is not a gap when it can be judged.
                val segs = try { Retime.run(java.io.File(s.files.dir, "accel.csv"), startWallMs, s.streamHz) }
                           catch (e: Throwable) { warning("${s.ref.name}: could not re-time samples: ${e.message}"); emptyList() }
                if (segs.isNotEmpty()) info("${s.ref.name}: ${segs.size} moving segment(s), rates " +
                    segs.joinToString { String.format(Locale.US, "%.2f", it.rateHz) } + " Hz.")
                s.files.info(infoText(s, segs))
            }
            synchronized(logLines) { File(dir, "log.txt").writeText(logLines.joinToString("\n") + "\n") }
            val (files, ok) = export(app, dir, sessionName)
            lastSession = sessionName
            lastFiles = files
            saving = false
            if (keepers.isEmpty()) RecordingService.stop(app)
            else {
                RecordingService.setAwake(false)
                lastIdleNote = ""
                keepers.firstOrNull()?.let { keeperChanged(it) }
            }
            listener?.saved(sessionName, files, ok)
            listener?.phaseChanged()
        }
    }

    private fun infoText(s: RingSession, segs: List<RingFiles.Segment>): String = buildString {
        appendLine("ring: ${s.ref.name}")
        appendLine("address: ${s.ref.address}")
        appendLine("firmware: ${s.firmware}")
        appendLine("hardware: ${s.hardware}")
        appendLine("accelerometer packing: ${s.layout.label}, ${s.countsPerG} counts per g")
        appendLine("session start: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(Date(startWallMs))}")
        appendLine("result: ${s.summary()}")
        appendLine("battery at last reply: ${s.battery} %")
        if (s.ref.address in hrPaused) appendLine("ring heart-rate log: paused during this recording (its measurements cost samples), put back at Stop")
        appendLine()
        appendLine("stream: " + if (s.batchStream) String.format(Locale.US,
                "every buffered sample (patched firmware), nominal %s Hz, %d missed, %d samples left out (%s)",
                RingSettings.fmt(s.streamHz), s.missed, s.wakeDropped,
                if (s.selfMarking) "chip setup changed by the ring" else "wake-mode bursts") else "1 sample per second (stock firmware)")
        if (s.selfMarking) appendLine("  (left out: now and then the ring's own firmware changes the chip setup. The ring marks those\n" +
                "  packets, and the app drops them plus 3 settling samples. They are not in accel.csv. They appear only\n" +
                "  as raw packets in packets.csv, which is written only when it is switched on in Settings.)")
        else if (s.batchStream) appendLine("  (wake-mode samples: while the ring's firmware pauses the stream it runs the accelerometer at\n" +
                "  +-2 g and a higher rate. Those come out as one burst afterwards and are not in accel.csv. They appear\n" +
                "  only as raw packets in packets.csv, which is written only when it is switched on in Settings.)")
        for ((k, g) in segs.withIndex()) appendLine(String.format(Locale.US,
            "  segment %d: %.1f - %.1f s, %d samples, %.3f Hz %s", k + 1, g.startS, g.endS, g.samples, g.rateHz,
            if (g.fitted) "(measured)" else "(nominal: too short to fit, or the fitted rate was more than 3 % off nominal)"))
        appendLine()
        appendLine("accel.csv: one row per accelerometer sample.")
        appendLine("  x_g, y_g, z_g = acceleration in g along the accelerometer chip's axes (RT12 rings; app 1.2 and")
        appendLine("  older wrote these rotated: old x = chip z, old y = chip x, old z = chip y).")
        appendLine("  mag_g = |a|; roll_deg, pitch_deg = tilt from gravity, only right when still = 1 (|a| within")
        appendLine("  0.1 g of 1 g). The ring has no gyroscope, so no yaw.")
        appendLine("  t_s = sample time from the session start. Patched firmware: evenly spaced within each segment at")
        appendLine("  that segment's rate (listed above), on a timeline fitted to the burst arrival times. A segment ends")
        appendLine("  wherever seq does not step by one. An arrival pause over 1.3 s ends it only when the samples after\n" +
                   "  the pause sit more than 0.25 s later on the fitted timeline than those before it (samples lost in\n" +
                   "  the ring without a seq jump), or when this cannot be judged: no timeline could be fitted on either\n" +
                   "  side, or fewer than 500 samples follow before the next seq jump or the end of the file.\n" +
                   "  Stock firmware: arrival time.")
        if (!s.selfMarking) appendLine("  When the ring is still, its firmware stops the accelerometer, so there are no rows then.")
        appendLine("  unix_ms/time_iso = t_s on the phone's clock. rx_t_s = when the packet arrived.")
        appendLine("  seq = sample number (jumps where samples were missed or left out). slot = position in the ring's buffer")
        appendLine("  (-1 on stock firmware). link = which connection the row came through.")
        appendLine("optical.csv (written only when switched on in Settings): raw PPG and SpO2 values as the ring sends them.")
        appendLine("packets.csv (written only when switched on in Settings): every notification from the ring as hex, for checking.")
    }

    /**
     * Copy a finished session from app storage to Documents/<folder>/<session>, where folder is the Save to
     * setting (Ring_logs by default), then delete the session from app storage. On a failure it stays there.
     */
    private fun export(ctx: Context, dir: File, name: String): Pair<List<android.net.Uri>, Boolean> {
        return try {
            val uris = Storage.exportDir(ctx, dir, "$folder/$name")
            dir.deleteRecursively()
            info("Saved to Documents/$folder/$name (${uris.size} files).")
            uris to true
        } catch (e: Exception) {
            warning("Could not copy to Documents: ${e.message}. The data are still in the app's storage and will be copied next time the app opens.")
            emptyList<android.net.Uri>() to false
        }
    }

    /** A session that never reached Stop (app killed, phone restarted) is copied out on the next start. */
    fun recoverLeftovers(ctx: Context, intoFolder: String) {
        if (recording || saving) return
        val active = File(ctx.filesDir, "active")
        val dirs = active.listFiles()?.filter { it.isDirectory } ?: return
        for (d in dirs) {
            val name = d.name + "_recovered"
            try {
                val uris = Storage.exportDir(ctx, d, "$intoFolder/$name")
                d.deleteRecursively()
                lastSession = name
                folder = intoFolder
                lastFiles = uris
                warning("Recovered an unfinished recording: Documents/$intoFolder/$name.")
            } catch (e: Exception) {
                warning("Could not recover ${d.name}: ${e.message}")
            }
        }
    }
}
