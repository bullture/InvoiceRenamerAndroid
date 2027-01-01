package com.personal.invoicekeeper

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** ML Kit QR decoding, shared by the live camera and "From image". */
object QrDecoder {
    val scanner by lazy {
        BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
    }

    /** Calls back on the main thread with the first QR text, or null + error. */
    fun decodeImage(ctx: Context, uri: Uri, callback: (String?, Exception?) -> Unit) {
        val image = try {
            InputImage.fromFilePath(ctx, uri)
        } catch (e: Exception) {
            callback(null, e)
            return
        }
        scanner.process(image)
            .addOnSuccessListener { codes -> callback(codes.firstOrNull { it.rawValue != null }?.rawValue, null) }
            .addOnFailureListener { callback(null, it) }
    }
}

/** What the last scan did; shown in the result card. */
private data class ScanOutcome(val receiptId: String, val alreadySaved: Boolean)

@Composable
fun ScanScreen(receipts: List<Receipt>, rules: Map<String, StoreRule>, onOpenReceipts: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current

    var hasCamera by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var outcomeId by rememberSaveable { mutableStateOf<String?>(null) }
    var outcomeAlready by rememberSaveable { mutableStateOf(false) }
    var invalidText by rememberSaveable { mutableStateOf<String?>(null) }   // scanned QR that isn't a receipt ID
    var imageError by remember { mutableStateOf<String?>(null) }
    var torch by remember { mutableStateOf(false) }
    val outcome = outcomeId?.let { ScanOutcome(it, outcomeAlready) }

    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasCamera = it }
    LaunchedEffect(Unit) { if (!hasCamera) askCamera.launch(Manifest.permission.CAMERA) }

    fun handle(qrText: String) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        imageError = null
        val id = extractReceiptId(qrText)
        if (!looksLikeReceiptId(id)) {
            // not a standard receipt ID: nothing is saved or looked up
            invalidText = qrText.trim()
            return
        }
        // show the card (and keep the camera paused) at once; the save result fills in after
        outcomeAlready = false
        outcomeId = id
        scope.launch {
            val res = withContext(Dispatchers.IO) { Receipts.addScanned(ctx.applicationContext, qrText) }
            outcomeAlready = res == Receipts.SaveResult.ALREADY_SAVED
        }
    }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) QrDecoder.decodeImage(ctx, uri) { text, err ->
            if (text != null) {
                handle(text)
            } else {
                imageError = if (err != null) "Couldn't read that image." else "No QR code found in that image."
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasCamera) {
            CameraPreview(paused = outcome != null || invalidText != null, torch = torch, onQr = ::handle, modifier = Modifier.fillMaxSize())
            ViewfinderFrame(Modifier.fillMaxSize())
        } else {
            NoCameraHint(onGrant = { askCamera.launch(Manifest.permission.CAMERA) }, modifier = Modifier.align(Alignment.Center))
        }

        // top: title over a soft gradient, torch toggle
        Row(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Scan receipt", color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Point at the QR code on the receipt", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
            }
            if (hasCamera) {
                IconButton(
                    onClick = { torch = !torch },
                    colors = IconButtonDefaults.iconButtonColors(
                        containerColor = if (torch) Color.White else Color.White.copy(alpha = 0.18f),
                        contentColor = if (torch) Color.Black else Color.White,
                    ),
                ) { Icon(AppIcons.Bolt, contentDescription = "Torch") }
            }
        }

        // bottom: result card, or "From image"
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(16.dp)) {
            imageError?.let {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer), modifier = Modifier.fillMaxWidth()) {
                    Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
                }
                Spacer(Modifier.height(12.dp))
            }
            AnimatedVisibility(visible = outcome != null, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                if (outcome != null) {
                    ResultCard(
                        outcome = outcome,
                        receipt = receipts.firstOrNull { it.receiptId == outcome.receiptId },
                        rules = rules,
                        onNext = { outcomeId = null },
                        onOpen = { outcomeId = null; onOpenReceipts() },
                    )
                }
            }
            AnimatedVisibility(visible = invalidText != null, enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                invalidText?.let { InvalidCard(it, onAgain = { invalidText = null }) }
            }
            if (outcome == null && invalidText == null) {
                FilledTonalButton(onClick = { pickImage.launch("image/*") }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Icon(AppIcons.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("From image")
                }
            }
        }
    }
}

