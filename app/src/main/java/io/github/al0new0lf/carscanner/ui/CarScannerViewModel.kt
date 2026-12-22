package io.github.al0new0lf.carscanner.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import io.github.al0new0lf.carscanner.CarScannerApplication

/**
 * Connects the activity to the application-scoped [CarScanner].
 *
 * The connection itself isn't kept here, because a ViewModel is cleared when the activity finishes,
 * which would end a trip being recorded in the background.
 */
class CarScannerViewModel(application: Application) : AndroidViewModel(application) {

    val scanner: CarScanner = (application as CarScannerApplication).scanner

    init {
        scanner.onUiAttached()
    }

    override fun onCleared() {
        // Disconnects unless a trip is recording (then it ends when the recording stops).
        scanner.onUiDetached()
    }
}
