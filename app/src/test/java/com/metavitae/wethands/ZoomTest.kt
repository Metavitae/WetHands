package com.metavitae.wethands

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class ZoomTest {
    @Test fun noTurnIsTheSameSquare() =
        assertArrayEquals(intArrayOf(100, 50, 300), Zoom.rawSquare(0, 1280, 960, 100, 50, 300))

    // raw 1280 x 960 turned 270 (front camera held upright) = upright 960 x 1280
    @Test fun turnedSquareLandsOnTheSameSpot() {
        // upright top-left square 0,0,300 -> raw: x = 1 - uy, y = ux -> right edge of the raw picture, top
        assertArrayEquals(intArrayOf(980, 0, 300), Zoom.rawSquare(270, 1280, 960, 0, 0, 300))
        // 90: x = uy, y = 1 - ux -> left edge, bottom
        assertArrayEquals(intArrayOf(0, 660, 300), Zoom.rawSquare(90, 1280, 960, 0, 0, 300))
        assertArrayEquals(intArrayOf(980, 660, 300), Zoom.rawSquare(180, 1280, 960, 0, 0, 300))
    }

    @Test fun nearHandUsesTheWholePicture() =
        assertNull(Zoom.farSquare(960, 1280, floatArrayOf(0.3f, 0.3f, 0.6f, 0.5f), null))

    @Test fun farHandGetsAWideSquareThatStaysPut() {
        val box = floatArrayOf(0.45f, 0.45f, 0.52f, 0.5f)   // about 67 px of 960
        val sq = Zoom.farSquare(960, 1280, box, null)
        assertNotNull(sq)
        sq!!
        assert(sq[2] == 288)  // at least 0.3 of the short side
        assert(sq[0] in 315..325 && sq[1] in 458..468)  // centred on the hand
        // a little move keeps the same square (the tracker isn't thrown by a jumping picture)
        assertSame(sq, Zoom.farSquare(960, 1280, floatArrayOf(0.46f, 0.46f, 0.53f, 0.51f), sq))
        // a move to the edge of the square makes a new one
        val moved = Zoom.farSquare(960, 1280, floatArrayOf(0.6f, 0.45f, 0.67f, 0.5f), sq)
        assert(moved !== sq)
    }
}
