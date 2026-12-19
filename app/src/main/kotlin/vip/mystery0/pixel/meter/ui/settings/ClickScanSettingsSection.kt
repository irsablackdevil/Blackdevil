package vip.mystery0.pixel.meter.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Accessibility
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import vip.mystery0.pixel.meter.clicker.ClickAccessibilityService
import vip.mystery0.pixel.meter.clicker.ClickDeps
import vip.mystery0.pixel.meter.clicker.ClickKeys
import vip.mystery0.pixel.meter.clicker.MAX_POINTS
import vip.mystery0.pixel.meter.clicker.MAX_REPORTS
import vip.mystery0.pixel.meter.clicker.ScanReport
import vip.mystery0.pixel.meter.clicker.SpikeReportFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private sealed interface ClickDialog {
    data object SaveName : ClickDialog
    data object Load : ClickDialog
    data object Delete : ClickDialog
    data object Export : ClickDialog
    data class ScanView(val index: Int) : ClickDialog
    data class SpikeView(val index: Int) : ClickDialog
}

private val ChartColors = listOf(
    Color(0xFF4F83CC), Color(0xFFE5733A), Color(0xFF3DA35D), Color(0xFFB45EDB),
    Color(0xFFD9A400), Color(0xFF2BB3C0), Color(0xFFD1446E), Color(0xFF7C8B96),
)

private fun parseList(raw: String): List<JSONObject> = runCatching {
    val array = JSONArray(raw)
    (0 until array.length()).map { array.getJSONObject(it) }
}.getOrDefault(emptyList())

private fun pointsOf(record: JSONObject): List<Pair<Int, JSONObject>> {
    val array = record.optJSONArray("points") ?: return emptyList()
    return (0 until array.length()).map { array.getJSONObject(it).let { p -> p.optInt("no") to p } }
}

private fun stamp(record: JSONObject) =
    SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(record.optLong("time")))

private fun writeUri(context: Context, uri: Uri?, text: String) {
    if (uri == null) return
    try {
        context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
        Toast.makeText(context, "Berhasil disimpan", Toast.LENGTH_SHORT).show()
    } catch (e: Exception) {
        Toast.makeText(context, "Gagal: ${e.message}", Toast.LENGTH_LONG).show()
    }
}

private fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)
        .setPrimaryClip(ClipData.newPlainText("laporan", text))
    Toast.makeText(context, "Disalin", Toast.LENGTH_SHORT).show()
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}

