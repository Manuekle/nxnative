package io.github.nxnative.pad.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import io.github.nxnative.pad.app.AppModel
import io.github.nxnative.pad.app.PairState
import io.github.nxnative.pad.model.tr
import java.util.concurrent.Executors

/**
 * Pairing with a Mac, once: the Mac's game shows a QR code and six digits (Controllers > Pair Phone…); the phone scans the one or types
 * the other. After that it joins every game on that Mac by itself.
 */
@Composable
fun PairScreen(model: AppModel) {
    val context = LocalContext.current
    val camera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scanning = granted
        refused = !granted
    }
    BackHandler { if (scanning) scanning = false else model.closePairing() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {}) {
        WiiStripes()
        if (scanning) return@Box ScannerView({ scanning = false }) { url ->
            scanning = false
            model.pair(url)
        }
        Column(Modifier.fillMaxSize().safeArea().padding(horizontal = 20.dp).padding(top = 10.dp), Arrangement.spacedBy(10.dp)) {
            val working = model.pairState == PairState.Working
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                WiiButton(tr("Close"), model::closePairing)
                Label(model.pairingFor?.let { tr("Pair with %@", it) } ?: tr("Pair a Mac"), 17.sp, Wii.textStrong, Modifier.weight(1f), wii = true, lines = 1, align = TextAlign.Center)
                if (camera) WiiButton(tr("Scan the QR code"), {
                    if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) scanning = true else ask.launch(Manifest.permission.CAMERA)
                }, icon = Icon.QR, kind = ButtonKind.PRIMARY, enabled = !working)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                WiiPanel(Modifier.weight(1f), radius = 20.dp, padding = 14.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StepRow(1, tr("On the Mac, open a game built with nxnative."))
                        StepRow(2, tr("In its menu bar: Controllers > Pair Phone… (⌘⇧N)."))
                        StepRow(3, if (camera) tr("Scan its QR code, or type its six numbers.") else tr("Type the six numbers it shows."))
                        Label(tr("Once for each Mac: then NX Pad joins its games by itself."), 12.sp, Wii.muted)
                        if (refused) Label(tr("NX Pad may not use the camera. Type the numbers, or allow it in Settings."), 12.sp, Wii.red, weight = FontWeight.Medium)
                    }
                }
                WiiPanel(Modifier.width(348.dp), radius = 20.dp, padding = 14.dp) { CodeEntry(model, working) }
            }
        }
    }
}

@Composable
private fun StepRow(number: Int, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    Box(Modifier.size(22.dp).background(Wii.primaryFill, CircleShape), Alignment.Center) { Label("$number", 13.sp, Color.White, wii = true) }
    Label(text, 13.sp, Wii.text, Modifier.weight(1f).padding(top = 2.dp))
}

@Composable
private fun CodeEntry(model: AppModel, working: Boolean) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
    var code by rememberSaveable { mutableStateOf("") }
    var focused by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val state = model.pairState
    LaunchedEffect(state) {
        if (state is PairState.Failed) code = ""
        if (state is PairState.Failed || state == PairState.Idle) focus.requestFocus()
    }
    // The digits go into a field nobody sees; the boxes show them.
    BasicTextField(
        code, { new ->
            val digits = new.filter { it in '0'..'9' }.take(6)
            val done = digits.length == 6 && digits != code
            code = digits
            if (done && !working) model.pair(digits)
        },
        Modifier.focusRequester(focus).onFocusChanged { focused = it.isFocused }, enabled = !working, singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.NumberPassword),
        decorationBox = { field ->
            Box {
                Box(Modifier.matchParentSize().alpha(0f)) { field() }
                CodeBoxes(code, focused)
            }
        },
    )
    Box(Modifier.fillMaxWidth().heightIn(min = 34.dp)) {
        when (state) {
            PairState.Idle -> Label(tr("The Mac shows a new code every 10 minutes."), 12.sp, Wii.muted, Modifier.align(Alignment.TopCenter))
            PairState.Working -> Row(Modifier.align(Alignment.TopCenter), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Busy(20.dp)
                Label(tr("Pairing…"), 14.sp, Wii.textStrong, wii = true)
            }
            is PairState.Done -> Row(Modifier.align(Alignment.TopCenter), Arrangement.spacedBy(8.dp)) {
                Sign(Icon.CHECK, 22.dp, Wii.green)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Label(tr("Paired with %@", state.mac), 14.sp, Wii.textStrong, wii = true)
                    if (state.game.isNotEmpty()) Label(tr("Joining %@…", state.game), 12.sp, Wii.muted)
                }
            }
            is PairState.Failed -> Label(state.message, 12.sp, Wii.red, weight = FontWeight.Medium)
        }
    }
}