/** Result of the last scan; follows the receipt live, from "saved" to "found" or "failed". */
@Composable
private fun ResultCard(outcome: ScanOutcome, receipt: Receipt?, rules: Map<String, StoreRule>, onNext: () -> Unit, onOpen: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val status = receipt?.status
                when (status) {
                    Status.FETCHED -> Icon(Icons.Filled.CheckCircle, null, tint = Color(0xFF1E8E4E))
                    Status.FAILED -> Icon(Icons.Filled.Warning, null, tint = cs.error)
                    else -> CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp)
                }
                Spacer(Modifier.width(12.dp))
                val title = when {
                    receipt != null && status == Status.FETCHED -> displayName(receipt, receipt.ico?.let { rules[it] })
                    status == Status.FAILED -> "Lookup failed"
                    outcome.alreadySaved -> "Already saved"
                    else -> "Receipt saved"
                }
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (receipt != null && status == Status.FETCHED) {
                    Text(formatCents(receipt.totalCents), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(8.dp))
            val body = when {
                receipt == null -> "Saving…"
                receipt.status == Status.FETCHED -> "Found and stored on this phone."
                receipt.status == Status.FAILED -> failLabel(receipt) + ". The ID is saved; retry it from Receipts."
                else -> "ID saved. ${pendingLabel(receipt)}. You'll get a notification."
            }
            Text(body, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onOpen, modifier = Modifier.weight(1f)) { Text("Open receipts") }
                Button(onClick = onNext, modifier = Modifier.weight(1f)) { Text("Scan next") }
            }
        }
    }
}

/** The scanned QR isn't a standard eKasa receipt ID; nothing was saved. */
@Composable
private fun InvalidCard(scanned: String, onAgain: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Warning, null, tint = cs.error)
                Spacer(Modifier.width(12.dp))
                Text("Not a valid receipt QR code", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "A receipt ID looks like O-D56F0322…62D1D8A (O- and 32 characters). This code wasn't saved.",
                style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "Scanned: " + if (scanned.length > 60) scanned.take(60) + "…" else scanned,
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().background(cs.surfaceVariant, RoundedCornerShape(10.dp)).padding(10.dp),
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onAgain, modifier = Modifier.fillMaxWidth()) { Text("Scan again") }
        }
    }
}

@Composable
private fun NoCameraHint(onGrant: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(AppIcons.Qr, null, tint = Color.White, modifier = Modifier.size(56.dp))
        Spacer(Modifier.height(16.dp))
        Text("Camera access is needed to scan", color = Color.White, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Text("Or use 'From image' below.", color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onGrant) { Text("Allow camera") }
    }
}

/** Four rounded corner brackets around the scan area. */
@Composable
private fun ViewfinderFrame(modifier: Modifier) {
    Canvas(modifier) {
        val side = size.minDimension * 0.62f
        val left = (size.width - side) / 2f
        val top = (size.height - side) / 2f - size.height * 0.06f
        val len = side * 0.18f
        val stroke = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round)
        val c = Color.White
        drawRoundRect(Color.White.copy(alpha = 0.06f), Offset(left, top), Size(side, side), CornerRadius(24.dp.toPx()))
        // top-left, top-right, bottom-left, bottom-right
        for ((x, y, dx, dy) in listOf(
            listOf(left, top, 1f, 1f), listOf(left + side, top, -1f, 1f),
            listOf(left, top + side, 1f, -1f), listOf(left + side, top + side, -1f, -1f),
        )) {
            drawLine(c, Offset(x, y), Offset(x + dx * len, y), stroke.width, StrokeCap.Round)
            drawLine(c, Offset(x, y), Offset(x, y + dy * len), stroke.width, StrokeCap.Round)
        }
    }
}

/** CameraX preview + ML Kit analysis. Stops when it leaves the screen (tab switch). */
@Composable
private fun CameraPreview(paused: Boolean, torch: Boolean, onQr: (String) -> Unit, modifier: Modifier) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val pausedRef = remember { AtomicBoolean(false) }
    pausedRef.set(paused)
    val onQrState = rememberUpdatedState(onQr)
    val executor = remember { Executors.newSingleThreadExecutor() }
    var camera by remember { mutableStateOf<Camera?>(null) }
    val providerFuture = remember { ProcessCameraProvider.getInstance(ctx) }

    LaunchedEffect(torch, camera) { camera?.cameraControl?.enableTorch(torch) }

    AndroidView(
        modifier = modifier,
        factory = { c ->
            val view = PreviewView(c).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }
            providerFuture.addListener({
                val provider = try { providerFuture.get() } catch (e: Exception) { return@addListener }
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(view.surfaceProvider) }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(executor) { proxy -> analyze(proxy, pausedRef) { onQrState.value(it) } }
                try {
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                } catch (e: Exception) {
                    // no back camera: "From image" still works
                }
            }, ContextCompat.getMainExecutor(c))
            view
        },
    )

    DisposableEffect(Unit) {
        onDispose {
            runCatching { providerFuture.get().unbindAll() }
            executor.shutdown()
        }
    }
}

@androidx.annotation.OptIn(ExperimentalGetImage::class)
private fun analyze(proxy: androidx.camera.core.ImageProxy, paused: AtomicBoolean, onQr: (String) -> Unit) {
    val media = proxy.image
    if (media == null || paused.get()) {
        proxy.close()
        return
    }
    QrDecoder.scanner.process(InputImage.fromMediaImage(media, proxy.imageInfo.rotationDegrees))
        .addOnSuccessListener { codes ->
            val text = codes.firstOrNull { it.rawValue != null }?.rawValue
            // pause at once so one QR gives one scan; the result card un-pauses via "Scan next"
            if (text != null && paused.compareAndSet(false, true)) onQr(text)
        }
        .addOnCompleteListener { proxy.close() }
}
