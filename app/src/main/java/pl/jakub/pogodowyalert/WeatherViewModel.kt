package pl.jakub.pogodowyalert

import android.app.Application
import androidx.lifecycle.AndroidViewModel

class WeatherViewModel(application: Application) : AndroidViewModel(application) {
    private val store = (application as WeatherApplication).store
    val state = store.state
    fun refresh(location: WeatherLocation? = null) = store.refresh(location)
    fun deleteCity(location: WeatherLocation) = store.deleteCity(location)
    suspend fun search(query: String) = store.search(query)
    fun setStorms(value: Boolean) = store.setStorms(value)
    fun setWind(value: Boolean) = store.setWind(value)
    fun setRain(value: Boolean) = store.setRain(value)
    fun setWindThreshold(value: Int) = store.setWindThreshold(value)
    fun setRainProbability(value: Int) = store.setRainProbability(value)
    fun setLeadHours(value: Int) = store.setLeadHours(value)
    fun setDarkMode(value: Boolean) = store.setDarkMode(value)
    fun authenticate(action: AuthAction, email: String, password: String) = store.authenticate(action, email, password)
    fun signOut() = store.signOut()
    fun clearAuthMessage() = store.clearAuthMessage()
    fun setPosition(value: DevicePosition?) = store.setPosition(value)
    fun setNotifications(value: Boolean) = store.setNotifications(value)
}
