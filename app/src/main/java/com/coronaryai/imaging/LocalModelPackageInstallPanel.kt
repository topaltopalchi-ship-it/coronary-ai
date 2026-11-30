package com.coronaryai.imaging

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Local-only model package import and explicit research-runtime load.
 * Loading checks tensor metadata but does not run inference or enable clinical interpretation.
 */
@Composable
fun LocalModelPackageInstallPanel(onRuntimeLoaded: (LocalModelRuntime, LocalModelDescriptor) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runtime = remember { LocalModelRuntime(TensorFlowLiteLocalEngine(numThreads = 2)) }
    val latestOnRuntimeLoaded by rememberUpdatedState(onRuntimeLoaded)
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf("بسته مدل پژوهشی را از حافظه گوشی یا USB انتخاب کنید.")
    }
    var runtimeStatus by remember { mutableStateOf("هیچ مدلی در موتور بارگذاری نشده است.") }
    var selectedPackagePath by remember { mutableStateOf<String?>(null) }

    DisposableEffect(runtime) {
        onDispose { runtime.close() }
    }

    LaunchedEffect(Unit) {
        val existing = withContext(Dispatchers.IO) {
            LocalModelPackageRepository.listVerified(File(context.filesDir, "local-models"))
        }
        selectedPackagePath = existing.firstOrNull()?.file?.parentFile?.absolutePath
        if (existing.isNotEmpty()) {
            status = "یک بسته نصب‌شده با موفقیت دوباره بررسی شد: " +
                "${existing.first().descriptor.modelId} نسخه ${existing.first().descriptor.version}"
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                status = "در حال بررسی بسته محلی..."
                val outcome = withContext(Dispatchers.IO) {
                    try {
                        require(uri.scheme == "content" &&
                            uri.authority in LOCAL_DOCUMENT_AUTHORITIES
                        ) {
                            "فقط حافظه محلی و USB پشتیبانی می‌شوند؛ منابع ابری رد شدند."
                        }
                        val input = context.contentResolver.openInputStream(uri)
                            ?: error("فایل انتخاب‌شده قابل خواندن نیست.")
                        when (val installResult = LocalModelPackageInstaller.install(
                            archive = input,
                            privateModelRoot = File(context.filesDir, "local-models")
                        )) {
                            is LocalModelPackageInstallResult.Installed ->
                                Pair(
                                    "بسته ${installResult.model.descriptor.modelId} نسخه " +
                                        "${installResult.model.descriptor.version} نصب و SHA-256 آن تأیید شد. " +
                                        "برای بارگذاری پژوهشی، دکمه بعدی را بزنید.",
                                    installResult.model.file.parentFile?.absolutePath
                                )
                            is LocalModelPackageInstallResult.Rejected ->
                                Pair("بسته رد شد: ${installResult.reason}", null)
                        }
                    } catch (failure: Exception) {
                        Pair("نصب انجام نشد: " + (failure.message ?: "خطای نامشخص"), null)
                    }
                }
                status = outcome.first
                if (outcome.second != null) selectedPackagePath = outcome.second
                busy = false
            }
        }
    }

    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("نصب و مدیریت مدل آفلاین", style = MaterialTheme.typography.titleMedium)
            Text(
                "قالب ZIP شامل manifest.json و فایل TFLite است. فقط منابع محلی مجازند. " +
                    "بارگذاری مدل صرفاً آزمون سازگاری فنی است؛ تشخیص و تفسیر بالینی فعال نیست.",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
                enabled = !busy
            ) {
                Text(if (busy) "در حال بررسی..." else "انتخاب بسته از حافظه یا USB")
            }
            Button(
                onClick = {
                    val path = selectedPackagePath ?: return@Button
                    scope.launch {
                        busy = true
                        runtimeStatus = "در حال بررسی و بارگذاری مدل..."
                        val loadResult = withContext(Dispatchers.IO) {
                            LocalModelPackageRepository.loadIntoRuntime(File(path), runtime)
                        }
                        runtimeStatus = when (loadResult) {
                            is ModelVerificationResult.Verified -> {
                                latestOnRuntimeLoaded(runtime, loadResult.model.descriptor)
                                "مدل ${loadResult.model.descriptor.modelId} نسخه " +
                                    "${loadResult.model.descriptor.version} در موتور محلی بارگذاری شد؛ " +
                                    "موتور پژوهشی برای تحلیل فنی فریم آماده است، اما خروجی تشخیصی فعال نیست."
                            }
                            is ModelVerificationResult.Rejected ->
                                "بارگذاری رد شد: ${loadResult.reason}"
                        }
                        busy = false
                    }
                },
                enabled = !busy && selectedPackagePath != null
            ) {
                Text("بارگذاری فنی مدل پژوهشی")
            }
            Text(status, style = MaterialTheme.typography.bodySmall)
            Text(runtimeStatus, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private val LOCAL_DOCUMENT_AUTHORITIES = setOf(
    "com.android.externalstorage.documents",
    "com.android.providers.media.documents",
    "com.android.providers.downloads.documents",
    "media"
)
