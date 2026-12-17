package pl.jakub.pogodowyalert

import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import kotlin.math.roundToInt
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { WeatherTheme { WeatherApp() } }
    }
}

private val LightColors = lightColorScheme(
    primary = Color(0xFF31669C), onPrimary = Color.White,
    primaryContainer = Color(0xFFDCEAF8), onPrimaryContainer = Color(0xFF183C61),
    background = Color(0xFFF3F6FA), onBackground = Color(0xFF182B42),
    surface = Color.White, onSurface = Color(0xFF182B42),
    surfaceVariant = Color(0xFFEAF0F6), onSurfaceVariant = Color(0xFF5B6B7D),
    secondaryContainer = Color(0xFFDCEAF8), onSecondaryContainer = Color(0xFF183C61)
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFA4C9F0), onPrimary = Color(0xFF12324F),
    primaryContainer = Color(0xFF294969), onPrimaryContainer = Color(0xFFD9EBFF),
    background = Color(0xFF101B29), onBackground = Color(0xFFE8F0FA),
    surface = Color(0xFF1C2B3E), onSurface = Color(0xFFE8F0FA),
    surfaceVariant = Color(0xFF293B50), onSurfaceVariant = Color(0xFFB3C2D4),
    secondaryContainer = Color(0xFF294969), onSecondaryContainer = Color(0xFFD9EBFF)
)

private data class ThemeControl(val dark: Boolean, val onChange: (Boolean) -> Unit)
private val LocalThemeControl = staticCompositionLocalOf { ThemeControl(false) {} }

