package com.band10.cutter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SlicePlannerTest {

    @Test
    fun `display mode BAND_LANDSCAPE_ROTATED_90 outputs 424x1040 and 212x520`() {
        val hd = ProcessOptions(
            displayMode = BandDisplayMode.BAND_LANDSCAPE_ROTATED_90,
            preset = QualityPreset.HD_424,
        )
        assertEquals(424, hd.outputWidth)
        assertEquals(1040, hd.outputHeight)

        val safe = ProcessOptions(
            displayMode = BandDisplayMode.BAND_LANDSCAPE_ROTATED_90,
            preset = QualityPreset.SAFE_212,
        )
        assertEquals(212, safe.outputWidth)
        assertEquals(520, safe.outputHeight)
    }

    @Test
    fun `display mode BAND_PORTRAIT_UNROTATED outputs 1040x424 and 520x212`() {
        val hd = ProcessOptions(
            displayMode = BandDisplayMode.BAND_PORTRAIT_UNROTATED,
            preset = QualityPreset.HD_424,
        )
        assertEquals(1040, hd.outputWidth)
        assertEquals(424, hd.outputHeight)

        val safe = ProcessOptions(
            displayMode = BandDisplayMode.BAND_PORTRAIT_UNROTATED,
            preset = QualityPreset.SAFE_212,
        )
        assertEquals(520, safe.outputWidth)
        assertEquals(212, safe.outputHeight)
    }

    @Test
    fun `initialFitWidthRegion fits width and preserves 520-212 aspect on Xiaomi 15 screenshot`() {
        val region = SlicePlanner.initialFitWidthRegion(srcWidth = 1200, srcHeight = 2670)
        assertEquals(0f, region.left, 0.0001f)
        assertEquals(1f, region.right, 0.0001f)
        assertEquals(0f, region.top, 0.0001f)

        val expectedHeightNorm = (1200f / SlicePlanner.CROP_ASPECT_RATIO) / 2670f
        assertEquals(expectedHeightNorm, region.bottom, 0.0001f)
        assertTrue(region.bottom < 0.25f)
    }

    @Test
    fun `initialFitWidthRegion centers short wide image vertically`() {
        val region = SlicePlanner.initialFitWidthRegion(srcWidth = 1600, srcHeight = 300)
        assertEquals(0f, region.left, 0.0001f)
        assertEquals(1f, region.right, 0.0001f)
        assertTrue(region.height > 1.0f)
        assertEquals(0.5f, region.centerY, 0.0001f)
    }

    @Test
    fun `advanceRegion moves down with overlap and stops cleanly at bottom`() {
        var cur = SlicePlanner.initialFitWidthRegion(1200, 2670)
        val firstStep = SlicePlanner.advanceRegion(cur, overlapRatio = 0.12f)
        assertFalse(firstStep.reachedBottom)
        assertTrue(firstStep.nextRegion.top > cur.top)
        assertTrue("Consecutive frames should overlap", firstStep.nextRegion.top < cur.bottom)
        assertEquals(cur.height, firstStep.nextRegion.height, 0.0001f)

        var steps = 0
        var reached = false
        while (!reached && steps < 30) {
            val res = SlicePlanner.advanceRegion(cur, overlapRatio = 0.12f)
            cur = res.nextRegion
            reached = res.reachedBottom
            steps++
        }
        assertTrue(reached)
        assertEquals(1.0f, cur.bottom, 0.002f)

        val atEnd = SlicePlanner.advanceRegion(cur, overlapRatio = 0.12f)
        assertTrue(atEnd.reachedBottom)
        assertEquals(cur, atEnd.nextRegion)
    }

    @Test
    fun `planVerticalSlicesFromRegion preserves zoomed horizontal crop and covers full height`() {
        val zoomed = CropRegion(left = 0.15f, top = 0.20f, right = 0.85f, bottom = 0.34f)
        val slices = SlicePlanner.planVerticalSlicesFromRegion(zoomed, overlapRatio = 0.12f)

        assertTrue(slices.size >= 7)
        assertEquals(0f, slices.first().top, 0.0001f)
        assertEquals(1f, slices.last().bottom, 0.0001f)

        slices.forEach { s ->
            assertEquals(0.15f, s.left, 0.0001f)
            assertEquals(0.85f, s.right, 0.0001f)
            assertEquals(zoomed.height, s.height, 0.0001f)
        }
        for (i in 0 until slices.lastIndex) {
            assertTrue("Adjacent slices must overlap", slices[i + 1].top <= slices[i].bottom)
        }
    }

    @Test
    fun `planVerticalSlicesFromRegion handles tall region in one centered slice`() {
        val tall = SlicePlanner.initialFitWidthRegion(1600, 300)
        val slices = SlicePlanner.planVerticalSlicesFromRegion(tall, overlapRatio = 0.12f)
        assertEquals(1, slices.size)
        assertEquals(0.5f, slices[0].centerY, 0.0001f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `non-positive dimensions throw IllegalArgumentException`() {
        SlicePlanner.initialFitWidthRegion(0, 100)
    }
}
