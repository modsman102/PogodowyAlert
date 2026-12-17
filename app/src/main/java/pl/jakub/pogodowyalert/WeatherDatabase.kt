package pl.jakub.pogodowyalert

import androidx.room.*
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.ZoneId
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "forecasts")
data class ForecastEntity(
    @PrimaryKey val locationKey: String,
    val name: String, val latitude: Double, val longitude: Double, val region: String,
    val currentTime: Long, val temperature: Double, val apparentTemperature: Double,
    val windSpeed: Double, val code: Int, val timezone: String, val fetchedAt: Long,
    @ColumnInfo(defaultValue = "NULL") val gridLatitude: Double? = null,
    @ColumnInfo(defaultValue = "NULL") val gridLongitude: Double? = null
)

@Entity(tableName = "hourly_forecasts", primaryKeys = ["locationKey", "time"],
    foreignKeys = [ForeignKey(entity = ForecastEntity::class, parentColumns = ["locationKey"],
        childColumns = ["locationKey"], onDelete = ForeignKey.CASCADE)])
data class HourEntity(val locationKey: String, val time: Long, val temperature: Double,
    val precipitationProbability: Int?, val windGusts: Double, val code: Int)

data class StoredForecast(
    @Embedded val forecast: ForecastEntity,
    @Relation(parentColumn = "locationKey", entityColumn = "locationKey") val hours: List<HourEntity>
)

@Dao
interface WeatherDao {
    @Transaction @Query("SELECT * FROM forecasts WHERE locationKey = :key")
    suspend fun read(key: String): StoredForecast?
    @Query("DELETE FROM forecasts WHERE locationKey = :key")
    suspend fun deleteCity(key: String)
    @Query("SELECT * FROM forecasts ORDER BY fetchedAt DESC")
    fun observeCities(): Flow<List<ForecastEntity>>
    @Upsert suspend fun putForecast(forecast: ForecastEntity)
    @Insert suspend fun putHours(hours: List<HourEntity>)
    @Query("DELETE FROM hourly_forecasts WHERE locationKey = :key") suspend fun deleteHours(key: String)
}

@Database(entities = [ForecastEntity::class, HourEntity::class], version = 2, exportSchema = true)
abstract class WeatherDatabase : RoomDatabase() { abstract fun forecasts(): WeatherDao }

fun WeatherLocation.cacheKey() = if (isDevice) "device-location" else "$latitude,$longitude"

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE forecasts ADD COLUMN gridLatitude REAL DEFAULT NULL")
        db.execSQL("ALTER TABLE forecasts ADD COLUMN gridLongitude REAL DEFAULT NULL")
        val oldGps = "SELECT locationKey FROM forecasts WHERE name = 'Moja lokalizacja' AND region = 'Pozycja telefonu' AND locationKey != 'device-location' ORDER BY fetchedAt DESC, locationKey LIMIT 1"
        db.execSQL("""INSERT INTO forecasts SELECT 'device-location', name, latitude, longitude, region,
            currentTime, temperature, apparentTemperature, windSpeed, code, timezone, fetchedAt, gridLatitude, gridLongitude
            FROM forecasts WHERE locationKey = ($oldGps)""")
        db.execSQL("""INSERT INTO hourly_forecasts SELECT 'device-location', time, temperature, precipitationProbability, windGusts, code
            FROM hourly_forecasts WHERE locationKey = ($oldGps)""")
        db.execSQL("DELETE FROM hourly_forecasts WHERE locationKey IN (SELECT locationKey FROM forecasts WHERE name = 'Moja lokalizacja' AND region = 'Pozycja telefonu' AND locationKey != 'device-location')")
        db.execSQL("DELETE FROM forecasts WHERE name = 'Moja lokalizacja' AND region = 'Pozycja telefonu' AND locationKey != 'device-location'")
    }
}
fun ForecastEntity.location() = WeatherLocation(name, latitude, longitude, region)

class ForecastCache(private val database: WeatherDatabase) {
    val cities = database.forecasts().observeCities()
    suspend fun delete(location: WeatherLocation) = database.forecasts().deleteCity(location.cacheKey())
    suspend fun read(location: WeatherLocation): WeatherForecast? {
        val stored = database.forecasts().read(location.cacheKey()) ?: return null
        val value = stored.forecast
        if (stored.hours.isEmpty()) return null
        return WeatherForecast(value.location(), CurrentWeather(Instant.ofEpochSecond(value.currentTime), value.temperature,
            value.apparentTemperature, value.windSpeed, value.code),
            stored.hours.sortedBy { it.time }.map { HourForecast(Instant.ofEpochSecond(it.time), it.temperature,
                it.precipitationProbability, it.windGusts, it.code) }, ZoneId.of(value.timezone), Instant.ofEpochMilli(value.fetchedAt),
            value.gridLatitude ?: Double.NaN, value.gridLongitude ?: Double.NaN)
    }
    suspend fun save(value: WeatherForecast, stillSelected: () -> Boolean = { true }) {
        val location = value.location
        val key = location.cacheKey()
        database.withTransaction {
            if (!stillSelected()) return@withTransaction
            database.forecasts().putForecast(ForecastEntity(key, location.name, location.latitude, location.longitude, location.region,
                value.current.time.epochSecond, value.current.temperature, value.current.apparentTemperature,
                value.current.windSpeed, value.current.code, value.zone.id, value.fetchedAt.toEpochMilli(),
                value.gridLatitude.takeIf { it.isFinite() }, value.gridLongitude.takeIf { it.isFinite() }))
            database.forecasts().deleteHours(key)
            database.forecasts().putHours(value.hourly.map { HourEntity(key, it.time.epochSecond, it.temperature,
                it.precipitationProbability, it.windGusts, it.code) })
        }
    }
}

