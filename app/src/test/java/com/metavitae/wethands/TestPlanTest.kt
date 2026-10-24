package com.metavitae.wethands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TestPlanTest {
    private fun step(code: String) = TestPlan.STEPS.first { it.code == code }
    private fun judge(code: String) = TestPlan.Judge(step(code), 0, 1080, 2400f / 1080)

    @Test fun pointPassesAfterHoldingInside() {
        val j = judge("P1")
        assertNull(j.see(TestPlan.Seen(100, P(0.1f, 0.1f))))
        assertNull(j.see(TestPlan.Seen(200, P(0.5f, 0.5f))))
        assertNull(j.see(TestPlan.Seen(900, P(0.52f, 0.5f))))
        val r = j.see(TestPlan.Seen(1300, P(0.5f, 0.51f)))
        assertEquals(true, r?.pass)
    }

    @Test fun pointLeavingResetsTheHold() {
        val j = judge("P1")
        j.see(TestPlan.Seen(0, P(0.5f, 0.5f)))
        j.see(TestPlan.Seen(800, P(0.9f, 0.9f)))
        assertNull(j.see(TestPlan.Seen(1200, P(0.5f, 0.5f))))
        assertEquals(true, j.see(TestPlan.Seen(2300, P(0.5f, 0.5f)))?.pass)
    }

    @Test fun tapInsideAndOutside() {
        val hit = judge("T1").see(TestPlan.Seen(500, null, "TAP", P(0.76f, 0.3f)))
        assertEquals(true, hit?.pass); assert(hit!!.missPx in 1..30)
        assertEquals(false, judge("T1").see(TestPlan.Seen(500, null, "TAP", P(0.2f, 0.8f)))?.pass)
        assertEquals("BACK", judge("T1").see(TestPlan.Seen(500, null, "BACK"))?.got)
    }

    @Test fun pageAndSigns() {
        assertEquals(true, judge("S1").see(TestPlan.Seen(500, null, "UP"))?.pass)
        assertEquals(false, judge("S1").see(TestPlan.Seen(500, null, "DOWN"))?.pass)
        assertEquals(true, judge("C1").see(TestPlan.Seen(500, null, "CAST"))?.pass)
        assertEquals(false, judge("H1").see(TestPlan.Seen(500, null, "BACK"))?.pass)
    }

    @Test fun restCountsStrays() {
        val quiet = judge("R1")
        for (t in 0L..19_900L step 100) assertNull(quiet.see(TestPlan.Seen(t, P(0.5f, 0.5f))))
        assertEquals(true, quiet.see(TestPlan.Seen(20_000, null))?.pass)
        val busy = judge("R1")
        busy.see(TestPlan.Seen(5_000, null, "BACK"))
        val r = busy.see(TestPlan.Seen(20_000, null))
        assertEquals(false, r?.pass); assertEquals(1, r?.strays)
    }

    @Test fun tapThenRelax() {
        val j = judge("R2")
        assertNull(j.see(TestPlan.Seen(1_000, null, "TAP", P(0.5f, 0.41f))))
        assertNull(j.see(TestPlan.Seen(6_000, null)))
        assertEquals(true, j.see(TestPlan.Seen(11_000, null))?.pass)
        val k = judge("R2")
        k.see(TestPlan.Seen(1_000, null, "TAP", P(0.5f, 0.41f)))
        k.see(TestPlan.Seen(2_000, null, "UP"))
        assertEquals(false, k.see(TestPlan.Seen(11_000, null))?.pass)
    }

    @Test fun nothingDoneTimesOut() {
        assertEquals("timed out", judge("S2").see(TestPlan.Seen(20_000, null))?.got)
    }

    @Test fun codesAreUnique() = assertEquals(TestPlan.STEPS.size, TestPlan.STEPS.map { it.code }.toSet().size)
}
