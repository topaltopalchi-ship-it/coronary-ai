package com.coronaryai

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.coronaryai.camera.CapturedFrame
import com.coronaryai.domain.CalibrationResult
import com.coronaryai.domain.DiameterStenosisCalculator
import com.coronaryai.domain.DiameterStenosisEstimate
import com.coronaryai.domain.DiameterStenosisRejection
import com.coronaryai.domain.FrameCalibration
import com.coronaryai.domain.ImageQuality
import com.coronaryai.domain.MeasurementStatus
import com.coronaryai.domain.VesselMeasurementCalculator
import java.util.Locale

@Composable
internal fun DiameterStenosisPanel(
    frame: CapturedFrame?,
    calibration: CalibrationResult?,
    imageQuality: ImageQuality,
    geometryConfirmed: Boolean,
    referencePixels: String,
    onReferencePixelsChange: (String) -> Unit,
    minimumLumenPixels: String,
    onMinimumLumenPixelsChange: (String) -> Unit
) {
    var estimate by remember(
        frame?.id, frame?.bitmap, calibration, imageQuality, geometryConfirmed,
        referencePixels, minimumLumenPixels
    ) { mutableStateOf<DiameterStenosisEstimate?>(null) }

    val referenceValue = referencePixels.toDoubleOrNull()
    val lumenValue = minimumLumenPixels.toDoubleOrNull()
    val canCalculate = frame?.quantitativeMeasurementAllowed == true && calibration != null &&
        referenceValue?.let { it.isFinite() && it > 0.0 } == true &&
        lumenValue?.let { it.isFinite() && it > 0.0 } == true

    ElevatedCard {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("۳. برآورد عددی تنگی قطر", style = MaterialTheme.typography.titleLarge)
            Text(
                "دو قطر را به‌صورت دستی از همین فریم اندازه‌گیری کنید. هر دو مقدار با کالیبراسیون فعلی و کنترل‌های کیفیت و هندسه محاسبه می‌شوند.",
                style = MaterialTheme.typography.bodySmall
            )
            if (frame != null && !frame.quantitativeMeasurementAllowed) {
                Text(
                    "محاسبه غیرفعال است: چرخش و هندسه فریم ویدئویی هنوز اعتبارسنجی نشده است.",
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            OutlinedTextField(
                value = referencePixels,
                onValueChange = onReferencePixelsChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("قطر مرجع رگ (px)") },
                singleLine = true
            )
            OutlinedTextField(
                value = minimumLumenPixels,
                onValueChange = onMinimumLumenPixelsChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("حداقل قطر مجرای رگ (px)") },
                singleLine = true
            )
            Text(
                "فریم: ${frame?.id ?: "ثبت نشده"}",
                style = MaterialTheme.typography.bodySmall
            )
            Button(
                enabled = canCalculate,
                onClick = {
                    val activeFrame = frame ?: return@Button
                    val activeCalibration = calibration ?: return@Button
                    val reference = VesselMeasurementCalculator.calculate(
                        vesselPixels = referenceValue ?: return@Button,
                        measurementFrameId = activeFrame.id,
                        frameCalibration = FrameCalibration(
                            frameId = activeFrame.id,
                            calibration = activeCalibration,
                            imageGeometryConfirmed = geometryConfirmed
                        ),
                        imageQuality = imageQuality
                    )
                    val lumen = VesselMeasurementCalculator.calculate(
                        vesselPixels = lumenValue ?: return@Button,
                        measurementFrameId = activeFrame.id,
                        frameCalibration = FrameCalibration(
                            frameId = activeFrame.id,
                            calibration = activeCalibration,
                            imageGeometryConfirmed = geometryConfirmed
                        ),
                        imageQuality = imageQuality
                    )
                    estimate = DiameterStenosisCalculator.calculate(reference, lumen)
                }
            ) { Text("محاسبه درصد تخمینی") }

            estimate?.let { result ->
                if (result.status == MeasurementStatus.ESTIMATED && result.percentage != null) {
                    Text(
                        String.format(Locale.US, "برآورد عددی تنگی قطر: %.1f%%", result.percentage),
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        "فقط محاسبهٔ ریاضی از دو اندازه‌گیری دستی است؛ درجه‌بندی بالینی یا پیشنهاد درمان ارائه نمی‌شود.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                } else {
                    Text("درصد قابل گزارش نیست.", color = MaterialTheme.colorScheme.error)
                    Text(
                        when (result.rejection) {
                            DiameterStenosisRejection.DIFFERENT_FRAME -> "دو اندازه‌گیری باید از یک فریم باشند."
                            DiameterStenosisRejection.REFERENCE_NOT_ESTIMATED -> "قطر مرجع قابل اندازه‌گیری نیست."
                            DiameterStenosisRejection.MINIMUM_LUMEN_NOT_ESTIMATED -> "حداقل قطر مجرا قابل اندازه‌گیری نیست."
                            DiameterStenosisRejection.INVALID_REFERENCE_DIAMETER -> "قطر مرجع نامعتبر است."
                            DiameterStenosisRejection.INVALID_MINIMUM_LUMEN_DIAMETER -> "حداقل قطر مجرا نامعتبر است."
                            DiameterStenosisRejection.LUMEN_EXCEEDS_REFERENCE -> "حداقل قطر مجرا از قطر مرجع بزرگ‌تر است."
                            null -> "ورودی‌ها و شرایط اندازه‌گیری را بررسی کنید."
                        },
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
