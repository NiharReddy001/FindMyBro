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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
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
import com.google.android.gms.maps.model.MapStyleOptions
import com.google.maps.android.compose.CameraMoveStartedReason
import com.google.maps.android.compose.ComposeMapColorScheme
import com.google.maps.android.compose.GoogleMap
import com.google.maps.android.compose.MapProperties
import com.google.maps.android.compose.MapUiSettings
import com.google.maps.android.compose.Marker
import com.google.maps.android.compose.rememberCameraPositionState
import com.google.maps.android.compose.rememberUpdatedMarkerState
import com.nihar.convoy.R
import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.ui.theme.ConvoyColors
import com.nihar.convoy.ui.theme.LocalIsDarkTheme
import com.nihar.convoy.ui.theme.MapThemeMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Full-bleed Monochrome OLED Convoy HUD (`docs/DESIGN.md`):
 * - Dark no-POI Google Map (`R.raw.map_style_dark`)
 * - 1000ms interpolated directional rider chevrons (`LIVE`/`STALE`/`LOST`)
 * - Edge-clamped off-screen rider pointers with tap-to-focus
 * - 6s transient signal banner
 * - Top telemetry strip, bottom-left 44sp tabular speed pill, right thumb-rail camera button
 * - 4-button glove-friendly bottom quick-signal dock
 * - Pure black Rider List sheet with Hold-1.2s-to-Leave bar
 */
