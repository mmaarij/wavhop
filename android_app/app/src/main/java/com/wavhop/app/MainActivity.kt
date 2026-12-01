package com.wavhop.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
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
import com.wavhop.app.service.KeepAliveWorker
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
        KeepAliveWorker.schedule(applicationContext)

        setContent {
            WavhopTheme {
                val profiles by viewModel.pairedProfiles.collectAsState()
                val liveStates by viewModel.liveStates.collectAsState()
                val activeDeviceId by viewModel.activeDeviceId.collectAsState()
                val mqttConnected by viewModel.mqttConnected.collectAsState()
                val availableUpdate by viewModel.availableUpdate.collectAsState()
                val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsState()
                val updateStatusMessage by viewModel.updateStatusMessage.collectAsState()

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
                        currentVersionName = viewModel.currentVersionName,
                        availableUpdate = availableUpdate,
                        isCheckingUpdate = isCheckingUpdate,
                        updateStatusMessage = updateStatusMessage,
                        hasNotificationPermission = hasNotificationPermission,
                        isBatteryUnrestricted = isBatteryUnrestricted,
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
                        onOpenAutoStartSettings = {
                            openOemAutoStartOrAppSettings()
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
        if (!promptedBatteryOnLaunch && !isBatteryUnrestricted) {
            promptedBatteryOnLaunch = true
            requestBatteryOptimizationExemption(showAlreadyEnabledToast = false)
        }
    }

    private fun startMediaBridgeService() {
        try {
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
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } else if (showAlreadyEnabledToast) {
                Toast.makeText(
                    this,
                    "Background battery is already unrestricted for Wavhop.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        } catch (e: Exception) {
            openAppDetailsSettings()
        }
    }

    /**
     * Opens OEM-specific Auto-Start management screen (Xiaomi MIUI/HyperOS, OnePlus,
     * Oppo/Realme, Huawei, Vivo, Asus, Samsung) when present, falling back cleanly to
     * standard Android App Info settings.
     */
    private fun openOemAutoStartOrAppSettings() {
        val oemIntents = listOf(
            Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
            Intent().setComponent(ComponentName("com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")),
            Intent().setComponent(ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")),
            Intent().setComponent(ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")),
            Intent().setComponent(ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")),
            Intent().setComponent(ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")),
            Intent().setComponent(ComponentName("com.asus.mobilemanager", "com.asus.mobilemanager.entry.FunctionActivity")),
            Intent().setComponent(ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"))
        )

        for (candidate in oemIntents) {
            try {
                if (packageManager.resolveActivity(candidate, PackageManager.MATCH_DEFAULT_ONLY) != null) {
                    startActivity(candidate)
                    return
                }
            } catch (_: Exception) {
            }
        }

        openAppDetailsSettings()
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
}
