package com.nihar.convoy.feature.hud

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.graphics.Color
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
import com.nihar.convoy.ui.theme.ConvoyColors
import com.nihar.convoy.ui.theme.ConvoyTypography
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun TopTelemetryStrip(
    liveCount: Int,
    totalCount: Int,
    spreadMeters: Double,
    roomCode: String,
    isEcoThermal: Boolean,
    isMuted: Boolean,
    connectionHealth: ConnectionHealth,
    isDemoMode: Boolean,
    copiedRecently: Boolean,
    onOpenRiderSheet: () -> Unit,
    onShareRoomCode: () -> Unit,
    onToggleMute: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dotColor = when {
        connectionHealth == ConnectionHealth.ERROR -> ConvoyColors.StatusHazard
        connectionHealth == ConnectionHealth.RECONNECTING ||
            connectionHealth == ConnectionHealth.CONNECTING -> ConvoyColors.StatusStale
        totalCount == 0 -> ConvoyColors.StatusStale
        liveCount == 0 -> ConvoyColors.StatusHazard
        liveCount < totalCount -> ConvoyColors.StatusStale
        else -> ConvoyColors.StatusLive
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // Left telemetry pill: [● 4/4 LIVE • 320m SPREAD]
        Row(
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(ConvoyColors.SurfacePill)
                .border(1.dp, ConvoyColors.BorderHairline, RoundedCornerShape(999.dp))
                .clickable(onClick = onOpenRiderSheet)
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Text(
                text = if (totalCount > 0) "$liveCount/$totalCount LIVE" else "0 LIVE",
                maxLines = 1,
                softWrap = false,
                style = ConvoyTypography.NumericPill,
            )
            Text(
                text = "•",
                color = ConvoyColors.TextMuted,
                fontSize = 12.sp,
            )
            Text(
                text = ConvoyFormat.formatSpreadTag(spreadMeters),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                style = ConvoyTypography.NumericPill.copy(
                    color = ConvoyColors.TextSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }

        // Optional ECO amber chip when thermally throttled
        if (isEcoThermal) {
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(ConvoyColors.SurfacePill)
                    .border(1.dp, ConvoyColors.StatusStale, RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "ECO",
                    maxLines = 1,
                    style = ConvoyTypography.LabelStrong.copy(
                        color = ConvoyColors.StatusStale,
                        fontSize = 11.sp,
                    ),
                )
            }
        }

        // Room code badge (tap copies & shares)
        if (roomCode.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .height(48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(ConvoyColors.SurfacePill)
                    .border(
                        width = 1.dp,
                        color = if (copiedRecently) ConvoyColors.TextPrimary else ConvoyColors.BorderHairline,
                        shape = RoundedCornerShape(999.dp),
                    )
                    .clickable(onClick = onShareRoomCode)
                    .padding(horizontal = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (copiedRecently) "COPIED" else if (isDemoMode) "$roomCode*" else roomCode,
                    maxLines = 1,
                    style = ConvoyTypography.NumericPill.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        letterSpacing = 0.08.em,
                    ),
                )
            }
        }

        // 1-tap Audio Mute toggle (48dp target)
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(ConvoyColors.SurfacePill)
                .border(
                    width = 1.dp,
                    color = if (isMuted) ConvoyColors.BorderStrong else ConvoyColors.BorderHairline,
                    shape = CircleShape,
                )
                .clickable(onClick = onToggleMute),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isMuted) ConvoyIcons.VolumeOff else ConvoyIcons.VolumeOn,
                contentDescription = if (isMuted) "Unmute audio cues" else "Mute audio cues",
                tint = if (isMuted) ConvoyColors.TextSecondary else ConvoyColors.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
fun TransientSignalBanner(
    banner: SignalBannerState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = banner != null,
        enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { -it / 2 },
        exit = fadeOut(tween(180)) + slideOutVertically(tween(180)) { -it / 2 },
        modifier = modifier,
    ) {
        if (banner != null) {
            val accentColor = signalAccentColor(banner.type)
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

            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(ConvoyColors.SurfacePill)
                    .border(BorderStroke(1.5.dp, accentColor), RoundedCornerShape(10.dp))
                    .clickable(onClick = onClick)
                    .widthIn(min = 200.dp, max = 340.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = signalIcon(banner.type),
                        contentDescription = null,
                        tint = accentColor,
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
                        style = ConvoyTypography.NumericPill.copy(
                            color = ConvoyColors.TextPrimary,
                            fontSize = 13.sp,
                            letterSpacing = 0.06.em,
                        ),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(ConvoyColors.BorderHairline),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(progress.value.coerceIn(0f, 1f))
                            .background(accentColor),
                    )
                }
            }
        }
    }
}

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
    val density = LocalDensity.current
    val edgeInsetPx = with(density) { edgeInsetDp.roundToPx() }

    Layout(
        modifier = modifier.fillMaxSize(),
        content = {
            pointers.forEach { pointer ->
                val accent = when (pointer.presence) {
                    PresenceStatus.LIVE -> ConvoyColors.BorderHairline
                    PresenceStatus.STALE -> ConvoyColors.StatusStale
                    PresenceStatus.LOST -> ConvoyColors.StatusHazard
                }
                val textColor = when (pointer.presence) {
                    PresenceStatus.LIVE -> ConvoyColors.TextPrimary
                    PresenceStatus.STALE -> ConvoyColors.StatusStale
                    PresenceStatus.LOST -> ConvoyColors.StatusHazard
                }
                val distanceLabel = pointer.distanceMeters?.let { GeoMath.formatDistance(it) }

                Row(
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(ConvoyColors.SurfacePill)
                        .border(1.dp, accent, RoundedCornerShape(999.dp))
                        .clickable { onPointerClick(pointer.riderId) }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = ConvoyIcons.PointerArrowUp,
                        contentDescription = null,
                        tint = textColor,
                        modifier = Modifier
                            .size(12.dp)
                            .rotate(pointer.arrowAngleDeg),
                    )
                    Text(
                        text = pointer.callsign,
                        maxLines = 1,
                        style = ConvoyTypography.CallsignTag.copy(
                            color = textColor,
                            fontSize = 11.sp,
                        ),
                    )
                    if (distanceLabel != null) {
                        Text(
                            text = distanceLabel,
                            maxLines = 1,
                            style = ConvoyTypography.NumericPill.copy(
                                color = ConvoyColors.TextSecondary,
                                fontSize = 11.sp,
                            ),
                        )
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

@Composable
fun SpeedHeadingPill(
    speedMps: Double?,
    headingLabel: String,
    modifier: Modifier = Modifier,
) {
    val speedText = if (speedMps != null) ConvoyFormat.formatSpeedKmh(speedMps) else "--"
    val shape = RoundedCornerShape(14.dp)

    Row(
        modifier = modifier
            .clip(shape)
            .background(ConvoyColors.SurfacePill)
            .border(1.dp, ConvoyColors.BorderHairline, shape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = speedText,
            style = ConvoyTypography.SpeedHero,
            maxLines = 1,
        )
        Box(
            modifier = Modifier
                .width(1.dp)
                .height(34.dp)
                .background(ConvoyColors.BorderHairline)
                .align(Alignment.CenterVertically),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            modifier = Modifier.padding(bottom = 3.dp),
        ) {
            Text(
                text = headingLabel,
                style = ConvoyTypography.LabelStrong.copy(
                    fontSize = 15.sp,
                    color = ConvoyColors.TextPrimary,
                ),
            )
            Text(
                text = "km/h",
                style = ConvoyTypography.LabelCaption.copy(
                    fontSize = 11.sp,
                    letterSpacing = 0.04.em,
                ),
            )
        }
    }
}

@Composable
fun CameraModeControl(
    cameraMode: CameraMode,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (cameraMode == CameraMode.FREE_PAN) {
        Row(
            modifier = modifier
                .height(56.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(ConvoyColors.TextPrimary)
                .clickable(onClick = onClick)
                .padding(horizontal = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = ConvoyIcons.Recenter,
                contentDescription = "Recenter camera",
                tint = ConvoyColors.BgPureBlack,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = "RECENTER",
                style = ConvoyTypography.LabelStrong.copy(
                    color = ConvoyColors.BgPureBlack,
                    fontSize = 13.sp,
                ),
            )
        }
    } else {
        Column(
            modifier = modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(ConvoyColors.SurfacePill)
                .border(
                    width = 1.dp,
                    color = if (cameraMode == CameraMode.ALL) {
                        ConvoyColors.TextPrimary
                    } else {
                        ConvoyColors.BorderHairline
                    },
                    shape = CircleShape,
                )
                .clickable(onClick = onClick),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                imageVector = if (cameraMode == CameraMode.FOLLOW) {
                    ConvoyIcons.CameraFollow
                } else {
                    ConvoyIcons.CameraBounds
                },
                contentDescription = if (cameraMode == CameraMode.FOLLOW) {
                    "Switch to fit all riders"
                } else {
                    "Switch to heading-up follow"
                },
                tint = ConvoyColors.TextPrimary,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.height(1.dp))
            Text(
                text = if (cameraMode == CameraMode.FOLLOW) "HDG" else "ALL",
                style = TextStyle(
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.08.em,
                    color = ConvoyColors.TextSecondary,
                ),
            )
        }
    }
}

@Composable
fun QuickSignalDock(
    lastSentSignalType: SignalType?,
    onSendSignal: (SignalType) -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(ConvoyColors.BgPureBlack)
            .navigationBarsPadding(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(ConvoyColors.BorderHairline),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SignalType.entries.forEachIndexed { index, type ->
                if (index > 0) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(ConvoyColors.BorderHairline),
                    )
                }
                val isFlashing = lastSentSignalType == type
                val accent = signalAccentColor(type)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .heightIn(min = 56.dp)
                        .background(
                            if (isFlashing) ConvoyColors.SurfacePressed else ConvoyColors.BgPureBlack,
                        )
                        .then(
                            if (isFlashing) Modifier.border(1.dp, accent) else Modifier,
                        )
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSendSignal(type)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        imageVector = signalIcon(type),
                        contentDescription = type.name,
                        tint = if (isFlashing) accent else {
                            if (type == SignalType.HAZARD) ConvoyColors.StatusHazard else ConvoyColors.TextPrimary
                        },
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(modifier = Modifier.height(5.dp))
                    Text(
                        text = type.name,
                        maxLines = 1,
                        style = ConvoyTypography.LabelStrong.copy(
                            fontSize = 11.sp,
                            color = if (isFlashing) accent else ConvoyColors.TextPrimary,
                        ),
                    )
                }
            }
        }
    }
}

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
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xB3000000))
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
            val topShape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(topShape)
                    .background(ConvoyColors.BgPureBlack)
                    .border(BorderStroke(1.dp, ConvoyColors.BorderHairline), topShape)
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
                        .background(ConvoyColors.BorderStrong),
                )
                Spacer(modifier = Modifier.height(12.dp))

                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = "CONVOY  •  $roomCode",
                            style = ConvoyTypography.LabelStrong.copy(
                                fontSize = 16.sp,
                                fontFeatureSettings = "tnum",
                            ),
                        )
                        val modeTag = if (isDemoMode) "OFFLINE DEMO" else connectionHealth.name
                        Text(
                            text = "$liveCount/$totalCount LIVE  •  ${GeoMath.formatDistance(spreadMeters)}  •  $modeTag",
                            style = ConvoyTypography.LabelCaption.copy(
                                fontFeatureSettings = "tnum",
                            ),
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(ConvoyColors.SurfaceSolid)
                                .border(1.dp, ConvoyColors.BorderHairline, CircleShape)
                                .clickable(onClick = onShareRoomCode),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = ConvoyIcons.Share,
                                contentDescription = "Share room code",
                                tint = ConvoyColors.TextPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(ConvoyColors.SurfaceSolid)
                                .border(1.dp, ConvoyColors.BorderHairline, CircleShape)
                                .clickable(onClick = onDismiss),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = ConvoyIcons.Close,
                                contentDescription = "Close rider list",
                                tint = ConvoyColors.TextPrimary,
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
                        .background(ConvoyColors.BorderHairline),
                )

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                ) {
                    items(riders, key = { it.riderId }) { rider ->
                        RiderRosterRow(
                            rider = rider,
                            onClick = { onRiderClick(rider.riderId) },
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(1.dp)
                                .background(ConvoyColors.BorderHairline),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Hold 1.2s to Leave Ride bar (protects against gloved accidental exits)
                HoldToLeaveBar(
                    onConfirmed = onLeaveRideConfirmed,
                    modifier = Modifier.padding(horizontal = 16.dp),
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
    val dotColor = when (rider.presence) {
        PresenceStatus.LIVE -> ConvoyColors.StatusLive
        PresenceStatus.STALE -> ConvoyColors.StatusStale
        PresenceStatus.LOST -> ConvoyColors.StatusHazard
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(dotColor),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = rider.callsign,
                    style = ConvoyTypography.CallsignTag.copy(
                        fontSize = 14.sp,
                        color = if (rider.presence == PresenceStatus.LOST) {
                            ConvoyColors.TextSecondary
                        } else {
                            ConvoyColors.TextPrimary
                        },
                    ),
                )
                if (rider.isSelf) {
                    InlineTag("YOU", ConvoyColors.BorderStrong, ConvoyColors.TextPrimary)
                }
                if (rider.isLeader) {
                    InlineTag("LEAD", ConvoyColors.BorderHairline, ConvoyColors.TextSecondary)
                }
                if (rider.isEcoThermal) {
                    InlineTag("ECO", ConvoyColors.StatusStale, ConvoyColors.StatusStale)
                }
            }
            val metaParts = buildList {
                add(ConvoyFormat.formatPresenceAge(rider.presence, rider.ageMs))
                rider.batteryPercent?.let { add("${it}%") }
            }
            Text(
                text = metaParts.joinToString("  •  "),
                style = ConvoyTypography.LabelCaption.copy(
                    fontFeatureSettings = "tnum",
                    color = when (rider.presence) {
                        PresenceStatus.STALE -> ConvoyColors.StatusStale
                        PresenceStatus.LOST -> ConvoyColors.StatusHazard
                        PresenceStatus.LIVE -> ConvoyColors.TextSecondary
                    },
                ),
            )
        }

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = "${ConvoyFormat.formatSpeedKmh(rider.speedMps)} km/h",
                style = ConvoyTypography.NumericPill.copy(fontSize = 14.sp),
            )
            Text(
                text = if (rider.isSelf) {
                    GeoMath.cardinalDirection(rider.bearingDeg)
                } else {
                    rider.distanceFromSelfMeters?.let { GeoMath.formatDistance(it) } ?: "--"
                },
                style = ConvoyTypography.LabelCaption.copy(fontFeatureSettings = "tnum"),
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
            style = TextStyle(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.08.em,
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
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var isHolding by remember { mutableStateOf(false) }
    var triggered by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(shape)
            .background(ConvoyColors.SurfaceSolid)
            .border(BorderStroke(1.dp, ConvoyColors.StatusHazard), shape)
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
                .background(ConvoyColors.StatusHazard),
        )
        Text(
            text = when {
                triggered -> "LEAVING CONVOY..."
                isHolding -> "KEEP HOLDING TO LEAVE"
                else -> "HOLD 1.2S TO LEAVE RIDE"
            },
            style = ConvoyTypography.LabelStrong.copy(
                color = if (progress.value > 0.45f) ConvoyColors.TextPrimary else ConvoyColors.StatusHazard,
                fontSize = 13.sp,
                fontFeatureSettings = "tnum",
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

private fun signalAccentColor(type: SignalType): Color = when (type) {
    SignalType.HAZARD -> ConvoyColors.StatusHazard
    SignalType.STOP -> ConvoyColors.StatusStale
    SignalType.FUEL -> ConvoyColors.StatusStale
    SignalType.WAIT -> ConvoyColors.TextPrimary
}
