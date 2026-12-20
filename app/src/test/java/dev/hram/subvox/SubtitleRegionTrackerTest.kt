package dev.hram.subvox

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleRegionTrackerTest {
    private val profile = AlgorithmProfile.parse(JSONObject(
        File(System.getProperty("subvox.projectDir"), "src/main/assets/profiles/gta6.json").readText(),
    ))

    @Test
    fun recoversClippedLinesAndRejectsSideHudOnTheSameBaseline() {
        val hint = Region(0.0, 0.81, 0.46, 0.08)
        val tracker = SubtitleRegionTracker(profile, hint)
        val frame = Frame().apply {
            drawLine(35, 598, 19, 16)
            drawLine(517, 598, 15, 16)
            drawLine(580, 682, 10, 10)
        }

        assertEquals(0, tracker.update(frame).layout.lineCount)
        val result = tracker.update(frame)
        assertEquals(listOf(598, 682), result.layout.lines.map { it.top })
        assertTrue(result.layout.lines.last().objective)
        assertTrue(result.region.left > 480)
        assertTrue(result.region.right > hint.pixels(frame.width, frame.height).right)
        assertTrue(result.region.bottom > 691)
    }

    @Test
    fun retainsLearnedBoundsDuringAPauseAndIgnoresOneFrameNoise() {
        val tracker = SubtitleRegionTracker(profile, Region(0.3, 0.82, 0.4, 0.1))
        val dialogue = Frame().apply { drawLine(550, 630, 12, 16) }
        tracker.update(dialogue)
        val learned = tracker.update(dialogue).region
        repeat(5) {
            val blank = tracker.update(Frame())
            assertFalse(blank.layout.hasText)
            assertEquals(learned, blank.region)
        }
        val outlier = tracker.update(Frame().apply { drawLine(550, 550, 12, 16) })
        assertFalse(outlier.layout.hasText)
        assertEquals(learned, outlier.region)
    }

    @Test
    fun narrowsAfterRepeatedEvidenceAndStillSearchesForALowerRow() {
        val tracker = SubtitleRegionTracker(profile, Region(0.25, 0.56, 0.50, 0.08))
        val wide = Frame().apply { drawLine(450, 630, 34, 16) }
        tracker.update(wide)
        val original = tracker.update(wide).region
        val short = Frame().apply { drawLine(585, 630, 10, 16) }

        assertEquals(original, tracker.update(short).region)
        repeat(24) { tracker.update(short) }
        assertTrue(tracker.update(short).region.width < original.width)

        val objective = Frame().apply { drawLine(580, 682, 16, 10) }
        tracker.update(objective)
        val result = tracker.update(objective)
        assertEquals(1, result.layout.lineCount)
        assertTrue(result.layout.lines.single().objective)
        assertTrue(result.region.bottom > 691)
    }

    @Test
    fun keepsShortRepliesWithoutLearningSmallForegroundTextAboveThem() {
        val tracker = SubtitleRegionTracker(profile, Region(0.3, 0.77, 0.4, 0.17))
        val frame = Frame().apply {
            drawLine(632, 560, 2, 14)
            drawLine(632, 636, 2, 14)
        }
        tracker.update(frame)
        val result = tracker.update(frame)
        assertEquals(listOf(636), result.layout.lines.map { it.top })
        assertTrue(result.region.top > 620)
    }

    private class Frame : PixelSource {
        override val width = 1280
        override val height = 720
        private val pixels = IntArray(width * height) { 0xff101010.toInt() }

        fun drawLine(left: Int, top: Int, count: Int, glyphHeight: Int) {
            val glyphWidth = glyphHeight / 2
            for (index in 0 until count) {
                val x = left + index * (glyphWidth + 3)
                for (y in top until top + glyphHeight) {
                    pixels.fill(-1, y * width + x, y * width + x + glyphWidth)
                }
            }
        }

        override fun regionPixels(left: Int, top: Int, width: Int, height: Int): IntArray {
            val crop = IntArray(width * height)
            for (row in 0 until height) {
                val start = (top + row) * this.width + left
                pixels.copyInto(crop, row * width, start, start + width)
            }
            return crop
        }
    }
}
