package app.plowmap.driver.ui

import androidx.annotation.PluralsRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.DownloadDone
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.plowmap.core.ManeuverIcon
import app.plowmap.driver.R
import app.plowmap.driver.map.OfflineMapState
import app.plowmap.driver.ui.theme.PlowmapColors

/** The next maneuver: arrow, distance, instruction, and a preview of the one after. */
@Composable
fun ManeuverBanner(nav: NavigationUi, routeColor: Color, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = PlowmapColors.Navy.copy(alpha = 0.97f),
        contentColor = Color.White,
        border = BorderStroke(1.dp, PlowmapColors.Outline),
        shadowElevation = 6.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(16.dp),
            ) {
                ManeuverGlyph(
                    icon = nav.maneuverIcon,
                    color = Color.White,
                    contentDescription = null,
                    size = 84.dp,
                )
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    if (nav.distanceLabel.isNotEmpty()) {
                        Text(text = nav.distanceLabel, style = MaterialTheme.typography.displaySmall)
                    }
                    Text(
                        text = nav.instructionText,
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val thenText = nav.thenText
            val thenIcon = nav.thenIcon
            if (thenText != null && thenIcon != null) {
                HorizontalDivider(color = PlowmapColors.Outline)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.then_label),
                        style = MaterialTheme.typography.titleMedium,
                        color = PlowmapColors.TextMuted,
                    )
                    Spacer(Modifier.width(10.dp))
                    ManeuverGlyph(icon = thenIcon, color = PlowmapColors.TextMuted, contentDescription = null, size = 28.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = thenText,
                        style = MaterialTheme.typography.bodyLarge,
                        color = PlowmapColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            nav.currentStreet?.let { street ->
                HorizontalDivider(color = PlowmapColors.Outline)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(12.dp)
                            .clip(CircleShape)
                            .background(routeColor),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = stringResource(R.string.on_street, street),
                        style = MaterialTheme.typography.labelLarge,
                        color = PlowmapColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Blade toggle, progress and the driver's buttons. */
@Composable
fun ControlBar(
    state: RouteUiState,
    wide: Boolean,
    onToggleBlade: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCamera: () -> Unit,
    onToggleVoice: () -> Unit,
    onOfflineMap: () -> Unit,
    onReload: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.97f),
        border = BorderStroke(1.dp, PlowmapColors.Outline),
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        if (wide) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.padding(12.dp),
            ) {
                BladeButton(
                    down = state.bladeDown,
                    overridden = state.bladeOverridden,
                    onToggle = onToggleBlade,
                    modifier = Modifier
                        .width(280.dp)
                        .height(96.dp),
                )
                ProgressSummary(nav = state.nav, modifier = Modifier.weight(0.8f))
                ActionButtons(
                    state = state,
                    showAll = true,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onCamera = onCamera,
                    onToggleVoice = onToggleVoice,
                    onOfflineMap = onOfflineMap,
                    onReload = onReload,
                    onSignOut = onSignOut,
                    modifier = Modifier.weight(2f),
                )
            }
        } else {
            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BladeButton(
                        down = state.bladeDown,
                        overridden = state.bladeOverridden,
                        onToggle = onToggleBlade,
                        modifier = Modifier
                            .weight(1.2f)
                            .height(88.dp),
                    )
                    ProgressSummary(nav = state.nav, modifier = Modifier.weight(1f))
                }
                ActionButtons(
                    state = state,
                    showAll = false,
                    onPrevious = onPrevious,
                    onNext = onNext,
                    onCamera = onCamera,
                    onToggleVoice = onToggleVoice,
                    onOfflineMap = onOfflineMap,
                    onReload = onReload,
                    onSignOut = onSignOut,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** The big BLADE DOWN / BLADE UP switch. */
@Composable
private fun BladeButton(
    down: Boolean,
    overridden: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fill = if (down) PlowmapColors.BladeDown else PlowmapColors.BladeUp
    val content = if (down) PlowmapColors.OnBladeDown else PlowmapColors.OnBladeUp
    val shape = RoundedCornerShape(20.dp)
    Surface(
        shape = shape,
        color = fill,
        contentColor = content,
        modifier = modifier
            .clip(shape)
            .toggleable(value = down, role = Role.Switch, onValueChange = { onToggle() }),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
            ManeuverGlyph(
                icon = if (down) ManeuverIcon.BLADE_DOWN else ManeuverIcon.BLADE_UP,
                color = content,
                contentDescription = null,
                size = 48.dp,
            )
            Spacer(Modifier.width(12.dp))
            Column {
                Text(
                    text = stringResource(if (down) R.string.blade_down else R.string.blade_up),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Black),
                    maxLines = 1,
                )
                Text(
                    text = stringResource(if (overridden) R.string.blade_manual else R.string.blade_auto),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ProgressSummary(nav: NavigationUi?, modifier: Modifier = Modifier) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (nav != null) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = stringResource(R.string.percent_complete, nav.percentComplete),
                    style = MaterialTheme.typography.headlineMedium,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.time_left, nav.remainingTimeLabel),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LinearProgressIndicator(
                progress = { nav.percentComplete / 100f },
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                strokeCap = StrokeCap.Round,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp),
            )
            Text(
                text = stringResource(
                    R.string.progress_detail,
                    nav.remainingDistanceLabel,
                    nav.instructionIndex + 1,
                    nav.instructionCount,
                ),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ActionButtons(
    state: RouteUiState,
    showAll: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCamera: () -> Unit,
    onToggleVoice: () -> Unit,
    onOfflineMap: () -> Unit,
    onReload: () -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val nav = state.nav
    val hasBasemap = state.loaded?.styleUrl != null
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        BarButton(
            icon = Icons.AutoMirrored.Filled.ArrowBack,
            label = stringResource(R.string.action_previous),
            onClick = onPrevious,
            enabled = nav?.canGoBack == true,
            modifier = Modifier.weight(1f),
        )
        BarButton(
            icon = Icons.AutoMirrored.Filled.ArrowForward,
            label = stringResource(R.string.action_next),
            onClick = onNext,
            enabled = nav?.canGoForward == true,
            modifier = Modifier.weight(1f),
        )
        BarButton(
            icon = if (state.followCamera) Icons.Filled.Map else Icons.Filled.MyLocation,
            label = stringResource(if (state.followCamera) R.string.action_overview else R.string.action_recenter),
            onClick = onCamera,
            highlighted = !state.followCamera,
            modifier = Modifier.weight(1f),
        )
        BarButton(
            icon = voiceIcon(state.voiceEnabled),
            label = stringResource(if (state.voiceEnabled) R.string.action_voice_on else R.string.action_voice_off),
            onClick = onToggleVoice,
            modifier = Modifier.weight(1f),
        )
        if (showAll) {
            if (hasBasemap) {
                BarButton(
                    icon = offlineMapIcon(state.offlineMap),
                    label = offlineMapLabel(state.offlineMap),
                    onClick = onOfflineMap,
                    enabled = state.offlineMap.canStart(),
                    modifier = Modifier.weight(1f),
                )
            }
            BarButton(
                icon = Icons.Filled.Refresh,
                label = stringResource(R.string.action_reload),
                onClick = onReload,
                enabled = !state.loading,
                modifier = Modifier.weight(1f),
            )
            BarButton(
                icon = Icons.AutoMirrored.Filled.ExitToApp,
                label = stringResource(R.string.action_sign_out),
                onClick = onSignOut,
                modifier = Modifier.weight(1f),
            )
        } else {
            var menuOpen by remember { mutableStateOf(false) }
            Box(modifier = Modifier.weight(1f)) {
                BarButton(
                    icon = Icons.Filled.MoreVert,
                    label = stringResource(R.string.action_more),
                    onClick = { menuOpen = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (hasBasemap) {
                        DropdownMenuItem(
                            text = { Text(offlineMapLabel(state.offlineMap)) },
                            leadingIcon = { Icon(offlineMapIcon(state.offlineMap), contentDescription = null) },
                            enabled = state.offlineMap.canStart(),
                            onClick = {
                                menuOpen = false
                                onOfflineMap()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_reload)) },
                        leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                        enabled = !state.loading,
                        onClick = {
                            menuOpen = false
                            onReload()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_sign_out)) },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = null) },
                        onClick = {
                            menuOpen = false
                            onSignOut()
                        },
                    )
                }
            }
        }
    }
}

