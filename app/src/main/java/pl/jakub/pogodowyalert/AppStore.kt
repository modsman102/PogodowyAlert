package pl.jakub.pogodowyalert

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Patterns
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class UserSettings(val storms: Boolean = true, val wind: Boolean = true, val leadHours: Int = 2, val darkMode: Boolean? = null,
    val notifications: Boolean = false, val rain: Boolean = false, val windThreshold: Int = 60, val rainProbability: Int = 70) {
    val alerts get() = AlertSettings(storms, wind, rain, windThreshold, rainProbability)
}
data class CachedCity(val location: WeatherLocation, val fetchedAt: Long, val timezone: String)
data class AppState(val weather: WeatherUiState = WeatherUiState(), val settings: UserSettings = UserSettings(),
    val auth: AuthState = AuthState(), val online: Boolean = false, val cachedCities: List<CachedCity> = emptyList(),
    val devicePosition: DevicePosition? = null)

class WeatherApplication : Application() {
    val store: AppStore by lazy {
        val database = Room.databaseBuilder(this, WeatherDatabase::class.java, "weather.db").addMigrations(MIGRATION_1_2).build()
        AppStore(this, ForecastCache(database), WeatherRepository(), AuthRepository(this))
    }
}

/** One application-scoped source of truth shared by every screen and ViewModel. */
class AppStore(application: Application, private val cache: ForecastCache,
    private val repository: WeatherRepository, private val authentication: AuthRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preferences = AppPreferences(application)
    private val applicationContext = application.applicationContext
    private val appearance = application.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private fun connected() = connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.let {
        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    } == true
    private val mutableState = MutableStateFlow(AppState(
        weather = preferences.location?.let { WeatherUiState(location = it) } ?: WeatherUiState(hasSelection = false),
        settings = UserSettings(preferences.storms, preferences.wind, preferences.leadHours,
            if (appearance.contains("dark_mode")) appearance.getBoolean("dark_mode", false) else null,
            preferences.notifications, preferences.rain, preferences.windThreshold, preferences.rainProbability),
        auth = AuthState(configured = authentication.configured), online = connected()))
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var positionRefresh: Job? = null
    private var lastPositionRefresh = 0L
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) = checkNetwork()
        override fun onLost(network: Network) = checkNetwork()
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = checkNetwork()
    }
    init {
        AlertNotifications.schedule(application, preferences.notifications)
        authentication.observe { account -> mutableState.update { it.copy(auth = it.auth.copy(account = account)) } }
        scope.launch {
            cache.cities.catch { emit(emptyList()) }.collect { cities ->
                mutableState.update { it.copy(cachedCities = cities.map { value -> CachedCity(value.location(), value.fetchedAt, value.timezone) }) }
            }
        }
        connectivity.registerDefaultNetworkCallback(networkCallback)
        refresh()
    }
    private fun checkNetwork() {
        scope.launch {
            val online = connected()
            val previous = mutableState.value.online
            mutableState.update { it.copy(online = online) }
            if (online != previous) refresh()
        }
    }
    private fun setWeather(weather: WeatherUiState) { mutableState.update { it.copy(weather = weather) } }
    fun deleteCity(location: WeatherLocation) {
        val previous = state.value.weather
        val current = preferences.location
        val active = current?.cacheKey() == location.cacheKey()
        if (active) {
            request?.cancel()
            positionRefresh?.cancel()
            preferences.location = null
            setWeather(WeatherUiState(hasSelection = false))
        }
        scope.launch {
            try {
                cache.delete(location)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (active && preferences.location == null) {
                    preferences.location = current
                    setWeather(previous.copy(loading = false))
                }
                setWeather(state.value.weather.copy(storageWarning = "Nie udało się usunąć miasta."))
            }
        }
    }
    fun refresh(selected: WeatherLocation? = null) {
        val location = selected ?: preferences.location ?: return
        request?.cancel()
        preferences.location = location
        val previous = state.value.weather.forecast?.takeIf { it.location.cacheKey() == location.cacheKey() }
        setWeather(WeatherUiState(location, loading = true, forecast = previous))
        request = scope.launch {
            var storageWarning: String? = null
            val stored = try { cache.read(location) } catch(e: CancellationException) { throw e }
            catch(e: Exception) { storageWarning = "Nie udało się odczytać zapisanej prognozy."; null }
            val fallback = stored ?: previous
            val online = connected()
            mutableState.update { it.copy(online = online) }
            if (!online) {
                setWeather(WeatherUiState(location, forecast = fallback, error = offlineFailure(), fromCache = fallback != null, storageWarning = storageWarning))
                return@launch
            }
            setWeather(WeatherUiState(location, loading = true, forecast = fallback, fromCache = fallback != null, storageWarning = storageWarning))
            try {
                val forecast = repository.forecast(location)
                try { cache.save(forecast); storageWarning = null } catch(e: CancellationException) { throw e }
                catch(e: Exception) { storageWarning = "Prognoza jest aktualna, ale nie udało się zapisać jej do pracy offline." }
                setWeather(WeatherUiState(location, forecast = forecast, storageWarning = storageWarning))
                AlertNotifications.publish(applicationContext, forecast)
            } catch(e: CancellationException) { throw e }
            catch(e: WeatherFailure) {
                val isOnline = connected()
                mutableState.update { it.copy(online = isOnline) }
                setWeather(WeatherUiState(location, forecast = fallback, error = if (isOnline) e else offlineFailure(),
                    fromCache = fallback != null, storageWarning = storageWarning))
            }
        }
    }
    suspend fun search(query: String): List<WeatherLocation> {
        if (!connected()) return state.value.cachedCities.map { it.location }.filter {
            it.label.contains(query, ignoreCase = true)
        }
        return repository.search(query)
    }
    fun setStorms(value: Boolean) { preferences.storms = value; mutableState.update { it.copy(settings = it.settings.copy(storms = value)) } }
    fun setPosition(value: DevicePosition?) {
        mutableState.update { it.copy(devicePosition = value) }
        if (value == null || !state.value.weather.location.isDevice) return
        val current = state.value.weather.location
        val distance = FloatArray(1)
        android.location.Location.distanceBetween(current.latitude, current.longitude, value.latitude, value.longitude, distance)
        if (distance[0] < 100 || positionRefresh?.isActive == true) return
        positionRefresh = scope.launch {
            delay(maxOf(1500L, 15_000L - (android.os.SystemClock.elapsedRealtime() - lastPositionRefresh)))
            if (!state.value.weather.location.isDevice) return@launch
            val latest = state.value.devicePosition ?: return@launch
            lastPositionRefresh = android.os.SystemClock.elapsedRealtime()
            refresh(WeatherLocation("Moja lokalizacja", latest.latitude, latest.longitude, "Pozycja telefonu"))
        }
    }
    fun setNotifications(value: Boolean) {
        preferences.notifications = value
        mutableState.update { it.copy(settings = it.settings.copy(notifications = value)) }
        AlertNotifications.schedule(applicationContext, value)
    }
    fun setWind(value: Boolean) { preferences.wind = value; mutableState.update { it.copy(settings = it.settings.copy(wind = value)) } }
    fun setRain(value: Boolean) { preferences.rain = value; mutableState.update { it.copy(settings = it.settings.copy(rain = value)) } }
    fun setWindThreshold(value: Int) { preferences.windThreshold = value; mutableState.update { it.copy(settings = it.settings.copy(windThreshold = preferences.windThreshold)) } }
    fun setRainProbability(value: Int) { preferences.rainProbability = value; mutableState.update { it.copy(settings = it.settings.copy(rainProbability = preferences.rainProbability)) } }
    fun setLeadHours(value: Int) {
        preferences.leadHours = value
        mutableState.update { it.copy(settings = it.settings.copy(leadHours = value.coerceIn(1, 3))) }
    }
    fun setDarkMode(value: Boolean) {
        appearance.edit().putBoolean("dark_mode", value).apply()
        mutableState.update { it.copy(settings = it.settings.copy(darkMode = value)) }
    }
    fun authenticate(action: AuthAction, emailInput: String, password: String) {
        if (state.value.auth.busy) return
        val email = emailInput.trim()
        val error = when {
            !authentication.configured -> "Najpierw połącz aplikację z projektem Firebase."
            !connected() -> "Logowanie i rejestracja wymagają połączenia z internetem."
            !Patterns.EMAIL_ADDRESS.matcher(email).matches() -> "Wpisz prawidłowy adres e-mail."
            action != AuthAction.RESET_PASSWORD && password.isEmpty() -> "Wpisz hasło."
            action == AuthAction.REGISTER && password.length < 6 -> "Hasło musi mieć co najmniej 6 znaków."
            else -> null
        }
        if (error != null) { mutableState.update { it.copy(auth = it.auth.copy(error = error, message = null)) }; return }
        mutableState.update { it.copy(auth = it.auth.copy(busy = true, message = null, error = null)) }
        scope.launch {
            try {
                authentication.perform(action, email, password)
                mutableState.update { it.copy(auth = it.auth.copy(busy = false, message = when(action) {
                    AuthAction.REGISTER -> "Konto zostało utworzone."
                    AuthAction.SIGN_IN -> "Zalogowano."
                    AuthAction.RESET_PASSWORD -> "Jeśli konto istnieje, otrzymasz wiadomość z instrukcją zmiany hasła."
                })) }
            } catch(e: CancellationException) { throw e }
            catch(e: Exception) { mutableState.update { it.copy(auth = it.auth.copy(busy = false, error = authErrorMessage(e))) } }
        }
    }
    fun signOut() {
        if (state.value.auth.busy) return
        authentication.signOut()
        mutableState.update { it.copy(auth = it.auth.copy(account = null, error = null, message = "Wylogowano.")) }
    }
    fun clearAuthMessage() { mutableState.update { it.copy(auth = it.auth.copy(error = null, message = null)) } }
    private fun offlineFailure() = WeatherFailure(FailureKind.OFFLINE, "Brak połączenia z internetem. Możesz korzystać z zapisanych prognoz.")
}