@Composable
private fun WeatherTheme(content: @Composable () -> Unit) {
    val systemDark = isSystemInDarkTheme()
    val preview = LocalInspectionMode.current
    val context = LocalContext.current
    val model: WeatherViewModel? = if (preview) null else viewModel()
    val appState = model?.state?.collectAsStateWithLifecycle()?.value
    var previewDark by remember { mutableStateOf(systemDark) }
    val dark = if (preview) previewDark else appState?.settings?.darkMode ?: systemDark
    val control = ThemeControl(dark) { enabled ->
        if (preview) previewDark = enabled else model?.setDarkMode(enabled)
    }
    SideEffect {
        if (!preview) (context as? ComponentActivity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    CompositionLocalProvider(LocalThemeControl provides control) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
    }
}

@Composable
private fun WeatherApp(initialScreen: String = "weather", initialOffline: Boolean = false) {
    val preview = LocalInspectionMode.current
    val model: WeatherViewModel? = if (preview) null else viewModel()
    val appState = model?.state?.collectAsStateWithLifecycle()?.value ?: AppState(
        weather = WeatherUiState(forecast = previewForecast(), fromCache = initialOffline,
            error = if (initialOffline) WeatherFailure(FailureKind.OFFLINE, "Brak połączenia z internetem.") else null))
    val context = LocalContext.current
    val notificationPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted -> model?.setNotifications(granted) }
    val state = appState.weather
    val storms = appState.settings.storms
    val wind = appState.settings.wind
    val leadHours = appState.settings.leadHours
    var screen by rememberSaveable { mutableStateOf(initialScreen) }
    if (!preview) ForegroundLocation(screen != "map" && state.location.isDevice) { model?.setPosition(it) }
    var showSearch by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<WeatherLocation?>(null) }
    pendingDelete?.let { city ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Usunąć z zapisanych?") },
            text = { Text("Usuniesz „${city.label}” i zapisaną prognozę godzinową." +
                if (state.hasSelection && state.location.cacheKey() == city.cacheKey())
                    " Aby znów otrzymywać alerty, wybierz lokalizację." else "") },
            confirmButton = { TextButton(onClick = {
                pendingDelete = null
                model?.deleteCity(city)
            }) { Text("Usuń", color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Anuluj") } }
        )
    }
    var selectedAlert by remember { mutableStateOf<WeatherAlert?>(null) }
    val forecast = state.forecast
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val now by produceState(if (preview) forecast!!.current.time else Instant.now(), lifecycle, preview) {
        if (!preview) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = Instant.now()
                kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L)
            }
        }
    }
    val alerts = remember(forecast, now, appState.settings.alerts) {
        forecast?.let { AlertRules.create(it.hourly, now, appState.settings.alerts) }.orEmpty()
    }

    val refresh = { model?.refresh(); Unit }
    BackHandler(enabled = screen != "weather") { screen = if (screen == "details") "alerts" else "weather" }
    if (showSearch) CitySearchDialog(model, onDismiss = { showSearch = false }) {
        model?.refresh(it); showSearch = false; screen = "weather"
    }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
        NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
            listOf(Triple("weather", "Pogoda", Icons.Rounded.Cloud),
                Triple("alerts", "Alerty", Icons.Rounded.Notifications),
                Triple("map", "Mapa", Icons.Rounded.Map),
                Triple("settings", "Ustawienia", Icons.Rounded.Settings),
                Triple("account", "Konto", Icons.Rounded.Person)).forEach { (key, label, icon) ->
                NavigationBarItem(selected = screen == key || (key == "alerts" && screen == "details"),
                    onClick = { screen = key }, icon = { Icon(icon, null) }, label = { Text(label) })
            }
        }
    }) { padding ->
        val scrollState = key(screen) { rememberScrollState() }
        Column(Modifier.padding(padding).fillMaxSize().verticalScroll(scrollState).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Thunderstorm, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text("POGODOWY ALERT", fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.7.sp)
            }
            when(screen) {
                "map" -> if (!preview) LocationScreen(appState, { model?.setPosition(it) }, { model?.refresh(it); screen = "weather" }) else Text("Podgląd mapy jest dostępny po uruchomieniu aplikacji.")
                "account" -> AccountScreen(appState.auth, appState.online,
                    onAction = { action, email, password -> model?.authenticate(action, email, password) },
                    onSignOut = { model?.signOut() }, onModeChange = { model?.clearAuthMessage() })
                "settings" -> {
                    PageTitle("Ustawienia")
                    Panel {
                        SectionTitle("Wygląd")
                        val theme = LocalThemeControl.current
                        ToggleRow("Tryb ciemny", "Zapamiętaj wybrany motyw aplikacji", theme.dark, theme.onChange)
                    }
                    Panel {
                        SectionTitle("Rodzaje i progi alertów")
                        ToggleRow("Burze", "Pokaż prognozowane burze", storms) { model?.setStorms(it) }
                        ToggleRow("Wiatr", "Alert o porywach wiatru", wind) { model?.setWind(it) }
                        Text("Porywy od ${appState.settings.windThreshold} km/h")
                        Slider(value = appState.settings.windThreshold.toFloat(), onValueChange = { model?.setWindThreshold(it.roundToInt()) },
                            valueRange = 10f..120f, steps = 21, enabled = wind,
                            modifier = Modifier.semantics { contentDescription = "Próg porywów wiatru" })
                        HorizontalDivider()
                        ToggleRow("Deszcz", "Osobny alert o deszczu lub mżawce", appState.settings.rain) { model?.setRain(it) }
                        Text("Prawdopodobieństwo opadów od ${appState.settings.rainProbability}%")
                        Slider(value = appState.settings.rainProbability.toFloat(), onValueChange = { model?.setRainProbability(it.roundToInt()) },
                            valueRange = 10f..100f, steps = 8, enabled = appState.settings.rain,
                            modifier = Modifier.semantics { contentDescription = "Próg prawdopodobieństwa deszczu" })
                        Caption("Alert deszczu wymaga również kodu pogody wskazującego deszcz. Sam śnieg nie uruchamia tego alertu.")
                        HorizontalDivider()
                        ToggleRow("Powiadomienia", "Sprawdzaj ostrzeżenia również w tle", appState.settings.notifications) { enabled ->
                            if (enabled && android.os.Build.VERSION.SDK_INT >= 33 && !AlertNotifications.permitted(context))
                                notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            else model?.setNotifications(enabled)
                        }
                        Text("Wyprzedzenie powiadomień")
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            (1..3).forEach { h -> FilterChip(selected = leadHours == h, onClick = { model?.setLeadHours(h) }, label = { Text("$h h") }) }
                        }
                        Caption("Android sprawdza pogodę okresowo, zwykle co 15 minut. Oszczędzanie baterii może opóźnić powiadomienie.")
                    }
                    Panel {
                        SectionTitle("Miasto")
                        Text(if (state.hasSelection) state.location.label else "Nie wybrano miasta")
                        OutlinedButton(onClick = { showSearch = true }) { Text("Zmień miasto") }
                        TextButton(onClick = { screen = "map" }) { Text("Użyj lokalizacji telefonu") }
                    }
                    Panel {
                        SectionTitle("Dane pogodowe")
                        Text("Prognoza godzinowa: Open-Meteo. Współrzędne miast: GeoNames przez Open-Meteo.")
                        Caption("Prognozy zapisują się na tym urządzeniu i są dostępne również po ponownym uruchomieniu bez internetu.")
                        Text("Zapisane miasta: ${appState.cachedCities.size}")
                    }
                }
                "details" -> {
                    TextButton(onClick = { screen = "alerts" }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null); Text("Wszystkie alerty") }
                    val alert = if (preview) alerts.firstOrNull() else alerts.find {
                        it.type == selectedAlert?.type && it.start == selectedAlert?.start
                    }
                    if (alert != null && forecast != null) {
                        PageTitle(alert.title)
                        WarningPanel {
                            Icon(weatherIcon(when(alert.type) { AlertType.THUNDERSTORM -> 95; AlertType.WIND -> -1; AlertType.RAIN -> 61 }), null, modifier = Modifier.size(36.dp))
                            Text("${weatherTime(alert.start, forecast.zone, "dd.MM HH:mm")}–${weatherTime(alert.end, forecast.zone, "HH:mm")}", fontSize = 22.sp)
                            Text(forecast.location.name)
                        }
                        Panel { SectionTitle("Prognoza zjawiska"); Text(alert.description)
                            Caption("Alert wyliczony z prognozy Open-Meteo; nie jest oficjalnym ostrzeżeniem IMGW.") }
                        Panel { SectionTitle("Ustawienia alertów"); Text("Wybrane wyprzedzenie: ${leadLabel(leadHours)}")
                            TextButton(onClick = { screen = "settings" }) { Text("Zmień ustawienia") } }
                    } else Panel { Text("Wybrany alert nie jest już dostępny w aktualnej prognozie.") }
                }
                else -> {
                    PageTitle(if (screen == "alerts") "Twoje alerty" else if (state.hasSelection) state.location.name else "Wybierz lokalizację")
                    if (!state.hasSelection) Caption("Wybierz miasto lub użyj mapy, aby zobaczyć prognozę i otrzymywać alerty.")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { showSearch = true }) { Icon(Icons.Rounded.LocationOn, null, Modifier.size(18.dp)); Text("Zmień miasto") }
                        if (state.hasSelection) OutlinedButton(onClick = refresh, enabled = !state.loading) { Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp)); Text("Odśwież") }
                    }
                    if (appState.cachedCities.isNotEmpty()) Panel {
                        SectionTitle("Zapisane miasta")
                        appState.cachedCities.forEach { city ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(modifier = Modifier.weight(1f), onClick = { model?.refresh(city.location) }, enabled = !state.loading) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(city.location.label)
                                        Caption("Zapisano ${weatherTime(Instant.ofEpochMilli(city.fetchedAt), ZoneId.of(city.timezone), "dd.MM HH:mm")}")
                                    }
                                }
                                IconButton(onClick = { pendingDelete = city.location }) {
                                    Icon(Icons.Rounded.DeleteOutline, "Usuń ${city.location.label}", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                    state.storageWarning?.let { warning -> WarningPanel { Text(warning) } }
                    if (state.fromCache && forecast != null && state.error == null) {
                        Caption("Wyświetlasz zapisaną prognozę. Sprawdzamy dostępność aktualnych danych.")
                    }
                    if (state.loading) Panel {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(if (forecast == null) "Pobieramy prognozę…" else "Aktualizujemy prognozę…")
                    }
                    state.error?.let { error -> WarningPanel {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(if (error.kind == FailureKind.OFFLINE) Icons.Rounded.WifiOff else Icons.Rounded.WarningAmber, null)
                            SectionTitle(if (error.kind == FailureKind.OFFLINE) "Brak internetu" else "Nie udało się pobrać pogody")
                        }
                        Text(error.message.orEmpty())
                        if (forecast != null) Text("Pokazujemy ostatnie dane z ${weatherTime(forecast.fetchedAt, forecast.zone, "dd.MM HH:mm")}. Mogą być nieaktualne.")
                        TextButton(onClick = refresh, enabled = !state.loading) { Text("Spróbuj ponownie") }
                    } }
                    if (forecast != null) {
                        if (forecast.location != state.location && state.location.isDevice) {
                            WarningPanel { Text("To prognoza dla poprzedniej pozycji telefonu. Czekamy na dane dla nowego miejsca.") }
                        }
                        val expired = forecast.coverageEnd()?.let { it <= now } != false
                        val fullDay = forecast.coversNextDay(now)
                        if (expired) {
                            WarningPanel { Text("Zapisana prognoza wygasła. Połącz się z internetem, aby ją zaktualizować.") }
                        } else if (!fullDay) {
                            Caption("Dostępna prognoza nie obejmuje pełnych 24 godzin.")
                        }
                        if (screen == "weather") {
                            alerts.firstOrNull()?.let { alert -> AlertCard(alert, forecast.zone) { selectedAlert = alert; screen = "details" } }
                            CurrentWeather(forecast)
                            if (!expired) HourlyWeather(forecast, now)
                        } else {
                            Caption(if (fullDay) "${forecast.location.name} · najbliższe 24 godziny" else forecast.location.name)
                            alerts.forEach { alert -> AlertCard(alert, forecast.zone) { selectedAlert = alert; screen = "details" } }
                        }
                        if (alerts.isEmpty() && fullDay) Panel {
                            Icon(Icons.Rounded.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
                            SectionTitle(if (state.fromCache) "Brak alertów w zapisanej prognozie" else "Brak aktywnych alertów")
                            Caption("Prognoza na najbliższe 24 godziny nie wskazuje zjawisk objętych włączonymi alertami.")
                        }
                        Caption("Pobrano ${weatherTime(forecast.fetchedAt, forecast.zone, "dd.MM HH:mm")} · Open-Meteo\nStrefa czasu: ${forecast.zone.id}")
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountScreen(auth: AuthState, online: Boolean,
    onAction: (AuthAction, String, String) -> Unit, onSignOut: () -> Unit, onModeChange: () -> Unit) {
    var register by rememberSaveable { mutableStateOf(false) }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    LaunchedEffect(auth.account?.uid) { password = "" }
    PageTitle("Konto")
    if (auth.account != null) {
        Panel {
            Icon(Icons.Rounded.AccountCircle, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.primary)
            SectionTitle("Jesteś zalogowany")
            Text(auth.account.email)
            Caption(if (online) "Sesja jest zapamiętywana na tym urządzeniu." else "Offline: korzystasz z zapamiętanej sesji.")
            OutlinedButton(onClick = onSignOut, enabled = !auth.busy) { Text("Wyloguj się") }
        }
    } else if (!auth.configured) {
        Panel {
            SectionTitle("Logowanie jeszcze niedostępne")
            Text("Ta instalacja aplikacji nie została jeszcze połączona z usługą kont. Pogoda i zapisane prognozy są dostępne bez logowania.")
        }
    } else {
        Panel {
            SectionTitle(if (register) "Utwórz konto" else "Zaloguj się")
            if (!online) Text("Logowanie i zakładanie konta wymagają internetu. Zapisane prognozy nadal działają.")
            OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("E-mail") },
                singleLine = true, enabled = !auth.busy, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Hasło") },
                singleLine = true, enabled = !auth.busy, modifier = Modifier.fillMaxWidth(),
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            if (register) Caption("Hasło musi mieć co najmniej 6 znaków.")
            if (auth.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(onClick = { onAction(if (register) AuthAction.REGISTER else AuthAction.SIGN_IN, email, password) },
                enabled = !auth.busy && online, modifier = Modifier.fillMaxWidth()) {
                Text(if (register) "Zarejestruj się" else "Zaloguj się")
            }
            TextButton(onClick = { register = !register; password = ""; onModeChange() }, enabled = !auth.busy) {
                Text(if (register) "Mam już konto" else "Nie mam konta — zarejestruj się")
            }
            TextButton(onClick = { onAction(AuthAction.RESET_PASSWORD, email, "") }, enabled = !auth.busy && online) {
                Text("Nie pamiętam hasła")
            }
        }
    }
    auth.error?.let { message -> WarningPanel { Text(message) } }
    auth.message?.let { message -> Panel { Text(message) } }
    Caption("Prognozy i ustawienia są przechowywane lokalnie na tym urządzeniu. Konto nie jest wymagane do korzystania z pogody.")
}

@Composable
private fun CitySearchDialog(model: WeatherViewModel?, onDismiss: () -> Unit, onSelect: (WeatherLocation) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var results by remember { mutableStateOf(emptyList<WeatherLocation>()) }
    val scope = rememberCoroutineScope()
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Wybierz miasto") },
        text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Nazwa miasta") }, singleLine = true)
            Button(enabled = query.trim().length >= 2 && !busy, onClick = {
                busy = true; message = null; results = emptyList()
                scope.launch {
                    try { results = model?.search(query.trim()).orEmpty(); if (results.isEmpty()) message = if (model?.state?.value?.online == false)
                        "Offline możesz wybrać tylko wcześniej zapisane miasta."
                    else "Nie znaleziono miasta. Podaj inną nazwę." }
                    catch(e: CancellationException) { throw e }
                    catch(e: WeatherFailure) { message = e.message }
                    finally { busy = false }
                }
            }) { Text("Szukaj") }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            results.forEach { city -> TextButton(onClick = { onSelect(city) }) { Text(city.label) } }
        } }, confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij") } })
}

private fun previewForecast(): WeatherForecast {
    val now = Instant.parse("2026-11-18T13:00:00Z")
    return WeatherForecast(WeatherLocation.Warsaw, CurrentWeather(now, 12.0, 10.0, 14.0, 2),
        (0..25).map { HourForecast(now.plusSeconds(it * 3600L), 12.0 - it * 0.2, 30, 20.0, if (it in 2..3) 95 else 2) }, ZoneId.of("Europe/Warsaw"), now)
}

private fun leadLabel(hours: Int) = if (hours == 1) "1 godzinę" else "$hours godziny"

@Composable
private fun PageTitle(text: String) = Text(text, fontSize = 30.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp)

@Composable
private fun SectionTitle(text: String) = Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)

