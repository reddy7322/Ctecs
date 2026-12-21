package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.ui.photos.VIDEO_CONTROLS_AUTO_HIDE_MS
import com.example.ui.photos.VIDEO_SEEK_STEP_MS
import com.example.ui.photos.VideoAspectMode
import com.example.ui.photos.VideoPlayerControlsOverlay
import com.example.ui.photos.computeVideoDisplaySizeDp
import com.example.ui.photos.computeVideoSeekTargetMs
import com.example.ui.photos.shouldAutoHideVideoControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoPlayerControlsVisibilityTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val requiredTags = listOf(
        "video_top_controls",
        "video_player_back_button",
        "video_player_filename",
        "video_info_button",
        "export_gallery_video_button",
        "video_share_button",
        "video_delete_button",
        "video_center_controls",
        "video_seek_back_button",
        "video_play_pause_button",
        "video_seek_forward_button",
        "video_bottom_controls",
        "video_current_time",
        "video_seek_bar",
        "video_total_duration",
        "video_speed_button",
        "video_fullscreen_button"
    )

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
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = false,
                isPlaying = true,
                isCompleted = false,
                showInfoSheet = false,
                isDraggingSlider = false
            )
        )
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = false,
                isCompleted = false,
                showInfoSheet = false,
                isDraggingSlider = false
            )
        )
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = true,
                isCompleted = true,
                showInfoSheet = false,
                isDraggingSlider = false
            )
        )
        assertFalse(
            shouldAutoHideVideoControls(
                showControls = true,
                isPlaying = true,
                isCompleted = false,
                showInfoSheet = true,
                isDraggingSlider = false
            )
        )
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

    @Test
    fun videoDisplaySizeSupportsFitFillAndOriginalModes() {
        val (fitW, fitH) = computeVideoDisplaySizeDp(360f, 800f, 1920, 1080, 3f, VideoAspectMode.FIT)
        assertEquals(360f, fitW, 0.5f)
        assertEquals(202.5f, fitH, 0.5f)

        val (fillW, fillH) = computeVideoDisplaySizeDp(360f, 800f, 1920, 1080, 3f, VideoAspectMode.FILL)
        assertEquals(800f, fillH, 0.5f)
        assertTrue(fillW > 360f)

        val (origW, origH) = computeVideoDisplaySizeDp(360f, 800f, 640, 360, 2f, VideoAspectMode.ORIGINAL)
        assertEquals(320f, origW, 0.5f)
        assertEquals(180f, origH, 0.5f)

        // Large 4K original scales down proportionally so it never overflows the screen
        val (clampedW, clampedH) = computeVideoDisplaySizeDp(360f, 800f, 3840, 2160, 2f, VideoAspectMode.ORIGINAL)
        assertEquals(360f, clampedW, 0.5f)
        assertEquals(202.5f, clampedH, 0.5f)
    }

    @Test
    fun allControlsFitWithinBoundsAcrossPhoneAndLandscapeResolutions() {
        val viewports = listOf(
            320 to 568, // Small portrait phone
            360 to 800, // Standard portrait phone
            412 to 915, // Large portrait phone (Samsung-class 20:9)
            800 to 360, // Landscape phone
            640 to 300  // Short landscape / split-screen
        )

        var currentW by mutableStateOf(360)
        var currentH by mutableStateOf(800)
        var playPauseClicks = 0
        var speedClicks = 0
        var fullscreenClicks = 0

        composeRule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .size(width = currentW.dp, height = currentH.dp)
                        .testTag("test_viewport")
                ) {
                    VideoPlayerControlsOverlay(
                        visible = true,
                        fileName = "MH--204+512-LHS-MCW-20261217_224600.mp4",
                        isPlaying = true,
                        isCompleted = false,
                        isFullscreen = false,
                        showInfoSheet = false,
                        currentPositionMs = 12_000,
                        durationMs = 125_000,
                        playbackSpeed = 1.0f,
                        aspectMode = VideoAspectMode.FIT,
                        metaSummary = "02:05 · 1920×1080 · 24.5 MB",
                        timestampText = "17 Dec 2026, 10:46 PM",
                        highwaySummary = "MH · 204+389 LHS MCW",
                        locationText = "29.95780, 78.17530 (±3.5m)",
                        onBack = {},
                        onToggleInfo = {},
                        onExport = {},
                        onShare = {},
                        onDelete = {},
                        onSeekBack = {},
                        onTogglePlayPause = { playPauseClicks++ },
                        onSeekForward = {},
                        onSliderChange = {},
                        onSliderChangeFinished = {},
                        onCycleSpeed = { speedClicks++ },
                        onToggleFullscreen = { fullscreenClicks++ },
                        onCycleAspectMode = {},
                        onUserInteraction = {}
                    )
                }
            }
        }

        for ((w, h) in viewports) {
            composeRule.runOnIdle {
                currentW = w
                currentH = h
            }
            composeRule.waitForIdle()

            val rootBounds = composeRule.onNodeWithTag("test_viewport").getUnclippedBoundsInRoot()
            for (tag in requiredTags) {
                val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true)
                node.assertIsDisplayed()
                val bounds = node.getUnclippedBoundsInRoot()
                assertTrue(
                    "[$w x $h] '$tag' left (${bounds.left}) clipped past root left (${rootBounds.left})",
                    bounds.left >= rootBounds.left - 1.dp
                )
                assertTrue(
                    "[$w x $h] '$tag' right (${bounds.right}) clipped past root right (${rootBounds.right})",
                    bounds.right <= rootBounds.right + 1.dp
                )
                assertTrue(
                    "[$w x $h] '$tag' top (${bounds.top}) clipped past root top (${rootBounds.top})",
                    bounds.top >= rootBounds.top - 1.dp
                )
                assertTrue(
                    "[$w x $h] '$tag' bottom (${bounds.bottom}) clipped past root bottom (${rootBounds.bottom})",
                    bounds.bottom <= rootBounds.bottom + 1.dp
                )
            }
        }

        composeRule.onNodeWithTag("video_play_pause_button").performClick()
        composeRule.onNodeWithTag("video_speed_button").performClick()
        composeRule.onNodeWithTag("video_fullscreen_button").performClick()
        assertEquals(1, playPauseClicks)
        assertEquals(1, speedClicks)
        assertEquals(1, fullscreenClicks)
    }
}
