package vip.mystery0.pixel.meter.clicker

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One measured tap of a scan. */
data class ScanSample(
    val no: Int,
    val lag: Long?,
    val done: Long,
    val kb: Long,
    val rx: Long,
    /** A traffic spike happened right after this tap. */
    val spike: Boolean,
    val ratio: Float,
    val timeout: Boolean,
    val big: Boolean,
)

class BuiltScan(val record: JSONObject, val text: String, val summary: String, val prevStats: String)

object ScanReport {
    fun median(v: List<Long>): Long =
        v.sorted().let { if (it.isEmpty()) -1L else (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

    fun directionLabel(direction: Int) = if (direction == 1) "Upload" else "Download"

    @Suppress("LongParameterList")
    fun build(
        samples: List<ScanSample>,
        name: String,
        patternLabel: String,
        orderText: String,
        cancelled: Boolean,
        direction: Int,
        windowMs: Int,
        lagMs: Int,
        dataKb: Int,
        prevRaw: String,
    ): BuiltScan {
        val now = Date()
        val time = SimpleDateFormat("dd/MM HH:mm", Locale.US).format(now)
        val head = "$time $name [$patternLabel] ${directionLabel(direction)}" +
            (if (cancelled) " (Dibatalkan)" else "")
        val pointsJson = JSONArray()
        val groups = samples.groupBy { it.no }.toSortedMap()
        val rows = groups.map { (no, l) ->
            val lags = l.mapNotNull { it.lag }
            val done = median(l.map { it.done })
            val kb = median(l.map { it.kb })
            val rx = median(l.map { it.rx })
            val maxDone = l.maxOf { it.done }
            val ratio = l.maxOf { it.ratio }
            var mark = ""
            if (done >= lagMs) mark += "L"
            if (kb >= dataKb * 1024L) mark += "D"
            if (l.any { it.spike }) mark += "S"
            if (l.any { it.timeout }) mark += "T"
            if (l.any { it.big }) mark += "B"
            if (maxDone > maxOf(done * 2, done + 100)) mark += "V"
            val lagMedian = if (lags.isEmpty()) -1L else median(lags)
            pointsJson.put(
                JSONObject().put("no", no).put("lag", lagMedian).put("resp", done).put("max", maxDone)
                    .put("kb", kb).put("rx", rx).put("noresp", l.size - lags.size)
                    .put("ratio", ratio.toDouble()).put("mark", mark)
            )
            String.format(
                Locale.US, "%-3d%5s%5d%5d%7.1f%7.1f%3d%6s %s", no,
                if (lags.isEmpty()) "-" else lagMedian.toString(), done, maxDone,
                kb / 1024.0, rx / 1024.0, l.size - lags.size,
                if (ratio > 0f) String.format(Locale.US, "%.1fx", ratio) else "-", mark
            )
        }
        val stats = groups.map { (no, l) -> Triple(no, median(l.map { it.done }), median(l.map { it.kb })) }
        val slow = stats.sortedByDescending { it.second }
        val heavy = stats.sortedByDescending { it.third }
        val rank = slow.indices.joinToString("\n") {
            String.format(
                Locale.US, "%d. No.%-2d %5dms | No.%-2d %6.1fKB", it + 1,
                slow[it].first, slow[it].second, heavy[it].first, heavy[it].third / 1024.0
            )
        }
        val verdict = StringBuilder()
        if (stats.size < 3) {
            verdict.append("Butuh minimal 3 titik untuk perbandingan\n")
        } else {
            val md = median(stats.map { it.second })
            val mk = median(stats.map { it.third })
            var any = false
            for ((no, d, k) in stats) {
                if (d > maxOf(md * 2, md + 150)) {
                    verdict.append("No.$no lambat: ${d}ms (median ${md}ms)\n")
                    any = true
                }
                if (k > maxOf(mk * 2, mk + 5 * 1024)) {
                    verdict.append(String.format(Locale.US, "No.%d boros: %.1fKB (median %.1fKB)\n", no, k / 1024.0, mk / 1024.0))
                    any = true
                }
            }
            if (!any) verdict.append("Tidak ada titik yang menonjol\n")
        }
        val spikes = groups.filter { (_, l) -> l.any { it.spike } }.keys
        if (spikes.isNotEmpty()) {
            verdict.append("Lonjakan akibat klik di No.${spikes.joinToString(",")}\n")
        }
        val still = samples.filter { it.done >= windowMs - 40 }.map { it.no }.distinct().sorted()
        if (still.isNotEmpty()) {
            verdict.append("No.${still.joinToString(",")} masih aktif saat jendela habis: naikkan jendela, atau halaman terus bergerak\n")
        }
        val prev = runCatching {
            prevRaw.split(";").filter { it.isNotEmpty() }
                .associate { val q = it.split(":"); q[0].toInt() to (q[1].toLong() to q[2].toLong()) }
        }.getOrDefault(emptyMap())
        val change = StringBuilder()
        if (prev.isEmpty()) {
            change.append("Belum ada scan pembanding\n")
        } else {
            var any = false
            for ((no, d, k) in stats) {
                val (pd, pk) = prev[no] ?: continue
                if (Math.abs(d - pd) >= 100 && Math.abs(d - pd) >= pd * 0.3) {
                    change.append("No.$no lag ${if (d > pd) "+" else ""}${d - pd}ms ($pd>$d)\n")
                    any = true
                }
                if (Math.abs(k - pk) >= 5 * 1024 && Math.abs(k - pk) >= pk * 0.3) {
                    change.append(String.format(Locale.US, "No.%d data %+.1fKB\n", no, (k - pk) / 1024.0))
                    any = true
                }
            }
            if (!any) change.append("Tidak ada perubahan berarti\n")
        }
        val newPrev = if (cancelled) prevRaw else stats.joinToString(";") { "${it.first}:${it.second}:${it.third}" }
        val text = "$head\n$orderText\nKESIMPULAN\n$verdict\nPERBANDINGAN\n$change\nPERINGKAT (lag | data)\n$rank\n\n" +
            "No  Resp  Sel  Max     KB     Rx  G Rasio Tanda\n" + rows.joinToString("\n") +
            "\nL=lag D=data S=lonjakan akibat klik T=timeout B=data besar V=tidak stabil Rx=unduhan G=tanpa respons"
        val summary = verdict.toString().trim().lines().take(2).joinToString(" | ")
        val record = JSONObject().put("time", now.time).put("head", head).put("name", name)
            .put("mode", patternLabel).put("order", orderText).put("cancelled", cancelled)
            .put("dir", direction).put("points", pointsJson).put("summary", summary).put("text", text)
        return BuiltScan(record, text, summary, newPrev)
    }

    fun csv(record: JSONObject): String {
        val sb = StringBuilder("no,lag_ms,resp_ms,max_ms,data_kb,rx_kb,noresp,ratio,mark\n")
        val pts = record.optJSONArray("points") ?: JSONArray()
        for (i in 0 until pts.length()) {
            val p = pts.getJSONObject(i)
            sb.append(
                String.format(
                    Locale.US, "%d,%d,%d,%d,%.1f,%.1f,%d,%.2f,%s\n", p.optInt("no"), p.optLong("lag"),
                    p.optLong("resp"), p.optLong("max"), p.optLong("kb") / 1024.0, p.optLong("rx") / 1024.0,
                    p.optInt("noresp"), p.optDouble("ratio"), p.optString("mark")
                )
            )
        }
        return sb.toString()
    }
}

object SpikeReportFormat {
    private fun typeLabel(r: JSONObject): String {
        val tap = r.optInt("tap", -1)
        return when (r.optString("type")) {
            "TAP" -> if (tap == 0) "TAP (K)" else "TAP No.$tap"
            "SENDIRI" -> "SENDIRI"
            else -> "MANUAL"
        }
    }

    fun title(r: JSONObject): String {
        val time = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(Date(r.optLong("time")))
        return "$time ${typeLabel(r)}"
    }

    fun summary(r: JSONObject): String {
        val dir = ScanReport.directionLabel(r.optInt("dir"))
        val ratio = r.optDouble("ratio", 0.0)
        val wifi = if (r.optBoolean("wifi")) "Wi-Fi" else "bukan Wi-Fi"
        return (if (ratio > 0.0) String.format(Locale.US, "%.1fx · ", ratio) else "") + "$dir · $wifi"
    }

    fun text(r: JSONObject): String {
        val sb = StringBuilder()
        sb.append(title(r)).append('\n').append(summary(r)).append('\n')
        sb.append("Interval sampel ${r.optLong("interval")}ms · 30 detik terakhir\n\n")
        sb.append("Waktu(s)  Down KB/s  Up KB/s  Tanda\n")
        val arr = r.optJSONArray("samples") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val s = arr.getJSONArray(i)
            val flags = (if (s.optInt(3) == 1) "S" else "") + (if (s.optInt(4) == 1) "T" else "")
            sb.append(
                String.format(
                    Locale.US, "%+8.1f %10.1f %8.1f  %s\n", s.optLong(0) / 1000.0,
                    s.optLong(1) / 1024.0, s.optLong(2) / 1024.0, flags
                )
            )
        }
        sb.append("\nS=lonjakan aktif T=ada klik Click Scan di sekitar sampel")
        return sb.toString()
    }

    fun csv(r: JSONObject): String {
        val sb = StringBuilder("offset_s,download_Bps,upload_Bps,spike,tap\n")
        val arr = r.optJSONArray("samples") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val s = arr.getJSONArray(i)
            sb.append(
                String.format(
                    Locale.US, "%.1f,%d,%d,%d,%d\n", s.optLong(0) / 1000.0, s.optLong(1), s.optLong(2),
                    s.optInt(3), s.optInt(4)
                )
            )
        }
        return sb.toString()
    }
}
