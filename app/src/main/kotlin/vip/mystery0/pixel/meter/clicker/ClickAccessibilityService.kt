package vip.mystery0.pixel.meter.clicker

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.koin.android.ext.android.inject
import vip.mystery0.pixel.meter.R
import vip.mystery0.pixel.meter.data.repository.NetworkRepository
import vip.mystery0.pixel.meter.data.source.NetworkTrafficData
import vip.mystery0.pixel.meter.data.source.impl.SpeedDataSource
import vip.mystery0.pixel.meter.ui.settings.SettingsActivity
import vip.mystery0.pixel.meter.ui.settings.SettingsPage
import java.util.Locale

/**
 * Floating click-scan panel of BLACKDEVIL. It taps up to [MAX_POINTS] points one by one and
 * measures the response lag and data use of each, using PixelMeter's physical-interface counters.
 */
class ClickAccessibilityService : AccessibilityService() {
    private class Point(val view: TextView, val lp: WindowManager.LayoutParams)

    private class Step(
        val lag: Long?,
        val done: Long,
        val kb: Long,
        val rx: Long,
        val spiked: Boolean,
        val ratio: Float,
        val timeout: Boolean,
    )

    private val settingsRepo: ClickSettingsRepository by inject()
    private val repository: NetworkRepository by inject()
    private val dataSource: SpeedDataSource by inject()
    private val taps: TapTracker by inject()
    private val recorder: SpikeRecorder by inject()

    private val points = mutableListOf<Point>()
    private val samples = mutableListOf<ScanSample>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var scanJob: Job? = null
    private lateinit var wm: WindowManager
    private var panel: LinearLayout? = null
    private var report: View? = null
    private var editing = true
    var running = false
        private set
    private var waiting = false
    private var start = 0L
    private var lag: Long? = null
    private var last = 0L
    private var target = ""
    private var smallBefore = false
    private var foreign = 0
    private var sequence = listOf<Int>()
    private var orderText = ""
    private var patternLabel = ""
    private var shuffle: TextView? = null
    private var back: Point? = null
    private var current = 0
    private var warnUntil = 0L
    private var small = false
    private lateinit var handle: TextView
    private lateinit var speed: TextView

    private val cfg get() = settingsRepo.settings.value
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private suspend fun traffic(): NetworkTrafficData = dataSource.getTrafficData()

    private fun params(w: Int, h: Int, px: Int, py: Int) = WindowManager.LayoutParams(
        w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START; x = px; y = py }

    override fun onServiceConnected() {
        instance = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        createChannel()
        showPanel()
        loadPoints()
        scope.launch {
            settingsRepo.settings.map { it.reload }.distinctUntilChanged().drop(1).collect { loadPoints() }
        }
        scope.launch {
            while (isActive) {
                renderSpeed()
                delay(500)
            }
        }
    }

    // ---- Panel ----

    private fun renderSpeed() {
        val dirUp = cfg.spikeDirection == 1
        val s = repository.netSpeed.value
        val state = repository.spikeState.value
        val value = if (dirUp) s.uploadSpeed else s.downloadSpeed
        val kb = value / 1024.0
        val shown = if (kb >= 1024) String.format(Locale.US, "%.1f\nMB/s", kb / 1024.0)
        else String.format(Locale.US, "%.0f\nKB/s", kb)
        val warn = state.isActive || SystemClock.elapsedRealtime() < warnUntil
        speed.text = (if (warn) "SPIKE\n" else "") + (if (dirUp) "↑" else "↓") + shown
        speed.setTextColor(if (warn) Color.WHITE else Color.GREEN)
        panel?.setBackgroundColor(if (warn) Color.RED else Color.argb(220, 20, 26, 38))
    }

    private fun label(t: String, size: Float = 18f) = TextView(this).apply {
        text = t
        textSize = size
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
    }

    private fun patternText(p: Int) = if (p <= 0) "🔀Urut" else "🔀#$p"

