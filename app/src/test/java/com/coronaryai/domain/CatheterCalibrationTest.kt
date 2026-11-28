package com.coronaryai.domain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
class CatheterCalibrationTest {
 @Test fun sixFrenchReferenceDiameterIsExactlyTwoMillimeters() {
  assertEquals(2.0, CatheterFrench.F6.outerDiameterMm, 1e-9)
 }
 @Test fun sixFrenchAtFortyPixelsProducesPointZeroFiveMmPerPixel() {
  val result = CatheterCalibration.calculate(CatheterFrench.F6, 40.0)
  assertEquals(0.05, result!!.mmPerPixel, 1e-9)
  assertEquals(2.0, result.referenceDiameterMm, 1e-9)
 }
 @Test fun imagePixelsConvertToMillimetersUsingCalibratedScale() {
  val result = CatheterCalibration.calculate(CatheterFrench.F6, 40.0)!!
  assertEquals(3.0, CatheterCalibration.pixelsToMillimeters(60.0, result)!!, 1e-9)
 }
 @Test fun invalidPixelDiameterIsRejected() {
  assertNull(CatheterCalibration.calculate(CatheterFrench.F6, 0.0))
  assertNull(CatheterCalibration.calculate(CatheterFrench.F6, -1.0))
  assertNull(CatheterCalibration.calculate(CatheterFrench.F5, Double.NaN))
 }
 @Test fun frenchNominalDiametersAreCorrect() {
  assertEquals(5.0 / 3.0, CatheterFrench.F5.outerDiameterMm, 1e-9)
  assertEquals(2.0, CatheterFrench.F6.outerDiameterMm, 1e-9)
  assertEquals(7.0 / 3.0, CatheterFrench.F7.outerDiameterMm, 1e-9)
 }
}
