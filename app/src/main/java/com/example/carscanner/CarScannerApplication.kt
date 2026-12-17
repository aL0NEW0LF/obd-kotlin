package com.example.carscanner

import android.app.Application
import com.example.carscanner.trip.TripRecordingService
import com.example.carscanner.ui.CarScanner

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
}
