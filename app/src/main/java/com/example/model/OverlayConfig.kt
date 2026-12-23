package com.example.model

enum class OverlayTemplate(val title: String) {
    NONE("None / Clean"),
    HIGHWAY_CONSTRUCTION("Highway Construction (Reference)"),
    GPS_COORDINATES_ONLY("GPS Coordinates Only"),
    SITE_INSPECTION("Site Inspection"),
    QUALITY_CONTROL("Quality Control"),
    MINIMAL_TIMESTAMP("Minimal Timestamp")
}

enum class LogoPosition(val displayName: String) {
    TOP_RIGHT("Top Right (Reference)"),
    TOP_LEFT("Top Left"),
    ABOVE_TEXT("Above Chainage Text"),
    BOTTOM_LEFT("Bottom Left"),
    BOTTOM_RIGHT("Bottom Right"),
    TOP_CENTER("Top Center"),
    BOTTOM_CENTER("Bottom Center"),
    CENTER("Center");

    companion object {
        fun fromString(name: String?): LogoPosition {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: TOP_RIGHT
        }
    }
}

enum class LogoShape(val displayName: String) {
    ORIGINAL("Original Aspect"),
    ROUNDED_CORNER("Rounded Corners"),
    CIRCLE("Circular Badge");

    companion object {
        fun fromString(name: String?): LogoShape {
            return entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: ORIGINAL
        }
    }
}

