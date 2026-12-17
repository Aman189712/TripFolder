package com.tripfolder.app.trips

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Runs the past-trip scan outside any one screen, so leaving a screen doesn't cancel it. */
object ScanRunner {
    data class Progress(
        val done: Int,
        val total: Int,
        val finished: Boolean = false,
        val result: TripDetector.ScanResult? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress

    fun start(context: Context) {
        if (_progress.value?.finished == false) return
        val app = context.applicationContext
        _progress.value = Progress(0, 0)
        scope.launch {
            val result = runCatching {
                TripDetector.scanPastTrips(app) { d, t -> _progress.value = Progress(d, t) }
            }.getOrNull()
            // Home may have just been worked out from photos; watch for leaving it.
            com.tripfolder.app.geo.HomeGeofence.register(app)
            val last = _progress.value
            _progress.value = Progress(last?.total ?: 0, last?.total ?: 0, finished = true, result = result)
        }
    }

    fun clear() { _progress.value = null }
}
