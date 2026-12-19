package vip.mystery0.pixel.meter.clicker

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import vip.mystery0.pixel.meter.data.repository.NetworkRepository
import java.util.ArrayDeque

/**
 * Keeps the last 30 seconds of speed samples and saves them as a spike report when PixelMeter's
 * spike detector fires. By default only spikes caused by a Click Scan tap are saved.
 */
class SpikeRecorder(
    private val repository: NetworkRepository,
    private val settings: ClickSettingsRepository,
    private val taps: TapTracker,
    private val connectivityManager: ConnectivityManager,
) {
    private class Entry(
        val time: Long,
        val down: Long,
        val up: Long,
        val spike: Boolean,
        val tap: Boolean,
    )

    private val lock = Any()
    private val buffer = ArrayDeque<Entry>()
    private var job: Job? = null
    private var directionJob: Job? = null
    private var wasActive = false

    /** Call before monitoring starts. Safe to call again; the previous collection is cancelled. */
    fun start(scope: CoroutineScope) {
        stop()
        synchronized(lock) { buffer.clear() }
        wasActive = false
        directionJob = scope.launch {
            settings.settings.map { it.spikeDirection }.distinctUntilChanged()
                .collect { repository.spikeDirection = it }
        }
        job = scope.launch {
            repository.speedSamples.collect { speed -> onSample(speed.downloadSpeed, speed.uploadSpeed) }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        directionJob?.cancel()
        directionJob = null
    }

    private fun onSample(down: Long, up: Long) {
        val now = SystemClock.elapsedRealtime()
        val spike = repository.spikeState.value
        val cfg = settings.settings.value
        val interval = repository.samplingInterval.value
        val tapNo = taps.tapFor(now, interval, cfg.windowMs.toLong(), cfg.tapToleranceMs.toLong())
        synchronized(lock) {
            buffer.addLast(Entry(now, down, up, spike.isActive, tapNo != null))
            while (buffer.isNotEmpty() && now - buffer.peekFirst().time > WINDOW_MS) buffer.removeFirst()
        }
        val rising = spike.isActive && !wasActive
        wasActive = spike.isActive
        if (!rising) return
        val tapCaused = tapNo != null
        if ((tapCaused || cfg.recordSpontaneous) && (!cfg.wifiOnly || onWifi())) {
            save(if (tapCaused) "TAP" else "SENDIRI", tapNo, spike.ratio)
        }
    }

    /** Saves the buffer now. Returns false when there is nothing to save. */
    fun saveNow(): Boolean = save("MANUAL", null, repository.spikeState.value.ratio)

    private fun save(type: String, tapNo: Int?, ratio: Float): Boolean {
        val now = SystemClock.elapsedRealtime()
        val entries = synchronized(lock) { buffer.toList() }
        if (entries.isEmpty()) return false
        val samples = JSONArray()
        entries.forEach {
            samples.put(
                JSONArray().put(it.time - now).put(it.down).put(it.up)
                    .put(if (it.spike) 1 else 0).put(if (it.tap) 1 else 0)
            )
        }
        val report = JSONObject()
            .put("time", System.currentTimeMillis())
            .put("type", type)
            .put("tap", tapNo ?: -1)
            .put("dir", settings.settings.value.spikeDirection)
            .put("ratio", ratio.toDouble())
            .put("wifi", onWifi())
            .put("interval", repository.samplingInterval.value)
            .put("samples", samples)
        settings.pushSpikeReport(report)
        return true
    }

    private fun onWifi(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val caps = connectivityManager.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private companion object {
        const val WINDOW_MS = 30_000L
    }
}
