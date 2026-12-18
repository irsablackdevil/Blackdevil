package vip.mystery0.pixel.meter.spike

import java.util.ArrayDeque

/** Accent color used for the overlay text and notification when a spike is active. */
val SPIKE_ALERT_COLOR: Int = 0xFFFF3B30.toInt()

/**
 * Current spike status.
 *
 * @property isActive true while a spike is being shown (includes the short hold period).
 * @property ratio current speed divided by the baseline, or 0 when it is not meaningful.
 */
data class SpikeState(
    val isActive: Boolean = false,
    val ratio: Float = 0f,
)

/** Result of evaluating one speed sample. */
data class SpikeResult(
    val state: SpikeState,
    val shouldBeep: Boolean,
)

/**
 * Detects traffic spikes relative to the average speed of the last [windowMillis].
 *
 * The window is time based, so it stays at roughly 10 seconds whatever the sampling interval is.
 * Spike samples are not added to the baseline, so a spike does not raise its own threshold.
 * If the speed stays high for longer than the window, the new level becomes the baseline.
 *
 * This class is not thread safe; call it from one place only.
 */
class SpikeDetector(
    private val windowMillis: Long = DEFAULT_WINDOW_MILLIS,
    private val holdMillis: Long = DEFAULT_HOLD_MILLIS,
    private val beepCooldownMillis: Long = DEFAULT_BEEP_COOLDOWN_MILLIS,
) {
    private class Sample(val timeMillis: Long, val bytesPerSecond: Long)

    private val window = ArrayDeque<Sample>()
    private var windowSum = 0L
    private var holdUntilMillis = 0L
    private var spikeStartMillis = NONE
    private var lastBeepMillis = NONE
    private var wasRawSpike = false
    private var peakRatio = 0f

    fun reset() {
        window.clear()
        windowSum = 0L
        holdUntilMillis = 0L
        spikeStartMillis = NONE
        lastBeepMillis = NONE
        wasRawSpike = false
        peakRatio = 0f
    }

    /**
     * @param nowMillis monotonic time of the sample.
     * @param bytesPerSecond current total speed in bytes per second.
     * @param multiplier a spike is speed >= baseline * multiplier.
     * @param floorBytesPerSecond minimum baseline in bytes per second; 0 disables the floor.
     */
    fun evaluate(
        nowMillis: Long,
        bytesPerSecond: Long,
        multiplier: Float,
        floorBytesPerSecond: Long,
    ): SpikeResult {
        pruneOldSamples(nowMillis)

        val current = bytesPerSecond.coerceAtLeast(0L)
        var rawSpike = false
        var ratio = 0f

        if (window.size >= MIN_SAMPLES && current > 0L) {
            val average = windowSum.toDouble() / window.size
            val baseline = maxOf(average, floorBytesPerSecond.coerceAtLeast(0L).toDouble())
            if (baseline > 0.0) {
                ratio = (current / baseline).toFloat()
                rawSpike = current >= baseline * multiplier.coerceAtLeast(1f)
            } else {
                // No history above zero and no floor: any traffic counts as a spike.
                rawSpike = true
            }
        }

        if (rawSpike) {
            if (spikeStartMillis == NONE) spikeStartMillis = nowMillis
            if (nowMillis - spikeStartMillis > windowMillis) {
                // Sustained high traffic is the new normal, so restart the baseline from here.
                window.clear()
                windowSum = 0L
                addSample(nowMillis, current)
                spikeStartMillis = NONE
                holdUntilMillis = 0L
                peakRatio = 0f
                rawSpike = false
                ratio = 0f
            } else {
                holdUntilMillis = nowMillis + holdMillis
                peakRatio = ratio
            }
        } else {
            spikeStartMillis = NONE
            addSample(nowMillis, current)
        }

        // Beep on the rising edge only, so one long spike does not beep repeatedly.
        var shouldBeep = false
        if (rawSpike && !wasRawSpike &&
            (lastBeepMillis == NONE || nowMillis - lastBeepMillis >= beepCooldownMillis)
        ) {
            shouldBeep = true
            lastBeepMillis = nowMillis
        }
        wasRawSpike = rawSpike

        val isActive = rawSpike || nowMillis < holdUntilMillis
        // While the red state is only held, keep showing the ratio of the spike that caused it.
        val displayRatio = if (rawSpike) ratio else peakRatio
        return SpikeResult(
            state = SpikeState(isActive = isActive, ratio = if (isActive) displayRatio else 0f),
            shouldBeep = shouldBeep,
        )
    }

    private fun addSample(timeMillis: Long, bytesPerSecond: Long) {
        window.addLast(Sample(timeMillis, bytesPerSecond))
        windowSum += bytesPerSecond
    }

    private fun pruneOldSamples(nowMillis: Long) {
        while (window.isNotEmpty() && nowMillis - window.peekFirst().timeMillis > windowMillis) {
            windowSum -= window.removeFirst().bytesPerSecond
        }
    }

    companion object {
        const val DEFAULT_WINDOW_MILLIS = 10_000L
        const val DEFAULT_HOLD_MILLIS = 2_000L
        const val DEFAULT_BEEP_COOLDOWN_MILLIS = 1_000L

        /** Samples needed before detection starts, to avoid false alerts right after start. */
        private const val MIN_SAMPLES = 3
        private const val NONE = -1L
    }
}
