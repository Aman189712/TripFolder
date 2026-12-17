package com.tripfolder.app.ui

import android.location.Address
import android.location.Geocoder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.tripfolder.app.data.Store
import com.tripfolder.app.data.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

fun Address.cityName(): String? = locality ?: subAdminArea ?: adminArea ?: featureName

fun Address.label(): String = listOfNotNull(featureName.takeIf { it != locality && it != adminArea }, locality, adminArea, countryName)
    .distinct().joinToString(", ")

/** Saves the place the user picked for a trip; gives auto-named trips a proper name. */
fun setTripPlace(trip: Trip, a: Address) {
    val city = a.cityName()
    Store.updateTrip(trip.id) {
        val defaultName = it.autoName || it.name.startsWith("Trip ·") || it.name == "Trip"
        it.copy(
            centerLat = a.latitude, centerLng = a.longitude,
            city = city, country = a.countryName,
            geoChecked = true, placeManual = true,
            name = if (defaultName && city != null) "$city Trip" else it.name,
            autoName = false,
        )
    }
}

/** Search for a city or place by name (needs internet), then pick one. */
@Composable
fun PlaceDialog(title: String, onDismiss: () -> Unit, onPick: (Address) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Address>?>(null) }
    var searching by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        searching = true; error = null
        scope.launch {
            @Suppress("DEPRECATION")
            val found = withContext(Dispatchers.IO) {
                runCatching { Geocoder(context, Locale.getDefault()).getFromLocationName(q, 6).orEmpty() }.getOrNull()
            }
            searching = false
            results = found
            error = when {
                found == null -> "Couldn't search. Check your internet connection."
                found.isEmpty() -> "Nothing found for \"$q\". Try a city name."
                else -> null
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        query, { query = it }, singleLine = true,
                        placeholder = { Text("e.g. Manali, Goa, Bangkok") },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { search() }),
                        modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { search() }, enabled = query.isNotBlank() && !searching) { Text("Search") }
                }
                if (searching) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                results?.takeIf { it.isNotEmpty() }?.let { list ->
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(list) { a ->
                            ListItem(
                                headlineContent = { Text(a.cityName() ?: a.label()) },
                                supportingContent = { Text(a.label()) },
                                leadingContent = { Icon(Icons.Filled.Place, null) },
                                modifier = Modifier.clickable { onPick(a) },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
