package pl.jakub.pogodowyalert

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class DatabaseTest {
    @Test fun migrationConsolidatesGpsCopiesAndPreservesNamedCityAndNewestHours() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "migration-${System.nanoTime()}.db"
        val old = context.openOrCreateDatabase(name, 0, null)
        old.execSQL("""CREATE TABLE forecasts (locationKey TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL,
            latitude REAL NOT NULL, longitude REAL NOT NULL, region TEXT NOT NULL, currentTime INTEGER NOT NULL,
            temperature REAL NOT NULL, apparentTemperature REAL NOT NULL, windSpeed REAL NOT NULL, code INTEGER NOT NULL,
            timezone TEXT NOT NULL, fetchedAt INTEGER NOT NULL)""")
        old.execSQL("""CREATE TABLE hourly_forecasts (locationKey TEXT NOT NULL, time INTEGER NOT NULL, temperature REAL NOT NULL,
            precipitationProbability INTEGER, windGusts REAL NOT NULL, code INTEGER NOT NULL, PRIMARY KEY(locationKey,time),
            FOREIGN KEY(locationKey) REFERENCES forecasts(locationKey) ON UPDATE NO ACTION ON DELETE CASCADE)""")
        for ((key, timestamp) in listOf("52.1,19.1" to 100L, "52.2,19.2" to 200L, "named-city" to 300L)) {
            val device = key != "named-city"
            old.execSQL("INSERT INTO forecasts VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", arrayOf<Any>(key, if(device) "Moja lokalizacja" else "Kutno",
                52.2,19.2,if(device) "Pozycja telefonu" else "Polska",1800000000L,12.0,11.0,10.0,2,"Europe/Warsaw",timestamp))
            old.execSQL("INSERT INTO hourly_forecasts VALUES (?,?,?,?,?,?)", arrayOf<Any?>(key,1800003600L,timestamp.toDouble(),null,10.0,2))
        }
        old.version = 1; old.close()
        val database = Room.databaseBuilder(context, WeatherDatabase::class.java, name).addMigrations(MIGRATION_1_2).build()
        try {
            val cache = ForecastCache(database)
            val device = cache.read(WeatherLocation("Moja lokalizacja",1.0,2.0,"Pozycja telefonu"))!!
            assertEquals(200.0, device.hourly.single().temperature, 0.001)
            val dao = database.forecasts()
            assertNull(dao.read("52.1,19.1")); assertNull(dao.read("52.2,19.2"))
            assertNotNull(dao.read("named-city"))
            cache.save(device.copy(location = device.location.copy(latitude = 53.0), gridLatitude = 53.1, gridLongitude = 19.3))
            assertEquals(53.0, cache.read(device.location)!!.location.latitude, 0.001)
            assertEquals(53.1, cache.read(device.location)!!.gridLatitude, 0.001)
        } finally { database.close(); context.deleteDatabase(name) }
    }
    @Test fun forecastSurvivesClosingDatabaseAndCitiesRemainIsolated() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "test-${System.nanoTime()}.db"
        var database = Room.databaseBuilder(context, WeatherDatabase::class.java, name).build()
        val now = Instant.ofEpochSecond(1800000000)
        fun forecast(city: WeatherLocation, temp: Double) = WeatherForecast(city,
            CurrentWeather(now, temp, temp - 1, 12.3, 95),
            listOf(HourForecast(now.plusSeconds(3600), temp, null, 65.0, 95)), ZoneId.of("Europe/Warsaw"), now)
        val warsaw = forecast(WeatherLocation.Warsaw, 14.0)
        val kutno = forecast(WeatherLocation("Kutno", 52.23064, 19.36409), 12.0)
        try {
            ForecastCache(database).save(warsaw)
            ForecastCache(database).save(kutno)
            database.close()
            database = Room.databaseBuilder(context, WeatherDatabase::class.java, name).build()
            val reopened = ForecastCache(database)
            assertEquals(warsaw, reopened.read(warsaw.location))
            assertEquals(kutno, reopened.read(kutno.location))
            assertNull(reopened.read(WeatherLocation("Niepobrane miasto", 1.0, 2.0)))
            reopened.save(warsaw.copy(hourly = listOf(warsaw.hourly.single().copy(temperature = 20.0))))
            assertEquals(1, reopened.read(warsaw.location)!!.hourly.size)
            assertEquals(20.0, reopened.read(warsaw.location)!!.hourly.single().temperature, 0.001)
            reopened.delete(warsaw.location)
            assertNull(reopened.read(warsaw.location))
            database.openHelper.readableDatabase.query(
                "SELECT COUNT(*) FROM hourly_forecasts WHERE locationKey = ?",
                arrayOf(warsaw.location.cacheKey())
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
            assertEquals(kutno, reopened.read(kutno.location))
        } finally { database.close(); context.deleteDatabase(name) }
    }

    @Test fun failedReplacementRollsBackForecastAndHoursTogether() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.inMemoryDatabaseBuilder(context, WeatherDatabase::class.java).build()
        try {
            val now = Instant.ofEpochSecond(1800000000)
            val hour = HourForecast(now, 12.0, 20, 10.0, 2)
            val original = WeatherForecast(WeatherLocation.Warsaw, CurrentWeather(now, 12.0, 11.0, 10.0, 2),
                listOf(hour), ZoneId.of("Europe/Warsaw"), now)
            val cache = ForecastCache(database)
            cache.save(original)
            try {
                cache.save(original.copy(current = original.current.copy(temperature = 99.0), hourly = listOf(hour, hour)))
                fail("Duplicate hours must fail")
            } catch(expected: android.database.sqlite.SQLiteConstraintException) { }
            assertEquals(original, cache.read(original.location))
        } finally { database.close() }
    }
}
