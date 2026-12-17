package pl.jakub.pogodowyalert

import android.Manifest
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.draw.clipToBounds
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.BoundingBox
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.io.File
import kotlinx.coroutines.delay

@Composable
fun LocationScreen(state: AppState, onPosition: (DevicePosition?) -> Unit, onWeather: (WeatherLocation) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var allowed by remember { mutableStateOf(hasLocationPermission(context)) }
    var message by remember { mutableStateOf<String?>(null) }
    var restart by remember { mutableIntStateOf(0) }
    var centerRequest by remember { mutableIntStateOf(0) }
    val latestPosition by rememberUpdatedState(state.devicePosition)
    val tracker = remember(context) { DeviceLocation(context) }
    val latestOnPosition by rememberUpdatedState(onPosition)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = hasLocationPermission(context)
        if (!allowed) { latestOnPosition(null); message = "Nie przyznano lokalizacji. Nadal możesz wybierać miasta ręcznie." }
        restart++
    }
    LaunchedEffect(allowed, restart) {
        if (allowed) {
            delay(25_000)
            if (latestPosition == null || System.currentTimeMillis() - latestPosition!!.measuredAt > 120_000)
                message = "Nie uzyskano świeżej pozycji. Sprawdź lokalizację Androida lub ustaw punkt w emulatorze i ponów odczyt."
        }
    }
    DisposableEffect(lifecycle, allowed, restart) {
        fun start() {
            allowed = hasLocationPermission(context)
            if (allowed) tracker.start({ latestOnPosition(it) }, { message = it })
            else { latestOnPosition(null); message = "Zezwól na lokalizację, aby zobaczyć swoją pozycję." }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> start()
                Lifecycle.Event.ON_PAUSE -> tracker.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start()
        onDispose { lifecycle.removeObserver(observer); tracker.stop() }
    }
    Text("Mapa i lokalizacja", style = MaterialTheme.typography.headlineMedium)
    Text("Niebieska kropka: telefon. Pomarańczowy okrąg: punkt siatki prognozy zwrócony przez Open-Meteo (nie stacja pomiarowa).", style = MaterialTheme.typography.bodySmall)
    if (!allowed) {
        Button(onClick = { launcher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }) { Text("Zezwól na lokalizację") }
        TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }) { Text("Uprawnienia aplikacji") }
    }
    message?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) { Text("Ustawienia lokalizacji Androida") }
    if (allowed) TextButton(onClick = { restart++ }) { Text("Ponów odczyt") }
    if (!state.online) Text("Offline: pozycja GPS nadal działa. Mapa pokaże tylko wcześniej pobrane fragmenty; pozostałe mogą być puste.")
    val position = state.devicePosition.takeIf { allowed }
    val location = state.weather.location
    val forecast = state.weather.forecast
    val grid = forecast?.takeIf { it.location == location && it.gridLatitude.isFinite() && it.gridLongitude.isFinite() }
        ?.let { GeoPoint(it.gridLatitude, it.gridLongitude) }
    val map = remember(context) {
        Configuration.getInstance().userAgentValue = "PogodowyAlert/1.0 (pl.jakub.pogodowyalert; Android student project)"
        Configuration.getInstance().osmdroidBasePath = File(context.filesDir, "maps").apply { mkdirs() }
        Configuration.getInstance().osmdroidTileCache = File(context.cacheDir, "map-tiles").apply { mkdirs() }
        MapView(context).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            setTilesScaledToDpi(true)
            controller.setZoom(13.0)
            controller.setCenter(GeoPoint(location.latitude, location.longitude))
            setOnTouchListener { view, _ -> view.parent?.requestDisallowInterceptTouchEvent(true); false }
        }
    }
    DisposableEffect(map, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) map.onResume()
            if (event == Lifecycle.Event.ON_PAUSE) map.onPause()
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) map.onResume()
        onDispose { lifecycle.removeObserver(observer); map.onPause(); map.onDetach() }
    }
    LaunchedEffect(position?.latitude, position?.longitude, centerRequest) {
        if (position != null) map.controller.animateTo(GeoPoint(position.latitude, position.longitude))
    }
    AndroidView(factory = { map }, modifier = Modifier.fillMaxWidth().height(360.dp).clipToBounds(), update = { view ->
        view.setUseDataConnection(state.online)
        view.overlays.clear()
        fun marker(lat: Double, lon: Double, label: String, color: Int, ring: Boolean = false) {
            view.overlays.add(Marker(view).apply {
                this.position = GeoPoint(lat, lon); title = label
                icon = GradientDrawable().apply {
                    val density = context.resources.displayMetrics.density
                    shape = GradientDrawable.OVAL
                    setColor(if (ring) android.graphics.Color.TRANSPARENT else color)
                    setStroke(((if (ring) 4 else 2) * density).toInt(), if (ring) color else android.graphics.Color.WHITE)
                    val size = ((if (ring) 38 else 22) * density).toInt()
                    setSize(size, size)
                }
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
            })
        }
        grid?.let { marker(it.latitude, it.longitude, "Punkt prognozy Open-Meteo", 0xFFDC7B22.toInt(), ring = true) }
        position?.let { marker(it.latitude, it.longitude, "Lokalizacja telefonu ±${it.accuracy.toInt()} m", 0xFF2479D8.toInt()) }
        view.invalidate()
    })
    TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"))) }) { Text("© OpenStreetMap contributors") }
    if (state.weather.hasSelection) OutlinedButton(onClick = {
        val forecastPoint = grid ?: GeoPoint(location.latitude, location.longitude)
        val devicePoint = position?.let { GeoPoint(it.latitude, it.longitude) }
        if (devicePoint == null || forecastPoint.distanceToAsDouble(devicePoint) < 30) {
            map.controller.setZoom(16.0)
            map.controller.animateTo(forecastPoint)
        } else {
            map.zoomToBoundingBox(BoundingBox.fromGeoPoints(listOf(forecastPoint, devicePoint)), true,
                (48 * context.resources.displayMetrics.density).toInt())
        }
    }) { Text("Pokaż oba punkty") }
    if (state.weather.hasSelection) Text(if (grid != null) String.format(Locale.US, "Punkt API: %.5f, %.5f", grid.latitude, grid.longitude)
        else "Brak punktu prognozy dla wybranego miejsca. Pobierz aktualną prognozę.", style = MaterialTheme.typography.bodySmall)
    if (location.isDevice) Text("Tryb mojej lokalizacji: prognoza odświeża się po przemieszczeniu, bez dodawania kolejnych zapisanych miast.", style = MaterialTheme.typography.bodySmall)
    position?.let { point ->
        val expiresAt = point.measuredAt + 120_000L
        val fresh by produceState(System.currentTimeMillis() < expiresAt, expiresAt) {
            value = System.currentTimeMillis() < expiresAt
            delay((expiresAt - System.currentTimeMillis()).coerceAtLeast(0L))
            value = false
        }
        Text(String.format(Locale.US, "Pozycja: %.5f, %.5f · dokładność ±%.0f m", point.latitude, point.longitude, point.accuracy))
        Text("Odczyt: ${weatherTime(Instant.ofEpochMilli(point.measuredAt), ZoneId.systemDefault(), "HH:mm:ss")}")
        if (!fresh) Text("Ostatnia pozycja ma ponad dwie minuty. Oczekiwanie na nowy odczyt…")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { centerRequest++ }) { Text("Wyśrodkuj") }
            Button(enabled = fresh, onClick = {
                if (System.currentTimeMillis() < expiresAt)
                    onWeather(WeatherLocation("Moja lokalizacja", point.latitude, point.longitude, "Pozycja telefonu"))
            }) { Text("Pogoda tutaj") }
        }
    }
    if (state.weather.hasSelection) Text("Miejsce prognozy: ${location.name} (${String.format(Locale.US, "%.5f, %.5f", location.latitude, location.longitude)})", style = MaterialTheme.typography.bodySmall)
}
