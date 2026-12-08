package com.coronaryai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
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
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        status = if (granted) {
            "دسترسی دوربین فعال شد؛ در حال آماده‌سازی دوربین…"
        } else {
            "مجوز دوربین داده نشد. برای اسکن، دسترسی دوربین را از تنظیمات برنامه فعال کنید."
        }
    }

    // Refresh permission state when the user returns from Android Settings.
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

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("CORONARY AI", style = MaterialTheme.typography.headlineMedium)
            Text("اسکنر تصویری آنژیوگرافی — نسخه اولیه")

            if (hasPermission) {
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener({
                            try {
                                val provider = cameraProviderFuture.get()
                                val preview = Preview.Builder().build().also {
                                    it.surfaceProvider = previewView.surfaceProvider
                                }
                                val capture = ImageCapture.Builder()
                                    .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                                    .build()
                                imageCapture = capture
                                provider.unbindAll()
                                provider.bindToLifecycle(
                                    activity,
                                    CameraSelector.DEFAULT_BACK_CAMERA,
                                    preview,
                                    capture
                                )
                                status = "دوربین آماده است"
                            } catch (e: Exception) {
                                imageCapture = null
                                status = "خطا در راه‌اندازی دوربین: ${e.localizedMessage ?: "نامشخص"}"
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
                ) {
                    Text("فعال‌کردن دسترسی دوربین")
                }
            }

            Text(status, style = MaterialTheme.typography.bodyMedium)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = hasPermission && imageCapture != null,
                    onClick = {
                        val capture = imageCapture ?: return@Button
                        val output = File(context.cacheDir, "scan_${System.currentTimeMillis()}.jpg")
                        val options = ImageCapture.OutputFileOptions.Builder(output).build()
                        capture.takePicture(
                            options,
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                                    status = "تصویر موقت ثبت شد؛ هنوز تحلیل پزشکی روی آن انجام نمی‌شود."
                                    Toast.makeText(
                                        context,
                                        "تصویر در حافظه موقت برنامه ثبت شد.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }

                                override fun onError(exception: ImageCaptureException) {
                                    status = "ثبت تصویر ناموفق بود: ${exception.message}"
                                }
                            }
                        )
                    }
                ) {
                    Text("ثبت تصویر")
                }
            }

            Text(
                "کالیبراسیون مرجع: کاتتر ۶ فرنچ = ۲ میلی‌متر (در مرحله بعدی اسکن)",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "پردازش محلی؛ بدون ارسال تصویر به فضای ابری",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
