package com.coronaryai

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { ScannerScreen() } }
    }
}

@Composable
private fun ScannerScreen() {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var status by remember { mutableStateOf("برای شروع، دسترسی دوربین را بررسی کنید.") }
    var analysis by remember { mutableStateOf("هنوز تصویری تحلیل نشده است.") }
    var overlay by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    val worker = remember { Executors.newSingleThreadExecutor() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val engineRef = remember { AtomicReference<StenozOnnxEngine?>(null) }

    fun analyze(bitmap: Bitmap, label: String) {
        if (busy) return
        busy = true
        status = "در حال اجرای دو مدل روی تصویر؛ پردازش محلی است…"
        worker.execute {
            var resized: Bitmap? = null
            try {
                val largest = max(bitmap.width, bitmap.height)
                val input = if (largest > 1024) {
                    val ratio = 1024f / largest.toFloat()
                    Bitmap.createScaledBitmap(
                        bitmap,
                        (bitmap.width * ratio).toInt().coerceAtLeast(1),
                        (bitmap.height * ratio).toInt().coerceAtLeast(1),
                        true
                    ).also { resized = it }
                } else bitmap

                var engine = engineRef.get()
                if (engine == null) {
                    val files = StenozModelAssets.install(context)
                    val created = StenozOnnxEngine(
                        files.getValue("stenosis_unet.onnx").absolutePath,
                        files.getValue("vessel_unet.onnx").absolutePath
                    )
                    if (!engineRef.compareAndSet(null, created)) created.close()
                    engine = engineRef.get()
                }
                val result = requireNotNull(engine).analyzeFrame(input)
                val renderedOverlay = ProbabilityOverlay.create(input, result.stenosis, result.vessels)
                val stenosisMax = result.stenosis.probabilities.maxOrNull() ?: 0f
                val vesselMax = result.vessels.probabilities.maxOrNull() ?: 0f
                val stenosisCount = result.stenosis.probabilities.count { it >= 0.5f }
                val vesselCount = result.vessels.probabilities.count { it >= 0.5f }
                val total = result.stenosis.probabilities.size.coerceAtLeast(1)
                val report = label + "\nابعاد تحلیل: " + result.stenosis.width + " × " +
                    result.stenosis.height +
                    "\nنقشه ضایعه: بیشینه احتمال " +
                    String.format(Locale.US, "%.3f", stenosisMax) +
                    "؛ پیکسل‌های بالاتر از ۰٫۵: " +
                    String.format(Locale.US, "%.1f", 100f * stenosisCount / total) + "٪" +
                    "\nنقشه رگ: بیشینه احتمال " +
                    String.format(Locale.US, "%.3f", vesselMax) +
                    "؛ پیکسل‌های بالاتر از ۰٫۵: " +
                    String.format(Locale.US, "%.1f", 100f * vesselCount / total) + "٪" +
                    "\nاین‌ها خروجی خام پژوهشی‌اند، نه درصد تنگی یا تشخیص پزشکی."
                mainHandler.post {
                    overlay?.recycle()
                    overlay = renderedOverlay
                    analysis = report
                    status = "اجرای هر دو مدل تمام شد؛ نقشه رنگی پژوهشی آماده است."
                    busy = false
                    resized?.recycle()
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            } catch (error: Exception) {
                mainHandler.post {
                    status = "اجرای مدل ناموفق بود: " +
                        (error.localizedMessage ?: error.javaClass.simpleName)
                    analysis = "این تصویر تحلیل نشد."
                    busy = false
                    resized?.recycle()
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
            }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                val bitmap = context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it)
                }
                if (bitmap == null) status = "خواندن تصویر انتخاب‌شده ناموفق بود."
                else analyze(bitmap, "تصویر انتخاب‌شده")
            } catch (error: Exception) {
                status = "بازکردن تصویر ناموفق بود: " +
                    (error.localizedMessage ?: "نامشخص")
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        status = if (granted) "دسترسی دوربین فعال شد؛ در حال آماده‌سازی دوربین…"
        else "مجوز دوربین داده نشد. دسترسی را از تنظیمات برنامه فعال کنید."
    }

    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasPermission =
                    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(worker) {
        onDispose {
            worker.execute { engineRef.getAndSet(null)?.close() }
            worker.shutdown()
        }
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("CORONARY AI", style = MaterialTheme.typography.headlineMedium)
            Text("تحلیل پژوهشی آنژیوگرافی — اجرای محلی روی گوشی")

            if (hasPermission) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val future = ProcessCameraProvider.getInstance(ctx)
                        future.addListener({
                            try {
                                val provider = future.get()
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val capture = ImageCapture.Builder()
                                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                                    .build()
                                imageCapture = capture
                                provider.unbindAll()
                                provider.bindToLifecycle(
                                    activity, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture
                                )
                                status = "دوربین آماده است"
                            } catch (error: Exception) {
                                imageCapture = null
                                status = "خطا در راه‌اندازی دوربین: " +
                                    (error.localizedMessage ?: "نامشخص")
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    }
                )
            } else {
                Text("برای نمایش تصویر زنده، مجوز دوربین لازم است.")
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }
                ) { Text("فعال‌کردن دسترسی دوربین") }
            }

            Text(status, style = MaterialTheme.typography.bodyMedium)
            overlay?.let { rendered ->
                Image(
                    bitmap = rendered.asImageBitmap(),
                    contentDescription = "نقشه احتمال پژوهشی؛ سبز: رگ، قرمز: احتمال ضایعه",
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentScale = ContentScale.Fit
                )
            }
            Text(analysis, style = MaterialTheme.typography.bodySmall)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = !busy,
                    onClick = { imagePicker.launch("image/*") }
                ) { Text("انتخاب تصویر") }

                Button(
                    modifier = Modifier.weight(1f),
                    enabled = hasPermission && imageCapture != null && !busy,
                    onClick = {
                        val capture = imageCapture ?: return@Button
                        val file = File(context.cacheDir, "scan_" +
                            System.currentTimeMillis() + ".jpg")
                        val options = ImageCapture.OutputFileOptions.Builder(file).build()
                        capture.takePicture(
                            options,
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                                    val bitmap = BitmapFactory.decodeFile(file.absolutePath)
                                    if (bitmap == null) {
                                        status = "ثبت شد، اما خواندن تصویر ناموفق بود."
                                    } else analyze(bitmap, "تصویر دوربین")
                                }
                                override fun onError(exception: ImageCaptureException) {
                                    status = "ثبت تصویر ناموفق بود: " + exception.message
                                }
                            }
                        )
                    }
                ) { Text("ثبت و تحلیل") }
            }

            Text(
                "فعلاً فقط نقشه احتمال خام دو مدل پژوهشی نمایش داده می‌شود؛ درصد تنگی، طول ضایعه، نام رگ یا توصیه درمانی تولید نمی‌شود.",
                style = MaterialTheme.typography.bodySmall
            )
            Text("پردازش محلی؛ تصویر به فضای ابری ارسال نمی‌شود.", style = MaterialTheme.typography.bodySmall)
        }
    }
}
