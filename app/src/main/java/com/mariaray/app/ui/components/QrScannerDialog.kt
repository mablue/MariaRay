package com.mariaray.app.ui.components

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.mariaray.app.ui.i18n.S
import com.mariaray.app.ui.theme.MariaColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@Composable
fun QrScannerDialog(
    title: String = S.scanQr,
    subtitle: String = S.scanQrHint,
    onResult: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val str = S
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var torchEnabled by remember { mutableStateOf(false) }
    var useFrontCamera by remember { mutableStateOf(false) }
    var hasFlash by remember { mutableStateOf(false) }
    var activeCamera by remember { mutableStateOf<Camera?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var decodeStatus by remember { mutableStateOf<String?>(null) }
    val delivered = remember { AtomicBoolean(false) }

    val deliverResult: (String) -> Unit = { text ->
        val clean = text.trim()
        if (clean.isNotBlank() && delivered.compareAndSet(false, true)) {
            onResult(clean)
        }
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    decodeQrFromImageUri(context, uri)
                }
                if (!decoded.isNullOrBlank()) {
                    deliverResult(decoded)
                } else {
                    decodeStatus = "No QR code found in selected image"
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black)
                .windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            if (hasCameraPermission && cameraError == null) {
                CameraQrPreview(
                    useFrontCamera = useFrontCamera,
                    onCameraReady = { cam ->
                        activeCamera = cam
                        hasFlash = cam.cameraInfo.hasFlashUnit()
                        if (hasFlash) {
                            runCatching { cam.cameraControl.enableTorch(torchEnabled) }
                        }
                    },
                    onError = { msg -> cameraError = msg },
                    onQrDecoded = deliverResult,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                // Graceful fallback if no camera hardware or permission denied
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MariaColors.ObsidianBg)
                        .padding(28.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = MariaColors.ElectricViolet.copy(alpha = 0.2f),
                            border = BorderStroke(1.dp, MariaColors.ElectricViolet.copy(alpha = 0.5f)),
                            modifier = Modifier.size(68.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.QrCodeScanner,
                                    contentDescription = title,
                                    tint = MariaColors.LuminousCyan,
                                    modifier = Modifier.size(34.dp)
                                )
                            }
                        }
                        Text(
                            text = cameraError ?: str.cameraPermissionNeededDesc,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MariaColors.InkSecondary,
                            textAlign = TextAlign.Center
                        )
                        if (!hasCameraPermission) {
                            Button(
                                onClick = { permLauncher.launch(Manifest.permission.CAMERA) },
                                colors = ButtonDefaults.buttonColors(containerColor = MariaColors.ElectricViolet),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("qr_grant_camera_button")
                            ) {
                                Text(str.grantCameraPermission, color = MariaColors.InkPrimary)
                            }
                        }
                    }
                }
            }

            // Animated Viewfinder Overlay when camera is active
            if (hasCameraPermission && cameraError == null) {
                ScannerViewfinderOverlay(modifier = Modifier.fillMaxSize())
            }

            // Top Toolbar: Close + Title + Torch + Flip Camera
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.78f), Color.Transparent)
                        )
                    )
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("qr_scanner_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = str.close,
                            tint = Color.White,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (hasCameraPermission && hasFlash) {
                        IconButton(
                            onClick = {
                                val next = !torchEnabled
                                torchEnabled = next
                                runCatching { activeCamera?.cameraControl?.enableTorch(next) }
                            },
                            modifier = Modifier.testTag("qr_scanner_torch_button")
                        ) {
                            Icon(
                                imageVector = if (torchEnabled) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff,
                                contentDescription = "Toggle flashlight",
                                tint = if (torchEnabled) MariaColors.LuminousCyan else Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    if (hasCameraPermission && cameraError == null) {
                        IconButton(
                            onClick = {
                                torchEnabled = false
                                useFrontCamera = !useFrontCamera
                            },
                            modifier = Modifier.testTag("qr_scanner_flip_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FlipCameraAndroid,
                                contentDescription = "Switch camera",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            // Bottom Hint + Gallery Photo Picker + Clipboard Paste Actions
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.86f))
                        )
                    )
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (decodeStatus != null) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MariaColors.CoralError.copy(alpha = 0.22f),
                        border = BorderStroke(1.dp, MariaColors.CoralError.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = decodeStatus.orEmpty(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MariaColors.InkPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.88f),
                    textAlign = TextAlign.Center
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                ) {
                    OutlinedButton(
                        onClick = {
                            decodeStatus = null
                            photoPickerLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MariaColors.LuminousCyan.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("qr_scanner_pick_image_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PhotoLibrary,
                            contentDescription = str.pickQrImage,
                            tint = MariaColors.LuminousCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(str.pickQrImage, color = Color.White, maxLines = 1, softWrap = false)
                    }

                    OutlinedButton(
                        onClick = {
                            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = cb?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                            if (!clip.isNullOrBlank()) {
                                deliverResult(clip)
                            } else {
                                decodeStatus = "Clipboard is empty"
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MariaColors.ElectricViolet.copy(alpha = 0.8f)),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("qr_scanner_paste_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentPaste,
                            contentDescription = str.pasteClipboard,
                            tint = MariaColors.ElectricViolet,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(str.pasteClipboard, color = Color.White, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
private fun CameraQrPreview(
    useFrontCamera: Boolean,
    onCameraReady: (Camera) -> Unit,
    onError: (String) -> Unit,
    onQrDecoded: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val analysisExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember {
        PreviewView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { analysisExecutor.shutdownNow() }
        }
    }

    DisposableEffect(lifecycleOwner, useFrontCamera) {
        var boundProvider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        val mainExecutor = ContextCompat.getMainExecutor(context)

        future.addListener({
            runCatching {
                val provider = future.get()
                boundProvider = provider
                val primarySelector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }
                val fallbackSelector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_BACK_CAMERA
                } else {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                }
                val selector = when {
                    provider.hasCamera(primarySelector) -> primarySelector
                    provider.hasCamera(fallbackSelector) -> fallbackSelector
                    else -> {
                        onError("No camera available on this device. Use 'Scan from Image' or 'Paste'.")
                        return@addListener
                    }
                }

                val preview = Preview.Builder().build().apply {
                    setSurfaceProvider(previewView.surfaceProvider)
                }

                val reader = createZxingReader()
                val analyzer = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                    .apply {
                        setAnalyzer(analysisExecutor) { imageProxy ->
                            try {
                                val text = decodeYuvImageProxy(reader, imageProxy)
                                if (!text.isNullOrBlank()) {
                                    mainExecutor.execute { onQrDecoded(text) }
                                }
                            } finally {
                                imageProxy.close()
                            }
                        }
                    }

                provider.unbindAll()
                val camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analyzer)
                onCameraReady(camera)
            }.onFailure { err ->
                onError("Camera unavailable (${err.message?.take(48) ?: "error"}). Use 'Scan from Image'.")
            }
        }, mainExecutor)

        onDispose {
            runCatching { boundProvider?.unbindAll() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}

@Composable
private fun ScannerViewfinderOverlay(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "scanLaser")
    val laserProgress by transition.animateFloat(
        initialValue = 0.08f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laserY"
    )

    Canvas(modifier = modifier) {
        val boxSize = minOf(size.width, size.height) * 0.64f
        val left = (size.width - boxSize) / 2f
        val top = (size.height - boxSize) / 2f - 18.dp.toPx()
        val right = left + boxSize
        val bottom = top + boxSize
        val corner = 26.dp.toPx()
        val strokeW = 3.5.dp.toPx()

        // Dim regions around viewfinder box
        val mask = Color.Black.copy(alpha = 0.52f)
        drawRect(mask, Offset.Zero, Size(size.width, top))
        drawRect(mask, Offset(0f, bottom), Size(size.width, size.height - bottom))
        drawRect(mask, Offset(0f, top), Size(left, boxSize))
        drawRect(mask, Offset(right, top), Size(size.width - right, boxSize))

        val c = MariaColors.LuminousCyan
        // Top-Left
        drawLine(c, Offset(left, top + corner), Offset(left, top), strokeW, StrokeCap.Round)
        drawLine(c, Offset(left, top), Offset(left + corner, top), strokeW, StrokeCap.Round)
        // Top-Right
        drawLine(c, Offset(right - corner, top), Offset(right, top), strokeW, StrokeCap.Round)
        drawLine(c, Offset(right, top), Offset(right, top + corner), strokeW, StrokeCap.Round)
        // Bottom-Left
        drawLine(c, Offset(left, bottom - corner), Offset(left, bottom), strokeW, StrokeCap.Round)
        drawLine(c, Offset(left, bottom), Offset(left + corner, bottom), strokeW, StrokeCap.Round)
        // Bottom-Right
        drawLine(c, Offset(right - corner, bottom), Offset(right, bottom), strokeW, StrokeCap.Round)
        drawLine(c, Offset(right, bottom - corner), Offset(right, bottom), strokeW, StrokeCap.Round)

        // Sweeping laser beam
        val y = top + boxSize * laserProgress
        drawLine(
            brush = Brush.horizontalGradient(
                listOf(Color.Transparent, MariaColors.LuminousCyan, MariaColors.ElectricViolet, Color.Transparent),
                startX = left,
                endX = right
            ),
            start = Offset(left + 10.dp.toPx(), y),
            end = Offset(right - 10.dp.toPx(), y),
            strokeWidth = 2.5.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

private fun createZxingReader(): MultiFormatReader = MultiFormatReader().apply {
    setHints(
        mapOf(
            DecodeHintType.TRY_HARDER to true,
            DecodeHintType.POSSIBLE_FORMATS to listOf(
                BarcodeFormat.QR_CODE,
                BarcodeFormat.DATA_MATRIX,
                BarcodeFormat.AZTEC
            )
        )
    )
}

private fun decodeYuvImageProxy(reader: MultiFormatReader, imageProxy: ImageProxy): String? {
    val plane = imageProxy.planes.firstOrNull() ?: return null
    val width = imageProxy.width
    val height = imageProxy.height
    if (width <= 0 || height <= 0) return null

    val rowStride = plane.rowStride
    val buffer = plane.buffer
    buffer.rewind()
    val yBytes = ByteArray(width * height)
    if (rowStride == width && buffer.remaining() >= yBytes.size) {
        buffer.get(yBytes, 0, yBytes.size)
    } else {
        val rowBuf = ByteArray(rowStride)
        for (r in 0 until height) {
            if (!buffer.hasRemaining()) break
            val pos = r * rowStride
            if (pos >= buffer.limit()) break
            buffer.position(pos)
            val toRead = minOf(rowStride, buffer.remaining())
            buffer.get(rowBuf, 0, toRead)
            val copyLen = minOf(width, toRead)
            System.arraycopy(rowBuf, 0, yBytes, r * width, copyLen)
        }
    }

    val source = PlanarYUVLuminanceSource(
        yBytes, width, height, 0, 0, width, height, false
    )
    return tryDecodeSource(reader, source)
}

private fun tryDecodeSource(reader: MultiFormatReader, source: com.google.zxing.LuminanceSource): String? {
    runCatching {
        return reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text
    }.also { reader.reset() }
    runCatching {
        return reader.decodeWithState(BinaryBitmap(GlobalHistogramBinarizer(source))).text
    }.also { reader.reset() }
    if (source.isCropSupported) {
        runCatching {
            return reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert()))).text
        }.also { reader.reset() }
    }
    return null
}

private fun decodeQrFromImageUri(context: Context, uri: Uri): String? {
    val bitmap = loadScaledBitmap(context, uri, maxDim = 1280) ?: return null
    return try {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val source = RGBLuminanceSource(w, h, pixels)
        val reader = createZxingReader()
        tryDecodeSource(reader, source)
    } finally {
        bitmap.recycle()
    }
}

private fun loadScaledBitmap(context: Context, uri: Uri, maxDim: Int): Bitmap? = runCatching {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, bounds)
    }
    val w = bounds.outWidth
    val h = bounds.outHeight
    if (w <= 0 || h <= 0) return null
    var sample = 1
    while (w / sample > maxDim || h / sample > maxDim) {
        sample *= 2
    }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = sample
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    context.contentResolver.openInputStream(uri)?.use { stream ->
        BitmapFactory.decodeStream(stream, null, opts)
    }
}.getOrNull()
