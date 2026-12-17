package com.tripfolder.app.geo

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.Trip

/**
 * Reminders for planned trips: one when the trip starts, one when it ends.
 * Photos are collected by date anyway, so a late or missed alarm loses nothing.
 */
object Schedules {
    private const val ACTION_START = "com.tripfolder.TRIP_STARTS"
    private const val ACTION_END = "com.tripfolder.TRIP_ENDS"

    private fun pending(context: Context, trip: Trip, action: String, create: Boolean): PendingIntent? {
        val intent = Intent(context, ScheduleReceiver::class.java).setAction(action).putExtra("tripId", trip.id)
        val code = (trip.id + action).hashCode()
        val flags = PendingIntent.FLAG_IMMUTABLE or if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE
        return PendingIntent.getBroadcast(context, code, intent, flags)
    }

    fun schedule(context: Context, trip: Trip) {
        val am = context.getSystemService(AlarmManager::class.java)
        val now = System.currentTimeMillis()
        if (trip.startMs > now) pending(context, trip, ACTION_START, true)?.let {
            // Trips start at 4 a.m.; remind at a friendlier 8 a.m.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trip.startMs + 4 * 3600_000L, it)
        }
        val end = trip.endMs ?: return
        if (end > now) pending(context, trip, ACTION_END, true)?.let {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end + 5 * 3600_000L, it) // 9 a.m. the day after
        }
    }

    fun cancel(context: Context, trip: Trip) {
        val am = context.getSystemService(AlarmManager::class.java)
        listOf(ACTION_START, ACTION_END).forEach { a -> pending(context, trip, a, false)?.let { am.cancel(it) } }
    }

    /** Alarms are cleared on reboot; put back the ones for planned trips. */
    fun rescheduleAll(context: Context) {
        Store.state.value.trips.filter { it.source == com.tripfolder.app.data.TripSource.SCHEDULED }
            .forEach { schedule(context, it) }
    }

    internal fun isStart(action: String?) = action == ACTION_START
    internal fun isEnd(action: String?) = action == ACTION_END
}

class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Store.init(context)
        val trip = Store.state.value.trips.firstOrNull { it.id == intent.getStringExtra("tripId") } ?: return
        when {
            Schedules.isStart(intent.action) -> Notifier.plannedTripStarted(context, trip)
            Schedules.isEnd(intent.action) -> Notifier.backHome(context, trip.name)
        }
    }
}
