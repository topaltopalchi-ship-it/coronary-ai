package com.coronaryai.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DicomGrayscaleTransformTest {
    private fun meta(c:List<Double> = emptyList(), w:List<Double> = emptyList(), slope:Double=1.0, intercept:Double=0.0, fn:String="LINEAR", lut:Boolean=false, modalityLut:Boolean=false)=
        DicomCineMetadata("1.2.840.10008.1.2.1",1,1,1,1,"MONOCHROME2",8,8,0,null,emptyList(),emptyList(),null,null,null,null,null,
            windowCenters=c,windowWidths=w,rescaleSlope=slope,rescaleIntercept=intercept,voiLutFunction=fn,voiLutSequencePresent=lut,modalityLutSequencePresent=modalityLut)

    @Test fun linearWindowUsesDICOMThresholds() {
        val m=meta(listOf(128.0),listOf(256.0))
        assertEquals(0,DicomGrayscaleTransform.toGray(0,0,255,m,false))
        assertEquals(128,DicomGrayscaleTransform.toGray(128,0,255,m,false))
        assertEquals(255,DicomGrayscaleTransform.toGray(255,0,255,m,false))
    }
    @Test fun exactAndSigmoidFunctionsMapTheirCentersToMidGray() {
        assertEquals(128,DicomGrayscaleTransform.toGray(100,0,255,meta(listOf(100.0),listOf(200.0),fn="LINEAR_EXACT"),false))
        assertEquals(128,DicomGrayscaleTransform.toGray(100,0,255,meta(listOf(100.0),listOf(50.0),fn="SIGMOID"),false))
    }
    @Test fun modalityRescalePrecedesVoiAndMonochromeOneInvertsAfterward() {
        val m=meta(listOf(20.0),listOf(20.0),2.0,-20.0)
        assertEquals(134,DicomGrayscaleTransform.toGray(20,0,255,m,false))
        assertEquals(121,DicomGrayscaleTransform.toGray(20,0,255,m,true))
    }
    @Test fun storedRangeFallbackRemainsAvailableWithoutWindowMetadata() {
        assertEquals(128,DicomGrayscaleTransform.toGray(128,0,255,meta(),false))
    }
    @Test fun rejectsIncompleteWindowAndUnimplementedLutSequence() {
        assertThrows(IllegalArgumentException::class.java) { DicomGrayscaleTransform.toGray(1,0,255,meta(listOf(1.0)),false) }
        assertThrows(IllegalArgumentException::class.java) { DicomGrayscaleTransform.toGray(1,0,255,meta(lut=true),false) }
        assertThrows(IllegalArgumentException::class.java) { DicomGrayscaleTransform.toGray(1,0,255,meta(modalityLut=true),false) }
    }
}
