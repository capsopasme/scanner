package com.capsopasme.scanner.core.ui

import android.view.Window
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.core.view.WindowCompat
import java.util.WeakHashMap

/** How many always-dark screens each window shows. Two overlap while one replaces the other. */
private val darkScreens = WeakHashMap<Window, Int>()

/** White system bar icons on a screen that is dark even in light mode, for as long as it is shown. */
@Composable
fun LightSystemBarIcons() {
    val window = LocalActivity.current?.window ?: return
    val isDarkTheme by rememberUpdatedState(isSystemInDarkTheme())
    DisposableEffect(window) {
        fun setLightIcons(areLight: Boolean) {
            val bars = WindowCompat.getInsetsController(window, window.decorView)
            bars.isAppearanceLightStatusBars = !areLight
            bars.isAppearanceLightNavigationBars = !areLight
        }
        darkScreens[window] = (darkScreens[window] ?: 0) + 1
        setLightIcons(true)
        onDispose {
            val left = (darkScreens[window] ?: 1) - 1
            darkScreens[window] = left
            if (left == 0) setLightIcons(isDarkTheme)
        }
    }
}
