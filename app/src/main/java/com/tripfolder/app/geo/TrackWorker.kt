package com.tripfolder.app.geo

import android.annotation.SuppressLint
import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.TrackPoint
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * While a trip is running, notes where the phone is about every 30 minutes.
 * That lets the app name days and place trips on the map even when the camera
 * doesn't save location in photos. Does nothing (and costs almost nothing)
 * when no trip is running. The points stay on the phone.
 */
class TrackWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    @SuppressLint("MissingPermission")
    override suspend fun doWork(): Result {
        Store.init(applicationContext)
        val now = System.currentTimeMillis()
        if (Store.state.value.trips.none { it.isRunning(now) }) return Result.success()
        if (!HomeGeofence.hasBackgroundLocation(applicationContext)) return Result.success()

        val client = LocationServices.getFusedLocationProviderClient(applicationContext)
        val cancel = CancellationTokenSource()
        val loc = withTimeoutOrNull(60_000) {
            suspendCancellableCoroutine { cont ->
                client.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, cancel.token)
                    .addOnSuccessListener { cont.resume(it) }
                    .addOnFailureListener { cont.resume(null) }
                cont.invokeOnCancellation { cancel.cancel() }
            }
        }
        loc?.let { Store.addTrackPoint(TrackPoint(System.currentTimeMillis(), it.latitude, it.longitude)) }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<TrackWorker>(30, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("trip-track", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
