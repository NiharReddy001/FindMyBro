package com.nihar.convoy.feature.hud

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nihar.convoy.core.model.CameraMode
import com.nihar.convoy.core.model.ConnectionHealth
import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.core.model.GeoMath
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.core.model.SignalType
import com.nihar.convoy.feature.common.ConvoyFormat
import com.nihar.convoy.feature.common.ConvoyIcons
import com.nihar.convoy.ui.theme.ConvoyTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Reusable high-contrast floating pill surface matching `docs/DESIGN.md`:
 * opaque / 95-96% fill, 1dp hairline outline, and daylight-only ambient shadow.
 */
@Composable
fun FloatingPillSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(999.dp),
    backgroundColor: Color = ConvoyTheme.colors.floatingPill,
    borderColor: Color = ConvoyTheme.colors.borderHairline,
    borderWidth: Dp = 1.dp,
    shadowElevation: Dp = ConvoyTheme.colors.pillShadowDp,
    onClick: (() -> Unit)? = null,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .then(
                if (shadowElevation > 0.dp) {
                    Modifier.shadow(elevation = shadowElevation, shape = shape, clip = false)
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(backgroundColor)
            .border(borderWidth, borderColor, shape)
            .then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            ),
        contentAlignment = contentAlignment,
        content = content,
    )
}

/**
 * Zone 1: Top Telemetry Strip sized to fit cleanly on a 360dp-wide phone without clipping.
 */
