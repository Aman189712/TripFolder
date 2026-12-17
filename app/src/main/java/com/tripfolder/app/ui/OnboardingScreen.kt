package com.tripfolder.app.ui

import android.annotation.SuppressLint
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.tripfolder.app.data.Home
import com.tripfolder.app.data.Store
import com.tripfolder.app.geo.HomeGeofence
import com.tripfolder.app.media.LatLng
import com.tripfolder.app.media.Places
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@SuppressLint("MissingPermission")
@Composable
fun OnboardingScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Store.state.collectAsState()

    // Re-read permissions whenever we come back from a dialog or Settings.
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    val photos = remember(tick) { Perms.photoAccess(context) }
    val mediaLoc = remember(tick) { Perms.mediaLocation(context) }
    val loc = remember(tick) { Perms.location(context) }
    val bgLoc = remember(tick) { Perms.backgroundLocation(context) }
    val notif = remember(tick) { Perms.notifications(context) }

    val multi = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val single = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    var findingHome by remember { mutableStateOf(false) }

    fun useCurrentLocation() {
        findingHome = true
        LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            .addOnSuccessListener { l ->
                if (l == null) { findingHome = false; return@addOnSuccessListener }
                scope.launch {
                    val label = withContext(Dispatchers.IO) { Places.city(context, LatLng(l.latitude, l.longitude)) }
                    Store.update { it.copy(home = Home(l.latitude, l.longitude, label)) }
                    findingHome = false
                }
            }
            .addOnFailureListener { findingHome = false }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("TripFolder", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary)
            Text(
                "Your trips, sorted day by day, automatically. Everything stays on your phone.",
                style = MaterialTheme.typography.bodyLarge,
            )

            Step(
                done = photos == PhotoAccess.FULL && mediaLoc,
                title = "Your photos",
                body = "To find your trips and sort new photos. Nothing is uploaded or moved.",
                warning = if (photos == PhotoAccess.PARTIAL)
                    "You picked only some photos. Choose \"Allow all\" so trips can be sorted automatically." else null,
            ) { Button(onClick = { multi.launch(Perms.photoRequest) }) { Text("Allow photos") } }

            Step(
                done = loc,
                title = "Your location",
                body = "To notice when you leave your home city and start a trip for you.",
            ) { Button(onClick = { multi.launch(Perms.locationRequest) }) { Text("Allow location") } }

            Step(
                done = bgLoc,
                title = "Location all the time",
                body = "So trips can start even when the app is closed. On the next screen, choose \"Allow all the time\". " +
                    "We only check when you cross your home-city boundary, so battery use is tiny.",
                enabled = loc,
            ) {
                Button(onClick = { single.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION) }, enabled = loc) {
                    Text("Allow all the time")
                }
            }

            if (Build.VERSION.SDK_INT >= 33) {
                Step(
                    done = notif,
                    title = "Notifications",
                    body = "To ask \"Start a trip?\" when you leave, and tell you when it's saved.",
                ) {
                    Button(onClick = { single.launch(android.Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("Allow notifications")
                    }
                }
            }

            Step(
                done = state.home != null,
                title = "Your home city",
                body = state.home?.let { "Home: ${it.label ?: "set"}" }
                    ?: "Trips are anything far from here. You can also let us work it out from your photos.",
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { useCurrentLocation() }, enabled = loc && !findingHome) {
                        Text(if (findingHome) "Finding you…" else "I'm home now")
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Text(
                    "Tip: open your Camera app's settings and turn on location tags (sometimes called \"Save location\"). " +
                        "That's what lets us know where each photo was taken.",
                    Modifier.padding(14.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Spacer(Modifier.height(4.dp))
            Button(
                onClick = {
                    Store.update { it.copy(onboarded = true) }
                    HomeGeofence.register(context)
                },
                enabled = photos != PhotoAccess.NONE,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text(if (state.home == null) "Continue (find home from my photos)" else "Find my trips") }
            if (photos == PhotoAccess.NONE) {
                Text("Photo access is needed to continue.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Step(
    done: Boolean,
    title: String,
    body: String,
    warning: String? = null,
    enabled: Boolean = true,
    action: @Composable () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(22.dp),
                )
                Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
            }
            Text(body, style = MaterialTheme.typography.bodyMedium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline)
            warning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (!done) action()
        }
    }
}
