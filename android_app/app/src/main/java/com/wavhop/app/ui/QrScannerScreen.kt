package com.wavhop.app.ui

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import androidx.activity.compose.BackHandler
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.wavhop.app.ui.theme.WavhopBorderHairline
import com.wavhop.app.ui.theme.WavhopCarbonBg
import com.wavhop.app.ui.theme.WavhopPanelSurface
import com.wavhop.app.ui.theme.WavhopTextPrimary
import com.wavhop.app.ui.theme.WavhopTextSecondary
import com.wavhop.app.ui.theme.WavhopYellowBadgeBg
import com.wavhop.app.ui.theme.WavhopYellowBadgeBorder
import com.wavhop.app.ui.theme.WavhopYellowBright
import com.wavhop.app.ui.theme.WavhopYellowPrimary
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScannerScreen(
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit,
    onQrCodeScanned: (String) -> Result<*>,
    onBack: () -> Unit
) {
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showManualPaste by remember { mutableStateOf(false) }
    var manualJsonInput by remember { mutableStateOf("") }
    val scanConsumed = remember { AtomicBoolean(false) }
    val view = LocalView.current

    BackHandler {
        if (showManualPaste && hasCameraPermission) {
            showManualPaste = false
            errorMessage = null
        } else {
            onBack()
        }
    }

    Scaffold(
        containerColor = WavhopCarbonBg,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "PAIR WINDOWS NODE",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp,
                        color = WavhopTextPrimary
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = WavhopTextPrimary
                        )
                    }
                },
                actions = {
                    TextButton(onClick = { showManualPaste = !showManualPaste }) {
                        Text(
                            text = if (showManualPaste) "CAMERA" else "PASTE JSON",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.5.sp,
                            color = WavhopYellowBright
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = WavhopCarbonBg
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (showManualPaste || !hasCameraPermission) {
                Column(
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp)
                ) {
                    Surface(
                        color = WavhopPanelSurface,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, WavhopBorderHairline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            if (!hasCameraPermission && !showManualPaste) {
                                Text(
                                    text = "CAMERA PERMISSION REQUIRED",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp,
                                    color = WavhopYellowBright,
                                    letterSpacing = 1.2.sp
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "Grant camera access to scan the v1 pairing QR code shown on your Windows PC.",
                                    fontSize = 13.sp,
                                    color = WavhopTextSecondary
                                )
                                Spacer(modifier = Modifier.height(14.dp))
                                Button(
                                    onClick = onRequestCameraPermission,
                                    shape = RoundedCornerShape(4.dp),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = WavhopYellowPrimary,
                                        contentColor = WavhopCarbonBg
                                    )
                                ) {
                                    Text(
                                        text = "GRANT CAMERA ACCESS",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp
                                    )
                                }
                                Spacer(modifier = Modifier.height(20.dp))
                            }

                            Text(
                                text = "MANUAL V1 QR PAYLOAD",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = WavhopTextSecondary,
                                letterSpacing = 1.2.sp
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = manualJsonInput,
                                onValueChange = {
                                    manualJsonInput = it
                                    errorMessage = null
                                },
                                placeholder = {
                                    Text(
                                        text = "{\"v\":1,\"broker\":\"mqtts://...\"}",
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp
                                    )
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(150.dp)
                            )
                            if (errorMessage != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = errorMessage!!,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 12.sp
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    val res = onQrCodeScanned(manualJsonInput)
                                    res.onFailure { err ->
                                        errorMessage = err.message ?: "Invalid v1 QR payload"
                                    }
                                },
                                shape = RoundedCornerShape(4.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = WavhopYellowPrimary,
                                    contentColor = WavhopCarbonBg
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(40.dp)
                            ) {
                                Text(
                                    text = "IMPORT & PAIR NODE",
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
            } else {
                Box(modifier = Modifier.fillMaxSize()) {
                    CameraXQrPreview(
                        onBarcodeDetected = { rawValue ->
                            if (scanConsumed.compareAndSet(false, true)) {
                                val result = onQrCodeScanned(rawValue)
                                result.onSuccess {
                                    view.post {
                                        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    }
                                }
                                result.onFailure { err ->
                                    errorMessage = err.message ?: "Invalid wavhop v1 QR code"
                                    scanConsumed.set(false)
                                }
                            }
                        }
                    )

                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(
                                color = WavhopYellowBadgeBg,
                                shape = RoundedCornerShape(3.dp),
                                border = BorderStroke(1.dp, WavhopYellowBadgeBorder)
                            ) {
                                Text(
                                    text = "ALIGN V1 E2EE QR CODE",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WavhopYellowBright,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            Box(
                                modifier = Modifier
                                    .size(248.dp)
                                    .border(
                                        width = 2.dp,
                                        color = WavhopYellowBright,
                                        shape = RoundedCornerShape(6.dp)
                                    )
                            )
                        }
                    }

                    if (errorMessage != null) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .background(Color(0xEE0A0A0A))
                                .padding(16.dp)
                        ) {
                            Text(
                                text = errorMessage!!,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.error,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("UnsafeOptInUsageError")
@Composable
private fun CameraXQrPreview(
    onBarcodeDetected: (String) -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val barcodeScanner = remember {
        val options = BarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        BarcodeScanning.getClient(options)
    }

    DisposableEffect(Unit) {
        onDispose {
            try {
                barcodeScanner.close()
                cameraExecutor.shutdown()
            } catch (_: Exception) {
            }
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)

            cameraProviderFuture.addListener({
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                    val mediaImage = imageProxy.image
                    if (mediaImage != null) {
                        val inputImage = InputImage.fromMediaImage(
                            mediaImage,
                            imageProxy.imageInfo.rotationDegrees
                        )
                        barcodeScanner.process(inputImage)
                            .addOnSuccessListener { barcodes ->
                                for (barcode in barcodes) {
                                    val raw = barcode.rawValue
                                    if (!raw.isNullOrBlank() && raw.contains("\"aes_key\"")) {
                                        onBarcodeDetected(raw)
                                        break
                                    }
                                }
                            }
                            .addOnCompleteListener {
                                imageProxy.close()
                            }
                    } else {
                        imageProxy.close()
                    }
                }

                try {
                    cameraProvider.unbindAll()
                    cameraProvider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview,
                        imageAnalysis
                    )
                } catch (_: Exception) {
                }
            }, ContextCompat.getMainExecutor(ctx))

            previewView
        }
    )
}
