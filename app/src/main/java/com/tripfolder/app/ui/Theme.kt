package com.tripfolder.app.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Teal = Color(0xFF0F5257)
private val Sand = Color(0xFFF4E9D8)
private val Sunset = Color(0xFFF2994A)

private val Light = lightColorScheme(
    primary = Teal,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFCDE8E6),
    onPrimaryContainer = Color(0xFF00201F),
    secondary = Sunset,
    onSecondary = Color(0xFF2B1600),
    secondaryContainer = Color(0xFFFFDCC2),
    onSecondaryContainer = Color(0xFF2E1500),
    background = Color(0xFFFBF8F3),
    surface = Color(0xFFFBF8F3),
    surfaceVariant = Sand,
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8ED1CC),
    onPrimary = Color(0xFF003735),
    primaryContainer = Teal,
    onPrimaryContainer = Color(0xFFCDE8E6),
    secondary = Color(0xFFFFB77C),
    secondaryContainer = Color(0xFF6B3A06),
    onSecondaryContainer = Color(0xFFFFDCC2),
)

@Composable
fun TripFolderTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
