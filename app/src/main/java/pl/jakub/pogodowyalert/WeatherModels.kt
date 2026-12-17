package pl.jakub.pogodowyalert

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class WeatherLocation(val name: String, val latitude: Double, val longitude: Double, val region: String = "") {
    val isDevice: Boolean get() = name == "Moja lokalizacja" && region == "Pozycja telefonu"
    val label: String get() = if (region.isBlank()) name else "$name · $region"
    companion object { val Warsaw = WeatherLocation("Warszawa", 52.2297, 21.0122, "Polska") }
}
data class CurrentWeather(val time: Instant, val temperature: Double, val apparentTemperature: Double, val windSpeed: Double, val code: Int)
data class HourForecast(val time: Instant, val temperature: Double, val precipitationProbability: Int?, val windGusts: Double, val code: Int)
enum class AlertType { THUNDERSTORM, WIND, RAIN }
data class AlertSettings(val storms: Boolean = true, val wind: Boolean = true, val rain: Boolean = false,
    val windThreshold: Int = 60, val rainProbability: Int = 70)
data class WeatherAlert(val type: AlertType, val start: Instant, val end: Instant, val threshold: Int? = null) {
    val title: String get() = when(type) { AlertType.THUNDERSTORM -> "Możliwa burza"; AlertType.WIND -> "Silny wiatr"; AlertType.RAIN -> "Możliwy deszcz" }
    val description: String get() = when(type) {
        AlertType.THUNDERSTORM -> "Prognoza wskazuje możliwość burzy, lokalnie z gradem."
        AlertType.WIND -> "Prognozowane porywy wiatru osiągają co najmniej ${threshold ?: 60} km/h."
        AlertType.RAIN -> "Prognoza wskazuje deszcz lub mżawkę, a prawdopodobieństwo opadów wynosi co najmniej ${threshold ?: 70}%."
    }
}
data class WeatherForecast(
    val location: WeatherLocation, val current: CurrentWeather, val hourly: List<HourForecast>,
    val zone: ZoneId, val fetchedAt: Instant,
    val gridLatitude: Double = Double.NaN, val gridLongitude: Double = Double.NaN
) {
    fun coverageEnd(): Instant? = hourly.maxOfOrNull { it.time }?.plusSeconds(3600)
    fun coversNextDay(now: Instant): Boolean {
        var coveredUntil = now
        val limit = now.plusSeconds(86400)
        for (hour in hourly.sortedBy { it.time }) {
            if (hour.time > coveredUntil) return false
            coveredUntil = maxOf(coveredUntil, hour.time.plusSeconds(3600))
            if (coveredUntil >= limit) return true
        }
        return false
    }
}
enum class FailureKind { OFFLINE, TIMEOUT, SERVER, INVALID_DATA, NETWORK }
class WeatherFailure(val kind: FailureKind, message: String) : Exception(message)
data class WeatherUiState(val location: WeatherLocation = WeatherLocation.Warsaw, val loading: Boolean = false,
    val forecast: WeatherForecast? = null, val error: WeatherFailure? = null,
    val fromCache: Boolean = false, val storageWarning: String? = null, val hasSelection: Boolean = true)

object AlertRules {
    fun create(hours: List<HourForecast>, now: Instant, settings: AlertSettings = AlertSettings()): List<WeatherAlert> {
        // Group before filtering so an ongoing event keeps its original notification key.
        val ordered = hours.sortedBy { it.time }
        val limit = now.plusSeconds(24 * 3600)
        return AlertType.entries.flatMap { type ->
            val matching = ordered.filter { hour -> when(type) {
                AlertType.THUNDERSTORM -> settings.storms && hour.code in setOf(95, 96, 99)
                AlertType.WIND -> settings.wind && hour.windGusts >= settings.windThreshold
                AlertType.RAIN -> settings.rain && hour.code in setOf(51,53,55,56,57,61,63,65,66,67,80,81,82,95,96,99) &&
                    (hour.precipitationProbability ?: -1) >= settings.rainProbability
            } }
            val groups = mutableListOf<MutableList<HourForecast>>()
            matching.forEach { hour ->
                if (groups.isEmpty() || groups.last().last().time.plusSeconds(3600) != hour.time) groups.add(mutableListOf())
                groups.last().add(hour)
            }
            groups.map { WeatherAlert(type, it.first().time, it.last().time.plusSeconds(3600), when(type) {
                AlertType.WIND -> settings.windThreshold; AlertType.RAIN -> settings.rainProbability; else -> null
            }) }
        }.filter { it.end > now && it.start < limit }.sortedBy { it.start }
    }
}

fun weatherDescription(code: Int): String = when(code) {
    0 -> "Bezchmurnie"
    1, 2 -> "Częściowe zachmurzenie"
    3 -> "Pochmurno"
    45, 48 -> "Mgła"
    51, 53, 55 -> "Mżawka"
    56, 57, 66, 67 -> "Marznące opady"
    61, 63, 65, 80, 81, 82 -> "Deszcz"
    71, 73, 75, 77, 85, 86 -> "Śnieg"
    95, 96, 99 -> "Burza"
    else -> "Nieznane warunki"
}
fun weatherTime(time: Instant, zone: ZoneId, pattern: String = "HH:mm"): String =
    DateTimeFormatter.ofPattern(pattern).withZone(zone).format(time)
