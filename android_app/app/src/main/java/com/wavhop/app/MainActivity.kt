package com.wavhop.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.wavhop.app.data.PairedPcRepository
import com.wavhop.app.service.KeepAliveWorker
import com.wavhop.app.service.UpdateCheckWorker
import com.wavhop.app.ui.DashboardScreen
import com.wavhop.app.ui.MainViewModel
import com.wavhop.app.ui.QrScannerScreen
import com.wavhop.app.ui.theme.WavhopTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var showQrScanner by mutableStateOf(false)
    private var hasCameraPermission by mutableStateOf(false)
    private var hasNotificationPermission by mutableStateOf(true)
    private var isBatteryUnrestricted by mutableStateOf(false)
    private var isBackgroundNoticeHidden by mutableStateOf(false)
    private var promptedBatteryOnLaunch = false

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotificationPermission = granted
        startMediaBridgeService()
        promptBatteryExemptionOnce()
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshPermissionStates()
        UpdateCheckWorker.scheduleDaily(applicationContext)
        UpdateCheckWorker.checkNow(applicationContext)
        if (PairedPcRepository.hasEnabledProfiles(applicationContext)) {
            KeepAliveWorker.schedule(applicationContext)
        } else {
            KeepAliveWorker.cancel(applicationContext)
        }

        setContent {
            WavhopTheme {
                val profiles by viewModel.pairedProfiles.collectAsState()
                val liveStates by viewModel.liveStates.collectAsState()
                val activeDeviceId by viewModel.activeDeviceId.collectAsState()
                val mqttConnected by viewModel.mqttConnected.collectAsState()
                val availableUpdate by viewModel.availableUpdate.collectAsState()
                val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsState()
                val updateStatusMessage by viewModel.updateStatusMessage.collectAsState()
                val relayHealth by viewModel.relayHealth.collectAsState()

                if (showQrScanner) {
                    QrScannerScreen(
                        hasCameraPermission = hasCameraPermission,
                        onRequestCameraPermission = {
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        },
                        onQrCodeScanned = { rawQrJson ->
                            val result = viewModel.importQrCodeJson(rawQrJson)
                            result.onSuccess { profile ->
                                runOnUiThread {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Paired with ${profile.deviceName}!",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    showQrScanner = false
                                }
                            }
                            result
                        },
                        onBack = { showQrScanner = false }
                    )
                } else {
                    DashboardScreen(
                        profiles = profiles,
                        liveStates = liveStates,
                        activeDeviceId = activeDeviceId,
                        mqttConnected = mqttConnected,
                        relayHealth = relayHealth,
                        currentVersionName = viewModel.currentVersionName,
                        availableUpdate = availableUpdate,
                        isCheckingUpdate = isCheckingUpdate,
                        updateStatusMessage = updateStatusMessage,
                        hasNotificationPermission = hasNotificationPermission,
                        isBatteryUnrestricted = isBatteryUnrestricted,
                        isBackgroundNoticeHidden = isBackgroundNoticeHidden,
                        onOpenRelayStatus = {
                            try {
                                startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://wavhop.statuspage.me/"))
                                )
                            } catch (_: Exception) {
                            }
                        },
                        onScanQrClicked = {
                            hasCameraPermission = ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!hasCameraPermission) {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                            showQrScanner = true
                        },
                        onTogglePcEnabled = { deviceId, enabled ->
                            viewModel.setPcEnabled(deviceId, enabled)
                        },
                        onUnpairPc = { deviceId ->
                            viewModel.unpairPc(deviceId)
                        },
                        onRequestNotificationPermission = {
                            ensureNotificationPermissionAndStartService()
                        },
                        onRequestBatteryExemption = {
                            requestBatteryOptimizationExemption(showAlreadyEnabledToast = true)
                        },
                        onOpenBackgroundNoticeSettings = {
                            openBackgroundRelayChannelSettings()
                        },
                        onShareWindowsLink = {
                            shareWindowsDownloadLink()
                        },
                        onOpenWindowsDownloadPage = {
                            openWindowsDownloadPage()
                        },
                        onCheckForUpdates = {
                            viewModel.checkForUpdates(silent = false)
                        },
                        onDownloadUpdate = { update ->
                            try {
                                val browserIntent = Intent(Intent.ACTION_VIEW, Uri.parse(update.downloadUrl))
                                startActivity(browserIntent)
                            } catch (e: Exception) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "Could not open download link: ${e.message}",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    )
                }
            }
        }

        ensureNotificationPermissionAndStartService()
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionStates()
        viewModel.checkRelayHealth()
    }

    private fun refreshPermissionStates() {
        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        hasNotificationPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        isBatteryUnrestricted = pm?.isIgnoringBatteryOptimizations(packageName) == true

        isBackgroundNoticeHidden = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val channel = nm?.getNotificationChannel(MediaBridgeService.FGS_CHANNEL_ID)
            channel != null && channel.importance == NotificationManager.IMPORTANCE_NONE
        } else {
            false
        }
    }

    private fun ensureNotificationPermissionAndStartService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        startMediaBridgeService()
        promptBatteryExemptionOnce()
    }

    private fun promptBatteryExemptionOnce() {
        if (!BuildConfig.USE_DIRECT_BATTERY_EXEMPTION) return
        if (!promptedBatteryOnLaunch && !isBatteryUnrestricted) {
            promptedBatteryOnLaunch = true
            requestBatteryOptimizationExemption(showAlreadyEnabledToast = false)
        }
    }

    private fun startMediaBridgeService() {
        try {
            if (!PairedPcRepository.hasEnabledProfiles(applicationContext)) {
                KeepAliveWorker.cancel(applicationContext)
                return
            }
            KeepAliveWorker.schedule(applicationContext)
            val serviceIntent = Intent(this, MediaBridgeService::class.java)
            ContextCompat.startForegroundService(this, serviceIntent)
        } catch (e: Exception) {
            android.util.Log.e("MainActivity", "Could not start MediaBridgeService", e)
        }
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption(showAlreadyEnabledToast: Boolean) {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                if (BuildConfig.USE_DIRECT_BATTERY_EXEMPTION) {
                    val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(intent)
                } else {
                    Toast.makeText(
                        this,
                        "Set wavhop battery usage to Unrestricted for reliable background sync.",
                        Toast.LENGTH_LONG
                    ).show()
                    openAppDetailsSettings()
                }
            } else if (showAlreadyEnabledToast) {
                Toast.makeText(
                    this,
                    "Background battery is already unrestricted for wavhop.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (e: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun openAppDetailsSettings() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun openBackgroundRelayChannelSettings() {
        try {
            MediaBridgeService.ensureNotificationChannels(applicationContext)
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    putExtra(Settings.EXTRA_CHANNEL_ID, MediaBridgeService.FGS_CHANNEL_ID)
                }
            } else {
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                }
            }
            startActivity(intent)
        } catch (_: Exception) {
            openAppDetailsSettings()
        }
    }

    private fun shareWindowsDownloadLink() {
        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "wavhop for Windows")
                putExtra(
                    Intent.EXTRA_TEXT,
                    "Install wavhop on your Windows PC (Microsoft Store or installer):\nhttps://wavhop.tech/#download"
                )
            }
            startActivity(Intent.createChooser(shareIntent, "Send wavhop Windows link to your PC"))
        } catch (_: Exception) {
            openWindowsDownloadPage()
        }
    }

    private fun openWindowsDownloadPage() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://wavhop.tech/#download")))
        } catch (_: Exception) {
        }
    }
}
