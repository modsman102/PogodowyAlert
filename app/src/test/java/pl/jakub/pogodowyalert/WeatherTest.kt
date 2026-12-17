package pl.jakub.pogodowyalert

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.util.concurrent.TimeUnit

class WeatherTest {
    @Test fun expiredPartialAndGappedForecastsCannotGiveAnAllClear() {
        val forecast = WeatherParser.parse(fixture(), WeatherLocation.Warsaw)
            .copy(hourly = (0L..23L).map { hour(it) })
        assertTrue(forecast.coversNextDay(now))
        assertFalse(forecast.coversNextDay(now.plusSeconds(60)))
        assertFalse(forecast.coversNextDay(now.plusSeconds(86400)))
        assertFalse(forecast.copy(hourly = forecast.hourly - hour(9)).coversNextDay(now))
        assertEquals(now.plusSeconds(86400), forecast.coverageEnd())
    }

    @Test fun activeAlertIsVisibleUntilItsEnd() {
        val hours = listOf(hour(0, 95))
        assertEquals(now, AlertRules.create(hours, now.plusSeconds(60)).single().start)
        assertTrue(AlertRules.create(hours, now.plusSeconds(3600)).isEmpty())
    }

    @Test fun consecutiveHoursKeepSameAlertIdentityAfterStart() {
        val hours = listOf(hour(1, 95), hour(2, 96), hour(3, 99))
        val before = AlertRules.create(hours, now).single()
        assertEquals(before, AlertRules.create(hours, now.plusSeconds(7300)).single())
    }

    @Test fun missingGridCoordinatesDoNotBecomeRequestedCoordinates() {
        val forecast = WeatherParser.parse(fixture(), WeatherLocation.Warsaw)
        assertFalse(forecast.gridLatitude.isFinite())
        assertFalse(forecast.gridLongitude.isFinite())
    }

    @Test fun invalidTemperaturesDoNotReachTheScreen() = runBlocking {
        withServer(MockResponse().setBody(fixture().replace("12.5", "\"NaN\""))) { repo, _ ->
            assertFailure(FailureKind.INVALID_DATA) { repo.forecast(WeatherLocation.Warsaw) }
        }
    }

