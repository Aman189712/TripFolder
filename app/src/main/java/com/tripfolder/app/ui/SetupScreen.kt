package com.tripfolder.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.core.location.LocationManagerCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.tripfolder.app.data.Home
import com.tripfolder.app.data.Store
import com.tripfolder.app.geo.HomeGeofence
import com.tripfolder.app.media.LatLng
import com.tripfolder.app.media.Places
import com.tripfolder.app.trips.ScanRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

fun openAppSettings(context: Context, hint: String) {
    Toast.makeText(context, hint, Toast.LENGTH_LONG).show()
    context.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
}

fun openCamera(context: Context) {
    runCatching {
        context.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** How to turn on location tags, shown during setup, in Settings and on the home screen. */
const val CAMERA_TIP =
    "Open your Camera app → Settings (the gear icon) → turn on \"Location tags\", \"Save location\" " +
        "or \"GPS tag\" (the name depends on your phone). New photos will then remember where they were taken."

/**
 * Used twice: as the first-run setup (asSettings = false) and as the Settings
 * screen reachable from home at any time (asSettings = true).
 */
@SuppressLint("MissingPermission")
@Composable
fun SetupScreen(asSettings: Boolean = false, onClose: () -> Unit = {}) {
    val context = LocalContext.current
    val activity = context.findActivity()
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

    var homeStatus by remember { mutableStateOf<String?>(null) }
    var findingHome by remember { mutableStateOf(false) }
    var typedCity by remember { mutableStateOf("") }

    /** After a refusal Android may stop showing the pop-up; then the only way is Settings. */
    fun blocked(permission: String) =
        activity != null && !activity.shouldShowRequestPermissionRationale(permission)

    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        tick++
        val main = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
        if (res[main] != true && Perms.photoAccess(context) == PhotoAccess.NONE && blocked(main)) {
            openAppSettings(context, "Tap Permissions → Photos and videos → Allow all")
        }
    }

    fun useCurrentLocation() {
        val lm = context.getSystemService(LocationManager::class.java)
        if (!LocationManagerCompat.isLocationEnabled(lm)) {
            homeStatus = "Your phone's location is switched off. Turn it on, then come back and tap again."
            context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        findingHome = true
        homeStatus = null
        LocationServices.getFusedLocationProviderClient(context)
            .getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, null)
            .addOnSuccessListener { l ->
                if (l == null) {
                    findingHome = false
                    homeStatus = "Couldn't find your location. Try again near a window, or type your city below."
                    return@addOnSuccessListener
                }
                scope.launch {
                    val label = withContext(Dispatchers.IO) { Places.city(context, LatLng(l.latitude, l.longitude)) }
                    Store.update { it.copy(home = Home(l.latitude, l.longitude, label)) }
                    HomeGeofence.register(context)
                    findingHome = false
                }
            }
            .addOnFailureListener {
                findingHome = false
                homeStatus = "Couldn't find your location. Type your city below instead."
            }
    }

    var pendingHomeAfterPermission by remember { mutableStateOf(false) }
    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick++
        if (Perms.location(context)) {
            if (pendingHomeAfterPermission) useCurrentLocation()
        } else if (blocked(Manifest.permission.ACCESS_COARSE_LOCATION)) {
            openAppSettings(context, "Tap Permissions → Location → Allow only while using the app")
        }
        pendingHomeAfterPermission = false
    }
    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        tick++
        if (Perms.backgroundLocation(context)) HomeGeofence.register(context)
        else openAppSettings(context, "Tap Permissions → Location → Allow all the time")
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        tick++
        if (!ok && Build.VERSION.SDK_INT >= 33 && blocked(Manifest.permission.POST_NOTIFICATIONS)) {
            openAppSettings(context, "Tap Notifications → turn them on")
        }
    }

    fun askLocation(thenSetHome: Boolean = false) {
        pendingHomeAfterPermission = thenSetHome
        locationLauncher.launch(Perms.locationRequest)
    }

    fun setHomeFromTyped() {
        val q = typedCity.trim()
        if (q.isEmpty()) return
        findingHome = true
        scope.launch {
            @Suppress("DEPRECATION")
            val a = withContext(Dispatchers.IO) {
                runCatching { android.location.Geocoder(context, Locale.getDefault()).getFromLocationName(q, 1)?.firstOrNull() }.getOrNull()
            }
            findingHome = false
            if (a == null) {
                homeStatus = "Couldn't find \"$q\". Check the spelling and your internet connection."
            } else {
                Store.update { it.copy(home = Home(a.latitude, a.longitude, a.locality ?: q)) }
                HomeGeofence.register(context)
                homeStatus = null
                typedCity = ""
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (asSettings) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                    Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                }
            } else {
                Text("TripFolder", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary)
                Text(
                    "Your trips, sorted day by day, automatically. Everything stays on your phone.",
                    style = MaterialTheme.typography.bodyLarge,
                )
            }

            Step(
                done = photos == PhotoAccess.FULL && mediaLoc,
                title = "Your photos",
                body = "To find your trips and sort new photos. Nothing is uploaded or moved.",
                warning = when {
                    photos == PhotoAccess.PARTIAL ->
                        "You picked only some photos. Choose \"Allow all\" so trips can be sorted automatically."
                    photos == PhotoAccess.FULL && !mediaLoc ->
                        "Photo locations are blocked, so we can't tell where photos were taken."
                    else -> null
                },
            ) { Button(onClick = { photoLauncher.launch(Perms.photoRequest) }) { Text("Allow photos") } }

            Step(
                done = loc,
                title = "Your location",
                body = "To notice when you leave your home city and start a trip for you.",
            ) { Button(onClick = { askLocation() }) { Text("Allow location") } }

            Step(
                done = bgLoc,
                title = "Location all the time",
                body = "So trips can start even when the app is closed. On the next screen, choose \"Allow all the time\". " +
                    "We only check when you cross your home-city boundary, so battery use is tiny.",
            ) {
                Button(onClick = {
                    if (!Perms.location(context)) askLocation()
                    else bgLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }) { Text("Allow all the time") }
            }

            if (Build.VERSION.SDK_INT >= 33) {
                Step(
                    done = notif,
                    title = "Notifications",
                    body = "To ask \"Start a trip?\" when you leave, and tell you when it's saved.",
                ) {
                    Button(onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) {
                        Text("Allow notifications")
                    }
                }
            }

            // Home city: always editable.
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StepIcon(state.home != null)
                        Text("Your home city", Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
                    }
                    Text(
                        state.home?.let { "Home: ${it.label ?: "set"}" }
                            ?: "Trips are anything far from here. If you skip this, we'll work it out from your photos.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Button(
                        onClick = { if (Perms.location(context)) useCurrentLocation() else askLocation(thenSetHome = true) },
                        enabled = !findingHome,
                    ) { Text(if (findingHome) "Finding you…" else "Use where I am now") }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            typedCity, { typedCity = it },
                            label = { Text("Or type your city") }, singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = { setHomeFromTyped() }, enabled = typedCity.isNotBlank() && !findingHome) {
                            Text("Set")
                        }
                    }
                    homeStatus?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }

            CameraTipCard()

            if (asSettings) {
                OutlinedButton(onClick = {
                    Store.update { it.copy(pastScanDone = false) }
                    ScanRunner.start(context)
                    onClose()
                }, modifier = Modifier.fillMaxWidth()) { Text("Look for past trips again") }
            } else {
                Spacer(Modifier.height(4.dp))
                Button(
                    onClick = {
                        Store.update { it.copy(onboarded = true) }
                        HomeGeofence.register(context)
                    },
                    enabled = photos != PhotoAccess.NONE,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Find my trips") }
                if (photos == PhotoAccess.NONE) {
                    Text("Photo access is needed to continue.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun CameraTipCard(modifier: Modifier = Modifier, title: String = "Turn on location tags in your camera", onDismiss: (() -> Unit)? = null) {
    val context = LocalContext.current
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(CAMERA_TIP, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { openCamera(context) }) { Text("Open camera") }
                onDismiss?.let { TextButton(onClick = it) { Text("Hide for now") } }
            }
        }
    }
}

@Composable
private fun StepIcon(done: Boolean) {
    Icon(
        if (done) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
        contentDescription = null,
        tint = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
        modifier = Modifier.size(22.dp),
    )
}

@Composable
private fun Step(
    done: Boolean,
    title: String,
    body: String,
    warning: String? = null,
    action: @Composable () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StepIcon(done)
                Text(title, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.titleMedium)
            }
            Text(body, style = MaterialTheme.typography.bodyMedium)
            warning?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (!done || warning != null) action()
        }
    }
}
