package io.github.al0new0lf.carscanner

import android.app.Application
import android.content.res.Configuration
import io.github.al0new0lf.carscanner.trip.TripRecordingService
import io.github.al0new0lf.carscanner.ui.CarScanner

class CarScannerApplication : Application() {

    /**
     * The adapter connection lives at application level (not in a ViewModel) so a trip keeps
     * recording when the activity is closed; [TripRecordingService] keeps the process alive.
     */
    val scanner: CarScanner by lazy { CarScanner(this) }

    override fun onCreate() {
        super.onCreate()
        TripRecordingService.createChannels(this)
    }

    // The notification channels' names show in the system settings, in the app's language.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        TripRecordingService.createChannels(this)
    }
}