@Composable
fun ClickScanSettingsSection() {
    val repo = ClickDeps.settings
    val recorder = ClickDeps.recorder
    val s by repo.settings.collectAsState()
    val context = LocalContext.current

    var dialog by remember { mutableStateOf<ClickDialog?>(null) }
    var pending by remember { mutableStateOf("") }
    val saveTxt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) {
        writeUri(context, it, pending)
    }
    val saveCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        writeUri(context, it, pending)
    }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        writeUri(context, it, pending)
    }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val text = context.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
                val error = repo.importConfig(text)
                Toast.makeText(context, error ?: "Konfigurasi diimpor", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(context, "Gagal: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    val scans = remember(s.scanHistory) { parseList(s.scanHistory) }
    val spikes = remember(s.spikeReports) { parseList(s.spikeReports) }
    val names = remember(s.configs) { repo.configNames(s) }

    fun export(launcher: androidx.activity.result.ActivityResultLauncher<String>, text: String, file: String) {
        pending = text
        launcher.launch(file)
    }

    SettingsSection(title = "Click Scan") {
        SettingsGroup(
            rows = listOf(
                SettingsRowItem("acc") { m ->
                    SettingsItemRow(
                        modifier = m,
                        title = "Layanan Aksesibilitas",
                        summary = if (ClickAccessibilityService.instance != null) {
                            "Aktif. Panel scan tampil di layar."
                        } else {
                            "Belum aktif. Ketuk untuk membuka pengaturan Aksesibilitas."
                        },
                        icon = Icons.Rounded.Accessibility,
                        trailing = SettingsRowTrailing.CHEVRON,
                        onClick = {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        },
                    )
                },
            ),
        )
    }

    SettingsSection(title = "Pengaturan scan") {
        SettingsGroup(
            rows = listOf(
                SettingsRowItem("window") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.windowMs, options = listOf(200, 300, 400, 500, 800, 1000),
                        onValueChange = { repo.put(ClickKeys.WINDOW, it) },
                        title = "Jendela ukur", summary = "${s.windowMs} ms setelah tiap ketukan",
                        icon = Icons.Rounded.Timer, optionLabel = { "$it ms" },
                    )
                },
                SettingsRowItem("back") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.backMode, options = listOf(0, 1, 2),
                        onValueChange = { repo.setBackMode(it) },
                        title = "Cara kembali",
                        summary = when (s.backMode) {
                            0 -> "Ketuk titik K"
                            1 -> "Tombol Back Android"
                            else -> "Mati"
                        },
                        icon = Icons.Rounded.SwapVert,
                        optionLabel = {
                            when (it) {
                                0 -> "Titik K"
                                1 -> "Back Android"
                                else -> "Mati"
                            }
                        },
                    )
                },
                SettingsRowItem("pattern") { m ->
                    val mode = if (s.pattern == 0) 0 else 1
                    SettingsChoiceRow(
                        modifier = m, value = mode, options = listOf(0, 1),
                        onValueChange = { repo.put(ClickKeys.PATTERN, it) },
                        title = "Urutan titik",
                        summary = if (mode == 0) "Urut" else "Acak, pola berikutnya #${s.pattern}",
                        icon = Icons.Rounded.Shuffle,
                        optionLabel = { if (it == 0) "Urut" else "Acak" },
                    )
                },
                SettingsRowItem("rounds") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.rounds, options = listOf(1, 2, 3, 5, 10, 20, 50),
                        onValueChange = { repo.put(ClickKeys.ROUNDS, it) },
                        title = "Jumlah ulangan", summary = "${s.rounds}x per scan",
                        icon = Icons.Rounded.Repeat, optionLabel = { "${it}x" },
                    )
                },
                SettingsRowItem("test-pause") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.testPauseMs, options = listOf(50, 100, 150, 200, 300),
                        onValueChange = { repo.put(ClickKeys.TEST_PAUSE, it) },
                        title = "Jeda uji", summary = "${s.testPauseMs} ms",
                        icon = Icons.Rounded.Timer, optionLabel = { "$it ms" },
                    )
                },
                SettingsRowItem("back-pause") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.backPauseMs, options = listOf(100, 200, 300, 500, 800),
                        onValueChange = { repo.put(ClickKeys.BACK_PAUSE, it) },
                        title = "Jeda kembali", summary = "${s.backPauseMs} ms",
                        icon = Icons.Rounded.Timer, optionLabel = { "$it ms" },
                    )
                },
                SettingsRowItem("lag") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.lagMs, options = listOf(100, 150, 200, 300, 500),
                        onValueChange = { repo.put(ClickKeys.LAG, it) },
                        title = "Batas lag", summary = "Ditandai L jika respons ≥ ${s.lagMs} ms",
                        icon = Icons.Rounded.Speed, optionLabel = { "$it ms" },
                    )
                },
                SettingsRowItem("data") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.dataKb, options = listOf(10, 50, 100, 200, 500),
                        onValueChange = { repo.put(ClickKeys.DATA, it) },
                        title = "Batas data besar", summary = "Ditandai D jika ≥ ${s.dataKb} KB",
                        icon = Icons.Rounded.DataUsage, optionLabel = { "$it KB" },
                    )
                },
            ),
        )
    }

    SettingsSection(title = "Lonjakan data") {
        SettingsGroup(
            rows = listOf(
                SettingsRowItem("dir") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.spikeDirection, options = listOf(0, 1),
                        onValueChange = { repo.put(ClickKeys.DIRECTION, it) },
                        title = "Arah deteksi lonjakan",
                        summary = (if (s.spikeDirection == 1) "Upload saja" else "Download saja") +
                            ", tidak digabung",
                        icon = if (s.spikeDirection == 1) Icons.Rounded.Upload else Icons.Rounded.Download,
                        optionLabel = { if (it == 1) "Upload saja" else "Download saja" },
                    )
                },
                SettingsRowItem("tol") { m ->
                    SettingsChoiceRow(
                        modifier = m, value = s.tapToleranceMs, options = listOf(50, 100, 150, 250, 400),
                        onValueChange = { repo.put(ClickKeys.TOLERANCE, it) },
                        title = "Toleransi tap",
                        summary = "Lonjakan dianggap akibat tap bila muncul ≤ ${s.windowMs + s.tapToleranceMs} ms setelah klik",
                        icon = Icons.Rounded.TouchApp, optionLabel = { "$it ms" },
                    )
                },
                SettingsRowItem("spont") { m ->
                    SettingsSwitchRow(
                        modifier = m, title = "Catat juga lonjakan sendiri",
                        summary = "Mati: hanya lonjakan akibat tap yang disimpan",
                        checked = s.recordSpontaneous, icon = Icons.Rounded.Bolt,
                        onCheckedChange = { repo.put(ClickKeys.SPONTANEOUS, it) },
                    )
                },
                SettingsRowItem("wifi") { m ->
                    SettingsSwitchRow(
                        modifier = m, title = "Hanya catat saat Wi-Fi",
                        summary = "Laporan lonjakan tidak disimpan jika bukan Wi-Fi",
                        checked = s.wifiOnly, icon = Icons.Rounded.Wifi,
                        onCheckedChange = { repo.put(ClickKeys.WIFI_ONLY, it) },
                    )
                },
                SettingsRowItem("save30") { m ->
                    SettingsItemRow(
                        modifier = m, title = "Simpan 30 detik terakhir",
                        summary = "Simpan buffer kecepatan sekarang sebagai laporan lonjakan (monitoring harus aktif)",
                        icon = Icons.Rounded.Save, trailing = SettingsRowTrailing.NONE,
                        onClick = {
                            val ok = recorder.saveNow()
                            Toast.makeText(
                                context,
                                if (ok) "Laporan lonjakan tersimpan" else "Buffer kosong: aktifkan monitoring dulu",
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                    )
                },
            ),
        )
    }

    SettingsSection(title = "Konfigurasi") {
        SettingsGroup(
            rows = listOf(
                SettingsRowItem("cfg-save") { m ->
                    SettingsItemRow(
                        modifier = m, title = "Simpan konfigurasi",
                        summary = "Aktif: " + s.configName.ifEmpty { "belum diberi nama" } + " · titik maks $MAX_POINTS",
                        icon = Icons.Rounded.Save, trailing = SettingsRowTrailing.NONE,
                        onClick = { dialog = ClickDialog.SaveName },
                    )
                },
                SettingsRowItem("cfg-load") { m ->
                    SettingsItemRow(
                        modifier = m, title = "Muat konfigurasi", summary = "${names.size} tersimpan",
                        icon = Icons.Rounded.FolderOpen, trailing = SettingsRowTrailing.NONE,
                        onClick = {
                            if (names.isEmpty()) {
                                Toast.makeText(context, "Belum ada konfigurasi", Toast.LENGTH_SHORT).show()
                            } else {
                                dialog = ClickDialog.Load
                            }
                        },
                    )
                },
                SettingsRowItem("cfg-delete") { m ->
                    SettingsItemRow(
                        modifier = m, title = "Hapus konfigurasi",
                        icon = Icons.Rounded.Delete, trailing = SettingsRowTrailing.NONE,
                        onClick = { if (names.isNotEmpty()) dialog = ClickDialog.Delete },
                    )
                },
                SettingsRowItem("cfg-export") { m ->
                    SettingsItemRow(
                        modifier = m, title = "Export konfigurasi (file)",
                        icon = Icons.Rounded.FileUpload, trailing = SettingsRowTrailing.NONE,
                        onClick = { if (names.isNotEmpty()) dialog = ClickDialog.Export },
                    )
                },
                SettingsRowItem("cfg-import") { m ->
                    SettingsItemRow(
                        modifier = m, title = "Import konfigurasi (file)",
                        summary = "Mendukung file dari ZR Click Monitor",
                        icon = Icons.Rounded.FileDownload, trailing = SettingsRowTrailing.NONE,
                        onClick = { importFile.launch(arrayOf("*/*")) },
                    )
                },
                SettingsRowItem("cfg-reset") { m ->
                    SettingsItemRow(
                        modifier = m, title = "Kembalikan default",
                        icon = Icons.Rounded.RestartAlt, trailing = SettingsRowTrailing.NONE,
                        onClick = {
                            repo.resetDefaults()
                            Toast.makeText(context, "Pengaturan dikembalikan", Toast.LENGTH_SHORT).show()
                        },
                    )
                },
            ),
        )
    }

    SettingsSection(title = "Laporan scan (${scans.size}/$MAX_REPORTS)") {
        if (scans.isEmpty()) {
            SettingsGroup(
                rows = listOf(
                    SettingsRowItem("scan-empty") { m ->
                        SettingsItemRow(modifier = m, title = "Belum ada laporan", icon = Icons.Rounded.History)
                    },
                ),
            )
        } else {
            SettingsGroup(
                rows = scans.mapIndexed { index, record ->
                    SettingsRowItem("scan-$index") { m ->
                        SettingsItemRow(
                            modifier = m, title = record.optString("head"),
                            summary = record.optString("summary").ifEmpty { "-" },
                            icon = Icons.Rounded.History, trailing = SettingsRowTrailing.CHEVRON,
                            onClick = { dialog = ClickDialog.ScanView(index) },
                        )
                    }
                },
            )
        }
    }

    if (scans.isNotEmpty()) {
        SettingsSection(title = "Grafik riwayat") {
            HistoryChart(scans)
        }
    }

    SettingsSection(title = "Laporan lonjakan (${spikes.size}/$MAX_REPORTS)") {
        if (spikes.isEmpty()) {
            SettingsGroup(
                rows = listOf(
                    SettingsRowItem("spike-empty") { m ->
                        SettingsItemRow(
                            modifier = m, title = "Belum ada laporan lonjakan",
                            summary = "Laporan terbaru menimpa yang terlama setelah $MAX_REPORTS data",
                            icon = Icons.Rounded.Bolt,
                        )
                    },
                ),
            )
        } else {
            SettingsGroup(
                rows = spikes.mapIndexed { index, record ->
                    SettingsRowItem("spike-$index") { m ->
                        SettingsItemRow(
                            modifier = m, title = SpikeReportFormat.title(record),
                            summary = SpikeReportFormat.summary(record),
                            icon = Icons.Rounded.Bolt, trailing = SettingsRowTrailing.CHEVRON,
                            onClick = { dialog = ClickDialog.SpikeView(index) },
                        )
                    }
                },
            )
        }
    }

    when (val d = dialog) {
        null -> Unit
        ClickDialog.SaveName -> TextInputDialog(
            title = "Nama konfigurasi", initial = s.configName,
            onConfirm = {
                if (it.isBlank()) {
                    Toast.makeText(context, "Isi nama dulu", Toast.LENGTH_SHORT).show()
                } else {
                    repo.saveConfig(it)
                    Toast.makeText(context, "Konfigurasi ${it.trim()} tersimpan", Toast.LENGTH_SHORT).show()
                }
                dialog = null
            },
            onDismiss = { dialog = null },
        )

        ClickDialog.Load -> ListPickDialog("Muat konfigurasi", names, { name ->
            if (!repo.loadConfig(name)) {
                Toast.makeText(context, "Konfigurasi rusak, tidak dimuat", Toast.LENGTH_SHORT).show()
            }
            dialog = null
        }) { dialog = null }

        ClickDialog.Delete -> ListPickDialog("Hapus konfigurasi", names, { name ->
            repo.deleteConfig(name)
            Toast.makeText(context, "$name dihapus", Toast.LENGTH_SHORT).show()
            dialog = null
        }) { dialog = null }

        ClickDialog.Export -> ListPickDialog("Export konfigurasi", names, { name ->
            dialog = null
            val json = repo.exportJson(name)
            if (json != null) {
                export(saveJson, json, name.replace(Regex("[^A-Za-z0-9 _.-]"), "_") + ".json")
            }
        }) { dialog = null }

        is ClickDialog.ScanView -> {
            val record = scans.getOrNull(d.index)
            if (record != null) {
                val text = record.optString("text")
                val base = "blackdevil-scan-${stamp(record)}"
                ReportDialog(
                    title = record.optString("head"), text = text,
                    onCopy = { copyText(context, text) },
                    onShare = { shareText(context, text) },
                    onTxt = { export(saveTxt, text, "$base.txt") },
                    onCsv = { export(saveCsv, ScanReport.csv(record), "$base.csv") },
                    onJson = { export(saveJson, record.toString(2), "$base.json") },
                    onDelete = { repo.deleteScan(d.index); dialog = null },
                    onDismiss = { dialog = null },
                )
            }
        }

        is ClickDialog.SpikeView -> {
            val record = spikes.getOrNull(d.index)
            if (record != null) {
                val text = SpikeReportFormat.text(record)
                val base = "blackdevil-lonjakan-${stamp(record)}"
                ReportDialog(
                    title = SpikeReportFormat.title(record), text = text,
                    onCopy = { copyText(context, text) },
                    onShare = { shareText(context, text) },
                    onTxt = { export(saveTxt, text, "$base.txt") },
                    onCsv = { export(saveCsv, SpikeReportFormat.csv(record), "$base.csv") },
                    onJson = { export(saveJson, record.toString(2), "$base.json") },
                    onDelete = { repo.deleteSpikeReport(d.index); dialog = null },
                    onDismiss = { dialog = null },
                )
            }
        }
    }
}

