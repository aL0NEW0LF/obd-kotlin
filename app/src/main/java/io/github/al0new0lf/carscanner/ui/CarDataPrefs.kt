package io.github.al0new0lf.carscanner.ui

import android.content.Context
import androidx.core.content.edit
import io.github.al0new0lf.carscanner.obdb.ObdbVehicle
import io.github.al0new0lf.carscanner.obdb.vehicleFromRepo

/** The car picked on the Car data tab and its model year, kept across launches. */
class CarDataPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("car_data", Context.MODE_PRIVATE)

    var vehicle: ObdbVehicle?
        get() = prefs.getString(KEY_VEHICLE, null)?.let(::vehicleFromRepo)
        set(value) = prefs.edit { putString(KEY_VEHICLE, value?.repo) }

    var modelYear: Int?
        get() = prefs.getInt(KEY_MODEL_YEAR, 0).takeIf { it > 0 }
        set(value) = prefs.edit { putInt(KEY_MODEL_YEAR, value ?: 0) }

    var includeUnverified: Boolean
        get() = prefs.getBoolean(KEY_UNVERIFIED, false)
        set(value) = prefs.edit { putBoolean(KEY_UNVERIFIED, value) }

    private companion object {
        const val KEY_VEHICLE = "vehicle"
        const val KEY_MODEL_YEAR = "model_year"
        const val KEY_UNVERIFIED = "include_unverified"
    }
}
