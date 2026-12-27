package com.example.ui.settings

/**
 * Simplified 5-category hierarchy for CTECS Settings.
 * Every unique setting lives in exactly one logical category with zero duplicates.
 */
enum class SettingsCategory(
    val id: String,
    val title: String,
    val destinations: List<SettingsDestination>
) {
    CAMERA_MEDIA(
        id = "camera_media",
        title = "Camera & Media",
        destinations = listOf(
            SettingsDestination.CAMERA_VIDEO,
            SettingsDestination.TIMESTAMP_WATERMARK,
            SettingsDestination.LOGO_BRANDING,
            SettingsDestination.STORAGE_FILENAMES
        )
    ),
    GPS_MAP(
        id = "gps_map",
        title = "GPS & Mini-Map",
        destinations = listOf(
            SettingsDestination.GPS_COORDINATES,
            SettingsDestination.MINI_MAP
        )
    ),
    NAVIGATION_ALERTS(
        id = "navigation_alerts",
        title = "Navigation & Alerts",
        destinations = listOf(
            SettingsDestination.GLOBAL_VOICE,
            SettingsDestination.NAVIGATION_NOTIFICATIONS,
            SettingsDestination.KM_STONE_ALERTS
        )
    ),
    DISPLAY_WIDGETS(
        id = "display_widgets",
        title = "Display & Widgets",
        destinations = listOf(
            SettingsDestination.APPEARANCE,
            SettingsDestination.SCREENSAVER,
            SettingsDestination.WIDGETS
        )
    ),
    BACKUP_SYSTEM(
        id = "backup_system",
        title = "Backup & System",
        destinations = listOf(
            SettingsDestination.BACKUP_RESTORE
        )
    )
}

enum class SettingsDestination(
    val id: String,
    val title: String,
    val sectionKey: String,
    val searchKeywords: String
) {
    CAMERA_VIDEO(
        id = "camera_video",
        title = "Camera & Video",
        sectionKey = "camera",
        searchKeywords = "camera photo video lens zoom ultra-wide shutter sound haptic vibration feedback grid horizon level autofocus touch mirror battery save original exif recording stabilization ois eis audio mic crop auto quality"
    ),
    TIMESTAMP_WATERMARK(
        id = "timestamp_watermark",
        title = "Timestamp & Watermark",
        sectionKey = "timestamp",
        searchKeywords = "timestamp watermark burn-in date time format 24-hour location name project info compass altitude accuracy weather temperature humidity wind font typography size color opacity shadow background padding placement position preview"
    ),
    LOGO_BRANDING(
        id = "logo_branding",
        title = "Logo & PDF Branding",
        sectionKey = "logo",
        searchKeywords = "custom logo stamp size opacity position shape corner radius pdf header logo signature draw prepared by engineer"
    ),
    STORAGE_FILENAMES(
        id = "storage_filenames",
        title = "Storage & Filenames",
        sectionKey = "storage",
        searchKeywords = "storage filenames gallery prefix folder path dcim movies file name save format photos videos"
    ),
    GPS_COORDINATES(
        id = "gps_coordinates",
        title = "GPS & Coordinates",
        sectionKey = "gps",
        searchKeywords = "gps location coordinates dms utm decimal precision latitude longitude auto project switching 10 km radius stability margin corridor"
    ),
    MINI_MAP(
        id = "mini_map",
        title = "Mini-Map Overlay",
        sectionKey = "mini_map",
        searchKeywords = "mini map minimap overlay inset orientation zoom top view distance smart auto 100m 250m 500m 1km 2km 5km 10km 20km custom alignment lhs rhs"
    ),
    NAVIGATION_NOTIFICATIONS(
        id = "navigation_notifications",
        title = "Navigation Notifications",
        sectionKey = "navigation_notifications",
        searchKeywords = "navigation notifications lock screen status bar now bar live update chainage speed location"
    ),
    GLOBAL_VOICE(
        id = "global_voice",
        title = "Voice Announcements",
        sectionKey = "global_voice",
        searchKeywords = "voice announcement speech tts text to speech language rate pitch volume preview alarm navigation milestone survey camera"
    ),
    KM_STONE_ALERTS(
        id = "km_stone_alerts",
        title = "KM Stone Alerts",
        sectionKey = "km_stone_alerts",
        searchKeywords = "navigation alerts km stone monitoring arrival foreground service background persistent notification lock screen haptic vibration sound beep chime advance warning proximity threshold"
    ),
    APPEARANCE(
        id = "appearance",
        title = "Appearance",
        sectionKey = "appearance",
        searchKeywords = "display appearance theme mode dark light amoled black white"
    ),
    SCREENSAVER(
        id = "screensaver",
        title = "Screensaver & HUD",
        sectionKey = "screensaver",
        searchKeywords = "screensaver hud mirror portrait landscape speedometer chainage direction mini map amoled always on display aod burn-in dim brightness timeout"
    ),
    WIDGETS(
        id = "widgets",
        title = "Home Widgets",
        sectionKey = "widgets",
        searchKeywords = "widgets home screen compact navigation mini map dashboard flat theme accent chainage speed"
    ),
    BACKUP_RESTORE(
        id = "backup_restore",
        title = "Backup & Restore",
        sectionKey = "backup_restore",
        searchKeywords = "backup restore export import zip transfer settings history calibration"
    )
}