@Composable
private fun Caption(text: String) = Text(text, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, lineHeight = 18.sp)

@Composable
private fun Panel(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = RoundedCornerShape(22.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun WarningPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        shape = RoundedCornerShape(22.dp), modifier = Modifier.fillMaxWidth(),
        color = if (LocalThemeControl.current.dark) Color(0xFF49361F) else Color(0xFFFFECCD),
        contentColor = if (LocalThemeControl.current.dark) Color(0xFFFFDEA2) else Color(0xFF68430E)
    ) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
private fun AlertCard(alert: WeatherAlert, zone: ZoneId, onDetails: () -> Unit) {
    WarningPanel {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.WarningAmber, null, Modifier.size(19.dp))
            Text("PROGNOZOWANE ZJAWISKO", fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Text(alert.title, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
        Text("${weatherTime(alert.start, zone, "dd.MM HH:mm")}–${weatherTime(alert.end, zone)}")
        TextButton(onClick = onDetails, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)) {
            Text("Zobacz szczegóły"); Spacer(Modifier.width(8.dp)); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null, Modifier.size(18.dp))
        }
    }
}

private fun weatherIcon(code: Int): ImageVector = when(code) {
    0 -> Icons.Rounded.WbSunny
    1, 2 -> Icons.Rounded.WbCloudy
    95, 96, 99 -> Icons.Rounded.Thunderstorm
    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> Icons.Rounded.WaterDrop
    71, 73, 75, 77, 85, 86 -> Icons.Rounded.AcUnit
    -1 -> Icons.Rounded.Air
    else -> Icons.Rounded.Cloud
}

