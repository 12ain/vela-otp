package dev.velaotp.app.ui

import android.Manifest
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import dev.velaotp.app.data.QrPayload
import java.util.concurrent.Executors

/**
 * Full-screen QR scanner (CameraX preview + ZXing analysis on the camera Y plane).
 * [onResult] returns true when the caller consumed the QR (dialog closes), false to keep scanning.
 */
@Composable
fun QrScannerDialog(onDismiss: () -> Unit, onResult: (String) -> Boolean) {
    val context = LocalContext.current
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var denied by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        granted = ok
        denied = !ok
    }
    LaunchedEffect(Unit) {
        if (!granted) launcher.launch(Manifest.permission.CAMERA)
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(color = Color.Black, modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (granted) {
                    CameraPreview(onResult = onResult)
                } else {
                    Column(
                        modifier = Modifier.align(Alignment.Center).padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = if (denied) "未授予相机权限，无法扫码" else "正在请求相机权限…",
                            style = TextStyle(fontSize = 15.sp, color = VelaPalette.TextHi)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "也可以在系统设置里为本应用开启相机权限后重试",
                            style = TextStyle(fontSize = 13.sp, color = VelaPalette.TextMid)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("扫描 otpauth:// 二维码", style = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = Color.White))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0x99000000),
                        border = BorderStroke(1.dp, Color(0x55FFFFFF)),
                        modifier = Modifier.clip(RoundedCornerShape(14.dp))
                    ) {
                        Text(
                            "关闭",
                            style = TextStyle(fontSize = 14.sp, color = Color.White),
                            modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onDismiss).padding(horizontal = 14.dp, vertical = 7.dp)
                        )
                    }
                }

                // Framing hint: a simple mint corner box in the middle.
                Surface(
                    color = Color.Transparent,
                    border = BorderStroke(2.dp, VelaPalette.Mint.copy(alpha = 0.85f)),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.align(Alignment.Center).size(236.dp)
                ) {}
                Text(
                    text = "把验证器里的二维码放进框内，识别后自动生成条目",
                    style = TextStyle(fontSize = 13.sp, color = Color(0xCCFFFFFF)),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 54.dp, start = 24.dp, end = 24.dp)
                )
            }
        }
    }
}

@Composable
private fun CameraPreview(onResult: (String) -> Boolean) {
    val context = LocalContext.current
    val lifecycleOwner = remember(context) { context.findLifecycleOwner() }
    val executor = remember { Executors.newSingleThreadExecutor() }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val previewView = PreviewView(ctx)
            val providerFuture = ProcessCameraProvider.getInstance(ctx)
            providerFuture.addListener({
                val provider = try {
                    providerFuture.get()
                } catch (_: Exception) {
                    return@addListener
                }
                val preview = Preview.Builder().build().also { it.surfaceProvider = previewView.surfaceProvider }
                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
                val handler = Handler(Looper.getMainLooper())
                val state = PreviewDecodeState()
                analysis.setAnalyzer(executor) { proxy ->
                    if (state.accepted) {
                        proxy.close()
                        return@setAnalyzer
                    }
                    val text = decodeFrame(proxy)
                    proxy.close()
                    if (text != null) {
                        handler.post {
                            if (!state.accepted && state.shouldEmit(text)) {
                                if (onResult(text)) state.accepted = true
                            }
                        }
                    }
                }
                try {
                    provider.unbindAll()
                    if (lifecycleOwner != null) {
                        provider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                    }
                } catch (_: Exception) {
                    // Camera unavailable: the permission hint above still explains the state.
                }
            }, ContextCompat.getMainExecutor(ctx))
            previewView
        }
    )
    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }
}

private class PreviewDecodeState {
    @Volatile
    var accepted: Boolean = false
    private var lastText: String? = null
    private var lastAt: Long = 0L

    /** Throttles decoding work and suppresses repeated callbacks for the same rejected QR. */
    fun shouldEmit(text: String): Boolean {
        val now = System.currentTimeMillis()
        if (text == lastText && now - lastAt < 1500L) return false
        lastText = text
        lastAt = now
        return true
    }
}

/** Grayscale Y plane of a camera frame, rotated upright, decoded as a QR code. */
private fun decodeFrame(image: ImageProxy): String? {
    val now = System.currentTimeMillis()
    if (now - lastDecodeAt < 180L) return null
    lastDecodeAt = now
    val plane = image.planes[0]
    val width = image.width
    val height = image.height
    val buffer = plane.buffer
    val rowStride = plane.rowStride
    val luma = ByteArray(width * height)
    if (rowStride == width) {
        buffer.rewind()
        val n = minOf(buffer.remaining(), luma.size)
        buffer.get(luma, 0, n)
    } else {
        val row = ByteArray(rowStride)
        for (r in 0 until height) {
            val offset = r * rowStride
            if (offset >= buffer.limit()) break
            buffer.position(offset)
            val len = minOf(rowStride, buffer.limit() - offset)
            buffer.get(row, 0, len)
            System.arraycopy(row, 0, luma, r * width, minOf(width, len))
        }
    }
    return when (image.imageInfo.rotationDegrees) {
        90 -> QrPayload.decodeLuminance(rotateLuma(luma, width, height, true), height, width)
        270 -> QrPayload.decodeLuminance(rotateLuma(luma, width, height, false), height, width)
        180 -> QrPayload.decodeLuminance(rotateLuma(rotateLuma(luma, width, height, true), height, width, true), width, height)
        else -> QrPayload.decodeLuminance(luma, width, height)
    }
}

@Volatile
private var lastDecodeAt: Long = 0L

private fun rotateLuma(src: ByteArray, w: Int, h: Int, clockwise: Boolean): ByteArray {
    val out = ByteArray(w * h)
    for (y in 0 until h) {
        for (x in 0 until w) {
            val v = src[y * w + x]
            if (clockwise) {
                // (x, y) -> (h - 1 - y, x) in an h x w image
                out[x * h + (h - 1 - y)] = v
            } else {
                out[(w - 1 - x) * h + y] = v
            }
        }
    }
    return out
}

private fun Context.findLifecycleOwner(): LifecycleOwner? {
    var ctx: Context? = this
    while (ctx is ContextWrapper) {
        if (ctx is LifecycleOwner) return ctx
        ctx = ctx.baseContext
    }
    return null
}
