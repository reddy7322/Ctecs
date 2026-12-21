package com.example

import com.example.ui.photos.VIDEO_CONTROLS_AUTO_HIDE_MS
import com.example.ui.photos.VIDEO_SEEK_STEP_MS
import com.example.ui.photos.computeVideoSeekTargetMs
import com.example.ui.photos.shouldAutoHideVideoControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlayerControlsVisibilityTest {

    @Test
    fun autoHideOnlyRunsWhilePlayingWithoutBlockingState() {
        assertTrue(VIDEO_CONTROLS_AUTO_HIDE_MS in 2500L..5000L)
        assertTrue(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = true,
                isCompleted = false,
                showInfoSheet = false,
                isDraggingSlider = false
            )
        )
        // Never hide when already hidden
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = false,
                isPlaying = true,
                isCompleted = false,
                showInfoSheet = false,
                isDraggingSlider = false
            )
        )
        // Never hide when paused
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = false,
                isCompleted = false,
                showInfoSheet = false,
                isDraggingSlider = false
            )
        )
        // Never hide when playback completed
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = true,
                isCompleted = true,
                showInfoSheet = false,
                isDraggingSlider = false
            )
        )
        // Never hide while info panel is open
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = true,
                isCompleted = false,
                showInfoSheet = true,
                isDraggingSlider = false
            )
        )
        // Never hide while seeking
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = true,
                isCompleted = false,
                showInfoSheet = false,
                isDraggingSlider = true
            )
        )
    }

    @Test
    fun seekStepIsTenSecondsAndClampsToVideoBounds() {
        assertEquals(10_000, VIDEO_SEEK_STEP_MS)
        assertEquals(0, computeVideoSeekTargetMs(4_000, -VIDEO_SEEK_STEP_MS, 60_000))
        assertEquals(15_000, computeVideoSeekTargetMs(25_000, -VIDEO_SEEK_STEP_MS, 60_000))
        assertEquals(35_000, computeVideoSeekTargetMs(25_000, VIDEO_SEEK_STEP_MS, 60_000))
        assertEquals(60_000, computeVideoSeekTargetMs(55_000, VIDEO_SEEK_STEP_MS, 60_000))
        assertEquals(0, computeVideoSeekTargetMs(0, VIDEO_SEEK_STEP_MS, 0))
    }
}
