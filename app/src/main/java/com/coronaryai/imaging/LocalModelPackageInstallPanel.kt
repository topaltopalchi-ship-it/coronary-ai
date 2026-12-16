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
 * Local-only model package import. A verified package is loaded automatically
 * into the research runtime; loading does not run inference or enable clinical interpretation.
 */
@Composable
fun LocalModelPackageInstallPanel(
    visible: Boolean = true,
    onRuntimeLoaded: (LocalModelRuntime, LocalModelDescriptor, CoronarySegmentationSpec) -> Unit = { _, _, _ -> }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val runtime = remember { LocalModelRuntime(TensorFlowLiteLocalEngine(numThreads = 2)) }
    val latestOnRuntimeLoaded by rememberUpdatedState(onRuntimeLoaded)
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf("برای شروع، بسته مدل پژوهشی معتبر را از حافظه گوشی یا USB انتخاب کنید.")
    }
    var runtimeStatus by remember { mutableStateOf("مدل محلی هنوز بارگذاری نشده است.") }

    DisposableEffect(runtime) {
        onDispose { runtime.close() }
    }

    LaunchedEffect(Unit) {
        busy = true
        try {
            val existing = withContext(Dispatchers.IO) {
                LocalModelPackageRepository.listVerified(File(context.filesDir, "local-models"))
            }
            val installed = existing.firstOrNull()
            if (installed == null) {
                status = "بسته مدل معتبری در حافظه خصوصی برنامه پیدا نشد."
            } else {
                status = "بسته نصب‌شده دوباره بررسی شد: ${installed.descriptor.modelId} نسخه ${installed.descriptor.version}"
                val loadResult = withContext(Dispatchers.IO) {
                    LocalModelPackageRepository.loadIntoRuntime(installed.file.parentFile!!, runtime)
                }
                when (loadResult) {
                    is ModelVerificationResult.Verified -> {
                        val semantic = LocalModelPackageRepository.readSegmentationSpec(installed.file.parentFile!!)
                        if (semantic is CoronarySegmentationSpecResult.Accepted) {
                            latestOnRuntimeLoaded(runtime, loadResult.model.descriptor, semantic.spec)
                            runtimeStatus = "مدل و نقشه کلاس‌های نسخه‌دار بارگذاری شدند؛ تحلیل فقط پژوهشی است."
                        } else {
                            runtimeStatus = "مدل بارگذاری شد، اما نقشه معنایی معتبر ندارد؛ تحلیل عروقی غیرفعال است."
                        }
                    }
                    is ModelVerificationResult.Rejected -> {
                        runtimeStatus = "بارگذاری خودکار رد شد: ${loadResult.reason}"
                    }
                }
            }
        } catch (failure: Exception) {
            status = "بررسی بسته نصب‌شده انجام نشد: ${failure.message ?: "خطای نامشخص"}"
        } finally {
            busy = false
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                busy = true
                status = "در حال بررسی و نصب بسته محلی..."
                try {
                    val installResult = withContext(Dispatchers.IO) {
                        require(uri.scheme == "content" &&
                            uri.authority in LOCAL_DOCUMENT_AUTHORITIES
                        ) {
                            "فقط حافظه محلی و USB پشتیبانی می‌شوند؛ منابع ابری رد شدند."
                        }
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            LocalModelPackageInstaller.install(
                                archive = input,
                                privateModelRoot = File(context.filesDir, "local-models")
                            )
                        } ?: error("فایل انتخاب‌شده قابل خواندن نیست.")
                    }
                    when (installResult) {
                        is LocalModelPackageInstallResult.Installed -> {
                            val installed = installResult.model
                            status = "بسته ${installed.descriptor.modelId} نسخه ${installed.descriptor.version} نصب و SHA-256 آن تأیید شد."
                            runtimeStatus = "بارگذاری خودکار مدل پژوهشی در حال انجام است..."
                            val loadResult = withContext(Dispatchers.IO) {
                                LocalModelPackageRepository.loadIntoRuntime(installed.file.parentFile!!, runtime)
                            }
                            when (loadResult) {
                                is ModelVerificationResult.Verified -> {
                                    val semantic = LocalModelPackageRepository.readSegmentationSpec(installed.file.parentFile!!)
                                    if (semantic is CoronarySegmentationSpecResult.Accepted) {
                                        latestOnRuntimeLoaded(runtime, loadResult.model.descriptor, semantic.spec)
                                        runtimeStatus = "مدل و نقشه کلاس‌های نسخه‌دار بارگذاری شدند؛ تحلیل فقط پژوهشی است."
                                    } else {
                                        runtimeStatus = "مدل نصب و بارگذاری شد، اما نقشه معنایی معتبر ندارد؛ تحلیل عروقی غیرفعال است."
                                    }
                                }
                                is ModelVerificationResult.Rejected -> {
                                    runtimeStatus = "بسته نصب شد اما بارگذاری رد شد: ${loadResult.reason}"
                                }
                            }
                        }
                        is LocalModelPackageInstallResult.Rejected -> {
                            status = "بسته رد شد: ${installResult.reason}"
                        }
                    }
                } catch (failure: Exception) {
                    status = "نصب یا بارگذاری انجام نشد: ${failure.message ?: "خطای نامشخص"}"
                } finally {
                    busy = false
                }
            }
        }
    }

    if (visible) {
        ElevatedCard(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("مدل آفلاین و بارگذاری خودکار", style = MaterialTheme.typography.titleMedium)
                Text(
                    "قالب ZIP شامل manifest.json و فایل TFLite است. فقط منابع محلی مجازند. پس از انتخاب بسته، اعتبارسنجی، نصب و بارگذاری فنی خودکار انجام می‌شود؛ این کار به معنی اعتبار بالینی مدل نیست.",
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
                    enabled = !busy
                ) {
                    Text(if (busy) "در حال پردازش..." else "انتخاب بسته مدل از حافظه یا USB")
                }
                Text(status, style = MaterialTheme.typography.bodySmall)
                Text(runtimeStatus, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private val LOCAL_DOCUMENT_AUTHORITIES = setOf(
    "com.android.externalstorage.documents",
    "com.android.providers.media.documents",
    "com.android.providers.downloads.documents",
    "media"
)
