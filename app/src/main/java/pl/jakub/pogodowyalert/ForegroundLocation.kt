package pl.jakub.pogodowyalert

import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

/** Continue following the device on the weather screen after enabling device mode. */
@Composable
fun ForegroundLocation(enabled: Boolean, onPosition: (DevicePosition?) -> Unit) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val callback by rememberUpdatedState(onPosition)
    DisposableEffect(enabled, lifecycle) {
        val source = DeviceLocation(context)
        fun start() { if (enabled && hasLocationPermission(context)) source.start({ callback(it) }, {}) }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) start()
            if (event == Lifecycle.Event.ON_PAUSE) source.stop()
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) start()
        onDispose { lifecycle.removeObserver(observer); source.stop() }
    }
}
