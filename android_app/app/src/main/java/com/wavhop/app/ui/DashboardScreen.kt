package com.wavhop.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wavhop.app.BuildConfig
import com.wavhop.app.data.AndroidAvailableUpdate
import com.wavhop.app.data.DecryptedPcMediaState
import com.wavhop.app.data.PairedPcProfile
import com.wavhop.app.ui.theme.WavhopAmberMutedBg
import com.wavhop.app.ui.theme.WavhopAmberMutedBorder
import com.wavhop.app.ui.theme.WavhopAmberMutedText
import com.wavhop.app.ui.theme.WavhopBorderHairline
import com.wavhop.app.ui.theme.WavhopCarbonBg
import com.wavhop.app.ui.theme.WavhopDividerHairline
import com.wavhop.app.ui.theme.WavhopLiveGreen
import com.wavhop.app.ui.theme.WavhopPanelSurface
import com.wavhop.app.ui.theme.WavhopTagBg
import com.wavhop.app.ui.theme.WavhopTagBorder
import com.wavhop.app.ui.theme.WavhopTagText
import com.wavhop.app.ui.theme.WavhopTextDim
import com.wavhop.app.ui.theme.WavhopTextPrimary
import com.wavhop.app.ui.theme.WavhopTextSecondary
import com.wavhop.app.ui.theme.WavhopYellowBadgeBg
import com.wavhop.app.ui.theme.WavhopYellowBadgeBorder
import com.wavhop.app.ui.theme.WavhopYellowBright
import com.wavhop.app.ui.theme.WavhopYellowPrimary

