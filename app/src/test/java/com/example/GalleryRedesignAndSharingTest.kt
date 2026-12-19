package com.example

import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.AppDatabase
import com.example.data.PhotoRecordDao
import com.example.data.PhotoRecordEntity
import com.example.data.PreferencesManager
import com.example.ui.MainViewModel
import com.example.ui.photos.GalleryDisplayMode
import com.example.ui.photos.GalleryGroupMode
import com.example.ui.photos.PhotosScreen
import com.example.ui.photos.areAllGroupItemsSelected
import com.example.ui.photos.buildShareIntent
import com.example.ui.photos.groupGalleryMedia
import com.example.ui.photos.resolveShareableUri
import com.example.ui.photos.shareGalleryMedia
import com.example.ui.photos.toggleGroupSelection
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class GalleryRedesignAndSharingTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var dao: PhotoRecordDao

    private fun appMoviesDir(): File = File(
        context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir,
        "HighwayCamera"
    ).apply { mkdirs() }

    private fun appPicturesDir(): File = File(
        context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir,
        "HighwayCamera"
    ).apply { mkdirs() }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.photoRecordDao()

        runBlocking {
            PreferencesManager.clearMemoryCacheForProcessRestart()
            PreferencesManager(app).updateGalleryPreferences(
                viewMode = "grid",
                sortOption = "Newest first",
                groupOption = "None"
            )
            PreferencesManager.awaitPendingWrites()
            PreferencesManager.clearMemoryCacheForProcessRestart()
        }

        appMoviesDir().deleteRecursively()
        appPicturesDir().deleteRecursively()
        File(context.cacheDir, "shared_media").deleteRecursively()
    }

    @After
    fun tearDown() {
        db.close()
        appMoviesDir().deleteRecursively()
        appPicturesDir().deleteRecursively()
        File(context.cacheDir, "shared_media").deleteRecursively()
    }

    private fun createRecord(
        id: Long = 0L,
        fileName: String,
        filePath: String,
        timestamp: Long = System.currentTimeMillis(),
        chainageLabel: String = "145+200",
        activity: String = "BC"
    ): PhotoRecordEntity = PhotoRecordEntity(
        id = id,
        filePath = filePath,
        thumbnailPath = null,
        fileName = fileName,
        timestamp = timestamp,
        latitude = 29.5,
        longitude = 77.7,
        accuracy = 3.0f,
        chainageMetres = 145_200L,
        chainageLabel = chainageLabel,
        chainageConfidence = "HIGH",
        highwayId = "NH-58",
        roadSide = "LHS",
        lane = "M/L",
        activity = activity
    )

    @Test
    fun `switching Big Medium Details views persists and preserves search tab and selection`() {
        val picFile = File(appPicturesDir(), "NH58--145+200-LHS_test.jpg").apply {
            writeBytes(byteArrayOf(0x01, 0x02, 0x03))
        }
        val vidFile = File(appMoviesDir(), "NH58--146+100-LHS_test.mp4").apply {
            writeBytes(byteArrayOf(0x04, 0x05, 0x06))
        }

        val appDao = AppDatabase.getDatabase(context).photoRecordDao()
        val (photoId, videoId) = runBlocking {
            appDao.getAllPhotosList().forEach { appDao.deletePhotoById(it.id) }
            val pId = appDao.insertPhoto(
                createRecord(fileName = picFile.name, filePath = picFile.absolutePath, chainageLabel = "145+200")
            )
            val vId = appDao.insertPhoto(
                createRecord(fileName = vidFile.name, filePath = vidFile.absolutePath, chainageLabel = "146+100")
            )
            pId to vId
        }
        val vm = MainViewModel(app)

        composeRule.setContent {
            MaterialTheme {
                PhotosScreen(viewModel = vm)
            }
        }
        composeRule.waitUntil(10_000L) {
            composeRule.onAllNodesWithTag("photo_card_$photoId").fetchSemanticsNodes().isNotEmpty()
        }

        // Default Big Thumbnails mode has minimalist grid (no chainage text cluttered below thumbnails)
        composeRule.onNodeWithTag("gallery_view_big").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_view_medium").assertIsDisplayed()
        composeRule.onNodeWithTag("gallery_view_details").assertIsDisplayed()
        composeRule.onAllNodesWithText("145+200").assertCountEquals(0)

        // Apply Videos tab & search query, then switch between Medium Thumbnails and Details modes cleanly
        composeRule.onNodeWithTag("tab_videos").performClick()
        composeRule.onNodeWithTag("gallery_search_toggle").performClick()
        composeRule.onNodeWithTag("photo_search_input").performTextInput("146")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_card_$videoId").assertIsDisplayed()

        // Switch to Medium Thumbnails — tab + search filter stay intact
        composeRule.onNodeWithTag("gallery_view_medium").performClick()
        composeRule.waitUntil(5_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            vm.galleryViewMode.value == GalleryDisplayMode.MEDIUM_THUMBNAILS.prefValue
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("photo_card_$videoId").assertIsDisplayed()

        // Clear search & switch to All + Details View — chainage & metadata shown cleanly
        composeRule.onNodeWithTag("photo_search_input").performTextReplacement("")
        composeRule.onNodeWithTag("gallery_search_toggle").performClick()
        composeRule.onNodeWithTag("tab_all").performClick()
        composeRule.onNodeWithTag("gallery_view_details").performClick()
        composeRule.waitUntil(5_000L) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            vm.galleryViewMode.value == GalleryDisplayMode.DETAILS.prefValue
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithText("145+200").assertIsDisplayed()

        // Long-press enters multi-selection mode with contextual toolbar & Select All
        composeRule.onNodeWithTag("photo_card_$photoId").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("selection_count_text").assertIsDisplayed()
        composeRule.onNodeWithTag("selection_select_all_button").performClick()
        composeRule.onNodeWithTag("selection_cancel_button").performClick()
        composeRule.waitForIdle()

        // Verify persisted view mode across cold ViewModel recreate
        runBlocking { PreferencesManager.awaitPendingWrites() }
        PreferencesManager.clearMemoryCacheForProcessRestart()
        val recreatedVm = MainViewModel(app)
        assertEquals(GalleryDisplayMode.DETAILS.prefValue, recreatedVm.galleryViewMode.value)
    }

    @Test
    fun `day week month grouping builds clean buckets and bulk selection deduplicates items`() {
        val now = System.currentTimeMillis()
        val yesterday = now - 24L * 60L * 60L * 1000L
        val lastMonthCal = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.MONTH, -2)
        }.timeInMillis

        val todayA = createRecord(id = 1L, fileName = "a.jpg", filePath = "/tmp/a.jpg", timestamp = now)
        val todayB = createRecord(id = 2L, fileName = "b.mp4", filePath = "/tmp/b.mp4", timestamp = now - 60_000L)
        val yestC = createRecord(id = 3L, fileName = "c.jpg", filePath = "/tmp/c.jpg", timestamp = yesterday)
        val oldD = createRecord(id = 4L, fileName = "d.jpg", filePath = "/tmp/d.jpg", timestamp = lastMonthCal)
        val undatedE = createRecord(id = 5L, fileName = "e.jpg", filePath = "/tmp/e.jpg", timestamp = 0L)

        val all = listOf(todayA, todayB, yestC, oldD, undatedE)

        val dayGroups = groupGalleryMedia(all, GalleryGroupMode.DAY, nowMs = now)
        assertTrue(dayGroups.any { it.title == "Today" && it.items.size == 2 })
        assertTrue(dayGroups.any { it.title == "Yesterday" && it.items.size == 1 })
        assertTrue(dayGroups.any { it.title == "Undated" && it.items.size == 1 })

        val weekGroups = groupGalleryMedia(all, GalleryGroupMode.WEEK, nowMs = now)
        assertTrue(weekGroups.any { it.title.startsWith("This Week") })
        assertTrue(weekGroups.any { it.title == "Undated" })

        val monthGroups = groupGalleryMedia(all, GalleryGroupMode.MONTH, nowMs = now)
        assertTrue(monthGroups.size >= 2)

        // Bulk toggle with pre-selected todayA must NOT duplicate ID 1L
        val selectedIds = mutableListOf(1L)
        val todayGroup = dayGroups.first { it.title == "Today" }
        assertFalse(areAllGroupItemsSelected(todayGroup, selectedIds))

        toggleGroupSelection(todayGroup, selectedIds)
        assertEquals(listOf(1L, 2L), selectedIds)
        assertTrue(areAllGroupItemsSelected(todayGroup, selectedIds))

        // Second toggle unselects entire Today group cleanly
        toggleGroupSelection(todayGroup, selectedIds)
        assertTrue(selectedIds.isEmpty())
    }

    @Test
    fun `video sharing generates valid FileProvider content uri and accurate MIME intents`() {
        val vid1 = File(appMoviesDir(), "highway_clip_1.mp4").apply {
            writeBytes(byteArrayOf(0x00, 0x00, 0x00, 0x18, 0x66, 0x74, 0x79, 0x70))
        }
        val pic1 = File(appPicturesDir(), "highway_photo_1.jpg").apply {
            writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte()))
        }
        // Also verify file living outside configured subdirs uses cache share fallback safely
        val customExternal = File(context.codeCacheDir, "outside_clip.mp4").apply {
            parentFile?.mkdirs()
            writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04))
        }

        val vidRecord = createRecord(id = 11L, fileName = vid1.name, filePath = vid1.absolutePath)
        val picRecord = createRecord(id = 12L, fileName = pic1.name, filePath = pic1.absolutePath)
        val outsideVidRecord = createRecord(id = 13L, fileName = customExternal.name, filePath = customExternal.absolutePath)

        val uri1 = resolveShareableUri(context, vidRecord)
        assertNotNull(uri1)
        assertEquals("content", uri1!!.scheme)
        assertTrue(uri1.authority!!.endsWith(".fileprovider"))

        val fallbackUri = resolveShareableUri(context, outsideVidRecord)
        assertNotNull(fallbackUri)
        assertEquals("content", fallbackUri!!.scheme)

        // Single video share
        val singleVidIntent = buildShareIntent(context, listOf(vidRecord))!!
        assertEquals(Intent.ACTION_SEND, singleVidIntent.action)
        assertEquals("video/mp4", singleVidIntent.type)
        assertTrue((singleVidIntent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertNotNull(singleVidIntent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))
        assertNotNull(singleVidIntent.clipData)

        // Multiple videos share
        val multiVidIntent = buildShareIntent(context, listOf(vidRecord, outsideVidRecord))!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, multiVidIntent.action)
        assertEquals("video/*", multiVidIntent.type)
        assertEquals(2, multiVidIntent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.size)

        // Mixed photo + video share
        val mixedIntent = buildShareIntent(context, listOf(picRecord, vidRecord))!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, mixedIntent.action)
        assertEquals("*/*", mixedIntent.type)
        val mimes = mixedIntent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)
        assertNotNull(mimes)
        assertTrue(mimes!!.contains("image/*") && mimes.contains("video/*"))

        // shareGalleryMedia succeeds without FileUriExposedException
        assertTrue(shareGalleryMedia(context, listOf(vidRecord)))

        customExternal.delete()
    }
}
