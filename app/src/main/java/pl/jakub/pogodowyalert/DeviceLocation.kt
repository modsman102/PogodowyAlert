package pl.jakub.pogodowyalert

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Looper
import androidx.core.content.ContextCompat

data class DevicePosition(val latitude: Double, val longitude: Double, val accuracy: Float, val measuredAt: Long)

fun hasLocationPermission(context: Context) = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    .any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

/** Subscribes only while the map is visible in the foreground. No background permission. */
class DeviceLocation(private val context: Context) {
    private val manager = context.getSystemService(LocationManager::class.java)
    private var listener: LocationListener? = null
    fun stop() { listener?.let { manager.removeUpdates(it) }; listener = null }
    @Suppress("MissingPermission")
    fun start(onPosition: (DevicePosition) -> Unit, onMessage: (String?) -> Unit) {
        stop()
        if (!hasLocationPermission(context)) { onMessage("Zezwól na lokalizację, aby zobaczyć swoją pozycję."); return }
        val precise = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            (precise || it != LocationManager.GPS_PROVIDER) && manager.allProviders.contains(it)
        }
        if (providers.isEmpty()) { onMessage("Lokalizacja jest wyłączona lub niedostępna. Włącz ją w ustawieniach Androida."); return }
        var best: Location? = null
        val callback = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                if (!location.latitude.isFinite() || !location.longitude.isFinite()) return
                val age = (android.os.SystemClock.elapsedRealtimeNanos() - location.elapsedRealtimeNanos) / 1_000_000_000
                if (age > 120) return
                val previous = best
                if (previous != null && location.elapsedRealtimeNanos < previous.elapsedRealtimeNanos) return
                if (previous?.provider == LocationManager.GPS_PROVIDER && location.provider != LocationManager.GPS_PROVIDER &&
                    location.elapsedRealtimeNanos - previous.elapsedRealtimeNanos < 30_000_000_000L && location.accuracy > previous.accuracy * 2) return
                best = location
                onPosition(DevicePosition(location.latitude, location.longitude, location.accuracy, location.time))
                onMessage(null)
            }
            override fun onProviderDisabled(provider: String) { onMessage("Dostawca lokalizacji został wyłączony. Sprawdź ustawienia Androida.") }
            override fun onProviderEnabled(provider: String) { onMessage("Oczekiwanie na nowy odczyt lokalizacji…") }
            @Deprecated("Legacy provider callback") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }
        listener = callback
        var subscribed = false
        providers.forEach { provider ->
            try { manager.requestLocationUpdates(provider, 0L, 0f, callback, Looper.getMainLooper()); subscribed = true }
            catch(_: SecurityException) { onMessage("Brak uprawnień do lokalizacji. Nadaj je w ustawieniach aplikacji.") }
            catch(_: IllegalArgumentException) { onMessage("Ten dostawca lokalizacji jest niedostępny.") }
        }
        if (subscribed) onMessage("Oczekiwanie na odczyt. Na emulatorze ustaw punkt w Extended controls → Location.")
    }
}