@Composable
fun DashboardScreen(
    profiles: List<PairedPcProfile>,
    liveStates: Map<String, DecryptedPcMediaState>,
    activeDeviceId: String?,
    mqttConnected: Boolean,
    relayHealth: RelayHealthStatus,
    currentVersionName: String,
    availableUpdate: AndroidAvailableUpdate?,
    isCheckingUpdate: Boolean,
    updateStatusMessage: String?,
    hasNotificationPermission: Boolean,
    isBatteryUnrestricted: Boolean,
    isBackgroundNoticeHidden: Boolean,
    onOpenRelayStatus: () -> Unit,
    onScanQrClicked: () -> Unit,
    onTogglePcEnabled: (String, Boolean) -> Unit,
    onUnpairPc: (String) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenBackgroundNoticeSettings: () -> Unit,
    onShareWindowsLink: () -> Unit,
    onOpenWindowsDownloadPage: () -> Unit,
    onCheckForUpdates: () -> Unit,
    onDownloadUpdate: (AndroidAvailableUpdate) -> Unit
) {
    var pendingUnpairProfile by remember { mutableStateOf<PairedPcProfile?>(null) }

    pendingUnpairProfile?.let { target ->
        val targetName = liveStates[target.deviceId]?.deviceName?.ifBlank { target.deviceName }
            ?: target.deviceName
        AlertDialog(
            onDismissRequest = { pendingUnpairProfile = null },
            containerColor = WavhopPanelSurface,
            shape = RoundedCornerShape(8.dp),
            title = {
                Text(
                    text = "Unpair $targetName?",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = WavhopTextPrimary
                )
            },
            text = {
                Text(
                    text = "This removes $targetName and its local encryption key from this device. You will need to scan the QR code on Windows again to reconnect.",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                    color = WavhopTextSecondary
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingUnpairProfile = null
                        onUnpairPc(target.deviceId)
                    }
                ) {
                    Text(
                        text = "UNPAIR",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF87171)
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUnpairProfile = null }) {
                    Text(
                        text = "CANCEL",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = WavhopTextSecondary
                    )
                }
            }
        )
    }

    Scaffold(
        containerColor = WavhopCarbonBg
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(top = 24.dp, bottom = 36.dp)
        ) {
            // Hero Header
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "wavhop",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        color = WavhopTextPrimary,
                        letterSpacing = (-0.5).sp,
                        modifier = Modifier.weight(1f)
                    )
                    RelayStatusPill(
                        status = relayHealth,
                        onClick = onOpenRelayStatus
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    MonoTechTag("v$currentVersionName")
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Device, playback state, source app, and master volume. End-to-end encrypted with AES-256-GCM so only your phone can see it.",
                    fontSize = 13.5.sp,
                    lineHeight = 19.sp,
                    color = WavhopTextSecondary
                )
                Spacer(modifier = Modifier.height(18.dp))
            }

            // Warm-Yellow Update Banner whenever a newer GitHub Release APK is detected (GitHub builds only)
            if (BuildConfig.ENABLE_SELF_UPDATER && availableUpdate != null) {
                item {
                    Surface(
                        color = WavhopYellowBadgeBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, WavhopYellowBadgeBorder),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onDownloadUpdate(availableUpdate) }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "UPDATE AVAILABLE - ${availableUpdate.tagName.uppercase()}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = WavhopYellowBright,
                                    letterSpacing = 0.8.sp
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "Tap to download ${availableUpdate.assetName}",
                                    fontSize = 12.sp,
                                    color = WavhopTextPrimary
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Surface(
                                color = WavhopYellowPrimary,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                Text(
                                    text = "DOWNLOAD",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = WavhopCarbonBg,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            // Section 1: PAIRED DEVICES
            item {
                Surface(
                    color = WavhopPanelSurface,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, WavhopBorderHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        TableHeaderBar(
                            hasPairedProfiles = profiles.isNotEmpty(),
                            hasEnabledProfiles = profiles.any { it.isEnabled },
                            connected = mqttConnected
                        )
                        HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)

                        if (profiles.isEmpty()) {
                            EmptyPairedTableState(
                                onShareWindowsLink = onShareWindowsLink,
                                onOpenWindowsDownloadPage = onOpenWindowsDownloadPage
                            )
                        } else {
                            profiles.forEachIndexed { index, profile ->
                                PairedPcTableRow(
                                    profile = profile,
                                    liveState = liveStates[profile.deviceId],
                                    isActiveSession = (profile.deviceId == activeDeviceId),
                                    onToggleEnabled = { enabled -> onTogglePcEnabled(profile.deviceId, enabled) },
                                    onUnpair = { pendingUnpairProfile = profile }
                                )
                                if (index < profiles.lastIndex) {
                                    HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)
                                }
                            }
                        }
                    }
                }
            }

            // Primary Pair Action Button
            item {
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = onScanQrClicked,
                    shape = RoundedCornerShape(5.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = WavhopYellowPrimary,
                        contentColor = WavhopCarbonBg
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.QrCodeScanner,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "PAIR PC (SCAN QR)",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.5.sp,
                        letterSpacing = 0.6.sp
                    )
                }
            }

            // Section 2: BACKGROUND PERSISTENCE (Clean, no technical noise tags)
            item {
                Spacer(modifier = Modifier.height(20.dp))
                Surface(
                    color = WavhopPanelSurface,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, WavhopBorderHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "BACKGROUND PERSISTENCE",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.8.sp,
                                color = WavhopTextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (isBatteryUnrestricted && hasNotificationPermission) "READY" else "ACTION NEEDED",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isBatteryUnrestricted && hasNotificationPermission) WavhopLiveGreen else WavhopYellowBright
                            )
                        }
                        HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)

                        StatusRow(
                            title = "Unrestricted Battery",
                            subtitle = "Keeps relay alive when screen is off",
                            badgeText = if (isBatteryUnrestricted) "ENABLED" else "ENABLE",
                            isReady = isBatteryUnrestricted,
                            onClick = onRequestBatteryExemption
                        )
                        HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)

                        StatusRow(
                            title = "Media Notifications",
                            subtitle = "Required for lock screen & quick controls",
                            badgeText = if (hasNotificationPermission) "GRANTED" else "GRANT",
                            isReady = hasNotificationPermission,
                            onClick = onRequestNotificationPermission
                        )
                        HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)

                        StatusRow(
                            title = "Background Relay Notice",
                            subtitle = if (isBackgroundNoticeHidden) {
                                "Hidden in Android settings (relay still works)"
                            } else {
                                "Optional standby notice - safe to hide in settings"
                            },
                            badgeText = if (isBackgroundNoticeHidden) "HIDDEN" else "MANAGE",
                            isReady = true,
                            onClick = onOpenBackgroundNoticeSettings
                        )
                        HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)

                        StatusRow(
                            title = "Auto-Start After Reboot",
                            subtitle = "Automatically reconnects after phone restarts",
                            badgeText = "ACTIVE",
                            isReady = true,
                            onClick = null
                        )
                    }
                }
            }

            // Section 3: WINDOWS COMPANION APP (helps Play Store users get the PC app)
            item {
                Spacer(modifier = Modifier.height(16.dp))
                Surface(
                    color = WavhopPanelSurface,
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, WavhopBorderHairline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "WINDOWS COMPANION APP",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 1.8.sp,
                                color = WavhopTextSecondary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "WAVHOP.TECH",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = WavhopTextDim,
                                modifier = Modifier.clickable(onClick = onOpenWindowsDownloadPage)
                            )
                        }
                        HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)

                        StatusRow(
                            title = "Get wavhop for Windows",
                            subtitle = "Send download link to your PC (Microsoft Store or .exe)",
                            badgeText = "SHARE LINK",
                            isReady = false,
                            onClick = onShareWindowsLink
                        )
                    }
                }
            }

            // Section 3: UPDATES (GitHub Releases builds only; Google Play manages updates automatically)
            if (BuildConfig.ENABLE_SELF_UPDATER) {
                item {
                    Spacer(modifier = Modifier.height(16.dp))
                    Surface(
                        color = WavhopPanelSurface,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, WavhopBorderHairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = "UPDATES",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    letterSpacing = 1.8.sp,
                                    color = WavhopTextSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "v$currentVersionName",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = WavhopTextDim
                                )
                            }
                            HorizontalDivider(thickness = 1.dp, color = WavhopDividerHairline)

                            StatusRow(
                                title = "App Version",
                                subtitle = updateStatusMessage ?: "Check GitHub Releases for newer builds",
                                badgeText = when {
                                    isCheckingUpdate -> "CHECKING"
                                    availableUpdate != null -> "UPDATE"
                                    else -> "CHECK"
                                },
                                isReady = (availableUpdate == null),
                                onClick = {
                                    if (availableUpdate != null) {
                                        onDownloadUpdate(availableUpdate)
                                    } else {
                                        onCheckForUpdates()
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusRow(
    title: String,
    subtitle: String,
    badgeText: String,
    isReady: Boolean,
    onClick: (() -> Unit)?
) {
    val rowModifier = if (onClick != null) {
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp)
    } else {
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 13.dp)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = rowModifier
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontFamily = FontFamily.Monospace,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = WavhopTextPrimary
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = WavhopTextSecondary
            )
        }

        Spacer(modifier = Modifier.width(12.dp))

        Surface(
            color = if (isReady) WavhopTagBg else WavhopYellowBadgeBg,
            shape = RoundedCornerShape(3.dp),
            border = BorderStroke(1.dp, if (isReady) WavhopTagBorder else WavhopYellowBadgeBorder)
        ) {
            Text(
                text = badgeText,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (isReady) WavhopLiveGreen else WavhopYellowBright,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun TableHeaderBar(
    hasPairedProfiles: Boolean,
    hasEnabledProfiles: Boolean,
    connected: Boolean
) {
    val (statusLabel, dotColor) = when {
        !hasPairedProfiles -> "Standby" to WavhopTextDim
        !hasEnabledProfiles -> "Sleeping" to WavhopTextDim
        connected -> "Live" to WavhopLiveGreen
        else -> "Connecting" to WavhopYellowBright
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text(
            text = "PAIRED DEVICES",
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 2.0.sp,
            color = WavhopTextSecondary,
            modifier = Modifier.weight(1f)
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = statusLabel,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = dotColor
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PairedPcTableRow(
    profile: PairedPcProfile,
    liveState: DecryptedPcMediaState?,
    isActiveSession: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onUnpair: () -> Unit
) {
    val isPlaying = liveState?.isPlaying == true
    val isPaused = liveState?.isPaused == true
    val displayName = liveState?.deviceName?.ifBlank { profile.deviceName } ?: profile.deviceName

    val (verdictLabel, badgeBg, badgeBorder, badgeTextColor) = when {
        !profile.isEnabled -> Quad("DISABLED", WavhopTagBg, WavhopTagBorder, WavhopTextDim)
        isPlaying -> Quad("PLAYING", WavhopYellowBadgeBg, WavhopYellowBadgeBorder, WavhopYellowBright)
        isPaused -> Quad("PAUSED", WavhopAmberMutedBg, WavhopAmberMutedBorder, WavhopAmberMutedText)
        else -> Quad("STANDBY", WavhopTagBg, WavhopTagBorder, WavhopTagText)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        // Line 1: Full-width Icon + PC Name on left, Toggle + Delete on right
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(if (isActiveSession) WavhopYellowBadgeBg else WavhopTagBg)
                    .border(
                        1.dp,
                        if (isActiveSession) WavhopYellowBadgeBorder else WavhopTagBorder,
                        CircleShape
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.Computer,
                    contentDescription = null,
                    tint = if (isActiveSession) WavhopYellowBright else WavhopTextSecondary,
                    modifier = Modifier.size(15.dp)
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Text(
                text = displayName,
                fontFamily = FontFamily.Monospace,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = WavhopTextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Spacer(modifier = Modifier.width(8.dp))

            Switch(
                checked = profile.isEnabled,
                onCheckedChange = onToggleEnabled,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = WavhopCarbonBg,
                    checkedTrackColor = WavhopYellowPrimary,
                    uncheckedThumbColor = WavhopTextSecondary,
                    uncheckedTrackColor = WavhopTagBg,
                    uncheckedBorderColor = WavhopTagBorder
                )
            )

            IconButton(
                onClick = onUnpair,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Unpair PC",
                    tint = WavhopTextDim,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Line 2: Clean wrapping tag bar (Verdict + Volume + Encryption + Active Session)
        Spacer(modifier = Modifier.height(10.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                color = badgeBg,
                shape = RoundedCornerShape(3.dp),
                border = BorderStroke(1.dp, badgeBorder)
            ) {
                Text(
                    text = verdictLabel,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = badgeTextColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                )
            }

            if (liveState != null) {
                MonoTechTag(if (liveState.isMuted) "MUTED" else "VOL ${liveState.volumePercent}%")
            }
        }

        // Line 3: Now Playing Track & Album Artwork Sub-Card
        if (profile.isEnabled && liveState != null && !liveState.isStopped && liveState.title.isNotBlank()) {
            Spacer(modifier = Modifier.height(12.dp))
            Surface(
                color = WavhopCarbonBg,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, WavhopDividerHairline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(10.dp)
                ) {
                    val artworkBitmap = liveState.artworkBitmap
                    if (artworkBitmap != null) {
                        Image(
                            bitmap = artworkBitmap.asImageBitmap(),
                            contentDescription = "Album Art",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .border(1.dp, WavhopBorderHairline, RoundedCornerShape(4.dp))
                        )
                    } else {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(50.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(WavhopPanelSurface)
                                .border(1.dp, WavhopBorderHairline, RoundedCornerShape(4.dp))
                        ) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = WavhopYellowBright,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = liveState.title,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = WavhopTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = if (liveState.album.isNotBlank()) {
                                "${liveState.artist} - ${liveState.album}"
                            } else {
                                liveState.artist
                            },
                            fontSize = 12.sp,
                            color = WavhopTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = liveState.sourceApp.ifBlank { "Windows" },
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.5.sp,
                            color = WavhopTextSecondary,
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "now",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = WavhopTextDim
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MonoTechTag(
    label: String,
    highlightYellow: Boolean = false
) {
    Surface(
        color = if (highlightYellow) WavhopYellowBadgeBg else WavhopTagBg,
        shape = RoundedCornerShape(3.dp),
        border = BorderStroke(1.dp, if (highlightYellow) WavhopYellowBadgeBorder else WavhopTagBorder)
    ) {
        Text(
            text = label,
            fontFamily = FontFamily.Monospace,
            fontSize = 10.sp,
            color = if (highlightYellow) WavhopYellowBright else WavhopTagText,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp)
        )
    }
}

@Composable
private fun RelayStatusPill(
    status: RelayHealthStatus,
    onClick: () -> Unit
) {
    val (dotColor, label, textColor) = when (status) {
        is RelayHealthStatus.Checking -> Triple(WavhopYellowBright, "RELAY...", WavhopTagText)
        is RelayHealthStatus.Online -> Triple(WavhopLiveGreen, "RELAY · ${status.latencyMs}ms", WavhopTextPrimary)
        is RelayHealthStatus.Offline -> Triple(Color(0xFFF87171), "RELAY OFFLINE", Color(0xFFF87171))
    }

    Surface(
        color = WavhopTagBg,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, WavhopTagBorder),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                fontFamily = FontFamily.Monospace,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = textColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun EmptyPairedTableState(
    onShareWindowsLink: () -> Unit,
    onOpenWindowsDownloadPage: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.Start,
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp)
    ) {
        Text(
            text = "No Windows PCs paired yet",
            fontFamily = FontFamily.Monospace,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            color = WavhopTextPrimary
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "Install wavhop on Windows (Microsoft Store or wavhop.tech), click \"PAIR ANDROID PHONE (QR)\", and scan the QR code once.",
            fontSize = 13.sp,
            lineHeight = 19.sp,
            color = WavhopTextSecondary
        )
        Spacer(modifier = Modifier.height(14.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Surface(
                color = WavhopYellowBadgeBg,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, WavhopYellowBadgeBorder),
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClick = onShareWindowsLink)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Share,
                        contentDescription = null,
                        tint = WavhopYellowBright,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "SEND WINDOWS LINK",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = WavhopYellowBright,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            Surface(
                color = WavhopTagBg,
                shape = RoundedCornerShape(4.dp),
                border = BorderStroke(1.dp, WavhopTagBorder),
                modifier = Modifier.clickable(onClick = onOpenWindowsDownloadPage)
            ) {
                Text(
                    text = "WAVHOP.TECH",
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = WavhopTextPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }
    }
}

private data class Quad<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