@Composable
private fun CurrentWeather(forecast: WeatherForecast) {
    val current = forecast.current
    Panel {
        Caption("${weatherTime(current.time, forecast.zone, "dd.MM HH:mm")} · ${weatherDescription(current.code).uppercase()}")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("${current.temperature.roundToInt()}°", fontSize = 68.sp, fontWeight = FontWeight.Light)
            Icon(weatherIcon(current.code), weatherDescription(current.code), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(64.dp))
        }
        Caption("Odczuwalna temperatura ${current.apparentTemperature.roundToInt()}°C")
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            WeatherMetric(Icons.Rounded.Air, "${current.windSpeed.roundToInt()} km/h")
            val rain = forecast.hourly.firstOrNull { it.time >= current.time }?.precipitationProbability
            WeatherMetric(Icons.Rounded.WaterDrop, "Opady ${rain?.let { "$it%" } ?: "—"}")
        }
    }
}

@Composable
private fun WeatherMetric(icon: ImageVector, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Text(value, fontSize = 12.sp)
    }
}

@Composable
private fun HourlyWeather(forecast: WeatherForecast, now: Instant) {
    val upcoming = forecast.hourly.filter { it.time >= now }.take(4)
    if (upcoming.isEmpty()) return
    SectionTitle("Najbliższe godziny")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        upcoming.forEach { hour ->
            Surface(shape = RoundedCornerShape(18.dp), modifier = Modifier.weight(1f), color = MaterialTheme.colorScheme.surface) {
                Column(Modifier.padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Caption(weatherTime(hour.time, forecast.zone))
                    Icon(weatherIcon(hour.code), weatherDescription(hour.code), tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(24.dp))
                    Text("${hour.temperature.roundToInt()}°", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Caption(hour.precipitationProbability?.let { "$it%" } ?: "—")
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Caption(subtitle)
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.semantics { contentDescription = title })
    }
}

@Preview(name = "Pogoda", showBackground = true, widthDp = 390, heightDp = 920)
@Composable private fun WeatherPreview() { WeatherTheme { WeatherApp() } }

@Preview(name = "Alerty", showBackground = true, widthDp = 390, heightDp = 844)
@Composable private fun AlertsPreview() { WeatherTheme { WeatherApp(initialScreen = "alerts") } }

@Preview(name = "Szczegóły alertu", showBackground = true, widthDp = 390, heightDp = 844)
@Composable private fun DetailsPreview() { WeatherTheme { WeatherApp(initialScreen = "details") } }

@Preview(name = "Ustawienia", showBackground = true, widthDp = 390, heightDp = 960)
@Composable private fun SettingsPreview() { WeatherTheme { WeatherApp(initialScreen = "settings") } }

@Preview(name = "Brak internetu", showBackground = true, widthDp = 390, heightDp = 1120)
@Composable private fun OfflinePreview() { WeatherTheme { WeatherApp(initialOffline = true) } }

@Preview(name = "Tryb ciemny", uiMode = Configuration.UI_MODE_NIGHT_YES, showBackground = true, widthDp = 390, heightDp = 920)
@Composable private fun DarkPreview() { WeatherTheme { WeatherApp() } }