/** Six boxes, three and three, as the Mac shows the code. */
@Composable
private fun CodeBoxes(code: String, focused: Boolean) = Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val shape = RoundedCornerShape(10.dp)
    repeat(6) { i ->
        if (i == 3) Spacer(Modifier.width(8.dp))
        val current = focused && i == minOf(code.length, 5)
        Box(Modifier.size(40.dp, 54.dp).background(Color.White, shape).border(if (current) 2.5.dp else 2.dp, if (current) Wii.blue else Wii.line, shape), Alignment.Center) {
            Label(code.getOrNull(i)?.toString().orEmpty(), 28.sp, Wii.textStrong, weight = FontWeight.SemiBold, digits = true)
        }
    }
}

/** The camera, reading QR codes until one carries an nxpad://pair link. */
@Composable
private fun ScannerView(onCancel: () -> Unit, onFound: (Uri) -> Unit) = Box(Modifier.fillMaxSize().background(Color.Black)) {
    val activity = LocalActivity.current as ComponentActivity
    val preview = remember { PreviewView(activity).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
    DisposableEffect(Unit) {
        val reading = Executors.newSingleThreadExecutor()
        var open = true
        val waiting = ProcessCameraProvider.getInstance(activity)
        waiting.addListener({
            if (!open) return@addListener
            val provider = runCatching { waiting.get() }.getOrNull() ?: return@addListener onCancel()
            val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
            analysis.setAnalyzer(reading) { image ->
                val plane = image.planes[0]
                val bytes = ByteArray(plane.buffer.remaining()).also(plane.buffer::get)
                val url = readQr(bytes, plane.rowStride, image.width, image.height)?.let(Uri::parse)
                image.close()
                if (url != null && url.scheme.equals("nxpad", ignoreCase = true)) activity.runOnUiThread {
                    if (open) {
                        open = false
                        onFound(url)
                    }
                }
            }
            val shown = Preview.Builder().build().also { it.surfaceProvider = preview.surfaceProvider }
            runCatching {
                provider.unbindAll()
                val side = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                provider.bindToLifecycle(activity, side, shown, analysis)
            }.onFailure { onCancel() }
        }, ContextCompat.getMainExecutor(activity))
        onDispose {
            open = false
            if (waiting.isDone) try { waiting.get().unbindAll() } catch (_: Exception) {}   // no camera to let go of
            reading.shutdown()
        }
    }
    AndroidView({ preview }, Modifier.fillMaxSize())
    Row(Modifier.fillMaxWidth().safeArea().padding(20.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Label(tr("Point at the QR code on the Mac's screen"), 15.sp, Color.White, Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(horizontal = 14.dp, vertical = 8.dp), wii = true)
        WiiButton(tr("Cancel"), onCancel)
    }
}

private val qrReader = MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))) }

/** The text of a QR code in a camera picture's brightness plane, null for none. One thread at a time. */
fun readQr(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
    if (luma.size < rowStride * (height - 1) + width) return null
    // The last row may come without its padding
    val full = if (luma.size >= rowStride * height) luma else luma.copyOf(rowStride * height)
    val picture = PlanarYUVLuminanceSource(full, rowStride, height, 0, 0, width, height, false)
    return try {
        qrReader.decodeWithState(BinaryBitmap(HybridBinarizer(picture))).text
    } catch (_: com.google.zxing.NotFoundException) {
        null
    } finally {
        qrReader.reset()
    }
}