data class OverlayConfig(
    val template: OverlayTemplate = OverlayTemplate.HIGHWAY_CONSTRUCTION,
    val timestampFormat: String = "dd MMMM yyyy h:mm a",
    val coordinatePrecision: Int = 4,           // 4 to 7 decimals
    val showTimestamp: Boolean = true,
    val showCoordinates: Boolean = true,
    val showChainage: Boolean = true,
    val showMapInset: Boolean = true,
    val showProjectInfo: Boolean = true,
    val showTimestampProjectId: Boolean = true,
    val showTimestampWorkType: Boolean = true,
    val showTimestampStretchName: Boolean = true,
    val showTimestampNatureOfWork: Boolean = false,
    val showCompass: Boolean = true,
    val showAltitude: Boolean = true,
    val showAccuracy: Boolean = true,
    val burnInTimestamp: Boolean = true,        // When false: pristine photo with metadata-only timestamp

    // Speed & Direction Visibility (OFF by default for preview and captured media)
    val showSpeedOnPreview: Boolean = false,
    val includeSpeedInCapture: Boolean = false,
    val showDirectionOnPreview: Boolean = false,
    val includeDirectionInCapture: Boolean = false,

    // Logo & Watermark Settings (Default official transparent CTECS logo when no custom logo uploaded)
    val showLogo: Boolean = true,
    val logoPreset: String = "custom",           // "custom" (uses custom logoUri when present, else default transparent CTECS logo)
    val logoUri: String? = null,
    val logoPosition: LogoPosition = LogoPosition.TOP_RIGHT,
    val logoSizeDp: Int = 58,                   // 32 to 140 dp
    val logoOpacity: Float = 0.90f,             // 0.10f to 1.0f
    val logoShape: LogoShape = LogoShape.ORIGINAL,
    val logoCornerRadiusDp: Int = 10,           // 0 to 32 dp
    val logoBorderWidthDp: Int = 0,             // 0 to 6 dp
    val logoBorderColorHex: String = "#FFFFFF",
    val logoMarginXDp: Int = 16,
    val logoMarginYDp: Int = 20,
    val logoScale: Float = 1.0f,
    val logoRotationDegrees: Float = 0f,

    // Additional Independent Custom Text Watermark (default directly below logo)
    val logoCustomTextEnabled: Boolean = true,
    val logoCustomText: String = DEFAULT_LOGO_CUSTOM_TEXT, // Default "CTECS"
    val logoCustomTextFontFamily: String = "Default",      // Default, Sans Serif, Serif, Monospace, Condensed, Cursive, or Device font
    val logoCustomTextSizeSp: Float = 14f,                 // 10f to 48f (independent of weight)
    val logoCustomTextWeight: Int = 700,                   // 400 Normal, 500 Medium, 600 Semi-Bold, 700 Bold, 800 Extra-Bold
    val logoCustomTextItalic: Boolean = false,
    val logoCustomTextColorHex: String = "#FFFFFF",
    val logoCustomTextOpacity: Float = 0.95f,              // 0.10f to 1.0f
    val logoCustomTextLetterSpacingEm: Float = 0.0f,       // -0.05f to 0.30f em
    val logoCustomTextLineSpacingMultiplier: Float = 1.14f,// 0.90f to 2.00f
    val logoCustomTextAlignment: String = "Center",        // Left, Center, Right
    val logoCustomTextSpacingDp: Int = 4,                  // 0 to 32 dp distance from logo
    val logoCustomTextPosition: String = "Below",          // Below (default), Above, Left, Right
    val logoCustomTextOverallAlignment: String = "Auto",   // Auto, Left, Center, Right
    val logoCustomTextBorderEnabled: Boolean = false,
    val logoCustomTextBorderStyle: String = "None",        // None, Thin, Medium, Thick, Custom
    val logoCustomTextBorderWidthDp: Float = 1.5f,         // 0.5f to 8.0f dp (used when Custom)
    val logoCustomTextBorderColorHex: String = "#000000",
    val logoCustomTextBorderOpacity: Float = 0.85f,        // 0.10f to 1.0f
    val logoCustomTextBorderJoinStyle: String = "Rounded", // Rounded, Square
    val logoCustomTextBgEnabled: Boolean = false,          // false = Transparent, true = Solid
    val logoCustomTextBgColorHex: String = "#000000",
    val logoCustomTextBgOpacity: Float = 0.55f,            // 0.05f to 1.0f
    val logoCustomTextBgCornerRadiusDp: Int = 6,           // 0 to 24 dp
    val logoCustomTextShadowEnabled: Boolean = true,
    val logoCustomTextShadowColorHex: String = "#000000",
    val logoCustomTextShadowBlurDp: Float = 3.5f,          // 0f to 16f dp
    val logoCustomTextShadowOpacity: Float = 0.72f,        // 0.05f to 1.0f

    // Typography & Styling
    val fontSizeSp: Float = 24f,
    val fontSizePreset: String = "Medium",      // Tiny (14sp), Small (18sp), Medium (24sp), Big (28sp), Huge (34sp), Huger (42sp), Custom
    val hasTextShadow: Boolean = true,
    val textColorHex: String = "#FFFFFF",
    val textOpacity: Float = 1.0f,              // 0.10f to 1.0f
    val fontFamily: String = "Default",         // Default, Noto Sans, Source Sans Pro, Dancing Script, Monospace, Serif
    val fontStyle: String = "Bold",             // Regular, Medium, Bold, Italic
    val textStrokeWidthDp: Float = 1.5f,
    val customFontPath: String? = null,
    val customFontName: String? = null,
    val textAlignment: String = "Right",        // "Auto", "Right", "Center", "Left"
    val lineSpacingFactor: Float = 0.32f,

    // Background style & color
    val backgroundStyle: String = "Transparent", // Transparent, Solid, Translucent Glass
    val backgroundOpacity: Float = 0.0f,        // 0.0f to 1.0f
    val backgroundColorHex: String = "#000000",

    // Placement & Formatting
    val watermarkPosition: String = "Bottom Right", // Bottom Right, Bottom Center, Bottom Left, Top Right, Top Center, Top Left, Center
    val timePosition: String = "Time in above", // Time in above vs Time in below
    val timestampMarginMode: String = "One line",
    val showIndexNumber: Boolean = true,
    val resolutionOption: String = "1920 x 1080",
    val saveOriginalImage: Boolean = false,

    // Address & Location selector (from reference Screenshot 2)
    val locationAddressOption: String = "None", // None, India, Uttarakhand, Garhwal Division, Rehmadpur, National Highway 58, Sant Niwas, Full Address
    val customAddressText: String = "",
    val gpsAccuracyMarginPreset: String = "±5m",
    val customTag: String = "",

    // PDF Default Logo & Signature
    val pdfLogoUri: String? = null,
    val includePdfLogoDefault: Boolean = true,
    val pdfSignatureUri: String? = null,
    val includePdfSignatureDefault: Boolean = true,
    val pdfDefaultPreparedBy: String = "Site Engineer",

    // Dynamic Current Location Name
    val showLocationName: Boolean = true,
    val lastDetectedLocationName: String = "",

    // Manual Overlay Padding Adjustment (4-side controls in dp)
    val useSamePaddingForPhotoAndVideo: Boolean = true,
    val photoPaddingTopDp: Int = 16,
    val photoPaddingBottomDp: Int = 20,
    val photoPaddingLeftDp: Int = 16,
    val photoPaddingRightDp: Int = 16,
    val videoPaddingTopDp: Int = 16,
    val videoPaddingBottomDp: Int = 20,
    val videoPaddingLeftDp: Int = 16,
    val videoPaddingRightDp: Int = 16,

    // Independent Photo & Video Mini Map Overlay Settings
    val photoMiniMap: MiniMapStyleConfig = MiniMapStyleConfig(),
    val videoMiniMap: MiniMapStyleConfig = MiniMapStyleConfig(),

    // Camera Timestamp & Watermark -> Weather Information (Default OFF to preserve existing output)
    val showWeatherInfo: Boolean = false,
    val weatherShowTemperature: Boolean = true,
    val weatherShowCondition: Boolean = false,
    val weatherShowLocationName: Boolean = true,
    val weatherShowCoordinates: Boolean = true,
    val weatherShowHumidity: Boolean = false,
    val weatherShowWindSpeed: Boolean = false,
    val weatherShowWindDirection: Boolean = false,
    val weatherDisplayFormat: WeatherDisplayFormat = WeatherDisplayFormat.COMPACT,
    val weatherOmitIfStale: Boolean = true
) {
    fun getEffectivePadding(isVideo: Boolean): OverlayPadding {
        return if (isVideo && !useSamePaddingForPhotoAndVideo) {
            OverlayPadding(
                top = videoPaddingTopDp,
                bottom = videoPaddingBottomDp,
                left = videoPaddingLeftDp,
                right = videoPaddingRightDp
            )
        } else {
            OverlayPadding(
                top = photoPaddingTopDp,
                bottom = photoPaddingBottomDp,
                left = photoPaddingLeftDp,
                right = photoPaddingRightDp
            )
        }
    }

    fun getEffectiveMiniMapConfig(isVideo: Boolean): MiniMapStyleConfig {
        return if (isVideo) videoMiniMap else photoMiniMap
    }

    fun isMiniMapActive(isVideo: Boolean): Boolean {
        return showMapInset &&
            template != OverlayTemplate.MINIMAL_TIMESTAMP &&
            getEffectiveMiniMapConfig(isVideo).enabled
    }

    fun resolvedLogoCustomText(): String =
        logoCustomText.trim().ifBlank { DEFAULT_LOGO_CUSTOM_TEXT }

    fun effectiveLogoCustomTextBorderWidthDp(): Float {
        if (!logoCustomTextBorderEnabled) return 0f
        return when (logoCustomTextBorderStyle.trim().lowercase()) {
            "none", "no border" -> 0f
            "thin", "thin border" -> 1.0f
            "medium", "medium border" -> 2.0f
            "thick", "thick border" -> 3.5f
            else -> logoCustomTextBorderWidthDp.coerceIn(0.5f, 8.0f)
        }
    }

    /**
     * Resets ONLY custom text watermark settings back to their clean minimal defaults.
     * Existing logo configuration (logoUri, preset, size, opacity, shape, position, borders) is untouched.
     */
    fun resetCustomTextWatermarkOnly(): OverlayConfig = copy(
        logoCustomTextEnabled = true,
        logoCustomText = DEFAULT_LOGO_CUSTOM_TEXT,
        logoCustomTextFontFamily = "Default",
        logoCustomTextSizeSp = 14f,
        logoCustomTextWeight = 700,
        logoCustomTextItalic = false,
        logoCustomTextColorHex = "#FFFFFF",
        logoCustomTextOpacity = 0.95f,
        logoCustomTextLetterSpacingEm = 0.0f,
        logoCustomTextLineSpacingMultiplier = 1.14f,
        logoCustomTextAlignment = "Center",
        logoCustomTextSpacingDp = 4,
        logoCustomTextPosition = "Below",
        logoCustomTextOverallAlignment = "Auto",
        logoCustomTextBorderEnabled = false,
        logoCustomTextBorderStyle = "None",
        logoCustomTextBorderWidthDp = 1.5f,
        logoCustomTextBorderColorHex = "#000000",
        logoCustomTextBorderOpacity = 0.85f,
        logoCustomTextBorderJoinStyle = "Rounded",
        logoCustomTextBgEnabled = false,
        logoCustomTextBgColorHex = "#000000",
        logoCustomTextBgOpacity = 0.55f,
        logoCustomTextBgCornerRadiusDp = 6,
        logoCustomTextShadowEnabled = true,
        logoCustomTextShadowColorHex = "#000000",
        logoCustomTextShadowBlurDp = 3.5f,
        logoCustomTextShadowOpacity = 0.72f
    )

    companion object {
        const val DEFAULT_LOGO_CUSTOM_TEXT = "CTECS"
    }
}

