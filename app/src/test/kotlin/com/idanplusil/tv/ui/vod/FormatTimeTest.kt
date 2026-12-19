package com.idanplusil.tv.ui.vod

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTimeTest {
    @Test
    fun `minutes under an hour, hours above`() {
        assertEquals("0:00", formatTime(0))
        assertEquals("0:09", formatTime(9_999))
        assertEquals("12:05", formatTime(725_000))
        assertEquals("1:31:52", formatTime(5_512_000))
    }
}