/** A large labelled button for gloved hands. */
@Composable
private fun BarButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    highlighted: Boolean = false,
) {
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (highlighted) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        modifier = modifier
            .heightIn(min = 72.dp)
            .clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier
                .alpha(if (enabled) 1f else 0.38f)
                .padding(horizontal = 6.dp, vertical = 10.dp),
        ) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// The speaker glyphs predate auto-mirrored icons; some icon versions mark them deprecated.
@Suppress("DEPRECATION")
private fun voiceIcon(enabled: Boolean): ImageVector =
    if (enabled) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff

private fun offlineMapIcon(state: OfflineMapState): ImageVector =
    if (state is OfflineMapState.Ready) Icons.Filled.DownloadDone else Icons.Filled.Download

private fun OfflineMapState.canStart(): Boolean =
    this is OfflineMapState.Idle || this is OfflineMapState.Failed

@Composable
private fun offlineMapLabel(state: OfflineMapState): String = when (state) {
    is OfflineMapState.Idle -> stringResource(R.string.offline_map_save)
    is OfflineMapState.Downloading -> stringResource(R.string.offline_map_saving, state.percent)
    is OfflineMapState.Ready -> stringResource(R.string.offline_map_saved)
    is OfflineMapState.Failed -> stringResource(R.string.offline_map_retry)
}

/** A plural string resource formatted with its count. */
@Composable
fun quantityString(@PluralsRes id: Int, count: Int): String =
    LocalContext.current.resources.getQuantityString(id, count, count)

/** `#rrggbb` to a Compose colour, or the primary colour if it cannot be parsed. */
fun parseColor(hex: String): Color = try {
    Color(android.graphics.Color.parseColor(hex))
} catch (e: IllegalArgumentException) {
    PlowmapColors.Ice
}