    @Test fun appliesUserWindThresholdInsteadOfFixed60() {
        val hours = listOf(hour(1, gust = 34.9), hour(2, gust = 35.0))
        val alerts = AlertRules.create(hours, now, AlertSettings(windThreshold = 35))
        assertEquals(1, alerts.size)
        assertEquals(now.plusSeconds(7200), alerts.single().start)
        assertTrue(alerts.single().description.contains("35 km/h"))
        assertTrue(AlertRules.create(hours, now, AlertSettings(windThreshold = 40)).isEmpty())
    }
    @Test fun rainUsesProbabilityAndRainCodeAndExcludesSnowAndMissingValues() {
        val hours = listOf(hour(1,61).copy(precipitationProbability = 79),
            hour(2,61).copy(precipitationProbability = 80),
            hour(3,71).copy(precipitationProbability = 100),
            hour(4,61).copy(precipitationProbability = null))
        val alerts = AlertRules.create(hours, now, AlertSettings(rain = true, rainProbability = 80))
        assertEquals(1, alerts.size)
        assertEquals(AlertType.RAIN, alerts.single().type)
        assertEquals(now.plusSeconds(7200), alerts.single().start)
        assertTrue(alerts.single().description.contains("80%"))
    }
    @Test fun stormRainAndWindCanBeEnabledIndependently() {
        val hours = listOf(hour(1,95,80.0).copy(precipitationProbability = 90))
        assertEquals(listOf(AlertType.RAIN), AlertRules.create(hours, now, AlertSettings(storms=false,wind=false,rain=true)).map { it.type })
        assertEquals(listOf(AlertType.THUNDERSTORM), AlertRules.create(hours, now, AlertSettings(storms=true,wind=false,rain=false)).map { it.type })
        assertTrue(AlertRules.create(hours, now, AlertSettings(storms=false,wind=false,rain=false)).isEmpty())
    }
    @Test fun distinguishesRequestedCoordinatesFromForecastGridAndKeepsOneDeviceKey() {
        val city = WeatherLocation("Moja lokalizacja", 52.23, 19.36, "Pozycja telefonu")
        val moved = city.copy(latitude = 52.24)
        assertEquals(city.cacheKey(), moved.cacheKey())
        assertNotEquals(WeatherLocation.Warsaw.cacheKey(), city.cacheKey())
        val parsed = WeatherParser.parse(fixture().replace("{\"timezone\"", "{\"latitude\":52.25,\"longitude\":19.375,\"timezone\""), city)
        assertEquals(52.23, parsed.location.latitude, 0.000001)
        assertEquals(52.25, parsed.gridLatitude, 0.000001)
        assertEquals(19.375, parsed.gridLongitude, 0.000001)
    }
    private val now = Instant.ofEpochSecond(1800000000)
    private fun hour(offset: Long, code: Int = 2, gust: Double = 20.0) =
        HourForecast(now.plusSeconds(offset * 3600), 10.0, 20, gust, code)
    @Test fun parsesCapturedLiveApiResponse() {
        val json = javaClass.getResource("/open-meteo-response.json")!!.readText()
        val forecast = WeatherParser.parse(json, WeatherLocation.Warsaw)
        assertEquals(72, forecast.hourly.size)
        assertEquals("Europe/Warsaw", forecast.zone.id)
        assertTrue(forecast.current.temperature.isFinite())
    }
    @Test fun groupsConsecutiveStormsAndSeparatesDifferentEvents() {
        val result = AlertRules.create(listOf(hour(1,95), hour(2,96), hour(3), hour(4,99)), now)
        assertEquals(2, result.size)
        assertEquals(now.plusSeconds(3600), result[0].start)
        assertEquals(now.plusSeconds(3*3600), result[0].end)
    }
    @Test fun excludesPastAndBeyond24HoursAndDetectsWindThreshold() {
        val result = AlertRules.create(listOf(hour(-1,95), hour(24,95), hour(1,gust=59.9), hour(2,gust=60.0)), now)
        assertEquals(1, result.size)
        assertEquals(AlertType.WIND, result.single().type)
        assertEquals(now.plusSeconds(7200), result.single().start)
    }
    @Test fun parsesEpochTimeAndPreservesMissingRainProbability() {
        val parsed = WeatherParser.parse(fixture(), WeatherLocation.Warsaw, now)
        assertEquals(now, parsed.current.time)
        assertEquals("Europe/Warsaw", parsed.zone.id)
        assertNull(parsed.hourly.single().precipitationProbability)
        assertEquals(12.5, parsed.current.temperature, 0.001)
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsUnequalHourlyArrays() {
        WeatherParser.parse(fixture().replace("\"weather_code\":[95]", "\"weather_code\":[]"), WeatherLocation.Warsaw)
    }
    @Test fun realRepositorySendsCoordinatesAndMapsForecast() = runBlocking {
        withServer(MockResponse().setBody(fixture())) { repository, server ->
            val result = repository.forecast(WeatherLocation.Warsaw)
            assertEquals(95, result.hourly.single().code)
            val request = server.takeRequest()
            assertEquals("52.2297", request.requestUrl!!.queryParameter("latitude"))
            assertEquals("unixtime", request.requestUrl!!.queryParameter("timeformat"))
        }
    }
    @Test fun serverFailureIsNotConfusedWithNoInternet() = runBlocking {
        withServer(MockResponse().setResponseCode(503)) { repo, _ -> assertFailure(FailureKind.SERVER) { repo.forecast(WeatherLocation.Warsaw) } }
    }
    @Test fun malformedResponseIsReportedAsInvalidData() = runBlocking {
        withServer(MockResponse().setBody("not json")) { repo, _ -> assertFailure(FailureKind.INVALID_DATA) { repo.forecast(WeatherLocation.Warsaw) } }
    }
    @Test fun noResponseProducesTimeout() = runBlocking {
        withServer(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)) { repo, _ -> assertFailure(FailureKind.TIMEOUT) { repo.forecast(WeatherLocation.Warsaw) } }
    }
    @Test fun citySearchHandlesEmptyResultsAndEncodesNames() = runBlocking {
        withServer(MockResponse().setBody("{}")) { repo, server ->
            assertTrue(repo.search("Łódź").isEmpty())
            assertEquals("Łódź", server.takeRequest().requestUrl!!.queryParameter("name"))
        }
    }
    @Test fun searchesReturnDistinctLocations() = runBlocking {
        withServer(MockResponse().setBody("""{"results":[{"name":"Warszawa","latitude":52.2,"longitude":21.0,"country":"Polska"}]}""")) { repo, _ ->
            assertEquals("Warszawa · Polska", repo.search("Warszawa").single().label)
        }
    }
    private suspend fun assertFailure(kind: FailureKind, block: suspend () -> Unit) {
        try { block(); fail("Expected $kind") } catch(e: WeatherFailure) { assertEquals(kind,e.kind) }
    }
    private suspend fun withServer(response: MockResponse, block: suspend (WeatherRepository, MockWebServer) -> Unit) {
        val server = MockWebServer(); server.enqueue(response); server.start()
        try {
            val client = OkHttpClient.Builder().callTimeout(700, TimeUnit.MILLISECONDS).build()
            block(WeatherRepository(client, server.url("/forecast").toString(), server.url("/search").toString()), server)
        } finally { server.shutdown() }
    }
    private fun fixture() = """{"timezone":"Europe/Warsaw","current":{"time":1800000000,"temperature_2m":12.5,"apparent_temperature":10.0,"wind_speed_10m":14.0,"weather_code":2},"hourly":{"time":[1800003600],"temperature_2m":[11.0],"precipitation_probability":[null],"wind_gusts_10m":[61.0],"weather_code":[95]}}"""
}
