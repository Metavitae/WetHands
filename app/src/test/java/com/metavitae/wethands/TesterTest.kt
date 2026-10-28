package com.metavitae.wethands

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "New version in your Drive folder" shows only when the version the report brings back is really newer. */
class TesterTest {
    @Test fun newerVersions() {
        assertTrue(Tester.newer("0.67", "0.66"))
        assertTrue(Tester.newer("1.0", "0.99"))
        assertTrue(Tester.newer("0.66.1", "0.66"))
        assertFalse(Tester.newer("0.66", "0.66"))
        assertFalse(Tester.newer("0.65", "0.66"))
        assertFalse(Tester.newer("", "0.66"))
    }
}
