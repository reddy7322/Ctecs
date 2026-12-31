package com.example

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.model.resolveEffectiveScreensaverPresentation
import com.example.sensor.DeviceOrientation
import com.example.ui.AppTab
import com.example.ui.MainScreen
import com.example.ui.MainViewModel
import com.example.ui.home.ScreensaverSensorPosture
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Restore persisted theme immediately before rendering startup loader to prevent light/dark flash
        try {
            val savedThemeMode = com.example.data.PreferencesManager(applicationContext)
                .getInitialThemeMode()
                .trim()
                .lowercase()
            val systemNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
            val startInDark = when (savedThemeMode) {
                "dark", "amoled" -> true
                "light" -> false
                else -> systemNight
            }
            val launchBg = if (startInDark) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(launchBg))
        } catch (_: Throwable) {}
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            try {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            } catch (_: Throwable) {}
        }
        handleIncomingIntent(intent)
        setContent {
            val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
            val deviceOrientation by viewModel.deviceOrientation.collectAsStateWithLifecycle()
            val isRecording by viewModel.isRecording.collectAsStateWithLifecycle()
            val screensaverSettings by viewModel.homeScreensaverSettings.collectAsStateWithLifecycle()
            val isScreensaverActive by viewModel.isScreensaverActive.collectAsStateWithLifecycle()
            val screensaverSensorPosture by viewModel.screensaverSensorPosture.collectAsStateWithLifecycle()
            val navNotifSettings by viewModel.navigationNotificationSettings.collectAsStateWithLifecycle()
            val windowIsLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
            var lastLandscapeOrientation by remember {
                mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            }

            // Automatic Orientation Override:
            // - On Camera tab: follows sensor between portrait/landscape while not recording.
            // - While Home Screensaver is active: rotates natively even if system Auto-Rotate is OFF,
            //   respecting Mirror HUD preference and Orientation Lock.
            // - Otherwise locks Home, Photos, Routes, Settings cleanly to PORTRAIT.
            LaunchedEffect(
                currentTab,
                deviceOrientation,
                isRecording,
                isScreensaverActive,
                screensaverSettings,
                screensaverSensorPosture,
                windowIsLandscape
            ) {
                val targetOrientation = when {
                    currentTab == AppTab.CAMERA -> {
                        if (isRecording) {
                            null
                        } else {
                            when (deviceOrientation) {
                                DeviceOrientation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                                DeviceOrientation.LANDSCAPE_LEFT -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                DeviceOrientation.REVERSE_PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
                                DeviceOrientation.LANDSCAPE_RIGHT -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                            }
                        }
                    }
                    currentTab == AppTab.HOME && isScreensaverActive -> {
                        val presentation = resolveEffectiveScreensaverPresentation(
                            settings = screensaverSettings,
                            sensorIsLandscape = screensaverSensorPosture?.isLandscape,
                            windowIsLandscape = windowIsLandscape
                        )
                        if (!presentation.isLandscape) {
                            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                        } else if (presentation.isOrientationLocked) {
                            lastLandscapeOrientation
                        } else {
                            val landscapeTarget = when (screensaverSensorPosture) {
                                ScreensaverSensorPosture.LANDSCAPE_RIGHT ->
                                    ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
                                ScreensaverSensorPosture.LANDSCAPE_LEFT ->
                                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                                else -> lastLandscapeOrientation
                            }
                            lastLandscapeOrientation = landscapeTarget
                            landscapeTarget
                        }
                    }
                    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }

                if (targetOrientation != null && requestedOrientation != targetOrientation) {
                    try {
                        requestedOrientation = targetOrientation
                    } catch (ignored: Exception) {}
                }
            }

            val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()

            MyApplicationTheme(themeMode = themeMode) {
                val isPencilArt = com.example.ui.theme.CtecsTheme.colors.isPencilArt
                val isDark = com.example.ui.theme.CtecsTheme.colors.isDark
                if (isPencilArt) {
                    com.example.ui.theme.PencilNotebookBackground(
                        modifier = Modifier.fillMaxSize(),
                        enabled = true,
                        isDark = isDark
                    ) {
                        Surface(
                            modifier = Modifier.fillMaxSize(),
                            color = androidx.compose.ui.graphics.Color.Transparent
                        ) {
                            MainScreen(viewModel = viewModel)
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.background
                    ) {
                        MainScreen(viewModel = viewModel)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (com.example.parser.ExternalKmzKmlImportHandler.isExternalImportIntent(intent)) {
            val uris = com.example.parser.ExternalKmzKmlImportHandler.extractIncomingUris(intent)
            val mimeType = intent.type
            if (uris.isNotEmpty()) {
                viewModel.onExternalKmzUrisReceived(uris, mimeType)
            }
            com.example.parser.ExternalKmzKmlImportHandler.clearHandledIntent(intent)
            return
        }
        com.example.navigation.NotificationNavigationManager.submitFromIntent(intent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        com.example.geo.OsmTileManager.trimMemory(level)
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            com.example.overlay.MiniMapRenderer.clearCache()
            com.example.overlay.LogoProvider.clearCache()
            com.example.ui.photos.VideoThumbnailCache.clear()
            try {
                coil.Coil.imageLoader(applicationContext).memoryCache?.trimMemory(level)
            } catch (_: Throwable) {}
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onLowMemory() {
        super.onLowMemory()
        com.example.geo.OsmTileManager.clearMemoryCache()
        com.example.overlay.MiniMapRenderer.clearCache()
        com.example.overlay.LogoProvider.clearCache()
        com.example.ui.photos.VideoThumbnailCache.clear()
        try {
            coil.Coil.imageLoader(applicationContext).memoryCache?.clear()
        } catch (_: Throwable) {}
    }
}
