package io.github.al0new0lf.carscanner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.al0new0lf.carscanner.ui.CarScannerApp
import io.github.al0new0lf.carscanner.ui.theme.CarScannerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CarScannerTheme {
                CarScannerApp()
            }
        }
    }
}
