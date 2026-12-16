package com.coronaryai.online

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

@Composable
fun CloudVisionTestPanel() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var workerUrl by remember { mutableStateOf("") }
    var accessToken by remember { mutableStateOf("") }
    var selectedImage by remember { mutableStateOf<Uri?>(null) }
    var externalProcessingApproved by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var resultText by remember { mutableStateOf("برای شروع، نشانی Worker و کلید دسترسی را وارد و یک تصویر آزمایشی انتخاب کنید.") }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> selectedImage = uri }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("آزمایش هوش مصنوعی آنلاین رایگان", style = MaterialTheme.typography.titleLarge)
            Text(
                "این بخش تصویر انتخابی را به Worker اختصاصی شما در Cloudflare می‌فرستد. فقط تصویر ساختگی، عمومی یا کاملاً بی‌نام‌ونشان و مجاز را انتخاب کنید. از تصاویر دارای نام، شماره پرونده، تاریخ تولد یا هر شناسه بیمار استفاده نکنید.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = workerUrl,
                onValueChange = { workerUrl = it.trim() },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("نشانی Worker (HTTPS)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri)
            )
            OutlinedTextField(
                value = accessToken,
                onValueChange = { accessToken = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("کلید دسترسی Worker") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation()
            )
            Button(
                onClick = { imagePicker.launch("image/*") },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy
            ) {
                Text(if (selectedImage == null) "انتخاب تصویر آزمایشی" else "تغییر تصویر")
            }
            Text(
                if (selectedImage == null) "هنوز تصویری انتخاب نشده است." else "تصویر انتخاب شده؛ فراداده فایل هنگام تبدیل به JPEG حذف می‌شود.",
                style = MaterialTheme.typography.bodySmall
            )
            Row {
                Checkbox(
                    checked = externalProcessingApproved,
                    onCheckedChange = { externalProcessingApproved = it },
                    enabled = !busy
                )
                Text(
                    "تأیید می‌کنم این تصویر ساختگی/عمومی یا بی‌نام‌ونشان است و مجوز ارسال آن به سرویس خارجی را دارم.",
                    modifier = Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(
                onClick = {
                    busy = true
                    resultText = "در حال ارسال تصویر آزمایشی و انتظار برای پاسخ..."
                    scope.launch {
                        resultText = try {
                            withContext(Dispatchers.IO) {
                                val uri = selectedImage ?: error("ابتدا تصویر را انتخاب کنید.")
                                val endpoint = workerUrl.trim().trimEnd('/')
                                require(endpoint.startsWith("https://")) { "نشانی Worker باید با https:// شروع شود." }
                                require(accessToken.length >= 24) { "کلید دسترسی واردشده معتبر به نظر نمی‌رسد." }
                                val imageDataUrl = encodeImage(decodeSampledBitmap(context, uri))
                                val connection = (URL("$endpoint/v1/vision").openConnection() as HttpURLConnection).apply {
                                    requestMethod = "POST"
                                    connectTimeout = 15_000
                                    readTimeout = 90_000
                                    doOutput = true
                                    setRequestProperty("Authorization", "Bearer $accessToken")
                                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                                    setRequestProperty("Cache-Control", "no-store")
                                }
                                try {
                                    val body = JSONObject().put("image", imageDataUrl).toString().toByteArray(Charsets.UTF_8)
                                    connection.outputStream.use { it.write(body) }
                                    val code = connection.responseCode
                                    val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                                    val responseBody = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                                    val parsed = runCatching { JSONObject(responseBody) }.getOrNull()
                                    if (code !in 200..299) {
                                        val reason = parsed?.optString("error")?.takeIf { it.isNotBlank() } ?: "HTTP $code"
                                        error("سرویس پاسخ خطا داد: $reason")
                                    }
                                    val result = parsed?.optJSONObject("result")
                                    val modelText = result?.optString("response")?.takeIf { it.isNotBlank() }
                                    modelText ?: parsed?.toString(2) ?: responseBody
                                } finally {
                                    connection.disconnect()
                                }
                            }
                        } catch (failure: Exception) {
                            "خطا: ${failure.message ?: "نامشخص"}"
                        } finally {
                            busy = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && selectedImage != null && externalProcessingApproved &&
                    workerUrl.startsWith("https://") && accessToken.length >= 24
            ) {
                Text(if (busy) "در حال تحلیل آزمایشی..." else "ارسال تصویر به هوش مصنوعی رایگان")
            }
            Text(resultText, style = MaterialTheme.typography.bodyMedium)
            Text(
                "خروجی این مدل صرفاً توصیف عمومی تصویر است و برای تشخیص، اندازه‌گیری تنگی، انتخاب استنت یا تصمیم درمانی معتبر نیست.",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

private fun decodeSampledBitmap(context: Context, uri: Uri): Bitmap {
    // Read the selected content URI once. Some Android document providers do not
    // reliably reopen the same URI stream for the bounds and decode passes.
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        ?: error("بازکردن فایل تصویر ناموفق بود؛ لطفاً تصویر را دوباره از حافظه گوشی انتخاب کنید.")

    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    require(bounds.outWidth > 0 && bounds.outHeight > 0) {
        "فایل انتخاب‌شده تصویر معتبر یا قابل‌خواندن نیست."
    }

    val maxSide = 1536
    var sampleSize = 1
    while (maxOf(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize) > maxSide) {
        sampleSize *= 2
    }
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSize
        inPreferredConfig = Bitmap.Config.RGB_565
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        ?: error("رمزگشایی تصویر ناموفق بود؛ لطفاً یک فایل JPG یا PNG معمولی انتخاب کنید.")
}

private fun encodeImage(source: Bitmap): String {
    val maxSide = 1536
    val scale = minOf(1f, maxSide.toFloat() / maxOf(source.width, source.height))
    val resized = if (scale < 1f) {
        Bitmap.createScaledBitmap(
            source,
            (source.width * scale).toInt().coerceAtLeast(1),
            (source.height * scale).toInt().coerceAtLeast(1),
            true
        )
    } else source
    return try {
        val output = ByteArrayOutputStream()
        check(resized.compress(Bitmap.CompressFormat.JPEG, 82, output)) { "تبدیل تصویر به JPEG ناموفق بود." }
        "data:image/jpeg;base64," + Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP)
    } finally {
        if (resized !== source && !resized.isRecycled) resized.recycle()
        if (!source.isRecycled) source.recycle()
    }
}
