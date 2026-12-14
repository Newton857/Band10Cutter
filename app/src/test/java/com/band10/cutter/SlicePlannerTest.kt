package com.band10.cutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlicePlannerTest {

    @Test
    fun `landscape HD_424 maps Xiaomi 15 screenshot width to 1040 and slices with overlap`() {
        val plan = SlicePlanner.planSlices(
            srcWidth = 1200,
            srcHeight = 2670,
            options = ProcessOptions(
                orientation = BandOrientation.LANDSCAPE_90,
                preset = QualityPreset.HD_424,
            ),
        )

        assertEquals(1040, plan.scaledWidth)
        assertEquals(424, plan.pageHeight)
        assertEquals(424, plan.outputWidth)
        assertEquals(1040, plan.outputHeight)
        assertTrue(plan.slices.size >= 5)

        // Verify 10% overlap between consecutive slices (except possibly the bottom-aligned last slice)
        val first = plan.slices[0]
        val second = plan.slices[1]
        assertEquals(0, first.top)
        assertEquals(424, first.bottom)
        assertTrue("Second slice must overlap first slice", second.top < first.bottom)

        // Last slice must end exactly at scaledHeight and have full pageHeight height
        val last = plan.slices.last()
        assertEquals(plan.scaledHeight, last.bottom)
        assertEquals(424, last.bottom - last.top)
    }

    @Test
    fun `landscape SAFE_212 outputs exact 212x520`() {
        val plan = SlicePlanner.planSlices(
            srcWidth = 1200,
            srcHeight = 2670,
            options = ProcessOptions(
                orientation = BandOrientation.LANDSCAPE_90,
                preset = QualityPreset.SAFE_212,
            ),
        )

        assertEquals(520, plan.scaledWidth)
        assertEquals(212, plan.pageHeight)
        assertEquals(212, plan.outputWidth)
        assertEquals(520, plan.outputHeight)
        assertTrue(plan.slices.size >= 5)
    }

    @Test
    fun `portrait HD_424 maps width to 424 and page height to 1040`() {
        val plan = SlicePlanner.planSlices(
            srcWidth = 1200,
            srcHeight = 2670,
            options = ProcessOptions(
                orientation = BandOrientation.PORTRAIT,
                preset = QualityPreset.HD_424,
            ),
        )

        assertEquals(424, plan.scaledWidth)
        assertEquals(1040, plan.pageHeight)
        assertEquals(1, plan.slices.size)
        assertEquals(0, plan.slices[0].top)
        assertEquals(plan.scaledHeight, plan.slices[0].bottom)
    }

    @Test
    fun `short image produces single slice without crash`() {
        val plan = SlicePlanner.planSlices(
            srcWidth = 1000,
            srcHeight = 300,
            options = ProcessOptions(
                orientation = BandOrientation.LANDSCAPE_90,
                preset = QualityPreset.HD_424,
            ),
        )

        assertEquals(1, plan.slices.size)
        assertEquals(0, plan.slices[0].top)
        assertEquals(plan.scaledHeight, plan.slices[0].bottom)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non-positive dimensions throw IllegalArgumentException`() {
        SlicePlanner.planSlices(0, 100, ProcessOptions())
    }
}
