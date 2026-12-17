package pl.jakub.pogodowyalert

import android.content.Context

/** Device preferences kept across application restarts. Weather data lives in Room. */
class AppPreferences(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var rain: Boolean
        get() = preferences.getBoolean("rain", false)
        set(value) { preferences.edit().putBoolean("rain", value).apply() }
    var windThreshold: Int
        get() = preferences.getInt("wind_threshold", 60).coerceIn(10, 120)
        set(value) { preferences.edit().putInt("wind_threshold", value.coerceIn(10, 120)).apply() }
    var rainProbability: Int
        get() = preferences.getInt("rain_probability", 70).coerceIn(10, 100)
        set(value) { preferences.edit().putInt("rain_probability", value.coerceIn(10, 100)).apply() }
    val alerts: AlertSettings get() = AlertSettings(storms, wind, rain, windThreshold, rainProbability)
    var notifications: Boolean
        get() = preferences.getBoolean("notifications", false)
        set(value) { preferences.edit().putBoolean("notifications", value).apply() }

    var storms: Boolean
        get() = preferences.getBoolean("storms", true)
        set(value) { preferences.edit().putBoolean("storms", value).apply() }

    var wind: Boolean
        get() = preferences.getBoolean("wind", true)
        set(value) { preferences.edit().putBoolean("wind", value).apply() }

    var leadHours: Int
        get() = preferences.getInt("lead_hours", 2).coerceIn(1, 3)
        set(value) { preferences.edit().putInt("lead_hours", value.coerceIn(1, 3)).apply() }

    var location: WeatherLocation?
        get() {
            if (preferences.getBoolean("no_selection", false)) return null
            val name = preferences.getString("city_name", null) ?: return WeatherLocation.Warsaw
            val latitude = Double.fromBits(preferences.getLong("city_latitude", Double.NaN.toRawBits()))
            val longitude = Double.fromBits(preferences.getLong("city_longitude", Double.NaN.toRawBits()))
            if (name.isBlank() || latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return WeatherLocation.Warsaw
            return WeatherLocation(name, latitude, longitude, preferences.getString("city_region", "").orEmpty())
        }
        set(value) {
            if (value == null) {
                preferences.edit().putBoolean("no_selection", true).remove("city_name").remove("city_region")
                    .remove("city_latitude").remove("city_longitude").apply()
                return
            }
            preferences.edit().remove("no_selection").putString("city_name", value.name)
                .putLong("city_latitude", value.latitude.toRawBits())
                .putLong("city_longitude", value.longitude.toRawBits())
                .putString("city_region", value.region).apply()
        }
}
