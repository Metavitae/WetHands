package com.metavitae.wethands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FullTest {
    private val day = 24L * 60 * 60 * 1000
    @Test fun sevenFreeDays() {
        val s = 1_000_000L
        assertEquals(7, Full.daysLeft(0L, s)); assertEquals(7, Full.daysLeft(s, s)); assertEquals(7, Full.daysLeft(s, s + day - 1))
        assertEquals(1, Full.daysLeft(s, s + 7 * day - 1)); assertEquals(0, Full.daysLeft(s, s + 7 * day)); assertEquals(0, Full.daysLeft(s, s + 400 * day))
    }
    @Test fun basicsAreNeverPaid() {
        for (a in listOf("BACK", "HOME", "VOL_UP", "VOL_DOWN", "SLEEP", "WAKE", "ZOOM_SMALL")) assertFalse(a, Full.paid(a, false))
        assertFalse("stopping the TV", Full.paid("CAST", true))
    }
    @Test fun theRestIsPaid() {
        for (a in listOf("CAST", "MAPS", "MIC", "ZOOM_BIG", "APP:HORNS", "APP:VULCAN", "APP:HANG")) assertTrue(a, Full.paid(a, false))
    }
    @Test fun everyLockedSignSaysItsName() {
        val signs = listOf("CAST", "MAPS", "MIC", "ZOOM_BIG", "APP:HORNS", "APP:LOOSE", "APP:VULCAN")
        assertEquals(signs.size, signs.map { Full.lockedText(it).first }.toSet().size)
        assertEquals(signs.size, signs.map { Full.lockedText(it).second }.toSet().size)
        for (a in signs) { assertTrue(a, Full.lockedText(a).first.endsWith("full Handloft")); assertTrue(a, Full.lockedText(a).second.endsWith("Handloft completo")) }
    }
}
