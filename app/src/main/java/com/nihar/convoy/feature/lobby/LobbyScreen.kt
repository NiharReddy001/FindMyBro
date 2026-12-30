package com.nihar.convoy.feature.lobby

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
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
import com.nihar.convoy.ui.theme.ConvoyColors
import com.nihar.convoy.ui.theme.ConvoyTypography

/**
 * Pure monochrome OLED Lobby screen (`#000000` canvas, `56dp+` glove targets, zero pastel cards).
 * Requests location + notification permissions progressively only on Create/Join tap.
 */
@Composable
fun LobbyScreen(
    viewModel: LobbyViewModel,
    onExecuteAction: (PendingLobbyAction, hasLocationPermission: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val state by viewModel.uiState.collectAsState()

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

    val shape = RoundedCornerShape(10.dp)
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ConvoyColors.BgPureBlack)
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Header brand bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = "CONVOY",
                    style = TextStyle(
                        fontWeight = FontWeight.Bold,
                        fontSize = 30.sp,
                        lineHeight = 32.sp,
                        letterSpacing = 0.14.em,
                        color = ConvoyColors.TextPrimary,
                    ),
                )
                Text(
                    text = "FINDMYBRO  •  TACTICAL HUD",
                    style = ConvoyTypography.LabelCaption,
                )
            }
            if (state.demoModeEnabled) {
                Row(
                    modifier = Modifier
                        .background(ConvoyColors.SurfaceSolid, RoundedCornerShape(999.dp))
                        .border(1.dp, ConvoyColors.BorderHairline, RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(ConvoyColors.StatusStale),
                    )
                    Text(
                        text = "DEMO",
                        style = ConvoyTypography.LabelCaption.copy(
                            color = ConvoyColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
            }
        }

        // Callsign input
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "CALLSIGN",
                    style = ConvoyTypography.LabelCaption,
                )
                Text(
                    text = "${state.callsign.length}/${ConvoyConstants.CALLSIGN_MAX_LENGTH}",
                    style = ConvoyTypography.LabelCaption.copy(fontFeatureSettings = "tnum"),
                )
            }
            OledTextField(
                value = state.callsign,
                onValueChange = viewModel::onCallsignChanged,
                placeholder = "NIHAR",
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
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    letterSpacing = 0.08.em,
                    color = ConvoyColors.TextPrimary,
                ),
            )
        }

        // Primary Create Room CTA (56dp glove target)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .clip(shape)
                .background(
                    if (state.isSubmitting) ConvoyColors.BorderStrong else ConvoyColors.TextPrimary,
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
                        color = ConvoyColors.BgPureBlack,
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "CONNECTING...",
                        style = ConvoyTypography.LabelStrong.copy(
                            color = ConvoyColors.BgPureBlack,
                            fontSize = 14.sp,
                        ),
                    )
                }
            } else {
                Text(
                    text = "CREATE CONVOY",
                    style = ConvoyTypography.LabelStrong.copy(
                        color = ConvoyColors.BgPureBlack,
                        fontSize = 15.sp,
                    ),
                )
            }
        }

        // Hairline separator
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(1.dp)
                    .background(ConvoyColors.BorderHairline),
            )
            Text(
                text = "OR JOIN WITH CODE",
                style = ConvoyTypography.LabelCaption,
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(1.dp)
                    .background(ConvoyColors.BorderHairline),
            )
        }

        // 6-char Join room code row
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    OledTextField(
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
                        textStyle = ConvoyTypography.CodeInput,
                    )
                }
                val joinReady = state.roomCode.length == ConvoyConstants.ROOM_CODE_LENGTH &&
                    !state.isSubmitting
                Box(
                    modifier = Modifier
                        .widthIn(min = 104.dp)
                        .height(58.dp)
                        .clip(shape)
                        .background(ConvoyColors.SurfaceSolid)
                        .border(
                            width = 1.dp,
                            color = if (joinReady) ConvoyColors.TextPrimary else ConvoyColors.BorderHairline,
                            shape = shape,
                        )
                        .clickable(enabled = !state.isSubmitting) {
                            triggerAction(LobbyAction.JOIN)
                        }
                        .padding(horizontal = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "JOIN",
                        style = ConvoyTypography.LabelStrong.copy(
                            color = if (joinReady) ConvoyColors.TextPrimary else ConvoyColors.TextSecondary,
                            fontSize = 14.sp,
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
                    .background(ConvoyColors.SurfaceSolid, shape)
                    .border(BorderStroke(1.dp, ConvoyColors.BorderHairline), shape)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    color = ConvoyColors.TextPrimary,
                    strokeWidth = 2.dp,
                )
                Text(
                    text = "Waking convoy server... (up to 60s on first ride)",
                    style = TextStyle(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = ConvoyColors.TextPrimary,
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
                    .background(ConvoyColors.SurfaceSolid, shape)
                    .border(BorderStroke(1.dp, ConvoyColors.StatusHazard), shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = generalError,
                    style = TextStyle(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = ConvoyColors.TextPrimary,
                    ),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (state.locationPermissionDenied) {
                        OutlineActionButton(
                            label = "OPEN SETTINGS",
                            borderColor = ConvoyColors.StatusHazard,
                            onClick = { OemBatteryHelper.openAppDetailsSettings(context) },
                        )
                    }
                    OutlineActionButton(
                        label = "DISMISS",
                        borderColor = ConvoyColors.BorderHairline,
                        onClick = { viewModel.clearError() },
                    )
                }
            }
        }

        // Non-blocking OEM battery optimization check card
        AnimatedVisibility(visible = state.showBatteryCard) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ConvoyColors.SurfaceSolid, shape)
                    .border(BorderStroke(1.dp, ConvoyColors.StatusStale), shape)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = ConvoyIcons.BatteryWarn,
                        contentDescription = null,
                        tint = ConvoyColors.StatusStale,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "BACKGROUND GPS CHECK",
                        style = ConvoyTypography.LabelStrong.copy(
                            color = ConvoyColors.StatusStale,
                            fontSize = 12.sp,
                        ),
                    )
                }
                Text(
                    text = remember { OemBatteryHelper.manufacturerHint() },
                    style = TextStyle(
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = ConvoyColors.TextSecondary,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlineActionButton(
                        label = "BATTERY SETTINGS",
                        borderColor = ConvoyColors.StatusStale,
                        onClick = { OemBatteryHelper.openBatteryOptimizationSettings(context) },
                    )
                    OutlineActionButton(
                        label = "LATER",
                        borderColor = ConvoyColors.BorderHairline,
                        onClick = { viewModel.dismissBatteryCard() },
                    )
                }
            }
        }

        // Collapsed-by-default Advanced / Dev section so friends don't alter URL or Demo Mode
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ConvoyColors.SurfaceSolid, shape)
                .border(1.dp, ConvoyColors.BorderHairline, shape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable { advancedExpanded = !advancedExpanded }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Advanced / Dev",
                    style = ConvoyTypography.LabelCaption.copy(
                        color = ConvoyColors.TextSecondary,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.04.em,
                    ),
                )
                Text(
                    text = if (advancedExpanded) "−" else "+",
                    style = TextStyle(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                        color = ConvoyColors.TextSecondary,
                    ),
                )
            }

            AnimatedVisibility(visible = advancedExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(ConvoyColors.BorderHairline),
                    )

                    // Dev Demo Mode segmented switch (FakeConvoyTransport vs OkHttpWebSocketTransport)
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "TRANSPORT MODE",
                            style = ConvoyTypography.LabelCaption,
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .background(ConvoyColors.BgPureBlack, shape)
                                .border(1.dp, ConvoyColors.BorderHairline, shape)
                                .padding(4.dp),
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
                                "Connects via WebSocket to your convoy server."
                            },
                            style = ConvoyTypography.LabelCaption.copy(letterSpacing = 0.02.em),
                        )
                    }

                    // Server URL field
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "SERVER URL",
                            style = ConvoyTypography.LabelCaption,
                        )
                        OledTextField(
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
                                fontWeight = FontWeight.Medium,
                                fontSize = 15.sp,
                                letterSpacing = 0.01.em,
                                color = ConvoyColors.TextPrimary,
                            ),
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun ModeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val segShape = RoundedCornerShape(7.dp)
    Box(
        modifier = modifier
            .fillMaxSize()
            .clip(segShape)
            .background(if (selected) ConvoyColors.TextPrimary else ConvoyColors.SurfaceSolid)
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
            style = ConvoyTypography.LabelStrong.copy(
                color = if (selected) ConvoyColors.BgPureBlack else ConvoyColors.TextSecondary,
                fontSize = 12.sp,
            ),
        )
    }
}

@Composable
private fun OledTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    errorText: String?,
    keyboardOptions: KeyboardOptions,
    textStyle: TextStyle,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    var isFocused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)
    val borderColor = when {
        errorText != null -> ConvoyColors.StatusHazard
        isFocused -> ConvoyColors.TextPrimary
        else -> ConvoyColors.BorderHairline
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(ConvoyColors.TextPrimary),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            modifier = Modifier
                .fillMaxWidth()
                .height(58.dp)
                .onFocusChanged { isFocused = it.isFocused }
                .background(ConvoyColors.SurfaceSolid, shape)
                .border(1.dp, borderColor, shape)
                .padding(horizontal = 16.dp),
            decorationBox = { innerTextField ->
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (value.isEmpty()) {
                        Text(
                            text = placeholder,
                            style = textStyle.copy(color = ConvoyColors.TextMuted),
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
                    fontSize = 12.sp,
                    color = ConvoyColors.StatusHazard,
                    letterSpacing = 0.02.em,
                ),
            )
        }
    }
}

@Composable
private fun OutlineActionButton(
    label: String,
    borderColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(ConvoyColors.BgPureBlack)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = ConvoyTypography.LabelStrong.copy(fontSize = 11.sp),
        )
    }
}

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
