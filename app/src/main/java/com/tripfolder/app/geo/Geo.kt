package com.tripfolder.app.geo

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import com.tripfolder.app.MainActivity
import com.tripfolder.app.R
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.TripSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One big circle around the home city. Android wakes us only when the user
 * crosses it, which costs almost no battery compared with tracking location.
 */
object HomeGeofence {
    private const val ID = "home"
    private const val RADIUS_M = 40_000f

    fun hasBackgroundLocation(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, GeofenceReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
    )

    @SuppressLint("MissingPermission")
    fun register(context: Context): Boolean {
        val home = Store.state.value.home ?: return false
        if (!hasBackgroundLocation(context)) return false
        val fence = Geofence.Builder()
            .setRequestId(ID)
            .setCircularRegion(home.lat, home.lng, RADIUS_M)
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            .build()
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(0) // don't fire just because we registered
            .addGeofence(fence)
            .build()
        val client = LocationServices.getGeofencingClient(context)
        return runCatching {
            client.removeGeofences(listOf(ID))
            client.addGeofences(request, pendingIntent(context))
            true
        }.getOrDefault(false)
    }
}

object Notifier {
    const val CHANNEL = "trips"
    const val ID_LEFT_HOME = 1
    const val ID_BACK_HOME = 2

    fun createChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, "Trips", NotificationManager.IMPORTANCE_DEFAULT)
        ch.description = "Trip start and end suggestions"
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun openApp(context: Context) = PendingIntent.getActivity(
        context, 10, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE,
    )

    private fun action(context: Context, action: String, code: Int) = PendingIntent.getBroadcast(
        context, code, Intent(context, TripActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE,
    )

    @SuppressLint("MissingPermission")
    private fun post(context: Context, id: Int, n: NotificationCompat.Builder) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33
        ) NotificationManagerCompat.from(context).notify(id, n.build())
    }

    fun leftHome(context: Context) = post(
        context, ID_LEFT_HOME,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Heading somewhere?")
            .setContentText("Start a trip and your photos will be sorted day by day.")
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .addAction(0, "Start trip", action(context, TripActionReceiver.START, 1))
            .addAction(0, "Not a trip", action(context, TripActionReceiver.DISMISS, 2)),
    )

    fun backHome(context: Context, tripName: String) = post(
        context, ID_BACK_HOME,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Welcome back!")
            .setContentText("$tripName is saved. Tap to see it day by day.")
            .setContentIntent(openApp(context))
            .setAutoCancel(true),
    )

    fun plannedTripStarted(context: Context, trip: com.tripfolder.app.data.Trip) = post(
        context, ID_LEFT_HOME + trip.id.hashCode(),
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("${trip.name} starts today!")
            .setContentText("Every photo you take until it ends goes into the trip. Have fun!")
            .setContentIntent(openApp(context))
            .setAutoCancel(true),
    )

    fun tripStarted(context: Context) = post(
        context, ID_LEFT_HOME,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Trip started")
            .setContentText("Photos you take now go into your trip. It ends when you get home.")
            .setContentIntent(openApp(context))
            .setAutoCancel(true),
    )
}

class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        val event = GeofencingEvent.fromIntent(intent) ?: return
        if (event.hasError()) return
        when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_EXIT ->
                // No prompt if a trip (started by hand or planned for today) is already running.
                if (Store.state.value.trips.none { it.isRunning() }) Notifier.leftHome(context)
            Geofence.GEOFENCE_TRANSITION_ENTER ->
                Store.endActiveTrip()?.let { Notifier.backHome(context, it.name) }
        }
    }
}

class TripActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        NotificationManagerCompat.from(context).cancel(Notifier.ID_LEFT_HOME)
        if (intent.action == START && Store.state.value.activeTrip == null) {
            val label = SimpleDateFormat("d MMM", Locale.getDefault()).format(Date())
            Store.startTrip("Trip · $label", System.currentTimeMillis(), TripSource.LEFT_HOME, autoName = true)
            Notifier.tripStarted(context)
        }
    }

    companion object {
        const val START = "com.tripfolder.START_TRIP"
        const val DISMISS = "com.tripfolder.DISMISS"
    }
}

/** Geofences are wiped on reboot and app update, so put ours back. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        HomeGeofence.register(context)
        Schedules.rescheduleAll(context)
    }
}
