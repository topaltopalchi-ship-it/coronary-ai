package com.coronaryai
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.coronaryai.domain.CatheterFrench
import com.coronaryai.domain.CalibrationResult
import com.coronaryai.domain.CatheterCalibration

class MainActivity : ComponentActivity() {
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  setContent { CoronaryAiApp() }
 }
}
@Composable
private fun CoronaryAiApp() {
 MaterialTheme(colorScheme = darkColorScheme()) {
  var french by remember { mutableStateOf(CatheterFrench.F6) }
  var pixels by remember { mutableStateOf("40") }
  var calibration by remember { mutableStateOf<CalibrationResult?>(null) }
  Scaffold { padding ->
   Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
    Text("CORONARY AI", style = MaterialTheme.typography.headlineMedium)
    Text("دستیار آفلاین آنژیوگرافی و تصمیم‌یار PCI", style = MaterialTheme.typography.titleMedium)
    ElevatedCard {
     Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Text("کالیبراسیون با کاتتر", style = MaterialTheme.typography.titleLarge)
      Text("سایز کاتتر (پیش‌فرض ۶ فرنچ)")
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
       CatheterFrench.entries.forEach { size ->
        FilterChip(selected = french == size, onClick = { french = size; calibration = null }, label = { Text(size.label) })
       }
      }
      OutlinedTextField(value = pixels, onValueChange = { pixels = it.filter(Char::isDigit); calibration = null }, label = { Text("قطر کاتتر در تصویر (پیکسل)") }, singleLine = true)
      Button(onClick = { calibration = pixels.toDoubleOrNull()?.let { CatheterCalibration.calculate(french, it) } }) { Text("محاسبه مقیاس") }
      calibration?.let {
       Text("مقیاس نظری: %.5f میلی‌متر بر پیکسل".format(it.mmPerPixel))
       Text("مرجع: قطر خارجی نامی ${french.label} = ${french.outerDiameterMm} mm")
       Text("این نتیجه فقط پس از کنترل کیفیت تصویر و تأیید متخصص قابل استفاده است.")
      }
     }
    }
    ElevatedCard {
     Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("ماژول‌های در حال توسعه", style = MaterialTheme.typography.titleLarge)
      Text("• دریافت تصویر از دوربین و فایل محلی")
      Text("• تحلیل عروق کرونر و تشخیص عوارض")
      Text("• دستیار استراتژی PCI با لحاظ شرایط بیمار")
      Text("• ثبت اقدامات، گزارش PDF و چاپ")
      Text("• توسعه آینده برای اتصال مستقیم به تصویر دستگاه آنژیوگرافی")
     }
    }
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = MaterialTheme.shapes.medium) {
     Text("نسخه پایه آزمایشی است؛ مدل تشخیصی اعتبارسنجی‌شده ندارد و برای تصمیم‌گیری یا هدایت درمان بیمار قابل استفاده نیست. یافته‌ها و اقدامات باید توسط متخصص تأیید شوند.", Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
    }
    Text("پردازش محلی؛ بدون نیاز به اتصال اینترنت در زمان اجرا", style = MaterialTheme.typography.bodySmall)
   }
  }
 }
}
