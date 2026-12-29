package com.meatproxy.quickdocuments.ui.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.FlashOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.meatproxy.quickdocuments.core.model.QuadCorners
import com.meatproxy.quickdocuments.core.scanner.vision.QuadDetector
import com.meatproxy.quickdocuments.core.scanner.vision.QuadSmoother
import java.util.concurrent.Executors

@Composable
fun CameraScanScreen(
    viewModel: ScannerViewModel,
    onBack: () -> Unit,
    onReviewSession: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> hasCameraPermission = granted }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    var torchEnabled by remember { mutableStateOf(false) }
    var autoCrop by remember { mutableStateOf(true) }
    val autoCropEnabledRef = remember { java.util.concurrent.atomic.AtomicBoolean(true) }
    var detectedQuad by remember { mutableStateOf<QuadCorners?>(null) }
    var frameWidth by remember { mutableIntStateOf(480) }
    var frameHeight by remember { mutableIntStateOf(640) }
    var stableFrames by remember { mutableIntStateOf(0) }
    var isCapturing by remember { mutableStateOf(false) }

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            viewModel.importPhotoUri(uri, autoCrop = autoCrop)
        }
    }

    val cameraRef = remember { mutableStateOf<Camera?>(null) }
    val imageCaptureRef = remember { mutableStateOf<ImageCapture?>(null) }
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val detector = remember(viewModel) { viewModel.quadDetector }
    val smoother = remember { QuadSmoother() }

    LaunchedEffect(autoCrop) {
        autoCropEnabledRef.set(autoCrop)
        if (!autoCrop) {
            smoother.reset()
            detectedQuad = null
            stableFrames = 0
        }
    }

    DisposableEffect(Unit) {
        onDispose { analysisExecutor.shutdown() }
    }

    fun triggerCapture() {
        if (isCapturing) return
        val capture = imageCaptureRef.value ?: return
        val shouldAutoCrop = autoCrop
        isCapturing = true
        val outFile = viewModel.createCaptureTempFile()
        val outputOptions = ImageCapture.OutputFileOptions.Builder(outFile).build()
        capture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    isCapturing = false
                    smoother.reset()
                    stableFrames = 0
                    viewModel.addCapturedPhoto(outFile, autoCrop = shouldAutoCrop, liveDetectedQuad = null)
                }

                override fun onError(exception: ImageCaptureException) {
                    isCapturing = false
                }
            }
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        if (hasCameraPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                    }
                    val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                    cameraProviderFuture.addListener({
                        val provider = cameraProviderFuture.get()
                        val preview = Preview.Builder().build().also {
                            it.surfaceProvider = previewView.surfaceProvider
                        }
                        val imageCapture = ImageCapture.Builder()
                            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                            .build()
                        imageCaptureRef.value = imageCapture

                        val resolutionSelector = androidx.camera.core.resolutionselector.ResolutionSelector.Builder()
                            .setResolutionStrategy(
                                androidx.camera.core.resolutionselector.ResolutionStrategy(
                                    Size(640, 480),
                                    androidx.camera.core.resolutionselector.ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                                )
                            )
                            .build()
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                            .setResolutionSelector(resolutionSelector)
                            .build()
                            .also { analyzer ->
                                analyzer.setAnalyzer(analysisExecutor) { imageProxy ->
                                    try {
                                        if (!autoCropEnabledRef.get()) {
                                            detectedQuad = null
                                            stableFrames = 0
                                            return@setAnalyzer
                                        }
                                        val planes = imageProxy.planes
                                        val yPlane = planes[0]
                                        val yBuf = yPlane.buffer
                                        val yBytes = ByteArray(yBuf.remaining())
                                        yBuf.get(yBytes)

                                        val rot = imageProxy.imageInfo.rotationDegrees
                                        val uprightW = if (rot == 90 || rot == 270) imageProxy.height else imageProxy.width
                                        val uprightH = if (rot == 90 || rot == 270) imageProxy.width else imageProxy.height
                                        frameWidth = uprightW
                                        frameHeight = uprightH

                                        val quad = if (planes.size >= 3) {
                                            val uPlane = planes[1]
                                            val vPlane = planes[2]
                                            val uBuf = uPlane.buffer
                                            val vBuf = vPlane.buffer
                                            val uBytes = ByteArray(uBuf.remaining())
                                            val vBytes = ByteArray(vBuf.remaining())
                                            uBuf.get(uBytes)
                                            vBuf.get(vBytes)
                                            detector.detectFromYuv420(
                                                yBytes = yBytes,
                                                yRowStride = yPlane.rowStride,
                                                uBytes = uBytes,
                                                uRowStride = uPlane.rowStride,
                                                uPixelStride = uPlane.pixelStride,
                                                vBytes = vBytes,
                                                vRowStride = vPlane.rowStride,
                                                vPixelStride = vPlane.pixelStride,
                                                width = imageProxy.width,
                                                height = imageProxy.height,
                                                rotationDegrees = rot
                                            )
                                        } else {
                                            detector.detectFromLuma(
                                                luma = yBytes,
                                                width = imageProxy.width,
                                                height = imageProxy.height,
                                                rowStride = yPlane.rowStride,
                                                rotationDegrees = rot
                                            )
                                        }
                                        val smooth = smoother.update(quad)
                                        detectedQuad = smooth
                                        stableFrames = smoother.stableFrameCount
                                    } finally {
                                        imageProxy.close()
                                    }
                                }
                            }

                        runCatching {
                            provider.unbindAll()
                            cameraRef.value = provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                imageCapture,
                                analysis
                            )
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                }
            )

            // Live Quadrilateral Detection Overlay with exact PreviewView FILL_CENTER coordinate mapping
            if (autoCrop) detectedQuad?.let { quad ->
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val srcW = frameWidth.coerceAtLeast(1).toFloat()
                    val srcH = frameHeight.coerceAtLeast(1).toFloat()
                    val scale = maxOf(size.width / srcW, size.height / srcH)
                    val drawnW = srcW * scale
                    val drawnH = srcH * scale
                    val offsetX = (size.width - drawnW) * 0.5f
                    val offsetY = (size.height - drawnH) * 0.5f

                    fun mapPt(nx: Float, ny: Float) = Offset(
                        x = offsetX + nx * drawnW,
                        y = offsetY + ny * drawnH
                    )

                    val tl = mapPt(quad.topLeft.x, quad.topLeft.y)
                    val tr = mapPt(quad.topRight.x, quad.topRight.y)
                    val br = mapPt(quad.bottomRight.x, quad.bottomRight.y)
                    val bl = mapPt(quad.bottomLeft.x, quad.bottomLeft.y)

                    val path = Path().apply {
                        moveTo(tl.x, tl.y)
                        lineTo(tr.x, tr.y)
                        lineTo(br.x, br.y)
                        lineTo(bl.x, bl.y)
                        close()
                    }
                    val overlayColor = if (stableFrames >= 8) Color(0xFF22C55E) else Color(0xFF38BDF8)
                    drawPath(path, color = overlayColor.copy(alpha = 0.18f))
                    drawPath(path, color = overlayColor, style = Stroke(width = 6f))
                    listOf(tl, tr, br, bl).forEach { pt ->
                        drawCircle(color = overlayColor, radius = 14f, center = pt)
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Camera permission is needed to scan documents live, or you can import photos directly.",
                    color = Color.White,
                    style = MaterialTheme.typography.bodyLarge
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text("Allow Camera")
                    }
                    Button(onClick = { galleryPicker.launch("image/*") }) {
                        Text("Import Photo")
                    }
                }
            }
        }

        // Top controls bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close scanner", tint = Color.White)
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = if (autoCrop) Color(0xFF22C55E).copy(alpha = 0.85f) else Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.clickable { autoCrop = !autoCrop }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (autoCrop) "Auto Crop On" else "Auto Crop Off",
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }

                IconButton(
                    onClick = {
                        torchEnabled = !torchEnabled
                        cameraRef.value?.cameraControl?.enableTorch(torchEnabled)
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) {
                    Icon(
                        imageVector = if (torchEnabled) Icons.Default.FlashOn else Icons.Default.FlashOff,
                        contentDescription = "Toggle flash",
                        tint = if (torchEnabled) Color(0xFFFACC15) else Color.White
                    )
                }
            }
        }

        // Bottom shutter & page counter bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { galleryPicker.launch("image/*") },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
            ) {
                Icon(Icons.Default.PhotoLibrary, contentDescription = "Import from gallery", tint = Color.White)
            }

            // Shutter button
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .border(4.dp, Color.White, CircleShape)
                    .padding(6.dp)
                    .clip(CircleShape)
                    .background(if (isCapturing || state.isProcessingPage) Color.Gray else Color.White)
                    .clickable(enabled = hasCameraPermission && !isCapturing && !state.isProcessingPage) {
                        triggerCapture()
                    },
                contentAlignment = Alignment.Center
            ) {
                if (isCapturing || state.isProcessingPage) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), color = Color.Black, strokeWidth = 3.dp)
                }
            }

            if (state.pages.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.clickable(onClick = onReviewSession)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${state.pages.size}p",
                            color = MaterialTheme.colorScheme.onPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = "Review scans",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            } else {
                Spacer(Modifier.width(48.dp))
            }
        }
    }
}
