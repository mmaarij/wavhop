package com.wavhop.app

import android.Manifest
import android.annotation.SuppressLint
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
import com.wavhop.app.ui.DashboardScreen
import com.wavhop.app.ui.MainViewModel
import com.wavhop.app.ui.QrScannerScreen
import com.wavhop.app.ui.theme.WavhopTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var showQrScanner by mutableStateOf(false)
    private var hasCameraPermission by mutableStateOf(false)

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        startMediaBridgeService()
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hasCameraPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        ensureNotificationPermissionAndStartService()

        setContent {
            WavhopTheme {
                val profiles by viewModel.pairedProfiles.collectAsState()
                val liveStates by viewModel.liveStates.collectAsState()
                val activeDeviceId by viewModel.activeDeviceId.collectAsState()
                val mqttConnected by viewModel.mqttConnected.collectAsState()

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
                        onRequestBatteryExemption = {
                            requestBatteryOptimizationExemption()
                        }
                    )
                }
            }
        }
    }

    private fun ensureNotificationPermissionAndStartService() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        startMediaBridgeService()
    }

    private fun startMediaBridgeService() {
        val serviceIntent = Intent(this, MediaBridgeService::class.java)
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryOptimizationExemption() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!pm.isIgnoringBatteryOptimizations(packageName)) {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } else {
            Toast.makeText(this, "Battery optimization is already disabled for Wavhop.", Toast.LENGTH_SHORT).show()
        }
    }
}