data class OverlayPadding(
    val top: Int = 16,
    val bottom: Int = 20,
    val left: Int = 16,
    val right: Int = 16
)

/**
 * Immutable snapshot captured at the exact shutter click moment.
 */
data class CaptureSnapshot(
    val timestamp: Long,
    val location: GeoPoint? = null,
    val locationName: String = "",
    val gpsAccuracy: Float = 0f,
    val bearing: Float? = null,
    val matchResult: ChainageMatchResult = ChainageMatchResult(),
    val projectProfile: ProjectProfile = ProjectProfile(),
    val overlayConfig: OverlayConfig = OverlayConfig(),
    val activeRoute: RouteData? = null,
    val deviceRotationDegrees: Int = 0,
    val compassHeading: String = "",
    val compassAzimuth: Float = 0f,
    val speedMps: Float? = null,
    val filenameFormatPreset: String = "highway_YYYYMMDD_HHMMSS",
    val customFilenamePrefix: String = "",
    val isDarkTheme: Boolean = true,
    val lastValidLocation: GeoPoint? = null,
    val lastValidBearing: Float? = null,
    val isGpsRetained: Boolean = false,
    val isVideoCapture: Boolean = false,
    val weatherObservation: WeatherObservation? = null,
    val weatherIsFreshAtCapture: Boolean = false,
    val is24HourFormat: Boolean = false,
    val coordinateFormat: CoordinateFormat = CoordinateFormat.DECIMAL,
    val photoJpegQuality: Int = 98,
    val preserveExif: Boolean = true,
    val videoQualityPreset: OutputQualityPreset = OutputQualityPreset.MAXIMUM,
    val videoOutputSizeOptimization: Boolean = false,
    val targetVideoFps: Int = 30,
    val cropMode: CameraCropMode = CameraCropMode.FULL,
    val cameraExifMetadata: Map<String, String> = emptyMap(),
    val videoElapsedMs: Long? = null,
    val landscapeFullTargetAspectRatio: Float? = null,
    val thermalMetadata: com.example.camera.thermal.ThermalMeasurement? = null
) {
    val displayChainage: String
        get() = matchResult.displayChainage

    val effectiveMiniMapLocation: GeoPoint?
        get() = location ?: lastValidLocation

    val effectiveMiniMapBearing: Float?
        get() = bearing ?: lastValidBearing
}