@Composable
private fun TextInputDialog(
    title: String,
    initial: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = value, onValueChange = { value = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onConfirm(value) }) { Text("Simpan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } },
    )
}

@Composable
private fun ListPickDialog(
    title: String,
    items: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                items.forEach { name ->
                    TextButton(onClick = { onPick(name) }, modifier = Modifier.fillMaxWidth()) { Text(name) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}

@Composable
private fun ReportDialog(
    title: String,
    text: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onTxt: () -> Unit,
    onCsv: () -> Unit,
    onJson: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier
                        .heightIn(max = 320.dp)
                        .verticalScroll(rememberScrollState())
                        .horizontalScroll(rememberScrollState()),
                ) {
                    Text(text, fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onCopy) { Text("Salin") }
                    TextButton(onClick = onShare) { Text("Bagikan") }
                    TextButton(onClick = onTxt) { Text("TXT") }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onCsv) { Text("CSV") }
                    TextButton(onClick = onJson) { Text("JSON") }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
        dismissButton = { TextButton(onClick = onDelete) { Text("Hapus") } },
    )
}

@Composable
private fun HistoryChart(scans: List<JSONObject>) {
    val ordered = scans.reversed()
    val nos = ordered.flatMap { r -> pointsOf(r).map { it.first } }.distinct().sorted()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (nos.isEmpty()) {
            Text("Belum ada data titik", style = MaterialTheme.typography.bodyMedium)
        } else {
            ChartBlock("Respons per titik (ms)", ordered, nos) { it.optLong("resp").toFloat() }
            ChartBlock("Data per titik (KB)", ordered, nos) { it.optLong("kb") / 1024f }
            Text(
                "Kiri = scan terlama, kanan = terbaru",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChartBlock(
    title: String,
    scans: List<JSONObject>,
    nos: List<Int>,
    metric: (JSONObject) -> Float,
) {
    val series: List<List<Float?>> = nos.map { no ->
        scans.map { r -> pointsOf(r).firstOrNull { it.first == no }?.second?.let(metric) }
    }
    val maxValue = (series.flatten().filterNotNull().maxOrNull() ?: 1f).coerceAtLeast(1f)
    val grid = MaterialTheme.colorScheme.outlineVariant
    Text(title, style = MaterialTheme.typography.labelLarge)
    Text(
        String.format(Locale.US, "maks %.0f", maxValue),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
        val w = size.width
        val h = size.height
        val n = scans.size
        drawLine(grid, Offset(0f, h), Offset(w, h), strokeWidth = 2f)
        drawLine(grid, Offset(0f, 0f), Offset(w, 0f), strokeWidth = 1f)
        series.forEachIndexed { si, values ->
            val color = ChartColors[si % ChartColors.size]
            val path = Path()
            var started = false
            values.forEachIndexed { i, v ->
                if (v != null) {
                    val x = if (n <= 1) w / 2f else w * i / (n - 1)
                    val y = h - (v / maxValue) * (h - 8f) - 4f
                    if (!started) {
                        path.moveTo(x, y)
                        started = true
                    } else {
                        path.lineTo(x, y)
                    }
                    drawCircle(color, radius = 5f, center = Offset(x, y))
                }
            }
            drawPath(path, color, style = Stroke(width = 3f))
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        nos.forEachIndexed { i, no ->
            Text("● No.$no", color = ChartColors[i % ChartColors.size], style = MaterialTheme.typography.bodySmall)
        }
    }
}