@Composable
fun TopTelemetryStrip(
    liveCount: Int,
    totalCount: Int,
    spreadMeters: Double,
    roomCode: String,
    isEcoThermal: Boolean,
    isDarkTheme: Boolean,
    isMuted: Boolean,
    connectionHealth: ConnectionHealth,
    isDemoMode: Boolean,
    copiedRecently: Boolean,
    onOpenRiderSheet: () -> Unit,
    onShareRoomCode: () -> Unit,
    onToggleTheme: () -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    val isSyncing = connectionHealth == ConnectionHealth.RECONNECTING ||
        connectionHealth == ConnectionHealth.CONNECTING
    val isDisconnected = connectionHealth == ConnectionHealth.ERROR ||
        connectionHealth == ConnectionHealth.DISCONNECTED

    val dotColor = when {
        isDisconnected -> colors.statusHazardFg
        isSyncing -> colors.statusStaleFg
        else -> colors.statusLive
    }

    val statusText = when {
        isSyncing -> "SYNCING"
        totalCount > 0 -> "$liveCount/$totalCount LIVE"
        else -> "0 LIVE"
    }
    val showSpread = !isSyncing && totalCount > 1

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Left telemetry pill (minHeight 48dp, opens Rider List sheet)
        FloatingPillSurface(
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minHeight = 48.dp),
            onClick = onOpenRiderSheet,
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
                Text(
                    text = statusText,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        letterSpacing = 0.04.em,
                        fontFeatureSettings = "tnum",
                        color = colors.textPrimary,
                    ),
                )
                if (showSpread) {
                    Text(
                        text = "• ${GeoMath.formatDistance(spreadMeters)}",
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 11.sp,
                            fontFeatureSettings = "tnum",
                            color = colors.textSecondary,
                        ),
                    )
                }
            }
        }

        // Right Control Cluster (6dp spacing)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Room Code Share Pill (1-tap Android ACTION_SEND share sheet)
            if (roomCode.isNotEmpty()) {
                FloatingPillSurface(
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    borderColor = if (copiedRecently) colors.accentPrimary else colors.borderHairline,
                    onClick = onShareRoomCode,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = when {
                                copiedRecently -> "COPIED"
                                isDemoMode -> "$roomCode*"
                                else -> roomCode
                            },
                            maxLines = 1,
                            softWrap = false,
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                letterSpacing = 0.06.em,
                                fontFeatureSettings = "tnum",
                                color = if (copiedRecently) colors.accentPrimary else colors.textPrimary,
                            ),
                        )
                        Icon(
                            imageVector = ConvoyIcons.Share,
                            contentDescription = "Share room invite",
                            tint = if (copiedRecently) colors.accentPrimary else colors.textSecondary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }

            // Conditional ECO chip (only shown when thermally throttled)
            if (isEcoThermal) {
                FloatingPillSurface(
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    backgroundColor = colors.statusStaleBg,
                    borderColor = colors.statusStaleFg,
                ) {
                    Text(
                        text = "ECO",
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 9.dp),
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.06.em,
                            color = colors.statusStaleFg,
                        ),
                    )
                }
            }

            // 1-tap Light / Dark Theme Toggle (48dp circle)
            FloatingPillSurface(
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                onClick = onToggleTheme,
            ) {
                Icon(
                    imageVector = if (isDarkTheme) ConvoyIcons.Sun else ConvoyIcons.Moon,
                    contentDescription = if (isDarkTheme) "Switch to light map" else "Switch to dark map",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }

            // 1-tap Audio Mute Toggle (48dp circle)
            FloatingPillSurface(
                modifier = Modifier.size(48.dp),
                shape = CircleShape,
                backgroundColor = if (isMuted) colors.statusStaleBg else colors.floatingPill,
                borderColor = if (isMuted) colors.statusStaleFg else colors.borderHairline,
                onClick = onToggleMute,
            ) {
                Icon(
                    imageVector = if (isMuted) ConvoyIcons.VolumeOff else ConvoyIcons.VolumeOn,
                    contentDescription = if (isMuted) "Unmute audio cues" else "Mute audio cues",
                    tint = if (isMuted) colors.statusStaleFg else colors.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * Zone 2: Transient 6-second signal banner centered below the Top Telemetry Strip.
 */
@Composable
fun TransientSignalBanner(
    banner: SignalBannerState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    AnimatedVisibility(
        visible = banner != null,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
        exit = fadeOut(tween(180)),
        modifier = modifier,
    ) {
        if (banner != null) {
            val isHazard = banner.type == SignalType.HAZARD
            val bannerBg = if (isHazard) colors.statusHazardBg else colors.statusStaleBg
            val bannerFg = if (isHazard) colors.statusHazardFg else colors.statusStaleFg

            val progress = remember(banner.id) { Animatable(1f) }
            LaunchedEffect(banner.id) {
                progress.snapTo(1f)
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(
                        durationMillis = ConvoyConstants.SIGNAL_BANNER_DURATION_MS.toInt(),
                        easing = LinearEasing,
                    ),
                )
            }

            FloatingPillSurface(
                modifier = Modifier.widthIn(min = 196.dp, max = 340.dp),
                shape = RoundedCornerShape(12.dp),
                backgroundColor = bannerBg,
                borderColor = bannerFg,
                borderWidth = 1.5.dp,
                onClick = onClick,
            ) {
                Column {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = signalIcon(banner.type),
                            contentDescription = null,
                            tint = bannerFg,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = ConvoyFormat.formatSignalBannerText(
                                callsign = banner.callsign,
                                signalName = banner.type.name,
                                distanceMeters = banner.distanceMeters,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                letterSpacing = 0.06.em,
                                fontFeatureSettings = "tnum",
                                color = bannerFg,
                            ),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .background(bannerFg.copy(alpha = 0.18f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                                .background(bannerFg),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Zone 3: Off-screen rider edge pointers clamped safely inside the unobstructed map viewport.
 */
@Composable
fun OffScreenPointerOverlay(
    pointers: List<OffScreenPointer>,
    edgeInsetDp: Dp,
    topSafePx: Float,
    bottomSafePx: Float,
    onPointerClick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (pointers.isEmpty()) return
    val colors = ConvoyTheme.colors
    val density = LocalDensity.current
    val edgeInsetPx = with(density) { edgeInsetDp.roundToPx() }

    Layout(
        modifier = modifier.fillMaxSize(),
        content = {
            pointers.forEach { pointer ->
                val borderColor = when (pointer.presence) {
                    PresenceStatus.LIVE -> colors.borderHairline
                    PresenceStatus.STALE -> colors.statusStaleFg
                    PresenceStatus.LOST -> colors.statusHazardFg
                }
                val accentTint = when (pointer.presence) {
                    PresenceStatus.LIVE -> colors.textPrimary
                    PresenceStatus.STALE -> colors.statusStaleFg
                    PresenceStatus.LOST -> colors.statusHazardFg
                }
                val distanceLabel = pointer.distanceMeters?.let { GeoMath.formatDistance(it) }

                FloatingPillSurface(
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    borderColor = borderColor,
                    onClick = { onPointerClick(pointer.riderId) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = ConvoyIcons.PointerArrowUp,
                            contentDescription = null,
                            tint = accentTint,
                            modifier = Modifier
                                .size(13.dp)
                                .rotate(pointer.arrowAngleDeg),
                        )
                        Text(
                            text = pointer.callsign.uppercase(),
                            maxLines = 1,
                            softWrap = false,
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                letterSpacing = 0.06.em,
                                color = accentTint,
                            ),
                        )
                        if (distanceLabel != null) {
                            Text(
                                text = distanceLabel,
                                maxLines = 1,
                                softWrap = false,
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                    fontFeatureSettings = "tnum",
                                    color = colors.textSecondary,
                                ),
                            )
                        }
                    }
                }
            }
        },
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val minY = topSafePx.roundToInt().coerceAtLeast(edgeInsetPx)
            val maxY = bottomSafePx.roundToInt().coerceAtMost(constraints.maxHeight - edgeInsetPx)

            placeables.forEachIndexed { index, placeable ->
                val ptr = pointers[index]
                val maxX = (constraints.maxWidth - edgeInsetPx - placeable.width).coerceAtLeast(edgeInsetPx)
                val maxPlaceY = (maxY - placeable.height).coerceAtLeast(minY)
                val x = (ptr.xPx - placeable.width / 2f).roundToInt().coerceIn(edgeInsetPx, maxX)
                val y = (ptr.yPx - placeable.height / 2f).roundToInt().coerceIn(minY, maxPlaceY)
                placeable.placeRelative(x = x, y = y)
            }
        }
    }
}

/**
 * Zone 4: Bottom-left 44sp tabular speed pill paired with `KM/H` and compact cardinal heading.
 */
@Composable
fun SpeedHeadingPill(
    speedMps: Double?,
    headingLabel: String,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    val speedText = if (speedMps != null) ConvoyFormat.formatSpeedKmh(speedMps) else "--"

    FloatingPillSurface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = speedText,
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 44.sp,
                    lineHeight = 44.sp,
                    letterSpacing = (-0.02).em,
                    fontFeatureSettings = "tnum",
                    color = colors.textPrimary,
                ),
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(34.dp)
                    .background(colors.borderHairline)
                    .align(Alignment.CenterVertically),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(3.dp),
                horizontalAlignment = Alignment.Start,
                modifier = Modifier.padding(bottom = 3.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(colors.canvasBg)
                        .border(1.dp, colors.borderHairline, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = headingLabel,
                        maxLines = 1,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            letterSpacing = 0.06.em,
                            color = colors.textPrimary,
                        ),
                    )
                }
                Text(
                    text = "KM/H",
                    maxLines = 1,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        letterSpacing = 0.04.em,
                        color = colors.textSecondary,
                    ),
                )
            }
        }
    }
}

