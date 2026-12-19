package com.idanplusil.tv.ui.vod

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextDirectionTest {

    @Test
    fun `the first letter decides, digits and punctuation do not`() {
        assertTrue(startsRightToLeft("פרק 1 - הסייחה"))
        assertTrue(startsRightToLeft("25 נק` לשנגון"))
        assertTrue(startsRightToLeft("\"הסדרתיים\""))
        assertFalse(startsRightToLeft("Kan Educational"))
        assertFalse(startsRightToLeft("NBA: מיאמי"))
        assertFalse(startsRightToLeft("17:10 - 18.12.26"))
        assertFalse(startsRightToLeft(""))
    }
}
