package pl.jakub.pogodowyalert

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class WeatherRepository(
    private val client: OkHttpClient = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS).build(),
    private val forecastUrl: String = "https://api.open-meteo.com/v1/forecast",
    private val searchUrl: String = "https://geocoding-api.open-meteo.com/v1/search"
) {
    suspend fun forecast(location: WeatherLocation): WeatherForecast = withContext(Dispatchers.IO) {
        val url = forecastUrl.toHttpUrl().newBuilder()
            .addQueryParameter("latitude", location.latitude.toString()).addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,wind_speed_10m,weather_code")
            .addQueryParameter("hourly", "temperature_2m,precipitation_probability,wind_gusts_10m,weather_code")
            .addQueryParameter("timezone", "auto").addQueryParameter("timeformat", "unixtime")
            .addQueryParameter("forecast_days", "3").build()
        decode { WeatherParser.parse(get(url.toString()), location) }
    }

    suspend fun search(query: String): List<WeatherLocation> = withContext(Dispatchers.IO) {
        val url = searchUrl.toHttpUrl().newBuilder().addQueryParameter("name", query)
            .addQueryParameter("count", "8").addQueryParameter("language", "pl").build()
        decode {
            val results = JSONObject(get(url.toString())).optJSONArray("results")
            if (results == null) emptyList() else (0 until results.length()).map {
                val item = results.getJSONObject(it)
                WeatherLocation(item.getString("name"), item.getDouble("latitude"), item.getDouble("longitude"),
                    listOf(item.optString("admin1"), item.optString("country")).filter(String::isNotBlank).joinToString(", "))
            }
        }
    }

    private fun get(url: String): String {
        try {
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                if (!response.isSuccessful) throw WeatherFailure(FailureKind.SERVER,
                    if (response.code == 429) "Zbyt wiele zapytań. Spróbuj ponownie za chwilę." else "Serwer pogody nie odpowiada poprawnie (HTTP ${response.code}).")
                return response.body?.string() ?: throw WeatherFailure(FailureKind.INVALID_DATA, "Serwer zwrócił pustą odpowiedź.")
            }
        } catch (e: InterruptedIOException) {
            throw WeatherFailure(FailureKind.TIMEOUT, "Przekroczono czas oczekiwania. Spróbuj ponownie.")
        } catch (e: IOException) {
            throw WeatherFailure(FailureKind.NETWORK, "Nie udało się połączyć z serwerem. Sprawdź internet i spróbuj ponownie.")
        }
    }
    private inline fun <T> decode(block: () -> T): T = try { block() }
    catch(e: WeatherFailure) { throw e }
    catch(e: Exception) { throw WeatherFailure(FailureKind.INVALID_DATA, "Otrzymano nieprawidłowe lub niepełne dane pogodowe.") }
}

object WeatherParser {
    fun parse(json: String, location: WeatherLocation, fetchedAt: Instant = Instant.now()): WeatherForecast {
        val root = JSONObject(json)
        val current = root.getJSONObject("current")
        val hourly = root.getJSONObject("hourly")
        val times = hourly.getJSONArray("time")
        require(times.length() > 0)
        val temperatures = hourly.getJSONArray("temperature_2m")
        val probabilities = hourly.getJSONArray("precipitation_probability")
        val gusts = hourly.getJSONArray("wind_gusts_10m")
        val codes = hourly.getJSONArray("weather_code")
        require(listOf(temperatures, probabilities, gusts, codes).all { it.length() == times.length() })
        val hours = (0 until times.length()).map { i ->
            val probability = if (probabilities.isNull(i)) null else probabilities.getInt(i).also { require(it in 0..100) }
            HourForecast(Instant.ofEpochSecond(times.getLong(i)), temperatures.getDouble(i).also { require(it.isFinite()) },
                probability, gusts.getDouble(i).also { require(it.isFinite() && it >= 0) }, codes.getInt(i))
        }
        return WeatherForecast(location, CurrentWeather(Instant.ofEpochSecond(current.getLong("time")),
            current.getDouble("temperature_2m").also { require(it.isFinite()) },
            current.getDouble("apparent_temperature").also { require(it.isFinite()) },
            current.getDouble("wind_speed_10m").also { require(it.isFinite() && it >= 0) }, current.getInt("weather_code")), hours,
            ZoneId.of(root.getString("timezone")), fetchedAt,
            root.optDouble("latitude").takeIf { it in -90.0..90.0 } ?: Double.NaN,
            root.optDouble("longitude").takeIf { it in -180.0..180.0 } ?: Double.NaN)
    }
}
