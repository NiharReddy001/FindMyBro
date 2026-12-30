package com.nihar.convoy.feature.hud

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.android.gms.maps.model.CameraPosition
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.ui.theme.ConvoyTheme
import com.nihar.convoy.ui.theme.LocalIsDarkTheme
import com.nihar.convoy.ui.theme.MapThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-bleed Google Maps-style Convoy HUD (`docs/DESIGN.md`):
 * - Native `ComposeMapColorScheme` (LIGHT / DARK / FOLLOW_SYSTEM) with `mapStyleOptions = null`
 * - Theme-adaptive self navigation puck, directional teammate chevrons, and upright callsign badges
 * - Measured `WindowInsets` & `GoogleMap(contentPadding)` keeping map framing clear of HUD chrome
 * - Edge-clamped off-screen rider pointers with tap-to-focus
 * - 6s transient signal banner, tabular 44sp speed pill, right thumb-rail camera / RECENTER pill
 * - 4-button glove-friendly bottom quick-signal dock & Rider List modal sheet with Hold-1.2s-to-Leave
 */
@Composable
fun HudScreen(
    viewModel: HudViewModel,
    modifier: Modifier = Modifier,
    themeMode: MapThemeMode = MapThemeMode.AUTO,
    isDarkTheme: Boolean = LocalIsDarkTheme.current,
    onToggleTheme: () -> Unit = {},
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsState()
    val colors = ConvoyTheme.colors

    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    var isMapLoaded by remember { mutableStateOf(false) }
    var copiedRecently by remember { mutableStateOf(false) }

    // Dynamically measured rendered heights (including statusBarsPadding / navigationBarsPadding).
    var topBarHeightDp by remember { mutableStateOf(104.dp) }
    var bottomDockHeightDp by remember { mutableStateOf(88.dp) }

    val mapColorScheme = when (themeMode) {
        MapThemeMode.LIGHT -> ComposeMapColorScheme.LIGHT
        MapThemeMode.DARK -> ComposeMapColorScheme.DARK
        MapThemeMode.AUTO -> ComposeMapColorScheme.FOLLOW_SYSTEM
    }

    // CRITICAL: Keep mapStyleOptions = null so native ComposeMapColorScheme styles Light/Dark tiles.
    val mapProperties = remember {
        MapProperties(
            mapStyleOptions = null,
            isBuildingEnabled = false,
            isIndoorEnabled = false,
            isMyLocationEnabled = false,
            isTrafficEnabled = false,
        )
    }
    val mapUiSettings = remember {
        MapUiSettings(
            compassEnabled = true,
            indoorLevelPickerEnabled = false,
            mapToolbarEnabled = false,
            myLocationButtonEnabled = false,
            rotationGesturesEnabled = true,
            scrollGesturesEnabled = true,
            tiltGesturesEnabled = true,
            zoomControlsEnabled = false,
            zoomGesturesEnabled = true,
        )
    }

    val markerFactory = remember(context) { RiderMarkerFactory(context) }

    val cameraPositionState = rememberCameraPositionState {
        position = CameraPosition.fromLatLngZoom(
            LatLng(ConvoyConstants.DEFAULT_CENTER_LAT, ConvoyConstants.DEFAULT_CENTER_LNG),
            13.5f,
        )
    }

    // Track 1000ms shortest-arc interpolation tracks per rider ID.
    val interpolationTracks = remember { mutableStateMapOf<String, RiderInterpolator.Track>() }
    var frameClockMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(state.riders) {
        val now = System.currentTimeMillis()
        val activeIds = state.riders.map { it.riderId }.toSet()
        interpolationTracks.keys.retainAll(activeIds)
        for (rider in state.riders) {
            val target = InterpolatedPose(
                lat = rider.lat,
                lng = rider.lng,
                bearingDeg = rider.bearingDeg,
            )
            interpolationTracks[rider.riderId] = RiderInterpolator.updateTrack(
                existing = interpolationTracks[rider.riderId],
                target = target,
                nowMs = now,
                durationMs = RiderInterpolator.DEFAULT_DURATION_MS,
            )
        }
        frameClockMs = now
    }

    // Drive frame clock only while at least one rider is mid-interpolation (zero idle GPU burn).
    val hasActiveAnimation = interpolationTracks.values.any { track ->
        frameClockMs - track.startedAtMs < track.durationMs
    }
    LaunchedEffect(hasActiveAnimation) {
        if (!hasActiveAnimation) return@LaunchedEffect
        while (true) {
            val now = withFrameNanos { System.currentTimeMillis() }
            frameClockMs = now
            val stillAnimating = interpolationTracks.values.any { track ->
                now - track.startedAtMs < track.durationMs
            }
            if (!stillAnimating) break
        }
    }

    // Detect manual map pan/zoom and switch camera button to prominent RECENTER pill.
    LaunchedEffect(cameraPositionState.isMoving, cameraPositionState.cameraMoveStartedReason) {
        if (cameraPositionState.isMoving &&
            cameraPositionState.cameraMoveStartedReason == CameraMoveStartedReason.GESTURE
        ) {
            viewModel.onManualMapPan()
        }
    }

    // Execute one-shot camera commands (FOLLOW, FIT_CONVOY, focus rider/banner).
    LaunchedEffect(state.cameraCommand?.sequence, isMapLoaded) {
        val cmd = state.cameraCommand ?: return@LaunchedEffect
        if (!isMapLoaded) return@LaunchedEffect
        when (cmd) {
            is CameraCommand.FollowTarget -> {
                val target = CameraPosition.Builder()
                    .target(LatLng(cmd.lat, cmd.lng))
                    .zoom(cameraPositionState.position.zoom.coerceIn(13.5f, 16.5f))
                    .bearing(cmd.bearingDeg.toFloat())
                    .tilt(0f)
                    .build()
                runCatching {
                    cameraPositionState.animate(
                        update = CameraUpdateFactory.newCameraPosition(target),
                        durationMs = 850,
                    )
                }
            }
            is CameraCommand.FitBounds -> {
                if (cmd.points.size == 1) {
                    val p = cmd.points.first()
                    runCatching {
                        cameraPositionState.animate(
                            update = CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lng), 16f),
                            durationMs = 600,
                        )
                    }
                } else if (cmd.points.size >= 2) {
                    val boundsBuilder = LatLngBounds.builder()
                    cmd.points.forEach { boundsBuilder.include(LatLng(it.lat, it.lng)) }
                    // Extra margin inside contentPadding viewport keeps outermost chevrons/badges clear.
                    val padPx = with(density) { 48.dp.roundToPx() }
                    runCatching {
                        cameraPositionState.animate(
                            update = CameraUpdateFactory.newLatLngBounds(boundsBuilder.build(), padPx),
                            durationMs = 650,
                        )
                    }
                }
            }
            is CameraCommand.FocusPoint -> {
                val target = CameraPosition.Builder()
                    .target(LatLng(cmd.lat, cmd.lng))
                    .zoom(cmd.zoom)
                    .bearing(0f)
                    .tilt(0f)
                    .build()
                runCatching {
                    cameraPositionState.animate(
                        update = CameraUpdateFactory.newCameraPosition(target),
                        durationMs = 550,
                    )
                }
            }
        }
    }

    // Protect riding gloves from accidental Back exit: toggle Rider List sheet instead.
    BackHandler {
        if (state.isRiderSheetOpen) {
            viewModel.onDismissRiderSheet()
        } else {
            viewModel.onOpenRiderSheet()
        }
    }

    val shareRoom = {
        if (state.roomCode.isNotEmpty()) {
            copyAndShareRoomCode(context, state.roomCode)
            copiedRecently = true
            scope.launch {
                delay(2_000L)
                copiedRecently = false
            }
        }
    }

    // Safe viewport rectangle for off-screen edge pointers (clears top bar, speed pill, right rail, bottom dock).
    val edgeInsetDp = 16.dp
    val edgeInsetPx = with(density) { edgeInsetDp.toPx() }
    val topSafePx = with(density) { (topBarHeightDp + 12.dp).toPx() }
    val bottomSafePx = (mapSize.height - with(density) { (bottomDockHeightDp + 96.dp).toPx() })
        .coerceAtLeast(topSafePx + 1f)

    val projection = if (isMapLoaded) cameraPositionState.projection else null
    @Suppress("UNUSED_EXPRESSION")
    cameraPositionState.position // subscribe to camera moves for live edge clamping

    val offScreenPointers = remember(
        projection,
        cameraPositionState.position,
        state.riders,
        frameClockMs,
        mapSize,
        topSafePx,
        bottomSafePx,
    ) {
        if (projection == null || mapSize.width <= 0 || mapSize.height <= 0) {
            emptyList()
        } else {
            val frameLeft = edgeInsetPx.toDouble()
            val frameRight = (mapSize.width - edgeInsetPx).toDouble()
            val frameTop = topSafePx.toDouble()
            val frameBottom = bottomSafePx.toDouble()
            val visibleBounds = runCatching { projection.visibleRegion.latLngBounds }.getOrNull()

            state.riders
                .filter { !it.isSelf }
                .mapNotNull { rider ->
                    val track = interpolationTracks[rider.riderId]
                    val pose = track?.let { RiderInterpolator.sample(it, frameClockMs) }
                        ?: InterpolatedPose(rider.lat, rider.lng, rider.bearingDeg)
                    val latLng = LatLng(pose.lat, pose.lng)
                    val pt = runCatching { projection.toScreenLocation(latLng) }.getOrNull()
                        ?: return@mapNotNull null

                    val insideBounds = visibleBounds?.contains(latLng) ?: true
                    val insideSafeRect = pt.x.toDouble() in frameLeft..frameRight &&
                        pt.y.toDouble() in frameTop..frameBottom

                    if (insideBounds && insideSafeRect) {
                        null
                    } else {
                        val clamped = OffScreenPointerMath.clampToEdge(
                            screenX = pt.x.toDouble(),
                            screenY = pt.y.toDouble(),
                            frameLeft = frameLeft,
                            frameTop = frameTop,
                            frameRight = frameRight,
                            frameBottom = frameBottom,
                        ) ?: return@mapNotNull null

                        OffScreenPointer(
                            riderId = rider.riderId,
                            callsign = rider.callsign,
                            presence = rider.presence,
                            distanceMeters = rider.distanceFromSelfMeters,
                            xPx = clamped.xPx,
                            yPx = clamped.yPx,
                            arrowAngleDeg = clamped.arrowAngleDeg,
                        )
                    }
                }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvasBg),
    ) {
        // Full-bleed Google Map with native Light/Dark/Auto scheme & dynamic contentPadding
        GoogleMap(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { mapSize = it },
            cameraPositionState = cameraPositionState,
            properties = mapProperties,
            uiSettings = mapUiSettings,
            mapColorScheme = mapColorScheme,
            contentPadding = PaddingValues(top = topBarHeightDp, bottom = bottomDockHeightDp),
            onMapLoaded = { isMapLoaded = true },
        ) {
            state.riders.forEach { rider ->
                key(rider.riderId) {
                    val track = interpolationTracks[rider.riderId]
                    val pose = track?.let { RiderInterpolator.sample(it, frameClockMs) }
                        ?: InterpolatedPose(rider.lat, rider.lng, rider.bearingDeg)
                    val latLng = LatLng(pose.lat, pose.lng)
                    val zIndex = when {
                        rider.isSelf -> 3f
                        rider.presence == PresenceStatus.LIVE -> 2f
                        rider.presence == PresenceStatus.STALE -> 1.5f
                        else -> 1f
                    }

                    // Self navigation puck or rotated high-contrast teammate directional chevron
                    val chevronState = rememberUpdatedMarkerState(position = latLng)
                    Marker(
                        state = chevronState,
                        contentDescription = rider.callsign,
                        anchor = Offset(0.5f, 0.5f),
                        flat = true,
                        rotation = pose.bearingDeg.toFloat(),
                        icon = remember(rider.isSelf, rider.presence, rider.isLeader, isDarkTheme) {
                            markerFactory.chevronFor(
                                isSelf = rider.isSelf,
                                presence = rider.presence,
                                isLeader = rider.isLeader,
                                isDarkTheme = isDarkTheme,
                            )
                        },
                        zIndex = zIndex,
                        onClick = {
                            viewModel.onFocusRider(rider.riderId)
                            true
                        },
                    )

                    // Upright non-rotated callsign badge paired above teammate chevron
                    if (!rider.isSelf) {
                        val labelState = rememberUpdatedMarkerState(position = latLng)
                        Marker(
                            state = labelState,
                            contentDescription = "${rider.callsign} label",
                            anchor = Offset(0.5f, 1.35f),
                            flat = false,
                            icon = remember(rider.callsign, rider.presence, rider.isLeader, isDarkTheme) {
                                markerFactory.labelFor(
                                    callsign = rider.callsign,
                                    presence = rider.presence,
                                    isLeader = rider.isLeader,
                                    isDarkTheme = isDarkTheme,
                                )
                            },
                            zIndex = zIndex + 0.1f,
                            onClick = {
                                viewModel.onFocusRider(rider.riderId)
                                true
                            },
                        )
                    }
                }
            }
        }

        // Zone 3: Off-Screen Edge Pointers clamped inside safe viewport
        OffScreenPointerOverlay(
            pointers = offScreenPointers,
            edgeInsetDp = edgeInsetDp,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx,
            onPointerClick = viewModel::onFocusRider,
        )

        // Zone 1: Top Telemetry Strip (measured for GoogleMap contentPadding.top)
        TopTelemetryStrip(
            liveCount = state.liveRiderCount,
            totalCount = state.totalRiderCount,
            spreadMeters = state.spreadMeters,
            roomCode = state.roomCode,
            isEcoThermal = state.isEcoThermal,
            isDarkTheme = isDarkTheme,
            isMuted = state.isMuted,
            connectionHealth = state.connectionHealth,
            isDemoMode = state.isDemoMode,
            copiedRecently = copiedRecently,
            onOpenRiderSheet = viewModel::onOpenRiderSheet,
            onShareRoomCode = shareRoom,
            onToggleTheme = onToggleTheme,
            onToggleMute = viewModel::onToggleMute,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        topBarHeightDp = with(density) { size.height.toDp() }
                    }
                },
        )

        // Zone 2: Transient 6s Signal Banner centered 8dp below Top Telemetry Strip
        TransientSignalBanner(
            banner = state.activeBanner,
            onClick = viewModel::onBannerTapped,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = topBarHeightDp + 8.dp, start = 16.dp, end = 16.dp),
        )

        // Zone 4: Bottom-Left Speed Pill (12dp above measured Bottom Dock)
        SpeedHeadingPill(
            speedMps = state.selfSpeedMps,
            headingLabel = state.selfHeadingLabel,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 12.dp, bottom = bottomDockHeightDp + 12.dp),
        )

        // Zone 5: Right Thumb Rail Camera Mode / RECENTER pill (12dp above measured Bottom Dock)
        CameraModeControl(
            cameraMode = state.cameraMode,
            onClick = viewModel::onCameraModeButtonTap,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 12.dp, bottom = bottomDockHeightDp + 12.dp),
        )

        // Zone 6: Bottom Quick-Signal Dock (measured for GoogleMap contentPadding.bottom)
        QuickSignalDock(
            lastSentSignalType = state.lastSentSignalType,
            onSendSignal = viewModel::onSendSignal,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        bottomDockHeightDp = with(density) { size.height.toDp() }
                    }
                },
        )

        // Zone 7: Rider List & Controls Modal Bottom Sheet
        RiderListSheet(
            visible = state.isRiderSheetOpen,
            roomCode = state.roomCode,
            liveCount = state.liveRiderCount,
            totalCount = state.totalRiderCount,
            spreadMeters = state.spreadMeters,
            connectionHealth = state.connectionHealth,
            isDemoMode = state.isDemoMode,
            riders = state.riders,
            onRiderClick = viewModel::onFocusRider,
            onShareRoomCode = shareRoom,
            onDismiss = viewModel::onDismissRiderSheet,
            onLeaveRideConfirmed = viewModel::onLeaveRide,
        )
    }
}

private fun copyAndShareRoomCode(context: Context, roomCode: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    clipboard?.setPrimaryClip(ClipData.newPlainText("Convoy Room Code", roomCode))

    val shareIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, "Join my Convoy ride — Room Code: $roomCode")
    }
    runCatching {
        context.startActivity(Intent.createChooser(shareIntent, "Share Convoy invite"))
    }
}
