package com.omnidev.workspace.ui.text

import androidx.compose.ui.text.style.TextDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class BaseTextDirectionTest {
    @Test fun resolvesEnglishAndDigitLeadingChromeWithoutChangingArabic() {
        assertEquals(TextDirection.Ltr, baseTextDirection("A little help."))
        assertEquals(TextDirection.Ltr, baseTextDirection("?Approve learned task"))
        assertEquals(TextDirection.Ltr, baseTextDirection("1 action ran"))
        assertEquals(TextDirection.Ltr, baseTextDirection("10:15:50"))
        assertEquals(TextDirection.Rtl, baseTextDirection("افتح الواتساب"))
        assertEquals(TextDirection.Rtl, baseTextDirection("الاسم:"))
        assertEquals(TextDirection.Content, baseTextDirection("12"))
    }
}
