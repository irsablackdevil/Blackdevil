package vip.mystery0.pixel.meter.clicker

import android.os.SystemClock

/**
 * Remembers recent taps sent by Click Scan, so a traffic spike can be attributed to a tap
 * or flagged as spontaneous.
 */
class TapTracker {
    private class Tap(val time: Long, val no: Int)

    private val lock = Any()
    private val taps = ArrayDeque<Tap>()

    /** [no] is the point number, or 0 for the return tap (K / Android back). */
    fun record(no: Int, time: Long = SystemClock.elapsedRealtime()) {
        synchronized(lock) {
            taps.addLast(Tap(time, no))
            while (taps.isNotEmpty() && time - taps.first().time > RETENTION_MS) taps.removeFirst()
        }
    }

    /**
     * Returns the number of the tap that can explain a sample taken at [sampleTime], or null.
     *
     * A sample covers [sampleTime - intervalMs, sampleTime]. A tap explains it when the tap
     * happened before the sample ended and its response period (measuring window plus tolerance)
     * reaches into the sample.
     */
    fun tapFor(sampleTime: Long, intervalMs: Long, windowMs: Long, toleranceMs: Long): Int? {
        synchronized(lock) {
            for (i in taps.indices.reversed()) {
                val tap = taps[i]
                if (tap.time <= sampleTime && tap.time + windowMs + toleranceMs >= sampleTime - intervalMs) {
                    return tap.no
                }
            }
        }
        return null
    }

    fun clear() = synchronized(lock) { taps.clear() }

    private companion object {
        const val RETENTION_MS = 120_000L
    }
}
