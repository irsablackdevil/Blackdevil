package vip.mystery0.pixel.meter.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FilterAlt
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Straighten
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import vip.mystery0.pixel.meter.R
import kotlin.math.roundToInt
import kotlin.math.roundToLong

private val SPIKE_MULTIPLIER_OPTIONS = listOf(2f, 3f, 4f, 6f, 8f)
private const val SPIKE_FLOOR_MAX_DISPLAY = 200

/** Settings for the spike alert: red color and beep when speed jumps above the 10 second average. */
@Composable
fun SpikeAlertSettingsSection(viewModel: SettingsViewModel) {
    val enabled by viewModel.isSpikeAlertEnabled.collectAsState()
    val multiplier by viewModel.spikeMultiplier.collectAsState()
    val floorBytes by viewModel.spikeFloorBytesPerSecond.collectAsState()
    val beepEnabled by viewModel.isSpikeBeepEnabled.collectAsState()
    val speedRateUnit by viewModel.speedRateUnit.collectAsState(initial = 0)

    // The floor is stored in bytes per second and shown in kb/s (bits mode) or KB/s (bytes mode).
    val useBits = speedRateUnit == 1
    val bytesPerDisplayUnit = if (useBits) 125.0 else 1024.0
    val floorUnitLabel = if (useBits) "kb/s" else "KB/s"
    val floorDisplay = (floorBytes / bytesPerDisplayUnit).roundToInt()
        .coerceIn(0, SPIKE_FLOOR_MAX_DISPLAY)

    SettingsSection(title = stringResource(R.string.settings_section_spike_alert)) {
        SettingsGroup(
            rows = listOf(
                SettingsRowItem("spike-enabled") { modifier ->
                    SettingsSwitchRow(
                        modifier = modifier,
                        title = stringResource(R.string.settings_spike_enabled_title),
                        summary = stringResource(R.string.settings_spike_enabled_desc),
                        checked = enabled,
                        icon = Icons.Rounded.NotificationsActive,
                        onCheckedChange = { viewModel.setSpikeAlertEnabled(it) },
                    )
                },
                SettingsRowItem("spike-multiplier") { modifier ->
                    SettingsChoiceRow(
                        modifier = modifier,
                        value = multiplier,
                        options = SPIKE_MULTIPLIER_OPTIONS,
                        onValueChange = { viewModel.setSpikeMultiplier(it) },
                        title = stringResource(R.string.settings_spike_multiplier_title),
                        summaryContent = {
                            ChoiceValueAndDescription(
                                value = "${multiplier.roundToInt()}x",
                                description = stringResource(R.string.settings_spike_multiplier_desc),
                            )
                        },
                        icon = Icons.Rounded.Straighten,
                        optionLabel = { "${it.roundToInt()}x" },
                    )
                },
                SettingsRowItem("spike-floor") { modifier ->
                    SettingsSliderRow(
                        modifier = modifier,
                        title = stringResource(R.string.settings_spike_floor_title),
                        summary = stringResource(R.string.settings_spike_floor_desc),
                        icon = Icons.Rounded.FilterAlt,
                        value = floorDisplay.toFloat(),
                        onValueChange = {
                            viewModel.setSpikeFloorBytesPerSecond(
                                (it.roundToInt() * bytesPerDisplayUnit).roundToLong()
                            )
                        },
                        valueRange = 0f..SPIKE_FLOOR_MAX_DISPLAY.toFloat(),
                        steps = SPIKE_FLOOR_MAX_DISPLAY - 1,
                        valueText = "$floorDisplay $floorUnitLabel",
                    )
                },
                SettingsRowItem("spike-beep") { modifier ->
                    SettingsSwitchRow(
                        modifier = modifier,
                        title = stringResource(R.string.settings_spike_beep_title),
                        summary = stringResource(R.string.settings_spike_beep_desc),
                        checked = beepEnabled,
                        icon = Icons.Rounded.Speed,
                        onCheckedChange = { viewModel.setSpikeBeepEnabled(it) },
                    )
                },
            ),
        )
    }
}
