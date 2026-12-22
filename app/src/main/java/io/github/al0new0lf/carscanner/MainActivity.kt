package io.github.al0new0lf.carscanner

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.al0new0lf.carscanner.ui.CarScannerApp
import io.github.al0new0lf.carscanner.ui.ThemeMode
import io.github.al0new0lf.carscanner.ui.theme.CarScannerTheme
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val scanner = (application as CarScannerApplication).scanner
        // Only the settings: the rest of the state changes several times a second while polling.
        val settingsFlow = scanner.state.map { it.settings }.distinctUntilChanged()
        val initialSettings = scanner.state.value.settings
        setContent {
            val settings by settingsFlow.collectAsStateWithLifecycle(initialSettings)
            val darkTheme = when (settings.theme) {
                ThemeMode.System -> isSystemInDarkTheme()
                ThemeMode.Light -> false
                ThemeMode.Dark -> true
            }
            // The status and navigation bar icons follow the app's theme, which may not be the system's.
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { darkTheme },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { darkTheme },
                )
                onDispose {}
            }
            CarScannerTheme(darkTheme = darkTheme, dynamicColor = settings.dynamicColor) {
                CarScannerApp()
            }
        }
    }

    private companion object {
        // The scrims enableEdgeToEdge() uses by default, for 3-button navigation.
        val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
        val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
    }
}