    private fun showPanel() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(220, 20, 26, 38))
        }
        val lp = params(dp(44), WindowManager.LayoutParams.WRAP_CONTENT, 0, dp(120))
        fun add(v: View) = box.addView(v, LinearLayout.LayoutParams(dp(44), dp(38)))
        fun button(t: String, action: (TextView) -> Unit) = label(t).also { b ->
            b.setOnClickListener { action(b) }
            add(b)
        }
        handle = label("✥")
        add(handle)
        speed = label("0\nKB/s", 10f)
        add(speed)
        button("▶") { if (running) finish(true) else play() }
        button("＋") add@{
            val n = points.size
            if (n >= MAX_POINTS) {
                toast("Maksimal $MAX_POINTS titik")
                return@add
            }
            addPoint(dp(60 + n % 4 * 50), dp(200 + n / 4 % 8 * 50))
            save()
        }
        button("－") {
            if (points.isNotEmpty()) {
                wm.removeView(points.removeAt(points.lastIndex).view)
                save()
            }
        }
        button("🔓") { setEditing(!editing); it.text = if (editing) "🔓" else "🔒" }
        button("📊") { showReport() }
        shuffle = button(patternText(cfg.pattern)) {
            settingsRepo.put(ClickKeys.PATTERN, 1)
            shuffle?.text = patternText(1)
        }
        shuffle?.textSize = 13f
        shuffle?.setOnLongClickListener {
            settingsRepo.put(ClickKeys.PATTERN, 0)
            shuffle?.text = patternText(0)
            true
        }
        button("⏺") {
            if (recorder.saveNow()) toast("Laporan lonjakan 30 detik tersimpan")
            else toast("Buffer kosong: aktifkan monitoring BLACKDEVIL dulu")
        }
        button("💾") {
            startActivity(
                SettingsActivity.createIntent(this, SettingsPage.ClickScan)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        button("✕") { disableSelf() }
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (running) finish(true)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!running) collapse(!small)
                return true
            }
        })
        drag(handle, box, lp, gestures)
        panel = box
        wm.addView(box, lp)
    }

    private fun collapse(on: Boolean) {
        small = on
        val box = panel ?: return
        for (i in 1 until box.childCount) {
            if (i != 1 && i != 2) box.getChildAt(i).visibility = if (on) View.GONE else View.VISIBLE
        }
    }

    private fun drag(handle: View, window: View, lp: WindowManager.LayoutParams, taps: GestureDetector? = null) {
        var dx = 0f
        var dy = 0f
        var moved = false
        handle.setOnTouchListener { _, e ->
            taps?.onTouchEvent(e)
            if (e.action == MotionEvent.ACTION_DOWN) {
                moved = false
                dx = lp.x - e.rawX
                dy = lp.y - e.rawY
            } else if (e.action == MotionEvent.ACTION_MOVE) {
                moved = true
                lp.x = (e.rawX + dx).toInt()
                lp.y = (e.rawY + dy).toInt()
                wm.updateViewLayout(window, lp)
            } else if (e.action == MotionEvent.ACTION_UP) {
                if (moved) save()
            }
            true
        }
    }

    // ---- Points ----

    private fun loadPoints() {
        stop()
        points.forEach { wm.removeView(it.view) }
        points.clear()
        back?.let { wm.removeView(it.view) }
        back = null
        val c = cfg
        if (c.backMode == 0) {
            val xy = c.backPoint.split(",")
            back = makePoint(
                "K", xy.getOrNull(0)?.toIntOrNull() ?: dp(20), xy.getOrNull(1)?.toIntOrNull() ?: dp(560),
                Color.argb(170, 230, 120, 20)
            )
        }
        shuffle?.text = patternText(c.pattern)
        c.points.split(";").filter { it.isNotEmpty() }.take(MAX_POINTS).forEach {
            val xy = it.split(",")
            val x = xy.getOrNull(0)?.toIntOrNull()
            val y = xy.getOrNull(1)?.toIntOrNull()
            if (x != null && y != null) addPoint(x, y)
        }
    }

    private fun addPoint(x: Int, y: Int) {
        points.add(makePoint((points.size + 1).toString(), x, y, Color.argb(150, 56, 120, 248)))
    }

    private fun makePoint(name: String, x: Int, y: Int, color: Int): Point {
        val view = TextView(this).apply {
            text = name
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp(2), Color.WHITE)
            }
        }
        val lp = params(dp(40), dp(40), x, y)
        drag(view, view, lp)
        val point = Point(view, lp)
        wm.addView(view, lp)
        touchable(point, editing)
        return point
    }

    private fun setEditing(on: Boolean) {
        editing = on
        (points + listOfNotNull(back)).forEach { touchable(it, on) }
    }

    private fun touchable(p: Point, on: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        p.view.alpha = if (editing) 1f else 0f
        p.lp.flags = if (on) p.lp.flags and flag.inv() else p.lp.flags or flag
        wm.updateViewLayout(p.view, p.lp)
    }

    private fun save() {
        settingsRepo.update {
            it[ClickKeys.POINTS] = points.joinToString(";") { p -> "${p.lp.x},${p.lp.y}" }
            back?.let { b -> it[ClickKeys.BACK] = "${b.lp.x},${b.lp.y}" }
        }
    }

    // ---- Scan ----

    private fun orderFor(pattern: Int): List<Int> {
        val plain = points.indices.toList()
        if (pattern <= 0 || plain.size < 2) return plain
        val possible = (2..plain.size).fold(1) { a, n -> minOf(a * n, 1000) } - 1
        val random = java.util.Random(1)
        val found = LinkedHashSet<List<Int>>()
        while (found.size < minOf(pattern, possible)) {
            val next = plain.shuffled(random)
            if (next != plain) found.add(next)
        }
        return found.elementAt((pattern - 1) % found.size)
    }

    /** Starts or stops a scan. Used by the Quick Settings tile. */
    fun toggleScan() {
        if (running) finish(true) else play()
    }

    private fun play() {
        if (points.isEmpty()) {
            toast("Tambah titik dulu (tombol ＋)")
            return
        }
        val pl = IntArray(2)
        panel?.getLocationOnScreen(pl)
        val pw = panel?.width ?: 0
        val ph = panel?.height ?: 0
        for (p in points + listOfNotNull(back)) {
            val q = IntArray(2)
            p.view.getLocationOnScreen(q)
            val cx = q[0] + p.view.width / 2
            val cy = q[1] + p.view.height / 2
            if (cx in pl[0]..(pl[0] + pw) && cy in pl[1]..(pl[1] + ph)) {
                toast("Titik ${p.view.text} menumpuk di panel, geser dulu")
                return
            }
        }
        if (!repository.isMonitoring.value) {
            toast("Monitoring belum aktif: laporan lonjakan tidak direkam")
        }
        val c = cfg
        foreign = 0
        current = 0
        closeReport()
        running = true
        samples.clear()
        taps.clear()
        smallBefore = small
        collapse(true)
        handle.textSize = 11f
        (points + listOfNotNull(back)).forEach { touchable(it, false) }
        (panel?.getChildAt(2) as? TextView)?.text = "■"
        val chosen = c.pattern.coerceIn(0, 100)
        val possible = (2..points.size).fold(1) { a, n -> minOf(a * n, 1000) } - 1
        val size = possible.coerceIn(1, 100)
        val pattern = if (chosen == 0) 0 else (chosen - 1) % size + 1
        val order = orderFor(pattern)
        if (pattern > 0) {
            settingsRepo.put(ClickKeys.PATTERN, pattern % size + 1)
            shuffle?.text = patternText(pattern % size + 1)
        }
        sequence = List(c.rounds.coerceAtLeast(1)) { order }.flatten()
        patternLabel = if (pattern == 0) "Urut" else "Acak #$pattern"
        orderText = "Pola $patternLabel: " + order.joinToString("-") { "${it + 1}" }
        val big = repository.netSpeed.value.totalSpeed > BIG_DATA_BYTES_PER_SECOND
        handle.text = "■\n1"
        scanJob = scope.launch { runScan(c, big) }
    }

    private suspend fun runScan(c: ClickSettings, big: Boolean) {
        val dirUp = c.spikeDirection == 1
        val b0 = traffic()
        delay(1000)
        val b1 = traffic()
        if (!running) return
        val bgTotal = ((b1.rxBytes + b1.txBytes) - (b0.rxBytes + b0.txBytes)).coerceAtLeast(0L) / 1000.0
        val bgDir = (if (dirUp) b1.txBytes - b0.txBytes else b1.rxBytes - b0.rxBytes)
            .coerceAtLeast(0L) / 1000.0
        val total = sequence.size
        var i = 0
        while (running && i < total) {
            val idx = sequence[i]
            current = idx + 1
            setHandle(i, total, false)
            val s = measure(points.getOrNull(idx), false, current, c, bgTotal, bgDir, big)
            if (s == null) {
                if (running) finish(true)
                return
            }
            samples.add(ScanSample(current, s.lag, s.done, s.kb, s.rx, s.spiked, s.ratio, s.timeout, big))
            delay(c.testPauseMs.coerceAtLeast(50).toLong())
            if (c.backMode != 2) {
                setHandle(i, total, true)
                val r = measure(back, c.backMode == 1, 0, c, bgTotal, bgDir, big)
                if (r == null) {
                    if (running) finish(true)
                    return
                }
                delay(c.backPauseMs.coerceAtLeast(50).toLong())
            }
            i++
        }
        if (running) finish(false)
    }

    private fun setHandle(i: Int, total: Int, returning: Boolean) {
        handle.text = if (SystemClock.elapsedRealtime() < warnUntil) "SPIKE\nNo.$current"
        else if (returning) "K" else "No.$current\n${i + 1}/$total"
    }

    /** Sends one tap (or Android back) and measures the response during the measuring window. */
    @Suppress("LongParameterList", "CyclomaticComplexMethod")
    private suspend fun measure(
        point: Point?,
        useBack: Boolean,
        no: Int,
        c: ClickSettings,
        bgTotal: Double,
        bgDir: Double,
        big: Boolean,
    ): Step? {
        if (point == null && !useBack) return null
        val window = c.windowMs.coerceAtLeast(100).toLong()
        val dirUp = c.spikeDirection == 1
        val t0 = traffic()
        val before = t0.rxBytes + t0.txBytes
        val beforeDir = if (dirUp) t0.txBytes else t0.rxBytes
        val rxBefore = t0.rxBytes
        val pmWasActive = repository.spikeState.value.isActive
        var seen = before
        lag = null
        waiting = true
        start = SystemClock.elapsedRealtime()
        last = start
        taps.record(no, start)
        val accepted = try {
            if (useBack) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            } else {
                val view = point!!.view
                val pos = IntArray(2)
                view.getLocationOnScreen(pos)
                val path = Path().apply { moveTo(pos[0] + view.width / 2f, pos[1] + view.height / 2f) }
                val gesture = GestureDescription.Builder()
                    .addStroke(GestureDescription.StrokeDescription(path, 0L, 40L)).build()
                dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCancelled(g: GestureDescription?) {
                        finish(true)
                    }
                }, null)
            }
        } catch (e: Exception) {
            false
        }
        if (!accepted) {
            waiting = false
            return null
        }
        var spiked = false
        var ratio = 0f
        var now = start
        var cur = t0
        while (true) {
            delay(25)
            if (!running) {
                waiting = false
                return null
            }
            now = SystemClock.elapsedRealtime()
            cur = traffic()
            val total = cur.rxBytes + cur.txBytes
            if (total - seen > 512) {
                last = now
                val dirGain = (if (dirUp) cur.txBytes else cur.rxBytes) - beforeDir
                val rate = dirGain.toDouble() / (now - start).coerceAtLeast(1L)
                if (!big && dirGain > 4096 && rate > maxOf(bgDir * 2.5, 15.0)) {
                    spiked = true
                    ratio = maxOf(ratio, (rate / maxOf(bgDir, 6.0)).toFloat())
                    warnUntil = now + 2000
                    if (!useBack) handle.text = "SPIKE\nNo.$no"
                }
            }
            seen = total
            val pm = repository.spikeState.value
            if (!pmWasActive && pm.isActive) {
                spiked = true
                ratio = maxOf(ratio, pm.ratio)
            }
            if (now - start >= window) break
        }
        waiting = false
        val total = cur.rxBytes + cur.txBytes
        val gained = (total - before).coerceAtLeast(0L)
        val kb = (gained - (bgTotal * (now - start)).toLong().coerceAtMost(gained / 2)).coerceAtLeast(0L)
        val rxGain = (cur.rxBytes - rxBefore).coerceAtLeast(0L)
        return Step(lag, last - start, kb, rxGain, spiked, ratio, now - start >= 5000)
    }

    private fun stop() {
        val wasRunning = running
        running = false
        waiting = false
        scanJob?.cancel()
        scanJob = null
        if (panel != null) {
            handle.textSize = 18f
            handle.text = "✥"
            (panel?.getChildAt(2) as? TextView)?.text = "▶"
            collapse(if (wasRunning) smallBefore else small)
        }
        setEditing(editing)
    }

    private fun finish(cancelled: Boolean) {
        if (cancelled && !running) return
        stop()
        if (cancelled) toast("Scan dibatalkan")
        if (samples.isEmpty()) return
        val c = cfg
        val built = ScanReport.build(
            samples = samples.toList(),
            name = c.configName,
            patternLabel = patternLabel,
            orderText = orderText,
            cancelled = cancelled,
            direction = c.spikeDirection,
            windowMs = c.windowMs.coerceAtLeast(100),
            lagMs = c.lagMs,
            dataKb = c.dataKb,
            prevRaw = c.prevStats,
        )
        scope.launch {
            settingsRepo.pushScanNow(built.record, built.prevStats)
            if (!cancelled) {
                showReport()
                postSummary(built.summary)
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val source = event?.packageName?.toString() ?: return
        val other = source != packageName && source != "com.android.systemui" &&
            !source.contains("inputmethod") && !source.contains("honeyboard")
        if (other && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (!running) {
                target = source
            } else if (target.isNotEmpty() && source != target && ++foreign >= 2) {
                finish(true)
                return
            }
        }
        if (!waiting || source == packageName || source == "com.android.systemui") return
        last = SystemClock.elapsedRealtime()
        if (lag == null) lag = last - start
    }

    // ---- Report overlay and summary notification ----

    private fun showReport(index: Int = 0) {
        closeReport()
        val list = runCatching { JSONArray(cfg.scanHistory) }.getOrDefault(JSONArray())
        val safeIndex = index.coerceIn(0, maxOf(list.length() - 1, 0))
        val shown = if (list.length() == 0) "Belum ada data" else list.getJSONObject(safeIndex).optString("text")
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(245, 11, 15, 23))
        }
        val bar = LinearLayout(this)
        fun button(t: String, action: () -> Unit) = bar.addView(label(t, 16f).apply {
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(0, dp(40), 1f))
        for (i in 0 until list.length()) {
            button(if (i == safeIndex) "[${i + 1}]" else "${i + 1}") { showReport(i) }
        }
        button("Salin") {
            getSystemService(ClipboardManager::class.java)
                .setPrimaryClip(ClipData.newPlainText("laporan", shown))
            toast("Disalin")
        }
        button("✕") { closeReport() }
        box.addView(bar)
        box.addView(ScrollView(this).apply {
            addView(label(shown, 11f).apply {
                gravity = Gravity.START
                typeface = android.graphics.Typeface.MONOSPACE
                setPadding(dp(8), dp(8), dp(8), dp(8))
            })
        })
        report = box
        wm.addView(box, params(dp(320), dp(400), dp(20), dp(100)))
    }

    private fun closeReport() {
        report?.let { wm.removeView(it) }
        report = null
    }

    private fun createChannel() {
        val channel = NotificationChannel(
            SUMMARY_CHANNEL, getString(R.string.bd_scan_channel), NotificationManager.IMPORTANCE_DEFAULT
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun postSummary(summary: String) {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = android.app.PendingIntent.getActivity(
            this, 0,
            SettingsActivity.createIntent(this, SettingsPage.ClickScan),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(this, SUMMARY_CHANNEL)
            .setSmallIcon(R.drawable.ic_scan)
            .setContentTitle(getString(R.string.bd_scan_done))
            .setContentText(summary.ifEmpty { "-" })
            .setStyle(Notification.BigTextStyle().bigText(summary.ifEmpty { "-" }))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(SUMMARY_NOTIFICATION_ID, notification)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        if (running) finish(true)
    }

    override fun onInterrupt() = stop()

    override fun onDestroy() {
        instance = null
        stop()
        scope.cancel()
        closeReport()
        points.forEach { wm.removeView(it.view) }
        points.clear()
        back?.let { wm.removeView(it.view) }
        back = null
        panel?.let { wm.removeView(it) }
        panel = null
        super.onDestroy()
    }

    companion object {
        private const val SUMMARY_CHANNEL = "blackdevil_scan_summary"
        private const val SUMMARY_NOTIFICATION_ID = 7001
        private const val BIG_DATA_BYTES_PER_SECOND = 100 * 1024L

        /** The connected service, or null while the accessibility service is off. */
        @Volatile
        var instance: ClickAccessibilityService? = null
            private set
    }
}
