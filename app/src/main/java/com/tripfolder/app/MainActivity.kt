package com.tripfolder.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.tripfolder.app.data.Store
import com.tripfolder.app.ui.HomeScreen
import com.tripfolder.app.ui.PhotosScreen
import com.tripfolder.app.ui.StatsScreen
import com.tripfolder.app.ui.SetupScreen
import com.tripfolder.app.ui.TripFolderTheme
import com.tripfolder.app.ui.TripScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        enableEdgeToEdge()
        setContent { TripFolderTheme { AppRoot() } }
    }
}

@Composable
private fun AppRoot() {
    val state by Store.state.collectAsState()
    var openTripId by rememberSaveable { mutableStateOf<String?>(null) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var photosOpen by rememberSaveable { mutableStateOf(false) }
    var mapOpen by rememberSaveable { mutableStateOf(false) }
    var photosTarget by rememberSaveable { mutableStateOf<String?>(null) }

    if (!state.onboarded) {
        SetupScreen()
        return
    }
    if (settingsOpen) {
        BackHandler { settingsOpen = false }
        SetupScreen(asSettings = true, onClose = { settingsOpen = false })
        return
    }
    if (mapOpen && openTripId == null) {
        BackHandler { mapOpen = false }
        StatsScreen(onClose = { mapOpen = false }, onOpenTrip = { openTripId = it })
        return
    }
    if (photosOpen) {
        PhotosScreen(targetTripId = photosTarget, onClose = { photosOpen = false; photosTarget = null })
        return
    }
    val trip = state.trips.firstOrNull { it.id == openTripId }
    if (trip != null) {
        BackHandler { openTripId = null }
        TripScreen(
            trip = trip,
            onBack = { openTripId = null },
            onAddPhotos = { photosTarget = trip.id; photosOpen = true },
        )
    } else {
        HomeScreen(
            onOpenTrip = { openTripId = it },
            onOpenSettings = { settingsOpen = true },
            onOpenPhotos = { photosTarget = null; photosOpen = true },
            onOpenMap = { mapOpen = true },
        )
    }
}
