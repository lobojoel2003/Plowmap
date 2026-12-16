package app.plowmap.driver.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.plowmap.driver.R
import app.plowmap.driver.map.OfflineMapState
import app.plowmap.driver.ui.theme.PlowmapColors

/** Turn-by-turn navigation along the truck's plow route. */
@Composable
fun RouteScreen(
    state: RouteUiState,
    actions: RouteActions,
    modifier: Modifier = Modifier,
) {
    KeepScreenOn()
    LocationPermissionGate(state.locationPermissionDenied, actions)

    var confirmSignOut by rememberSaveable { mutableStateOf(false) }
    var overviewRequest by remember { mutableIntStateOf(0) }
    val loaded = state.loaded

    Box(modifier = modifier.fillMaxSize()) {
        if (loaded == null) {
            RouteLoadingOrError(state, onRetry = actions::loadRoute, onSignOut = { confirmSignOut = true })
        } else {
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                // Landscape tablets: banner on the left, one-row controls when there is room.
                val sideBanner = maxWidth > maxHeight && maxWidth >= 720.dp
                val wideControls = maxWidth >= 960.dp
                val nav = state.nav

                RouteMap(
                    route = loaded.route,
                    routeColor = loaded.color,
                    routeBounds = loaded.bounds,
                    styleUrl = loaded.styleUrl,
                    streetsGeoJson = state.streetsGeoJson,
                    distanceAlongM = nav?.distanceAlongM ?: 0.0,
                    maneuverPoint = nav?.maneuverPoint,
                    truck = state.tracking.lastPosition,
                    followCamera = state.followCamera,
                    overviewRequest = overviewRequest,
                    onUserGesture = actions::onMapGesture,
                    modifier = Modifier.fillMaxSize(),
                )

                Column(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(12.dp)
                        .then(if (sideBanner) Modifier.width(maxWidth * 0.46f) else Modifier.fillMaxWidth()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (nav != null) {
                        ManeuverBanner(nav = nav, routeColor = parseColor(loaded.color))
                    }
                    StatusBanners(state)
                }

                ControlBar(
                    state = state,
                    wide = wideControls,
                    onToggleBlade = actions::toggleBlade,
                    onPrevious = actions::previousInstruction,
                    onNext = actions::nextInstruction,
                    onCamera = {
                        if (state.followCamera) {
                            actions.onMapGesture()
                            overviewRequest++
                        } else {
                            actions.recenter()
                        }
                    },
                    onToggleVoice = actions::toggleVoice,
                    onOfflineMap = actions::downloadOfflineMap,
                    onReload = actions::loadRoute,
                    onSignOut = { confirmSignOut = true },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(12.dp),
                )
            }
        }
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text(stringResource(R.string.sign_out_title, state.truckName)) },
            text = { Text(stringResource(R.string.sign_out_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = false
                    actions.signOut()
                }) {
                    Text(stringResource(R.string.action_sign_out))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

/** Status lines under the banner: off route, saved route, permissions, GPS and uploads. */
@Composable
private fun StatusBanners(state: RouteUiState) {
    val nav = state.nav
    if (nav?.offRoute == true) {
        AlertStrip(text = stringResource(R.string.off_route), color = PlowmapColors.Danger, emphasized = true)
    }
    if (nav?.arrived == true) {
        AlertStrip(text = stringResource(R.string.route_complete), color = PlowmapColors.Ok)
    }
    state.savedRouteNotice?.let { AlertStrip(text = it, color = PlowmapColors.Warning) }
    if (!state.tracking.locationEnabled) {
        AlertStrip(text = stringResource(R.string.gps_off), color = PlowmapColors.Danger)
    }
    if (state.voiceEnabled && !state.voiceAvailable) {
        AlertStrip(text = stringResource(R.string.voice_unavailable), color = PlowmapColors.Warning)
    }
    val offline = state.offlineMap
    if (offline is OfflineMapState.Failed) {
        AlertStrip(text = offline.message, color = PlowmapColors.Warning)
    }
    TrackingStrip(state)
}

@Composable
private fun TrackingStrip(state: RouteUiState) {
    val tracking = state.tracking
    val position = tracking.lastPosition
    val gps = when {
        !tracking.running -> stringResource(R.string.gps_not_recording)
        position == null -> stringResource(R.string.gps_waiting)
        else -> position.accuracyM?.let { stringResource(R.string.gps_accuracy, it.toInt()) }
            ?: stringResource(R.string.gps_ok)
    }
    val upload = when {
        tracking.queued == 0 -> stringResource(R.string.upload_all_sent)
        tracking.uploadFailing -> quantityString(R.plurals.upload_offline, tracking.queued)
        else -> quantityString(R.plurals.upload_queued, tracking.queued)
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
    ) {
        Text(
            text = "$gps  ·  $upload",
            style = MaterialTheme.typography.labelLarge,
            color = if (tracking.uploadFailing || !tracking.running) PlowmapColors.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun AlertStrip(text: String, color: Color, emphasized: Boolean = false) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (emphasized) color else MaterialTheme.colorScheme.surface.copy(alpha = 0.95f),
        border = BorderStroke(2.dp, color),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = if (emphasized) 14.dp else 10.dp),
        ) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = if (emphasized) PlowmapColors.OnDanger else color,
                modifier = Modifier.size(if (emphasized) 28.dp else 22.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = text,
                style = if (emphasized) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                color = if (emphasized) PlowmapColors.OnDanger else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun RouteLoadingOrError(
    state: RouteUiState,
    onRetry: () -> Unit,
    onSignOut: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            val error = state.error
            if (error == null) {
                CircularProgressIndicator(modifier = Modifier.size(56.dp), strokeWidth = 5.dp)
                Text(
                    text = stringResource(R.string.route_loading, state.truckName),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.Warning,
                    contentDescription = null,
                    tint = PlowmapColors.Warning,
                    modifier = Modifier.size(56.dp),
                )
                Text(text = error, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
                Button(
                    onClick = onRetry,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp),
                ) {
                    Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.titleLarge)
                }
            }
            OutlinedButton(
                onClick = onSignOut,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Text(stringResource(R.string.action_sign_out))
            }
            TrackingStrip(state)
        }
    }
}

/** Keeps the display on while this screen is shown. */
@Composable
private fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
}

/**
 * Asks for location (and, on Android 13+, notification) permission, then starts GPS recording.
 * Shows a prompt with a way to the system settings when the driver declined.
 */
@Composable
private fun LocationPermissionGate(denied: Boolean, actions: RouteActions) {
    val context = LocalContext.current
    val permissions = remember { requiredPermissions() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasLocationPermission(context)
        if (granted) actions.startTracking() else actions.onLocationPermissionDenied()
    }

    LaunchedEffect(Unit) {
        if (hasLocationPermission(context) && permissions.all { isGranted(context, it) }) {
            actions.startTracking()
        } else {
            launcher.launch(permissions)
        }
    }

    if (denied) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.location_permission_title)) },
            text = { Text(stringResource(R.string.location_permission_needed)) },
            confirmButton = {
                TextButton(onClick = { launcher.launch(permissions) }) {
                    Text(stringResource(R.string.action_allow))
                }
            },
            dismissButton = {
                TextButton(onClick = { openAppSettings(context) }) {
                    Text(stringResource(R.string.action_open_settings))
                }
            },
        )
    }
}

private fun requiredPermissions(): Array<String> {
    val permissions = mutableListOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        permissions += Manifest.permission.POST_NOTIFICATIONS
    }
    return permissions.toTypedArray()
}

private fun isGranted(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun hasLocationPermission(context: Context): Boolean =
    isGranted(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
        isGranted(context, Manifest.permission.ACCESS_COARSE_LOCATION)

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
}
