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
interface CoreListener : SessionEvents {
    fun phaseChanged()
    fun saved(session: String, files: List<android.net.Uri>, ok: Boolean)
}

/**
 * The recording itself lives here, not in the screen, so it keeps going when the screen
 * is off or the activity is rebuilt. The foreground service keeps the process alive.
 */
object Core : SessionEvents {
    /** Documents/<folder> of the current or last session (from Settings). */
    @Volatile var folder = "Ring_logs"; private set
    @Volatile private var alertsOn = true

    @Volatile var listener: CoreListener? = null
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
        warning("${s.ref.name} cannot be reached. After a lost link the ring stops advertising until it touches " +
                "its charger: put it on the charger for a few seconds. The app reconnects by itself, then lift it.")
        alert()
        appCtx?.let { RecordingService.update(it, "Touch ${s.ref.name} to its charger") }
        listener?.ringSilent(s)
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

    //------------------------------------------------------------------ check
    class CheckResult(val ref: RingRef, val firmware: String?, val hardware: String?,
                      val battery: Int?, val charging: Boolean?, val rssi: Int?, val error: String?)

    /** Connect to each ring in turn, read firmware, battery and signal, then let go. */
    fun check(ctx: Context, refs: List<RingRef>, factory: TransportFactory = BleFactory(ctx.applicationContext)): List<CheckResult> =
        refs.map { ref ->
            var batt: Protocol.Reply.Battery? = null
            val lock = Object()
            val onPacket = { p: ByteArray, _: Long ->
                val r = Protocol.parse(p, Protocol.Layout.R02)
                if (r is Protocol.Reply.Battery) synchronized(lock) { batt = r; lock.notifyAll() }
            }
            try {
                val t = try {
                    synchronized(connectLock) { factory.connect(ref, 25_000, false, onPacket, {}) }
                } catch (e: LinkLostException) {
                    info("${ref.name}: direct connect failed (${e.message}), waiting for its next advertisement")
                    factory.connect(ref, 40_000, true, onPacket, {})
                }
                try {
                    val fw = t.readText(Uuids.DEVICE_INFO, Uuids.FIRMWARE)
                    val hw = t.readText(Uuids.DEVICE_INFO, Uuids.HARDWARE)
                    val rssi = t.rssi()
                    t.write(Protocol.BATTERY)
                    synchronized(lock) { if (batt == null) lock.wait(3000) }
                    CheckResult(ref, fw, hw, batt?.percent, batt?.charging, rssi, null)
                } finally { t.close() }
            } catch (e: Exception) {
                CheckResult(ref, null, null, null, null, null, e.message ?: e.javaClass.simpleName)
            }
        }

    //------------------------------------------------------------------ record
    fun start(ctx: Context, rings: List<RingRef>, settings: RingSettings,
              factory: TransportFactory = BleFactory(ctx.applicationContext)) {
        if (recording || saving) return
        appCtx = ctx.applicationContext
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
        for (r in rings) {
            val files = RingFiles(File(dir, folderName(r)), t0, startWallMs, settings.saveOptical, settings.savePackets)
            sessions.add(RingSession(r, factory, files, this, connectLock, SystemClock::elapsedRealtimeNanos, timing,
                settings.layoutOverride(), settings.countsPerG.takeIf { it > 0 }, settings.rateHz))
        }
        recording = true
        info("Session $sessionName: ${rings.size} ring(s)" +
             (if (durationS > 0) ", stops by itself after ${durationS.toInt()} s of data." else ", until Stop."))
        RecordingService.start(ctx)
        listener?.phaseChanged()
        thread(name = "start") {
            for (s in sessions) { s.start(); Thread.sleep(300) }
        }
        thread(name = "watch") { watch(ctx.applicationContext) }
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
            val dir = File(app.filesDir, "active/$sessionName")
            for (s in sessions) {
                info(s.summary())
                s.files.close()
                val segs = try { s.files.retime(s.streamHz) } catch (e: Exception) { warning("${s.ref.name}: could not re-time samples: ${e.message}"); emptyList() }
                if (segs.isNotEmpty()) info("${s.ref.name}: ${segs.size} moving segment(s), rates " +
                    segs.joinToString { String.format(Locale.US, "%.2f", it.rateHz) } + " Hz.")
                s.files.info(infoText(s, segs))
            }
            synchronized(logLines) { File(dir, "log.txt").writeText(logLines.joinToString("\n") + "\n") }
            val (files, ok) = export(app, dir, sessionName)
            lastSession = sessionName
            lastFiles = files
            saving = false
            RecordingService.stop(app)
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
        appendLine()
        appendLine("stream: " + if (s.batchStream) String.format(Locale.US,
                "every buffered sample (patched firmware), nominal %s Hz, %d missed, %d samples left out (%s)",
                RingSettings.fmt(s.streamHz), s.missed, s.wakeDropped,
                if (s.selfMarking) "chip setup changed by the ring" else "wake-mode bursts") else "1 sample per second (stock firmware)")
        if (s.selfMarking) appendLine("  (left out: now and then the ring's own firmware changes the chip setup; the ring marks those\n" +
                "  packets and the app drops them plus 3 settling samples; they are kept only in packets.csv)")
        else if (s.batchStream) appendLine("  (wake-mode samples: while the ring's firmware pauses the stream it runs the accelerometer at\n" +
                "  +-2 g and a higher rate; those come out as one burst afterwards and are kept only in packets.csv)")
        for ((k, g) in segs.withIndex()) appendLine(String.format(Locale.US,
            "  segment %d: %.1f - %.1f s, %d samples, %.3f Hz %s", k + 1, g.startS, g.endS, g.samples, g.rateHz,
            if (g.fitted) "(measured)" else "(too short to measure: nominal)"))
        appendLine()
        appendLine("accel.csv: one row per accelerometer sample.")
        appendLine("  x_g, y_g, z_g = acceleration in g along the accelerometer chip's axes (RT12 rings; app 1.2 and")
        appendLine("  older wrote these rotated: old x = chip z, old y = chip x, old z = chip y).")
        appendLine("  mag_g = |a|; roll_deg, pitch_deg = tilt from gravity, only right when still = 1 (|a| within")
        appendLine("  0.1 g of 1 g). The ring has no gyroscope, so no yaw.")
        appendLine("  t_s = sample time from the session start. Patched firmware: evenly spaced within each segment at")
        appendLine("  that segment's measured rate (listed above), fitted to the burst arrival times; segments break at")
        appendLine("  pauses over 1.3 s, where the chip's 32-sample buffer may have overflowed. Stock firmware: arrival time.")
        if (!s.selfMarking) appendLine("  When the ring is still, its firmware stops the accelerometer, so there are no rows then.")
        appendLine("  unix_ms/time_iso = t_s on the phone's clock. rx_t_s = when the packet arrived.")
        appendLine("  seq = sample number (jumps where samples were missed). slot = position in the ring's buffer")
        appendLine("  (-1 on stock firmware). link = which connection the row came through.")
        appendLine("optical.csv: raw PPG and SpO2 values as the ring sends them.")
        appendLine("packets.csv: every notification from the ring as hex, for checking.")
    }

    /** Copy a finished session from app storage to Documents/Ring_logs, then delete the copy. */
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
