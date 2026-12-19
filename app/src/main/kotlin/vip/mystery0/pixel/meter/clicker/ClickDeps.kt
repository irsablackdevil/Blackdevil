package vip.mystery0.pixel.meter.clicker

import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import vip.mystery0.pixel.meter.data.repository.NetworkRepository

/** Gives Compose code and tiles access to the Click Scan singletons. */
object ClickDeps : KoinComponent {
    val settings: ClickSettingsRepository by inject()
    val recorder: SpikeRecorder by inject()
    val repository: NetworkRepository by inject()
}
