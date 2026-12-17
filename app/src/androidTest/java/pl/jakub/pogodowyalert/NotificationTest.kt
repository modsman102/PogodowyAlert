package pl.jakub.pogodowyalert

import android.app.NotificationManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class NotificationTest {
    @Test fun issuesOneNotificationAndDoesNotDuplicateIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(AlertNotifications.permitted(context))
        val prefs = AppPreferences(context)
        val previousEnabled = prefs.notifications
        val previousStorms = prefs.storms
        val now = Instant.now()
        val start = now.plusSeconds(3600)
        val city = WeatherLocation("Test powiadomienia", 0.0, 0.0)
        val key = "${city.cacheKey()}:${AlertType.THUNDERSTORM}:${start.epochSecond}"
        val manager = context.getSystemService(NotificationManager::class.java)
        try {
            prefs.notifications = true; prefs.storms = true
            val forecast = WeatherForecast(city, CurrentWeather(now, 20.0, 20.0, 10.0, 2),
                listOf(HourForecast(start, 20.0, null, 0.0, 95)), ZoneId.of("UTC"), now)
            AlertNotifications.publish(context, forecast)
            AlertNotifications.publish(context, forecast)
            // Android posts notifications asynchronously.
            val deadline = android.os.SystemClock.elapsedRealtime() + 5000
            while (manager.activeNotifications.none { it.id == key.hashCode() } &&
                android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
            assertEquals(1, manager.activeNotifications.count { it.id == key.hashCode() })
            assertTrue(context.getSharedPreferences("notification-history", 0).contains(key))
        } finally {
            manager.cancel(key.hashCode())
            context.getSharedPreferences("notification-history", 0).edit().remove(key).commit()
            // Wait for persistence before the instrumentation process exits.
            assertTrue(context.getSharedPreferences("settings", 0).edit()
                .putBoolean("notifications", previousEnabled).putBoolean("storms", previousStorms).commit())
        }
    }
}
