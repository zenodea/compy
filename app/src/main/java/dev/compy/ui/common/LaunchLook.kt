package dev.compy.ui.common

import android.app.Activity
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import dev.compy.R

/**
 * Makes the next start open in the colors Compy has now. The phone draws its splash before any
 * of Compy runs, from the light or dark theme it knows; when Compy is set to look other than the
 * phone, or takes a dark look from its Rex host, the splash is told so here, and the window
 * behind the app gets the page's own color.
 */
@Composable
fun MatchLaunchScreen(activity: Activity) {
    val background = MaterialTheme.colorScheme.background
    val dark = background.luminance() < 0.5f
    val systemDark = LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    LaunchedEffect(dark, systemDark) {
        runCatching {
            activity.window.setBackgroundDrawable(ColorDrawable(background.toArgb()))
            // Zero goes back to the manifest's theme, which follows the phone by itself.
            val theme = when {
                dark == systemDark -> 0
                dark -> R.style.Theme_Compy_Launch_Dark
                else -> R.style.Theme_Compy_Launch_Light
            }
            activity.splashScreen.setSplashScreenTheme(theme)
        }
    }
}