/**
 * Zone 5: Right thumb-rail camera control.
 * - `FOLLOW` / `ALL`: 56dp circular FloatingPill toggle.
 * - `FREE_PAN`: morphs smoothly into a prominent 56dp-tall `RECENTER` accent pill.
 */
@Composable
fun CameraModeControl(
    cameraMode: CameraMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    AnimatedContent(
        targetState = cameraMode == CameraMode.FREE_PAN,
        transitionSpec = {
            (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.9f))
                .togetherWith(fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.9f))
        },
        label = "cameraModeMorph",
        modifier = modifier,
    ) { isFreePan ->
        if (isFreePan) {
            FloatingPillSurface(
                modifier = Modifier.height(56.dp),
                shape = RoundedCornerShape(999.dp),
                backgroundColor = colors.accentPrimary,
                borderColor = colors.accentPrimary,
                borderWidth = 1.dp,
                shadowElevation = colors.pillShadowDp,
                onClick = onClick,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = ConvoyIcons.Recenter,
                        contentDescription = "Recenter camera",
                        tint = colors.onAccent,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = "RECENTER",
                        maxLines = 1,
                        softWrap = false,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            letterSpacing = 0.06.em,
                            color = colors.onAccent,
                        ),
                    )
                }
            }
        } else {
            val isFollow = cameraMode == CameraMode.FOLLOW
            FloatingPillSurface(
                modifier = Modifier.size(56.dp),
                shape = CircleShape,
                borderColor = if (isFollow) colors.borderHairline else colors.accentPrimary,
                borderWidth = if (isFollow) 1.dp else 1.5.dp,
                onClick = onClick,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = if (isFollow) ConvoyIcons.CameraFollow else ConvoyIcons.CameraBounds,
                        contentDescription = if (isFollow) {
                            "Switch to fit all riders"
                        } else {
                            "Switch to heading-up follow"
                        },
                        tint = if (isFollow) colors.accentPrimary else colors.textPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.height(1.dp))
                    Text(
                        text = if (isFollow) "HDG" else "ALL",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 8.sp,
                            letterSpacing = 0.06.em,
                            color = colors.textSecondary,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Zone 6: Full-width bottom quick-signal dock (`FUEL`, `STOP`, `HAZARD`, `WAIT`).
 * NEVER contains a Leave Ride button.
 */
@Composable
fun QuickSignalDock(
    lastSentSignalType: SignalType?,
    onSendSignal: (SignalType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(colors.dockBg)
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.borderHairline),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignalType.entries.forEachIndexed { index, type ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(64.dp)
                            .background(colors.borderHairline),
                    )
                }
                val isFlashing = lastSentSignalType == type
                val isHazard = type == SignalType.HAZARD
                val activeBg = if (isHazard) colors.statusHazardBg else colors.statusStaleBg
                val activeFg = if (isHazard) colors.statusHazardFg else colors.statusStaleFg

                val iconTint = when {
                    isFlashing -> activeFg
                    isHazard -> colors.statusHazardFg
                    else -> colors.textPrimary
                }
                val labelColor = when {
                    isFlashing -> activeFg
                    isHazard -> colors.statusHazardFg
                    else -> colors.textPrimary
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 64.dp)
                        .background(if (isFlashing) activeBg else colors.dockBg)
                        .then(
                            if (isFlashing) Modifier.border(1.5.dp, activeFg) else Modifier,
                        )
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSendSignal(type)
                        }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = signalIcon(type),
                        contentDescription = type.name,
                        tint = iconTint,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = type.name,
                        maxLines = 1,
                        softWrap = false,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            letterSpacing = 0.06.em,
                            color = labelColor,
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Zone 7: Theme-adaptive Rider List & Controls modal bottom sheet with Hold-1.2s-to-Leave bar.
 */
@Composable
fun RiderListSheet(
    visible: Boolean,
    roomCode: String,
    liveCount: Int,
    totalCount: Int,
    spreadMeters: Double,
    connectionHealth: ConnectionHealth,
    isDemoMode: Boolean,
    riders: List<RiderDisplayItem>,
    onRiderClick: (String) -> Unit,
    onShareRoomCode: () -> Unit,
    onDismiss: () -> Unit,
    onLeaveRideConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    val isDark = ConvoyTheme.isDark

    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (isDark) Color(0xB3000000) else Color(0x66000000))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        AnimatedVisibility(
            visible = visible,
            enter = slideInVertically(tween(240)) { it },
            exit = slideOutVertically(tween(200)) { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val topShape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(topShape)
                    .background(colors.canvasBg)
                    .border(BorderStroke(1.dp, colors.borderHairline), topShape)
                    .navigationBarsPadding()
                    .padding(top = 10.dp, bottom = 16.dp),
            ) {
                // Drag handle
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(40.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(colors.borderHairline),
                )
                Spacer(modifier = Modifier.height(14.dp))

                // Sheet header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "CONVOY  •  $roomCode",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 17.sp,
                                letterSpacing = 0.06.em,
                                fontFeatureSettings = "tnum",
                                color = colors.textPrimary,
                            ),
                        )
                        val modeTag = if (isDemoMode) "OFFLINE DEMO" else connectionHealth.name
                        val spreadPart = if (totalCount > 1) "  •  ${GeoMath.formatDistance(spreadMeters)}" else ""
                        Text(
                            text = "$liveCount/$totalCount LIVE$spreadPart  •  $modeTag",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Medium,
                                fontSize = 11.sp,
                                letterSpacing = 0.04.em,
                                fontFeatureSettings = "tnum",
                                color = colors.textSecondary,
                            ),
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 48dp Share Invite button
                        Box(
                            modifier = Modifier
                                .height(48.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(colors.surfaceCard)
                                .border(1.dp, colors.borderHairline, RoundedCornerShape(999.dp))
                                .clickable(onClick = onShareRoomCode)
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = ConvoyIcons.Share,
                                    contentDescription = "Share invite",
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = "SHARE",
                                    maxLines = 1,
                                    style = TextStyle(
                                        fontFamily = FontFamily.SansSerif,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        letterSpacing = 0.06.em,
                                        color = colors.textPrimary,
                                    ),
                                )
                            }
                        }

                        // 48dp Close button
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceCard)
                                .border(1.dp, colors.borderHairline, CircleShape)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = ConvoyIcons.Close,
                                contentDescription = "Close rider list",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(colors.borderHairline),
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(riders, key = { it.riderId }) { rider ->
                        RiderRosterRow(
                            rider = rider,
                            onClick = { onRiderClick(rider.riderId) },
                        )
                    }
                }

                // Pinned bottom Hold 1.2s to Leave Ride button
                HoldToLeaveBar(
                    onConfirmed = onLeaveRideConfirmed,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun RiderRosterRow(
    rider: RiderDisplayItem,
    onClick: () -> Unit,
) {
    val colors = ConvoyTheme.colors
    val rowShape = RoundedCornerShape(12.dp)

    val chipBg: Color
    val chipFg: Color
    val chipBorder: Color
    when (rider.presence) {
        PresenceStatus.LIVE -> {
            chipBg = colors.canvasBg
            chipFg = colors.statusLive
            chipBorder = colors.statusLive.copy(alpha = 0.35f)
        }
        PresenceStatus.STALE -> {
            chipBg = colors.statusStaleBg
            chipFg = colors.statusStaleFg
            chipBorder = colors.statusStaleFg.copy(alpha = 0.45f)
        }
        PresenceStatus.LOST -> {
            chipBg = colors.statusHazardBg
            chipFg = colors.statusHazardFg
            chipBorder = colors.statusHazardFg.copy(alpha = 0.45f)
        }
    }

    val ageLabel = if (rider.presence == PresenceStatus.LIVE) {
        "LIVE"
    } else {
        val secs = (rider.ageMs / 1_000L).coerceAtLeast(1L)
        if (secs >= 60L) "${secs / 60L}m ago" else "${secs}s ago"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 64.dp)
            .clip(rowShape)
            .background(colors.surfaceCard)
            .border(1.dp, colors.borderHairline, rowShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = rider.callsign.uppercase(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        letterSpacing = 0.06.em,
                        color = if (rider.presence == PresenceStatus.LOST) {
                            colors.textSecondary
                        } else {
                            colors.textPrimary
                        },
                    ),
                )
                if (rider.isSelf) {
                    InlineTag(
                        label = "YOU",
                        borderColor = colors.accentPrimary,
                        textColor = colors.accentPrimary,
                    )
                }
                if (rider.isLeader) {
                    InlineTag(
                        label = "LEADER",
                        borderColor = colors.borderHairline,
                        textColor = colors.textSecondary,
                    )
                }
                if (rider.isEcoThermal) {
                    InlineTag(
                        label = "ECO",
                        borderColor = colors.statusStaleFg,
                        textColor = colors.statusStaleFg,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Colored status chip (LIVE / STALE / LOST)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(chipBg)
                        .border(1.dp, chipBorder, RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(chipFg),
                    )
                    Text(
                        text = rider.presence.name,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 10.sp,
                            letterSpacing = 0.06.em,
                            color = chipFg,
                        ),
                    )
                }

                val metaParts = buildList {
                    add(ageLabel)
                    rider.batteryPercent?.let { add("$it%") }
                }
                Text(
                    text = metaParts.joinToString("  •  "),
                    maxLines = 1,
                    style = TextStyle(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Medium,
                        fontSize = 11.sp,
                        fontFeatureSettings = "tnum",
                        color = colors.textSecondary,
                    ),
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = "${ConvoyFormat.formatSpeedKmh(rider.speedMps)} km/h",
                maxLines = 1,
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    fontFeatureSettings = "tnum",
                    color = colors.textPrimary,
                ),
            )
            Text(
                text = if (rider.isSelf) {
                    GeoMath.cardinalDirection(rider.bearingDeg)
                } else {
                    rider.distanceFromSelfMeters?.let { GeoMath.formatDistance(it) } ?: "--"
                },
                maxLines = 1,
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    fontFeatureSettings = "tnum",
                    color = colors.textSecondary,
                ),
            )
        }
    }
}

