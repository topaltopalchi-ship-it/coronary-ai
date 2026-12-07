package com.coronaryai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.foundation.layout.height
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
import java.io.File

class MainActivity : ComponentActivity() {
    private val requestCamera = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) recreate()
        else Toast.makeText(this, "برای استفاده از اسکنر، دسترسی دوربین لازم است.", Toast.LENGTH_LONG).show()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestCamera.launch(Manifest.permission.CAMERA)
        }
        setContent { MaterialTheme { ScannerScreen() } }
    }
}

@Composable
private fun ScannerScreen() {
    val context = LocalContext.current
    val activity = context as ComponentActivity
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var status by remember { mutableStateOf("آماده‌سازی دوربین…") }
    val hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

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
                                provider.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, preview, capture)
                                status = "دوربین آماده است"
                            } catch (e: Exception) {
                                status = "خطا در راه‌اندازی دوربین: ${e.localizedMessage ?: "نامشخص"}"
                            }
                        }, ContextCompat.getMainExecutor(ctx))
                        previewView
                    }
                )
            } else {
                Text("برای نمایش تصویر زنده، مجوز دوربین را فعال کنید.")
            }
            Text(status, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = imageCapture != null,
                    onClick = {
                        val capture = imageCapture ?: return@Button
                        val output = File(context.cacheDir, "scan_${System.currentTimeMillis()}.jpg")
                        val options = ImageCapture.OutputFileOptions.Builder(output).build()
                        capture.takePicture(options, ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageSavedCallback {
                                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                                    status = "تصویر موقت ثبت شد؛ آماده اتصال به پردازش تصویر"
                                    Toast.makeText(context, "تصویر در حافظه موقت برنامه ثبت شد.", Toast.LENGTH_SHORT).show()
                                }
                                override fun onError(exception: ImageCaptureException) {
                                    status = "ثبت تصویر ناموفق بود: ${exception.message}"
                                }
                            })
                    }
                ) { Text("ثبت تصویر") }
            }
            Text("کالیبراسیون مرجع: کاتتر ۶ فرنچ = ۲ میلی‌متر (در مرحله بعدی اسکن)", style = MaterialTheme.typography.bodySmall)
            Text("پردازش محلی؛ بدون ارسال تصویر به فضای ابری", style = MaterialTheme.typography.bodySmall)
        }
    }
}
