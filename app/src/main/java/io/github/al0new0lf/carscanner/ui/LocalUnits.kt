package io.github.al0new0lf.carscanner.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The units the user picked in the settings, provided by [CarScannerApp]. Every screen that shows a
 * value with a unit reads it, so a value never shows in km on one tab and in miles on another.
 */
val LocalUnits = staticCompositionLocalOf { Units() }
