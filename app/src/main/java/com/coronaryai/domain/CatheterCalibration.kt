package com.coronaryai.domain

enum class CatheterFrench(val label: String, val outerDiameterMm: Double) {
 F5("5F", 5.0 / 3.0), F6("6F", 2.0), F7("7F", 7.0 / 3.0)
}
data class CalibrationResult(val mmPerPixel: Double, val referenceDiameterMm: Double, val catheterPixels: Double)
object CatheterCalibration {
 fun calculate(size: CatheterFrench, catheterPixels: Double): CalibrationResult? {
  if (!catheterPixels.isFinite() || catheterPixels <= 0.0) return null
  return CalibrationResult(size.outerDiameterMm / catheterPixels, size.outerDiameterMm, catheterPixels)
 }
 fun pixelsToMillimeters(pixels: Double, result: CalibrationResult): Double? {
  if (!pixels.isFinite() || pixels < 0.0) return null
  return pixels * result.mmPerPixel
 }
}
