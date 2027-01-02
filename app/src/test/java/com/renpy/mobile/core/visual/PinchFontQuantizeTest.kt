package com.renpy.mobile.core.visual

import com.renpy.mobile.ui.quantizePinchFontSp
import org.junit.Assert.assertEquals
import org.junit.Test

class PinchFontQuantizeTest {
    @Test
    fun pinchesQuantizeToHalfSpAndClampBounds() {
        assertEquals(14.5f, quantizePinchFontSp(14.26f, 6f, 72f), 0.001f)
        assertEquals(15f, quantizePinchFontSp(14.76f, 6f, 72f), 0.001f)
        assertEquals(6f, quantizePinchFontSp(2f, 6f, 72f), 0.001f)
        assertEquals(72f, quantizePinchFontSp(120f, 6f, 72f), 0.001f)
        assertEquals(12f, quantizePinchFontSp(Float.NaN, 12f, 72f), 0.001f)
    }
}
