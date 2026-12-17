package pl.jakub.pogodowyalert

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import androidx.room.Room
import kotlinx.coroutines.CancellationException
import java.time.Instant
import java.util.concurrent.TimeUnit

object AlertNotifications {
    fun schedule(context: Context, enabled: Boolean) {
        val work = WorkManager.getInstance(context)
        if (!enabled) { work.cancelUniqueWork("weather-alerts"); return }
        work.enqueueUniquePeriodicWork("weather-alerts", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WeatherAlertWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }
    fun permitted(context: Context) = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    @Suppress("MissingPermission")
    fun publish(context: Context, forecast: WeatherForecast) {
        val settings = AppPreferences(context)
        if (!settings.notifications || !permitted(context) || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("weather-alerts", "Ostrzeżenia pogodowe", NotificationManager.IMPORTANCE_DEFAULT))
        val now = Instant.now()
        val alerts = AlertRules.create(forecast.hourly, now, settings.alerts).filter {
            it.start <= now.plusSeconds(settings.leadHours * 3600L)
        }
        val history = context.getSharedPreferences("notification-history", Context.MODE_PRIVATE)
        alerts.forEach { alert ->
            val key = "${forecast.location.cacheKey()}:${alert.type}:${alert.start.epochSecond}"
            if (history.contains(key)) return@forEach
            val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            NotificationManagerCompat.from(context).notify(key.hashCode(), NotificationCompat.Builder(context, "weather-alerts")
                .setSmallIcon(R.drawable.ic_launcher).setContentTitle("${alert.title} · ${forecast.location.name}")
                .setContentText(if (alert.start <= now) "Według prognozy do ${weatherTime(alert.end, forecast.zone)}"
                    else "Prognozowany początek: ${weatherTime(alert.start, forecast.zone)}")
                .setContentIntent(intent).setAutoCancel(true).build())
            history.edit().putLong(key, now.epochSecond).apply()
        }
        history.all.filterValues { it is Long && it < now.minusSeconds(7 * 86400).epochSecond }.keys.forEach { history.edit().remove(it).apply() }
    }
}

class WeatherAlertWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val prefs = AppPreferences(applicationContext)
        if (!prefs.notifications) return Result.success()
        val database = Room.databaseBuilder(applicationContext, WeatherDatabase::class.java, "weather.db").addMigrations(MIGRATION_1_2).build()
        return try {
            val forecast = WeatherRepository().forecast(prefs.location ?: return Result.success())
            if (!prefs.notifications || prefs.location != forecast.location) return Result.success()
            ForecastCache(database).save(forecast) { prefs.location == forecast.location }
            if (prefs.location == forecast.location) AlertNotifications.publish(applicationContext, forecast)
            Result.success()
        } catch(e: CancellationException) { throw e }
        catch(_: Exception) { if (runAttemptCount < 3) Result.retry() else Result.failure() }
        finally { database.close() }
    }
}

