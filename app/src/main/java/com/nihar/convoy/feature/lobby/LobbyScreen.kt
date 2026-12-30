package com.nihar.convoy.feature.lobby

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nihar.convoy.core.model.ConvoyConstants
import com.nihar.convoy.feature.common.ConvoyIcons
import com.nihar.convoy.ui.theme.ConvoyTheme
import com.nihar.convoy.ui.theme.MapThemeMode

/**
 * Daylight-readable Google Maps-style utility Lobby supporting paired Light and Dark modes.
 * Requests location + notification permissions progressively only on Create/Join tap.
 */
@Composable
fun LobbyScreen(
    viewModel: LobbyViewModel,
    onExecuteAction: (PendingLobbyAction, hasLocationPermission: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    themeMode: MapThemeMode = MapThemeMode.AUTO,
    onThemeModeChange: (MapThemeMode) -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val state by viewModel.uiState.collectAsState()
    val colors = ConvoyTheme.colors
    val isDark = ConvoyTheme.isDark

    var pendingAfterPermission by remember { mutableStateOf<PendingLobbyAction?>(null) }
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }

    // Surface Server URL validation errors if the user collapsed Advanced / Dev.
    LaunchedEffect(state.serverUrlError) {
        if (state.serverUrlError != null) {
            advancedExpanded = true
        }
    }

    // Re-check OEM battery exemption whenever returning from system Settings.
    DisposableEffect(lifecycleOwner, context) {
        viewModel.updateBatteryOptimizationStatus(
            OemBatteryHelper.isIgnoringBatteryOptimizations(context),
        )
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.updateBatteryOptimizationStatus(
                    OemBatteryHelper.isIgnoringBatteryOptimizations(context),
                )
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val pending = pendingAfterPermission
        pendingAfterPermission = null
        if (pending == null) return@rememberLauncherForActivityResult

        val hasLocation = results[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            results[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasLocationPermission(context)

        if (hasLocation || pending.demoMode) {
            if (!hasLocation) {
                viewModel.onLocationPermissionDenied(demoMode = true)
            }
            onExecuteAction(pending, hasLocation)
        } else {
            viewModel.onLocationPermissionDenied(demoMode = false)
        }
    }

    fun triggerAction(action: LobbyAction) {
        focusManager.clearFocus()
        val pending = viewModel.prepareAction(action) ?: return
        val hasLocation = hasLocationPermission(context)
        val needsNotification = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED

        if (hasLocation && !needsNotification) {
            onExecuteAction(pending, true)
            return
        }

        val toRequest = buildList {
            if (!hasLocation) {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
            }
            if (needsNotification) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()

        pendingAfterPermission = pending
        permissionLauncher.launch(toRequest)
    }

    val cardShape = RoundedCornerShape(16.dp)
    val fieldShape = RoundedCornerShape(12.dp)
    val buttonShape = RoundedCornerShape(12.dp)
    val cardShadow = if (isDark) 0.dp else 4.dp
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.canvasBg)
            .safeDrawingPadding()
            .imePadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // Header: monochrome directional mark + CONVOY wordmark | 3-segment theme pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ConvoyBrandMark(
                        color = colors.textPrimary,
                        modifier = Modifier.size(24.dp),
                    )
                    Column {
                        Text(
                            text = "CONVOY",
                            maxLines = 1,
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                lineHeight = 22.sp,
                                letterSpacing = 0.08.em,
                                color = colors.textPrimary,
                            ),
                        )
                        if (state.demoModeEnabled) {
                            Text(
                                text = "DEMO MODE",
                                maxLines = 1,
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp,
                                    lineHeight = 12.sp,
                                    letterSpacing = 0.06.em,
                                    color = colors.statusStaleFg,
                                ),
                            )
                        }
                    }
                }

                ThemeModeSegmentedPill(
                    selectedMode = themeMode,
                    onSelectMode = onThemeModeChange,
                )
            }

            // Primary Action Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .shadow(
                        elevation = cardShadow,
                        shape = cardShape,
                        clip = false,
                        ambientColor = Color.Black.copy(alpha = 0.14f),
                        spotColor = Color.Black.copy(alpha = 0.14f),
                    )
                    .background(colors.surfaceCard, cardShape)
                    .border(BorderStroke(1.dp, colors.borderHairline), cardShape)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Callsign Input (56dp min height)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "CALLSIGN",
                            style = sectionLabelStyle(colors.textSecondary),
                        )
                        Text(
                            text = "${state.callsign.length}/${ConvoyConstants.CALLSIGN_MAX_LENGTH}",
                            style = sectionLabelStyle(colors.textSecondary).copy(
                                fontFeatureSettings = "tnum",
                            ),
                        )
                    }
                    LobbyTextField(
                        value = state.callsign,
                        onValueChange = viewModel::onCallsignChanged,
                        placeholder = "e.g. NIHAR",
                        errorText = state.callsignError,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Ascii,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = { focusManager.clearFocus() },
                        ),
                        textStyle = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            letterSpacing = 0.06.em,
                            color = colors.textPrimary,
                        ),
                    )
                }

                // Primary Create Convoy CTA (56dp height, full width)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(buttonShape)
                        .background(
                            if (state.isSubmitting) {
                                colors.accentPrimary.copy(alpha = 0.72f)
                            } else {
                                colors.accentPrimary
                            },
                        )
                        .clickable(enabled = !state.isSubmitting) {
                            triggerAction(LobbyAction.CREATE)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.isSubmitting) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = colors.onAccent,
                                strokeWidth = 2.dp,
                            )
                            Text(
                                text = "CONNECTING...",
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    letterSpacing = 0.06.em,
                                    color = colors.onAccent,
                                ),
                            )
                        }
                    } else {
                        Text(
                            text = "CREATE CONVOY",
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                letterSpacing = 0.06.em,
                                color = colors.onAccent,
                            ),
                        )
                    }
                }

                // Hairline OR Divider
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(1.dp)
                            .background(colors.borderHairline),
                    )
                    Text(
                        text = "OR",
                        style = sectionLabelStyle(colors.textSecondary),
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(1.dp)
                            .background(colors.borderHairline),
                    )
                }

                // Join Convoy Section (6-char tabular code + 56dp Join button)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "ROOM CODE",
                        style = sectionLabelStyle(colors.textSecondary),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            LobbyTextField(
                                value = state.roomCode,
                                onValueChange = viewModel::onRoomCodeChanged,
                                placeholder = "K7M2P9",
                                errorText = state.roomCodeError,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Characters,
                                    autoCorrectEnabled = false,
                                    keyboardType = KeyboardType.Ascii,
                                    imeAction = ImeAction.Go,
                                ),
                                keyboardActions = KeyboardActions(
                                    onGo = { triggerAction(LobbyAction.JOIN) },
                                ),
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    letterSpacing = 0.10.em,
                                    fontFeatureSettings = "tnum",
                                    color = colors.textPrimary,
                                ),
                            )
                        }

                        val joinReady = state.roomCode.length == ConvoyConstants.ROOM_CODE_LENGTH &&
                            !state.isSubmitting
                        Box(
                            modifier = Modifier
                                .widthIn(min = 128.dp)
                                .height(56.dp)
                                .clip(buttonShape)
                                .background(
                                    if (joinReady) colors.textPrimary else colors.canvasBg,
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (joinReady) colors.textPrimary else colors.borderHairline,
                                    shape = buttonShape,
                                )
                                .clickable(enabled = !state.isSubmitting) {
                                    triggerAction(LobbyAction.JOIN)
                                }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "JOIN CONVOY",
                                maxLines = 1,
                                softWrap = false,
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    letterSpacing = 0.06.em,
                                    color = if (joinReady) {
                                        colors.surfaceCard
                                    } else {
                                        colors.textSecondary
                                    },
                                ),
                            )
                        }
                    }
                }

                // Cold-start status message for Render free-tier wake-ups (> 3s in flight)
                AnimatedVisibility(visible = state.isSubmitting && state.isWakingServer) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.canvasBg, fieldShape)
                            .border(BorderStroke(1.dp, colors.borderHairline), fieldShape)
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            color = colors.accentPrimary,
                            strokeWidth = 2.dp,
                        )
                        Text(
                            text = "Waking convoy server... (up to 60s on first ride)",
                            style = TextStyle(
                                fontFamily = FontFamily.SansSerif,
                                fontWeight = FontWeight.Medium,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                color = colors.textPrimary,
                            ),
                        )
                    }
                }

                // Inline error banner
                val generalError = state.generalError
                if (generalError != null) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.statusHazardBg, fieldShape)
                            .border(
                                BorderStroke(1.dp, colors.statusHazardFg.copy(alpha = 0.30f)),
                                fieldShape,
                            )
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = ConvoyIcons.Hazard,
                                contentDescription = null,
                                tint = colors.statusHazardFg,
                                modifier = Modifier
                                    .padding(top = 1.dp)
                                    .size(16.dp),
                            )
                            Text(
                                text = generalError,
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    color = colors.statusHazardFg,
                                ),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (state.locationPermissionDenied) {
                                CompactActionButton(
                                    label = "OPEN SETTINGS",
                                    backgroundColor = colors.surfaceCard,
                                    borderColor = colors.statusHazardFg.copy(alpha = 0.45f),
                                    contentColor = colors.statusHazardFg,
                                    onClick = { OemBatteryHelper.openAppDetailsSettings(context) },
                                )
                            }
                            CompactActionButton(
                                label = "DISMISS",
                                backgroundColor = Color.Transparent,
                                borderColor = colors.statusHazardFg.copy(alpha = 0.30f),
                                contentColor = colors.statusHazardFg,
                                onClick = { viewModel.clearError() },
                            )
                        }
                    }
                }
            }

            // Non-blocking OEM battery optimization check card
            AnimatedVisibility(visible = state.showBatteryCard) {
                val batteryShape = RoundedCornerShape(14.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.statusStaleBg, batteryShape)
                        .border(
                            BorderStroke(1.dp, colors.statusStaleFg.copy(alpha = 0.30f)),
                            batteryShape,
                        )
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = ConvoyIcons.BatteryWarn,
                            contentDescription = null,
                            tint = colors.statusStaleFg,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = "BACKGROUND GPS CHECK",
                            style = sectionLabelStyle(colors.statusStaleFg).copy(
                                fontWeight = FontWeight.Bold,
                            ),
                        )
                    }
                    Text(
                        text = remember { OemBatteryHelper.manufacturerHint() },
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Normal,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            color = colors.textPrimary,
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CompactActionButton(
                            label = "BATTERY SETTINGS",
                            backgroundColor = colors.surfaceCard,
                            borderColor = colors.statusStaleFg.copy(alpha = 0.50f),
                            contentColor = colors.statusStaleFg,
                            onClick = { OemBatteryHelper.openBatteryOptimizationSettings(context) },
                        )
                        CompactActionButton(
                            label = "LATER",
                            backgroundColor = Color.Transparent,
                            borderColor = colors.statusStaleFg.copy(alpha = 0.30f),
                            contentColor = colors.textSecondary,
                            onClick = { viewModel.dismissBatteryCard() },
                        )
                    }
                }
            }

            // Collapsed-by-default Advanced / Dev footer
            val footerShape = RoundedCornerShape(14.dp)
            val chevronRotation by animateFloatAsState(
                targetValue = if (advancedExpanded) 180f else 0f,
                label = "advancedChevron",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceCard, footerShape)
                    .border(BorderStroke(1.dp, colors.borderHairline), footerShape),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(footerShape)
                        .clickable { advancedExpanded = !advancedExpanded }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Advanced / Dev",
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            letterSpacing = 0.02.em,
                            color = colors.textSecondary,
                        ),
                    )
                    ChevronDownMark(
                        color = colors.textSecondary,
                        modifier = Modifier
                            .size(18.dp)
                            .graphicsLayer { rotationZ = chevronRotation },
                    )
                }

                AnimatedVisibility(visible = advancedExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(colors.borderHairline),
                        )

                        // Dev Demo Mode segmented switch (FakeConvoyTransport vs OkHttpWebSocketTransport)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "TRANSPORT MODE",
                                style = sectionLabelStyle(colors.textSecondary),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .background(colors.canvasBg, fieldShape)
                                    .border(1.dp, colors.borderHairline, fieldShape)
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ModeSegment(
                                    label = "LIVE SERVER",
                                    selected = !state.demoModeEnabled,
                                    onClick = { viewModel.onDemoModeChanged(false) },
                                    modifier = Modifier.weight(1f),
                                )
                                ModeSegment(
                                    label = "DEMO MODE",
                                    selected = state.demoModeEnabled,
                                    onClick = { viewModel.onDemoModeChanged(true) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Text(
                                text = if (state.demoModeEnabled) {
                                    "Simulates 3 riders on the Hyderabad loop offline."
                                } else {
                                    "Connects via WebSocket to the convoy server."
                                },
                                style = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontSize = 12.sp,
                                    color = colors.textSecondary,
                                ),
                            )
                        }

                        // Server URL field
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "SERVER URL",
                                style = sectionLabelStyle(colors.textSecondary),
                            )
                            LobbyTextField(
                                value = state.serverUrl,
                                onValueChange = viewModel::onServerUrlChanged,
                                placeholder = LobbyUiState.DEFAULT_SERVER_URL,
                                errorText = state.serverUrlError,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done,
                                ),
                                keyboardActions = KeyboardActions(
                                    onDone = { focusManager.clearFocus() },
                                ),
                                textStyle = TextStyle(
                                    fontFamily = FontFamily.SansSerif,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 14.sp,
                                    letterSpacing = 0.01.em,
                                    color = colors.textPrimary,
                                ),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun ThemeModeSegmentedPill(
    selectedMode: MapThemeMode,
    onSelectMode: (MapThemeMode) -> Unit,
) {
    val colors = ConvoyTheme.colors
    val pillShape = RoundedCornerShape(999.dp)
    val segShape = RoundedCornerShape(999.dp)

    Row(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .height(48.dp)
            .background(colors.surfaceCard, pillShape)
            .border(BorderStroke(1.dp, colors.borderHairline), pillShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MapThemeMode.entries.forEach { mode ->
            val selected = mode == selectedMode
            val label = when (mode) {
                MapThemeMode.AUTO -> "AUTO"
                MapThemeMode.LIGHT -> "LIGHT"
                MapThemeMode.DARK -> "DARK"
            }
            // Full 48dp touch height; visual pill fill is inset 4dp so it sits crisply inside the track.
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .clip(segShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelectMode(mode) }
                    .padding(horizontal = 3.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .clip(segShape)
                        .background(if (selected) colors.accentPrimary else Color.Transparent)
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Clip,
                        style = TextStyle(
                            fontFamily = FontFamily.SansSerif,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            fontSize = 11.sp,
                            letterSpacing = 0.05.em,
                            color = if (selected) colors.onAccent else colors.textSecondary,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = ConvoyTheme.colors
    val segShape = RoundedCornerShape(9.dp)
    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(segShape)
            .background(if (selected) colors.accentPrimary else Color.Transparent)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.06.em,
                color = if (selected) colors.onAccent else colors.textSecondary,
            ),
        )
    }
}

@Composable
private fun LobbyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    errorText: String?,
    keyboardOptions: KeyboardOptions,
    textStyle: TextStyle,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    val colors = ConvoyTheme.colors
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    val borderColor = when {
        errorText != null -> colors.statusHazardFg
        isFocused -> colors.accentPrimary
        else -> colors.borderHairline
    }
    val borderWidth = if (errorText != null || isFocused) 1.5.dp else 1.dp

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(colors.accentPrimary),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .height(56.dp)
                .onFocusChanged { isFocused = it.isFocused }
                .background(colors.canvasBg, shape)
                .border(borderWidth, borderColor, shape)
                .padding(horizontal = 16.dp),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = textStyle.copy(
                                color = colors.textSecondary.copy(alpha = 0.65f),
                            ),
                        )
                    }
                    innerTextField()
                }
            },
        )
        if (errorText != null) {
            Text(
                text = errorText,
                style = TextStyle(
                    fontFamily = FontFamily.SansSerif,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                    color = colors.statusHazardFg,
                    letterSpacing = 0.01.em,
                ),
            )
        }
    }
}

@Composable
private fun CompactActionButton(
    label: String,
    backgroundColor: Color,
    borderColor: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(backgroundColor)
            .border(BorderStroke(1.dp, borderColor), shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            maxLines = 1,
            softWrap = false,
            style = TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                letterSpacing = 0.06.em,
                color = contentColor,
            ),
        )
    }
}

@Composable
private fun ConvoyBrandMark(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.50f, h * 0.12f)
            lineTo(w * 0.86f, h * 0.86f)
            lineTo(w * 0.50f, h * 0.66f)
            lineTo(w * 0.14f, h * 0.86f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
private fun ChevronDownMark(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.22f, h * 0.36f)
            lineTo(w * 0.50f, h * 0.64f)
            lineTo(w * 0.78f, h * 0.36f)
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(
                width = w * 0.11f,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

private fun sectionLabelStyle(color: Color): TextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.SemiBold,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    letterSpacing = 0.06.em,
    color = color,
)

fun hasLocationPermission(context: android.content.Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}