@Suppress("UNUSED_PARAMETER")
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

    var mapSize by remember { mutableStateOf(IntSize.Zero) }
    var isMapLoaded by remember { mutableStateOf(false) }
    var copiedRecently by remember { mutableStateOf(false) }

    val mapProperties = remember(context) {
        MapProperties(
            mapStyleOptions = MapStyleOptions.loadRawResourceStyle(context, R.raw.map_style_dark),
            isBuildingEnabled = false,
            isIndoorEnabled = false,
            isMyLocationEnabled = false, // Custom monochrome chevron rendered for self
            isTrafficEnabled = false,
        )
    }
    val mapUiSettings = remember {
        MapUiSettings(
            compassEnabled = false,
            indoorLevelPickerEnabled = false,
            mapToolbarEnabled = false,
            myLocationButtonEnabled = false,
            rotationGesturesEnabled = true,
            scrollGesturesEnabled = true,
            tiltGesturesEnabled = false,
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

    // Track 1000ms interpolation tracks per rider ID.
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

    // Detect manual map pan/zoom and switch camera button to high-contrast RECENTER pill.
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
                            update = CameraUpdateFactory.newLatLngZoom(LatLng(p.lat, p.lng), 15f),
                            durationMs = 600,
                        )
                    }
                } else if (cmd.points.size >= 2) {
                    val boundsBuilder = LatLngBounds.builder()
                    cmd.points.forEach { boundsBuilder.include(LatLng(it.lat, it.lng)) }
                    val padPx = with(density) { 88.dp.roundToPx() }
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

    val topChromeHeightDp = 76.dp
    val bottomDockHeightDp = 69.dp
    val edgeInsetPx = with(density) { 24.dp.toPx() }
    val topSafePx = with(density) { (topChromeHeightDp + 36.dp).toPx() }
    val bottomSafePx = (mapSize.height - with(density) { (bottomDockHeightDp + 84.dp).toPx() })
        .coerceAtLeast(topSafePx + 1f)

    // Compute off-screen edge pointers dynamically as camera pans/zooms or riders move.
    val projection = if (isMapLoaded) cameraPositionState.projection else null
    @Suppress("UNUSED_EXPRESSION")
    cameraPositionState.position // subscribe to camera position changes for live edge clamping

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
            .background(ConvoyColors.BgPureBlack),
    ) {
        // 1. Center Full-Bleed Dark Google Map
        GoogleMap(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { mapSize = it },
            cameraPositionState = cameraPositionState,
            properties = mapProperties,
            uiSettings = mapUiSettings,
            mapColorScheme = ComposeMapColorScheme.DARK,
            contentPadding = PaddingValues(top = topChromeHeightDp, bottom = bottomDockHeightDp),
            onMapLoaded = { isMapLoaded = true },
        ) {
            state.riders.forEach { rider ->
                key(rider.riderId) {
                    val track = interpolationTracks[rider.riderId]
                    val pose = track?.let { RiderInterpolator.sample(it, frameClockMs) }
                        ?: InterpolatedPose(rider.lat, rider.lng, rider.bearingDeg)
                    val latLng = LatLng(pose.lat, pose.lng)
                    val zIndex = when {
                        rider.isSelf -> 4f
                        rider.presence == PresenceStatus.LIVE -> 3f
                        rider.presence == PresenceStatus.STALE -> 2f
                        else -> 1f
                    }

                    // Rotated high-contrast directional chevron
                    val chevronState = rememberUpdatedMarkerState(position = latLng)
                    Marker(
                        state = chevronState,
                        contentDescription = rider.callsign,
                        anchor = Offset(0.5f, 0.5f),
                        flat = true,
                        rotation = pose.bearingDeg.toFloat(),
                        icon = remember(rider.isSelf, rider.presence) {
                            markerFactory.chevronFor(rider.isSelf, rider.presence)
                        },
                        zIndex = zIndex,
                        title = rider.callsign,
                        onClick = {
                            viewModel.onFocusRider(rider.riderId)
                            true
                        },
                    )

                    // Upright callsign pill anchored above teammate chevron (never flips upside down)
                    if (!rider.isSelf) {
                        val labelState = rememberUpdatedMarkerState(position = latLng)
                        Marker(
                            state = labelState,
                            contentDescription = "${rider.callsign} label",
                            anchor = Offset(0.5f, 1.0f),
                            flat = false,
                            icon = remember(rider.callsign, rider.presence, rider.isLeader) {
                                markerFactory.labelFor(rider.callsign, rider.presence, rider.isLeader)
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

        // 2. Edge-clamped Off-Screen Rider Pointers (24dp inner frame edge)
        OffScreenPointerOverlay(
            pointers = offScreenPointers,
            edgeInsetDp = 24.dp,
            topSafePx = topSafePx,
            bottomSafePx = bottomSafePx,
            onPointerClick = viewModel::onFocusRider,
        )

        // 3. Top Telemetry Strip (56dp height, safe-area padded)
        TopTelemetryStrip(
            liveCount = state.liveRiderCount,
            totalCount = state.totalRiderCount,
            spreadMeters = state.spreadMeters,
            roomCode = state.roomCode,
            isEcoThermal = state.isEcoThermal,
            isMuted = state.isMuted,
            connectionHealth = state.connectionHealth,
            isDemoMode = state.isDemoMode,
            copiedRecently = copiedRecently,
            onOpenRiderSheet = viewModel::onOpenRiderSheet,
            onShareRoomCode = shareRoom,
            onToggleMute = viewModel::onToggleMute,
            modifier = Modifier.align(Alignment.TopCenter),
        )

        // 4. Transient 6s Signal Banner below top strip
        TransientSignalBanner(
            banner = state.activeBanner,
            onClick = viewModel::onBannerTapped,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 68.dp, start = 16.dp, end = 16.dp),
        )

        // 5. Bottom-Left 44sp Tabular Speed Pill + Cardinal Heading (floating above dock)
        SpeedHeadingPill(
            speedMps = state.selfSpeedMps,
            headingLabel = state.selfHeadingLabel,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 12.dp, bottom = bottomDockHeightDp + 12.dp),
        )

        // 6. Right Thumb Rail: 56dp Camera Mode button (FOLLOW / ALL / RECENTER pill)
        CameraModeControl(
            cameraMode = state.cameraMode,
            onClick = viewModel::onCameraModeButtonTap,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 12.dp, bottom = bottomDockHeightDp + 12.dp),
        )

        // 7. Bottom 4-Button Glove-Friendly Quick-Signal Dock (FUEL, STOP, HAZARD, WAIT)
        QuickSignalDock(
            lastSentSignalType = state.lastSentSignalType,
            onSendSignal = viewModel::onSendSignal,
            modifier = Modifier.align(Alignment.BottomCenter),
        )

        // 8. Pure Black OLED Rider List Sheet with Hold-1.2s-to-Leave Bar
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