@Composable
private fun InlineTag(
    label: String,
    borderColor: Color,
    textColor: Color,
) {
    Box(
        modifier = Modifier
            .border(1.dp, borderColor, RoundedCornerShape(4.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(
            text = label,
            maxLines = 1,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.06.em,
                color = textColor,
            ),
        )
    }
}

@Composable
private fun HoldToLeaveBar(
    onConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var isHolding by remember { mutableStateOf(false) }
    var triggered by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(shape)
            .background(colors.statusHazardBg)
            .border(BorderStroke(1.dp, colors.statusHazardFg), shape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    isHolding = true
                    triggered = false
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)

                    var completed = false
                    val animJob = scope.launch {
                        progress.snapTo(0f)
                        progress.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(
                                durationMillis = ConvoyConstants.LEAVE_HOLD_DURATION_MS.toInt(),
                                easing = LinearEasing,
                            ),
                        )
                        completed = true
                        triggered = true
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        onConfirmed()
                    }
                    waitForUpOrCancellation()
                    isHolding = false
                    if (!completed) {
                        animJob.cancel()
                        scope.launch {
                            progress.animateTo(0f, tween(160))
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .fillMaxHeight()
                .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                .background(colors.statusHazardFg),
        )
        Text(
            text = when {
                triggered -> "LEAVING CONVOY..."
                isHolding -> "KEEP HOLDING TO LEAVE"
                else -> "HOLD 1.2S TO LEAVE RIDE"
            },
            maxLines = 1,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                letterSpacing = 0.06.em,
                fontFeatureSettings = "tnum",
                color = if (progress.value > 0.45f) colors.onAccent else colors.statusHazardFg,
            ),
        )
    }
}

private fun signalIcon(type: SignalType): ImageVector = when (type) {
    SignalType.FUEL -> ConvoyIcons.Fuel
    SignalType.STOP -> ConvoyIcons.Stop
    SignalType.HAZARD -> ConvoyIcons.Hazard
    SignalType.WAIT -> ConvoyIcons.Wait
}
