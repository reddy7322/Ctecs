package com.example

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.location.LocationState
import com.example.location.LocationStatus
import com.example.model.ChainageAlarmDirectionFilter
import com.example.model.ChainageAlarmItem
import com.example.model.ChainageAlarmSideFilter
import com.example.model.GeoPoint
import com.example.model.KmStoneAlertSettings
import com.example.model.NavigationNotificationSettings
import com.example.model.WeatherAlertItem
import com.example.model.WeatherAlertSeverity
import com.example.navigation.ChainageAlarmFeedbackManager
import com.example.navigation.ChainageAlarmTriggerEvent
import com.example.navigation.KmStoneAlertEvent
import com.example.navigation.KmStoneAlertFeedbackManager
import com.example.navigation.KmStoneAlertKind
import com.example.navigation.KmStoneMonitoringForegroundService
import com.example.navigation.LockScreenNavUiState
import com.example.navigation.LockScreenNavigationService
import com.example.video.VideoExportForegroundService
import com.example.video.VideoExportState
import com.example.video.VideoExportStatus
import com.example.weather.WeatherAlertNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class NotificationRedesignAndMonochromeIconTest {

    private lateinit var app: Application
    private lateinit var context: Context

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
        Shadows.shadowOf(app).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACCESS_FINE_LOCATION
        )
    }

    @Test
    fun `ic_stat_ctecs_nav vector is pure white monochrome with transparent background`() {
        val vectorFile = listOf(
            File("src/main/res/drawable/ic_stat_ctecs_nav.xml"),
            File("app/src/main/res/drawable/ic_stat_ctecs_nav.xml")
        ).firstOrNull { it.exists() }
        assertNotNull("Expected ic_stat_ctecs_nav.xml to exist", vectorFile)

        val xml = vectorFile!!.readText()
        assertTrue(xml.contains("#FFFFFFFF"))
        assertFalse("Monochrome icon must not use dark fill colors", xml.contains("#FF000000", ignoreCase = true))
        assertFalse("Monochrome icon must not use colored blue fills", xml.contains("#FF0EA5E9", ignoreCase = true))

        // Ensure no notification builder calls setSmallIcon with full-color R.mipmap.ic_launcher
        val mainSourceRoot = listOf(File("src/main/java"), File("app/src/main/java")).first { it.exists() }
        val badSmallIconRegex = Regex("""setSmallIcon\s*\([^)]*R\.mipmap\.ic_launcher""")
        val offenders = mainSourceRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { file -> badSmallIconRegex.containsMatchIn(file.readText()) }
            .map { it.name }
            .toList()
        assertTrue("Found R.mipmap.ic_launcher used as smallIcon in: $offenders", offenders.isEmpty())

        // Only CtecsNotificationBranding may call setLargeIcon() so branding stays centralized and consistent
        val directLargeIconOffenders = mainSourceRoot.walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .filter { file ->
                file.name != "CtecsNotificationBranding.kt" && file.readText().contains("setLargeIcon(")
            }
            .map { it.name }
            .toList()
        assertTrue(
            "Found direct setLargeIcon() outside CtecsNotificationBranding in: $directLargeIconOffenders",
            directLargeIconOffenders.isEmpty()
        )
    }

    @Test
    fun `all CTECS notification builders use monochrome smallIcon and expected alert flags`() {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        val navService = Robolectric.buildService(LockScreenNavigationService::class.java).create().get()
        val kmService = Robolectric.buildService(KmStoneMonitoringForegroundService::class.java).create().get()

        val navState = LockScreenNavUiState(
            chainageText = "145+250",
            reliableSide = "LHS",
            nextMarkerLabel = "Next KM 146+000",
            distanceToNextMetres = 750L,
            distanceToNextText = "750 m",
            speedKmh = 62,
            speedText = "62 km/h",
            isLiveGpsValid = true,
            hasRouteData = true
        )

        val navNotif = navService.buildNotification(navState, NavigationNotificationSettings.defaultSettings())
        assertEquals(R.drawable.ic_stat_ctecs_nav, navNotif.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on LockScreenNavigationService", navNotif.getLargeIcon())
        assertTrue((navNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)

        val kmContent = com.example.navigation.KmStoneMonitoringNotificationFormatter.format(
            navState = navState,
            locationState = LocationState(
                point = GeoPoint(29.5, 77.7),
                accuracy = 5f,
                status = LocationStatus.READY
            )
        )
        val kmMonNotif = kmService.buildMonitoringNotification(kmContent, KmStoneAlertSettings.defaultSettings())
        assertEquals(R.drawable.ic_stat_ctecs_nav, kmMonNotif.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on KmStoneMonitoringForegroundService", kmMonNotif.getLargeIcon())
        assertTrue((kmMonNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)

        // KM Stone Arrival / Advance Warning alert notification
        nm.cancelAll()
        val kmAlertEvent = KmStoneAlertEvent(
            kind = KmStoneAlertKind.ADVANCE_WARNING,
            stoneChainageMetres = 146_000L,
            stoneFormattedChainage = "146+000",
            currentChainageMetres = 145_500L,
            currentFormattedChainage = "145+500",
            directionSide = "LHS",
            distanceMetres = 500L,
            routeId = "route_test",
            timestampMs = System.currentTimeMillis()
        )
        val dispatchRecord = KmStoneAlertFeedbackManager.dispatchAlert(
            context = context,
            event = kmAlertEvent,
            settings = KmStoneAlertSettings.defaultSettings(),
            isRecordingActive = false
        )
        assertTrue(dispatchRecord.notificationPosted)
        val kmAlertNotif = Shadows.shadowOf(nm).allNotifications.lastOrNull()
        assertNotNull(kmAlertNotif)
        assertEquals(R.drawable.ic_stat_ctecs_nav, kmAlertNotif!!.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on KmStoneAlertFeedbackManager", kmAlertNotif.getLargeIcon())

        // Video Export Foreground Service progress & completion notifications
        nm.cancelAll()
        VideoExportForegroundService.updateNotification(
            context = context,
            state = VideoExportState(
                jobId = "job1",
                sourceKey = "src1",
                fileName = "highway_clip.mp4",
                status = VideoExportStatus.EXPORTING,
                progress = 0.42f
            )
        )
        val exportProgressNotif = Shadows.shadowOf(nm).allNotifications.lastOrNull()
        assertNotNull(exportProgressNotif)
        assertEquals(R.drawable.ic_stat_ctecs_nav, exportProgressNotif!!.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on VideoExport progress", exportProgressNotif.getLargeIcon())
        assertTrue((exportProgressNotif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)

        nm.cancelAll()
        VideoExportForegroundService.finishAndStop(
            context = context,
            finalState = VideoExportState(
                jobId = "job1",
                sourceKey = "src1",
                fileName = "highway_clip.mp4",
                status = VideoExportStatus.COMPLETED,
                progress = 1f
            )
        )
        val exportDoneNotif = Shadows.shadowOf(nm).allNotifications.lastOrNull()
        assertNotNull(exportDoneNotif)
        assertEquals(R.drawable.ic_stat_ctecs_nav, exportDoneNotif!!.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on VideoExport completion", exportDoneNotif.getLargeIcon())

        // Chainage Alarm alert notification
        val alarmTimestampMs = 1_760_000_000_000L
        val alarmEvent = ChainageAlarmTriggerEvent(
            alarm = ChainageAlarmItem(
                id = "a1",
                label = "Toll",
                targetChainageMetres = 145_000L,
                sideFilter = ChainageAlarmSideFilter.LHS,
                directionFilter = ChainageAlarmDirectionFilter.FWD,
                stageDistancesMetres = listOf(500, 0)
            ),
            stageMetres = 500,
            isArrival = false,
            remainingMetres = 500L,
            currentChainageMetres = 144_500L,
            currentFormattedChainage = "144+500",
            directionSide = "LHS",
            travelDirectionLabel = "FWD",
            voiceAnnouncementText = "500 metres remaining for chainage 145+000",
            timestampMs = alarmTimestampMs
        )
        val alarmNotif = ChainageAlarmFeedbackManager.buildAlarmNotification(context, alarmEvent)
        assertEquals(R.drawable.ic_stat_ctecs_nav, alarmNotif.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on Chainage Alert", alarmNotif.getLargeIcon())
        assertEquals(ChainageAlarmFeedbackManager.CHANNEL_ID, alarmNotif.channelId)
        assertEquals(alarmTimestampMs, alarmNotif.`when`)
        assertTrue(alarmNotif.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertEquals("Chainage Alert · 145+000", alarmNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString())
        assertEquals(
            "500 metres remaining for chainage 145+000",
            alarmNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        val bigText = alarmNotif.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        assertTrue(bigText.contains("500 metres remaining for chainage 145+000"))
        assertTrue(bigText.contains("144+500"))
        assertEquals(Notification.VISIBILITY_PUBLIC, alarmNotif.visibility)

        // Weather risk alert notifier also dispatches with ic_stat_ctecs_nav
        nm.cancelAll()
        val notifier = WeatherAlertNotifier().apply { clearDedupCacheForTesting() }
        val postedCount = notifier.dispatchSystemNotifications(
            context = context,
            alerts = listOf(
                WeatherAlertItem(
                    id = "w1",
                    title = "Heavy Rain Expected",
                    description = "Cover prime coat near NH-58",
                    severity = WeatherAlertSeverity.WARNING,
                    startEpochMs = System.currentTimeMillis(),
                    endEpochMs = System.currentTimeMillis() + 3_600_000L,
                    category = "HEAVY_RAIN"
                )
            )
        )
        assertEquals(1, postedCount)
        val postedWeather = Shadows.shadowOf(nm).allNotifications.lastOrNull()
        assertNotNull(postedWeather)
        assertEquals(R.drawable.ic_stat_ctecs_nav, postedWeather!!.smallIcon.resId)
        assertNotNull("Expected branded full-color large icon on Weather Alert", postedWeather.getLargeIcon())
    }

    @Test
    fun `adaptive icon monochrome layer uses transparent vector instead of opaque foreground png`() {
        val launcherFiles = listOf(
            "mipmap-anydpi-v26/ic_launcher.xml",
            "mipmap-anydpi-v26/ic_launcher_round.xml"
        )
        launcherFiles.forEach { rel ->
            val file = listOf(File("src/main/res/$rel"), File("app/src/main/res/$rel"))
                .firstOrNull { it.exists() }
            assertNotNull("Expected $rel to exist", file)
            val xml = file!!.readText()
            assertTrue(
                "$rel <background> must remain unchanged",
                xml.contains("""<background android:drawable="@drawable/ic_launcher_background" />""")
            )
            assertTrue(
                "$rel <foreground> must remain unchanged",
                xml.contains("""<foreground android:drawable="@drawable/ic_launcher_foreground" />""")
            )
            assertTrue(
                "$rel <monochrome> must use @drawable/ic_launcher_monochrome",
                xml.contains("""<monochrome android:drawable="@drawable/ic_launcher_monochrome" />""")
            )
        }

        val monoFile = listOf(
            File("src/main/res/drawable/ic_launcher_monochrome.xml"),
            File("app/src/main/res/drawable/ic_launcher_monochrome.xml")
        ).firstOrNull { it.exists() }
        assertNotNull("Expected ic_launcher_monochrome.xml to exist", monoFile)
        val monoXml = monoFile!!.readText()
        assertTrue(monoXml.contains("@drawable/ic_stat_ctecs_nav"))
        assertFalse(monoXml.contains("app_icon_asset"))
    }

    @Test
    fun `brand large icon decodes cleanly as 128x128 ARGB_8888 without black or blank frame`() {
        val icon = com.example.navigation.CtecsNotificationBranding.getBrandLargeIcon(context)
        assertNotNull("Expected getBrandLargeIcon to return a valid bitmap", icon)
        assertEquals(128, icon!!.width)
        assertEquals(128, icon.height)
        assertEquals(android.graphics.Bitmap.Config.ARGB_8888, icon.config)

        // Verify solid full-bleed white plate corners and top padding are never black/transparent
        assertEquals(0xFFFFFFFF.toInt(), icon.getPixel(0, 0))
        assertEquals(0xFFFFFFFF.toInt(), icon.getPixel(icon.width - 1, 0))
        assertEquals(0xFFFFFFFF.toInt(), icon.getPixel(0, icon.height - 1))
        assertEquals(0xFFFFFFFF.toInt(), icon.getPixel(icon.width - 1, icon.height - 1))
        val topPaddingPixel = icon.getPixel(icon.width / 2, 4)
        assertEquals(0xFFFFFFFF.toInt(), topPaddingPixel)

        // Verify center area contains visible non-white artwork pixels
        var nonWhiteVisiblePixels = 0
        for (y in 24 until 104 step 2) {
            for (x in 24 until 104 step 2) {
                val p = icon.getPixel(x, y)
                val a = (p ushr 24) and 0xFF
                val r = (p ushr 16) and 0xFF
                val g = (p ushr 8) and 0xFF
                val b = p and 0xFF
                if (a > 200 && (r < 240 || g < 240 || b < 240)) {
                    nonWhiteVisiblePixels++
                }
            }
        }
        assertTrue(
            "Expected visible CTECS brand pixels inside large icon, found $nonWhiteVisiblePixels",
            nonWhiteVisiblePixels > 100
        )
    }
}
