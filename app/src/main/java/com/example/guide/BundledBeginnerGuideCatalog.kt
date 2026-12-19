package com.example.guide

/**
 * Bundled default Beginner Guide catalog for CTECS.
 *
 * Every tutorial step is tied to:
 * - A real feature ID verified against [ACTIVE_APP_FEATURE_IDS] so removed features never appear.
 * - An independent per-feature `contentVersion` so updates highlight ONLY genuinely new or modified items.
 * - Stable UI anchor IDs matching actual Compose controls on each screen.
 * - Short, plain-English descriptions with 1-2 simple "How to use" actions.
 */
object BundledBeginnerGuideCatalog {

  const val BUNDLED_CATALOG_VERSION = "2.2.0"

  /**
   * Canonical registry of features actually present in this installed CTECS build.
   * When future app versions remove a feature from this set, its tutorials are automatically
   * hidden even if present in cached or remote guide definitions.
   */
  val ACTIVE_APP_FEATURE_IDS: Set<String> = setOf(
    // Home
    "home_project_select",
    "home_live_chainage",
    "home_gps_status",
    "home_mini_map",
    "home_km_stones",
    "home_weather_card",
    "home_quick_shortcuts",
    "home_main_navigation",
    // Projects
    "projects_create",
    "projects_import_kmz",
    "projects_select_active",
    "projects_settings_config",
    "projects_edit_delete",
    // Chainage Calibration
    "calibration_import_centreline",
    "calibration_gps_original_corrected",
    "calibration_verified_coverage",
    "calibration_compare_apply",
    "calibration_cumulative_export",
    // Camera
    "camera_open_capture",
    "camera_video_recording",
    "camera_overlays_chainage_project",
    "camera_logo_custom_text_watermark",
    "camera_settings_save",
    // Gallery
    "gallery_view_filter_sort",
    "gallery_info_projects",
    "gallery_share_export_backup",
    // Survey
    "survey_start_gps_route",
    "survey_chainage_recording",
    "survey_kmz_export",
    // DPR & Notes
    "dpr_create_activities",
    "dpr_chainage_observations_photos",
    "dpr_save_share_qc",
    // Weather & MoRTH
    "weather_current_rain",
    "weather_chainage_minimap",
    "weather_activity_morth_cautions",
    "weather_site_hourly_planning",
    // Highway Tools (all 26 real tools)
    "tools_survey_geometry",
    "tools_earthwork_pavement",
    "tools_concrete_structures",
    "tools_materials_qc_safety",
    "tools_quantity_equipment_standards",
    // Settings
    "settings_camera_watermark",
    "settings_gps_map_alerts",
    "settings_appearance_backup_updates",
    "settings_beginner_guide",
  )

  fun buildDefaultCatalog(): BeginnerGuideCatalog = BeginnerGuideCatalog(
    catalogVersion = BUNDLED_CATALOG_VERSION,
    schemaVersion = 1,
    source = GuideContentSource.BUNDLED,
    updatedAt = "2026-12-09",
    modules = listOf(
      gettingStartedModule(),
      projectsModule(),
      chainageCalibrationModule(),
      cameraModule(),
      galleryModule(),
      surveyModule(),
      dprAndNotesModule(),
      weatherModule(),
      toolsModule(),
      settingsModule(),
    ),
  )

  // --------------------------------------------------------------------------
  // 1. GETTING STARTED (Home Page & Navigation)
  // --------------------------------------------------------------------------
  private fun gettingStartedModule() = GuideModule(
    moduleId = "mod_getting_started",
    categoryId = GuideCategoryId.GETTING_STARTED,
    title = "Home & Main Navigation",
    subtitle = "Project selection, live chainage, GPS, mini map & shortcuts",
    screenId = GuideScreenId.HOME,
    iconKey = "home",
    tutorialVersion = 2,
    steps = listOf(
      GuideStep(
        stepId = "home_project_select",
        featureId = "home_project_select",
        contentVersion = 1,
        title = "Project Selection",
        description = "Shows your active highway project and lets you switch or manage projects anytime.",
        howToUse = listOf(
          "Tap the project chip at the top of Home.",
          "Pick an existing project or tap Projects to create a new one.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "home_project_selector",
        iconKey = "folder",
        allowDirectInteraction = true,
      ),
      GuideStep(
        stepId = "home_live_chainage",
        featureId = "home_live_chainage",
        contentVersion = 2,
        title = "Live Chainage",
        description = "Displays your current highway chainage and road side (LHS/RHS) using GPS and your project alignment.",
        howToUse = listOf(
          "Move along the alignment to see chainage update live.",
          "Tap the chainage card to open calibration or chainage tools.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "home_chainage_card",
        iconKey = "route",
      ),
      GuideStep(
        stepId = "home_gps_status",
        featureId = "home_gps_status",
        contentVersion = 1,
        title = "GPS Status",
        description = "Shows live satellite signal strength and GPS accuracy for reliable field measurements.",
        howToUse = listOf(
          "Check the GPS indicator before taking survey or calibration readings.",
          "Step into open sky if accuracy drops.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "home_gps_badge",
        iconKey = "gps",
      ),
      GuideStep(
        stepId = "home_mini_map",
        featureId = "home_mini_map",
        contentVersion = 2,
        title = "Mini Map & Centreline",
        description = "Shows your live position, direction and the selected highway centreline.",
        howToUse = listOf(
          "View the centreline path and nearby kilometre stones.",
          "Pinch or tap map controls to inspect alignment coverage.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "home_mini_map",
        iconKey = "map",
      ),
      GuideStep(
        stepId = "home_km_stones",
        featureId = "home_km_stones",
        contentVersion = 1,
        title = "Kilometre Stones",
        description = "Highlights nearby KM stones along your highway route and supports arrival alerts.",
        howToUse = listOf(
          "Watch upcoming KM markers along the centreline.",
          "Enable KM Stone Alerts in Settings for approach reminders.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "home_mini_map",
        iconKey = "flag",
      ),
      GuideStep(
        stepId = "home_weather_card",
        featureId = "home_weather_card",
        contentVersion = 2,
        title = "Weather & Work Cautions",
        description = "Shows current site weather and opens rain forecasts with MoRTH work guidance.",
        howToUse = listOf(
          "Tap the Weather shortcut to view live rain probability.",
          "Check work cautions before starting earthwork, bitumen or concrete.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "home_weather_shortcut",
        iconKey = "weather",
        allowDirectInteraction = true,
      ),
      GuideStep(
        stepId = "home_quick_shortcuts",
        featureId = "home_quick_shortcuts",
        contentVersion = 2,
        title = "Swipe Up for Tools",
        description = "Opens Tools with Quick Access to KMZ, Survey, Notes, and Highway Calculators.",
        howToUse = listOf(
          "Swipe up from the bottom edge of Home to open Tools.",
          "Use Quick Access for KMZ, Survey, and Notes or open any highway calculator.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "home_quick_actions",
        iconKey = "apps",
      ),
      GuideStep(
        stepId = "home_main_navigation",
        featureId = "home_main_navigation",
        contentVersion = 1,
        title = "Main Navigation",
        description = "Switches quickly between Home, Camera, Gallery and Settings.",
        howToUse = listOf(
          "Use the bottom bar to move between core screens.",
          "Tap Camera anytime for instant geo-tagged site photos.",
        ),
        screenId = GuideScreenId.HOME,
        targetAnchorId = "main_bottom_nav",
        iconKey = "navigation",
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 2. PROJECTS & KMZ/KML
  // --------------------------------------------------------------------------
  private fun projectsModule() = GuideModule(
    moduleId = "mod_projects",
    categoryId = GuideCategoryId.PROJECTS_KMZ,
    title = "Project Management & KMZ",
    subtitle = "Create projects, import KMZ/KML files & configure project settings",
    screenId = GuideScreenId.PROJECTS,
    iconKey = "folder",
    tutorialVersion = 2,
    steps = listOf(
      GuideStep(
        stepId = "projects_create",
        featureId = "projects_create",
        contentVersion = 1,
        title = "Create New Project",
        description = "Creates a separate workspace for each highway package with its own route, photos and settings.",
        howToUse = listOf(
          "Tap Create New Project.",
          "Enter the highway name, stretch details and chainage format.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_create_button",
        iconKey = "add",
      ),
      GuideStep(
        stepId = "projects_import_kmz",
        featureId = "projects_import_kmz",
        contentVersion = 1,
        title = "Import KMZ / KML",
        description = "Loads your highway centreline alignment so CTECS can match live GPS to exact chainage.",
        howToUse = listOf(
          "Open a project and tap Routes / Import KMZ.",
          "Choose a .kmz or .kml file from your device storage.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_header",
        iconKey = "upload",
      ),
      GuideStep(
        stepId = "projects_select_active",
        featureId = "projects_select_active",
        contentVersion = 1,
        title = "Select Active Project",
        description = "Switches which highway alignment, overlays and MoRTH specification are active across the app.",
        howToUse = listOf(
          "Tap any project card to make it active.",
          "Home, Camera, Weather and Survey automatically follow the active project.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_list",
        iconKey = "check",
      ),
      GuideStep(
        stepId = "projects_settings_config",
        featureId = "projects_settings_config",
        contentVersion = 2,
        title = "Project Configurations",
        description = "Stores project-specific chainage offsets, MoRTH specification edition and overlay metadata.",
        howToUse = listOf(
          "Open a project dashboard to adjust its routes, calibration and MoRTH edition.",
          "Changes apply safely only to that project.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_list",
        iconKey = "settings",
      ),
      GuideStep(
        stepId = "projects_edit_delete",
        featureId = "projects_edit_delete",
        contentVersion = 1,
        title = "Edit & Delete Projects",
        description = "Lets you rename, update or remove old highway projects safely with confirmation.",
        howToUse = listOf(
          "Use the project menu icon to edit details or archive/delete.",
          "Export a local project package first if you want a backup copy.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_list",
        iconKey = "edit",
        isSafePreviewOnly = true,
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 3. CHAINAGE CALIBRATION
  // --------------------------------------------------------------------------
  private fun chainageCalibrationModule() = GuideModule(
    moduleId = "mod_calibration",
    categoryId = GuideCategoryId.CHAINAGE_CALIBRATION,
    title = "KMZ Chainage Calibration",
    subtitle = "±2.5 KM verified coverage, live line map & cumulative KMZ/KML export",
    screenId = GuideScreenId.PROJECTS,
    iconKey = "tune",
    tutorialVersion = 3,
    steps = listOf(
      GuideStep(
        stepId = "calibration_import_centreline",
        featureId = "calibration_import_centreline",
        contentVersion = 2,
        title = "Select Alignment Centreline",
        description = "Picks the highway KMZ/KML centreline that will be matched and calibrated against field chainage.",
        howToUse = listOf(
          "Open Projects → Routes and open Chainage Calibration.",
          "Confirm your imported KMZ/KML centreline is selected.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_header",
        iconKey = "route",
      ),
      GuideStep(
        stepId = "calibration_gps_original_corrected",
        featureId = "calibration_gps_original_corrected",
        contentVersion = 3,
        title = "Original vs Corrected Chainage",
        description = "Shows raw KMZ chainage alongside your live calibrated chainage calculated along the centreline.",
        howToUse = listOf(
          "Stand at a known KM stone or verified reference point.",
          "Compare Original Chainage with the Corrected Live Chainage.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_list",
        iconKey = "compare",
        changeType = GuideChangeType.MODIFIED,
      ),
      GuideStep(
        stepId = "calibration_verified_coverage",
        featureId = "calibration_verified_coverage",
        contentVersion = 3,
        title = "±2.5 KM Coverage",
        description = "Every verified reference covers 2.5 km before and 2.5 km after (5 km total) and shifts automatically as you drive.",
        howToUse = listOf(
          "Enter the verified chainage at your current point and tap Apply.",
          "Watch the live 2D line map and remaining coverage indicator update automatically.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_list",
        iconKey = "tune",
        changeType = GuideChangeType.MODIFIED,
      ),
      GuideStep(
        stepId = "calibration_compare_apply",
        featureId = "calibration_compare_apply",
        contentVersion = 2,
        title = "Apply & Save Locally",
        description = "Saves verified calibration references locally so all app screens use accurate chainage immediately.",
        howToUse = listOf(
          "Review the before/after chainage comparison.",
          "Tap Apply and Save to store the calibration without altering original KMZ coordinates.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_list",
        iconKey = "check",
      ),
      GuideStep(
        stepId = "calibration_cumulative_export",
        featureId = "calibration_cumulative_export",
        contentVersion = 3,
        title = "Cumulative Export",
        description = "Saves the complete corrected highway alignment with all verified calibrations as a KMZ or KML file.",
        howToUse = listOf(
          "Tap Export KMZ or Export KML after saving your references.",
          "Share or store the corrected alignment file locally for field teams.",
        ),
        screenId = GuideScreenId.PROJECTS,
        targetAnchorId = "projects_list",
        iconKey = "download",
        changeType = GuideChangeType.ADDED,
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 4A. CAMERA
  // --------------------------------------------------------------------------
  private fun cameraModule() = GuideModule(
    moduleId = "mod_camera",
    categoryId = GuideCategoryId.CAMERA_GALLERY,
    title = "Camera & Watermarks",
    subtitle = "Capture photos & videos with timestamp, GPS, chainage & custom logo text",
    screenId = GuideScreenId.CAMERA,
    iconKey = "camera",
    tutorialVersion = 3,
    steps = listOf(
      GuideStep(
        stepId = "camera_open_capture",
        featureId = "camera_open_capture",
        contentVersion = 1,
        title = "Capture Photo",
        description = "Captures a site photo with your configured timestamp, GPS coordinates and project details.",
        howToUse = listOf(
          "Frame your highway work and tap the shutter button.",
          "Photos save automatically into your project gallery.",
        ),
        screenId = GuideScreenId.CAMERA,
        targetAnchorId = "camera_shutter_button",
        iconKey = "camera",
      ),
      GuideStep(
        stepId = "camera_video_recording",
        featureId = "camera_video_recording",
        contentVersion = 1,
        title = "Record Video",
        description = "Records field inspection videos with live chainage, GPS and timestamp overlays burned in.",
        howToUse = listOf(
          "Switch to Video mode beside the shutter button.",
          "Tap once to start recording and tap again to save.",
        ),
        screenId = GuideScreenId.CAMERA,
        targetAnchorId = "camera_mode_switch",
        iconKey = "videocam",
      ),
      GuideStep(
        stepId = "camera_overlays_chainage_project",
        featureId = "camera_overlays_chainage_project",
        contentVersion = 2,
        title = "Chainage & Project Overlay",
        description = "Displays live chainage, road side, GPS accuracy, timestamp and project name directly on captures.",
        howToUse = listOf(
          "Verify live chainage on the preview before capturing.",
          "Customise visible fields anytime in Timestamp & Watermark settings.",
        ),
        screenId = GuideScreenId.CAMERA,
        targetAnchorId = "camera_overlay_hud",
        iconKey = "layers",
      ),
      GuideStep(
        stepId = "camera_logo_custom_text_watermark",
        featureId = "camera_logo_custom_text_watermark",
        contentVersion = 3,
        title = "Default Logo & Custom Text",
        description = "Shows the official CTECS logo by default or your uploaded logo with optional custom text below it.",
        howToUse = listOf(
          "Open Settings → Logo & PDF Branding to upload a custom logo.",
          "Use the Custom Text section to change font, colour, alignment and spacing below the logo.",
        ),
        screenId = GuideScreenId.CAMERA,
        targetAnchorId = "camera_settings_shortcut",
        iconKey = "branding",
        changeType = GuideChangeType.ADDED,
      ),
      GuideStep(
        stepId = "camera_settings_save",
        featureId = "camera_settings_save",
        contentVersion = 1,
        title = "Camera Settings & Gallery",
        description = "Quickly open camera preferences or review newly saved photos and videos.",
        howToUse = listOf(
          "Tap the settings icon in Camera for grid, sound and watermark controls.",
          "Tap the gallery thumbnail to inspect your latest capture.",
        ),
        screenId = GuideScreenId.CAMERA,
        targetAnchorId = "camera_settings_shortcut",
        iconKey = "settings",
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 4B. GALLERY
  // --------------------------------------------------------------------------
  private fun galleryModule() = GuideModule(
    moduleId = "mod_gallery",
    categoryId = GuideCategoryId.CAMERA_GALLERY,
    title = "Gallery & Media",
    subtitle = "Browse, filter, inspect info, share & organise photos by project",
    screenId = GuideScreenId.PHOTOS,
    iconKey = "photo",
    tutorialVersion = 1,
    steps = listOf(
      GuideStep(
        stepId = "gallery_view_filter_sort",
        featureId = "gallery_view_filter_sort",
        contentVersion = 1,
        title = "View, Filter & Sort Media",
        description = "Displays all captured site photos and videos with quick filters by date, media type or search.",
        howToUse = listOf(
          "Use the top filter and sort options to find site captures quickly.",
          "Tap any photo or video to view it full screen.",
        ),
        screenId = GuideScreenId.PHOTOS,
        targetAnchorId = "photos_header",
        iconKey = "photo",
      ),
      GuideStep(
        stepId = "gallery_info_projects",
        featureId = "gallery_info_projects",
        contentVersion = 1,
        title = "Photo Info & Project Folders",
        description = "Organises media project-wise and preserves chainage, GPS coordinates and capture timestamps.",
        howToUse = listOf(
          "Open any photo and tap Info to check chainage and location metadata.",
          "Switch project filters to isolate evidence for a specific highway package.",
        ),
        screenId = GuideScreenId.PHOTOS,
        targetAnchorId = "photos_grid",
        iconKey = "info",
      ),
      GuideStep(
        stepId = "gallery_share_export_backup",
        featureId = "gallery_share_export_backup",
        contentVersion = 1,
        title = "Share, Export & Local Backup",
        description = "Shares selected captures for reports and supports local device backup where configured.",
        howToUse = listOf(
          "Long-press items to select multiple photos for sharing or export.",
          "Use Settings → Backup & Restore to back up project records locally.",
        ),
        screenId = GuideScreenId.PHOTOS,
        targetAnchorId = "photos_grid",
        iconKey = "share",
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 5A. SURVEY
  // --------------------------------------------------------------------------
  private fun surveyModule() = GuideModule(
    moduleId = "mod_survey",
    categoryId = GuideCategoryId.SURVEY_DPR,
    title = "GPS Survey & Routes",
    subtitle = "Record highway routes, track GPS chainage & export KMZ/KML files",
    screenId = GuideScreenId.SURVEY,
    iconKey = "route",
    tutorialVersion = 1,
    steps = listOf(
      GuideStep(
        stepId = "survey_start_gps_route",
        featureId = "survey_start_gps_route",
        contentVersion = 1,
        title = "Start GPS Survey",
        description = "Starts live GPS tracking to record a new highway centreline or survey an existing route.",
        howToUse = listOf(
          "Choose or create a route alignment and confirm GPS lock.",
          "Tap Start Survey to begin recording points smoothly.",
        ),
        screenId = GuideScreenId.SURVEY,
        targetAnchorId = "survey_header",
        iconKey = "gps",
      ),
      GuideStep(
        stepId = "survey_chainage_recording",
        featureId = "survey_chainage_recording",
        contentVersion = 1,
        title = "Chainage & Route Recording",
        description = "Configures start chainage, interval spacing and captures road features as you travel.",
        howToUse = listOf(
          "Set your starting chainage and direction before moving.",
          "Mark key structures or observations without stopping recording.",
        ),
        screenId = GuideScreenId.SURVEY,
        targetAnchorId = "survey_content",
        iconKey = "route",
      ),
      GuideStep(
        stepId = "survey_kmz_export",
        featureId = "survey_kmz_export",
        contentVersion = 1,
        title = "Save & Generate KMZ / KML",
        description = "Saves your recorded alignment and exports ready-to-use KMZ or KML files.",
        howToUse = listOf(
          "Tap Stop and Save when your survey stretch is complete.",
          "Export the route as KMZ/KML to reuse in CTECS or Google Earth.",
        ),
        screenId = GuideScreenId.SURVEY,
        targetAnchorId = "survey_content",
        iconKey = "download",
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 5B. DPR & NOTES
  // --------------------------------------------------------------------------
  private fun dprAndNotesModule() = GuideModule(
    moduleId = "mod_dpr_notes",
    categoryId = GuideCategoryId.SURVEY_DPR,
    title = "DPR & Site Notes",
    subtitle = "Record daily progress reports, chainages, site photos & quality notes",
    screenId = GuideScreenId.NOTES,
    iconKey = "assignment",
    tutorialVersion = 1,
    steps = listOf(
      GuideStep(
        stepId = "dpr_create_activities",
        featureId = "dpr_create_activities",
        contentVersion = 1,
        title = "Create DPR & Work Activities",
        description = "Records structured daily highway progress with activity type, layer details and quantities.",
        howToUse = listOf(
          "Tap New Report or Note to start today's entry.",
          "Add highway work activities such as Earthwork, GSB, WMM, DBM or PQC.",
        ),
        screenId = GuideScreenId.NOTES,
        targetAnchorId = "notes_header",
        iconKey = "assignment",
      ),
      GuideStep(
        stepId = "dpr_chainage_observations_photos",
        featureId = "dpr_chainage_observations_photos",
        contentVersion = 1,
        title = "Chainages, Observations & Photos",
        description = "Links exact start/end chainages, site notes and geo-tagged photographs to each activity.",
        howToUse = listOf(
          "Enter From and To chainages along with road side.",
          "Attach site photos and add field or quality observations.",
        ),
        screenId = GuideScreenId.NOTES,
        targetAnchorId = "notes_content",
        iconKey = "photo",
      ),
      GuideStep(
        stepId = "dpr_save_share_qc",
        featureId = "dpr_save_share_qc",
        contentVersion = 1,
        title = "Save, Share & Quality Logs",
        description = "Saves reports locally and exports clean summaries for supervisors and quality reviews.",
        howToUse = listOf(
          "Tap Save to keep the report inside your project history.",
          "Use Share or Export PDF to send daily progress to your team.",
        ),
        screenId = GuideScreenId.NOTES,
        targetAnchorId = "notes_content",
        iconKey = "share",
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 6. WEATHER & QUALITY (MoRTH Compliance)
  // --------------------------------------------------------------------------
  private fun weatherModule() = GuideModule(
    moduleId = "mod_weather",
    categoryId = GuideCategoryId.WEATHER_QUALITY,
    title = "Weather & MoRTH Cautions",
    subtitle = "Live chainage weather, mini map, rain forecast & site work suitability",
    screenId = GuideScreenId.WEATHER,
    iconKey = "weather",
    tutorialVersion = 3,
    steps = listOf(
      GuideStep(
        stepId = "weather_current_rain",
        featureId = "weather_current_rain",
        contentVersion = 3,
        title = "Current Weather & Rain Advisory",
        description = "Shows live temperature, feels-like reading, rain probability and rainfall alerts for your site.",
        howToUse = listOf(
          "Check the main weather card before dispatching paving or concreting teams.",
          "Tap Refresh to fetch the latest live forecast.",
        ),
        screenId = GuideScreenId.WEATHER,
        targetAnchorId = "weather_main_card",
        iconKey = "weather",
        changeType = GuideChangeType.MODIFIED,
      ),
      GuideStep(
        stepId = "weather_chainage_minimap",
        featureId = "weather_chainage_minimap",
        contentVersion = 3,
        title = "Project Chainage & Live Mini Map",
        description = "Displays your live GPS-matched project chainage and compact highway centreline right on Weather.",
        howToUse = listOf(
          "Confirm your active project name, chainage and LHS/RHS side.",
          "Use the compact mini map to verify your exact position along the alignment.",
        ),
        screenId = GuideScreenId.WEATHER,
        targetAnchorId = "weather_minimap_card",
        iconKey = "map",
        changeType = GuideChangeType.ADDED,
      ),
      GuideStep(
        stepId = "weather_activity_morth_cautions",
        featureId = "weather_activity_morth_cautions",
        contentVersion = 3,
        title = "Activity & MoRTH Work Cautions",
        description = "Checks selected highway activities against project-specific MoRTH specifications for rain, wind and temperature.",
        howToUse = listOf(
          "Select your highway work activity (Earthwork, Bitumen, Concrete, PQC).",
          "Review the concise MoRTH caution status before starting execution.",
        ),
        screenId = GuideScreenId.WEATHER,
        targetAnchorId = "weather_morth_card",
        iconKey = "verified",
        changeType = GuideChangeType.ADDED,
      ),
      GuideStep(
        stepId = "weather_site_hourly_planning",
        featureId = "weather_site_hourly_planning",
        contentVersion = 2,
        title = "Site Verification & Hourly Planning",
        description = "Lets you enter measured site temperatures and plan safe hourly work windows.",
        howToUse = listOf(
          "Scroll to Hourly Work Planning to spot dry execution slots.",
          "Enter measured mix or surface temperatures for accurate site verification.",
        ),
        screenId = GuideScreenId.WEATHER,
        targetAnchorId = "weather_hourly_section",
        iconKey = "schedule",
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 7A. HIGHWAY TOOLS (Every real tool in SmartHighwayToolsScreen)
  // --------------------------------------------------------------------------
  private fun toolsModule() = GuideModule(
    moduleId = "mod_tools",
    categoryId = GuideCategoryId.TOOLS_SETTINGS,
    title = "Highway Engineering Tools",
    subtitle = "All 26 MoRTH & IRC calculators, KMZ converter & QC registers",
    screenId = GuideScreenId.TOOLS,
    iconKey = "build",
    tutorialVersion = 2,
    steps = listOf(
      GuideStep(
        stepId = "tools_survey_geometry",
        featureId = "tools_survey_geometry",
        contentVersion = 1,
        title = "Survey & Geometry Tools (7 Tools)",
        description = "Includes KMZ/KML Converter, Chainage, Distance & Gradient, Curve, Level, Area and Volume calculators.",
        howToUse = listOf(
          "Tap Survey & Geometry to filter these 7 tools (e.g., enter 10+000 to 10+500 in Chainage Calculator for station lists).",
          "Use KMZ/KML Converter to simplify heavy files into a single calibrated centreline.",
        ),
        screenId = GuideScreenId.TOOLS,
        targetAnchorId = "tools_header",
        iconKey = "route",
      ),
      GuideStep(
        stepId = "tools_earthwork_pavement",
        featureId = "tools_earthwork_pavement",
        contentVersion = 1,
        title = "Earthwork & Pavement Tools (4 Tools)",
        description = "Covers Earthwork & Embankment (Cl. 305), Pavement Layers (BC/DBM/WMM/GSB), Tack Coat (Cl. 503) and Prime Coat (Cl. 502) tests.",
        howToUse = listOf(
          "Select Earthwork & Pavements to calculate lift thickness, binder tonnage or tray spray rates.",
          "Example: Enter tray weight before/after spray in Tack Coat Test to verify kg/m² compliance and export PDF.",
        ),
        screenId = GuideScreenId.TOOLS,
        targetAnchorId = "tools_categories",
        iconKey = "layers",
      ),
      GuideStep(
        stepId = "tools_concrete_structures",
        featureId = "tools_concrete_structures",
        contentVersion = 1,
        title = "Concrete & Structures (4 Tools)",
        description = "Provides Concrete Mix & TM Loads, Steel Rebar (D²/162 & BBS), PQC Joint Dowel/Tie Bars and Drainage & Culverts.",
        howToUse = listOf(
          "Filter by Concrete & Structures and enter member dimensions or bar diameters.",
          "Example: Enter length, width and depth in Concrete Calculator to get m³ and transit mixer trips.",
        ),
        screenId = GuideScreenId.TOOLS,
        targetAnchorId = "tools_grid",
        iconKey = "build",
      ),
      GuideStep(
        stepId = "tools_materials_qc_safety",
        featureId = "tools_materials_qc_safety",
        contentVersion = 1,
        title = "Materials, QC & Safety (6 Tools)",
        description = "Includes Soil & Subgrade Lab, Aggregate Tests, Bitumen Testing, Asphalt Plant Marshall QC, Work-Zone Safety Audit and QC Register.",
        howToUse = listOf(
          "Open Materials & QC Tests to check lab test limits (IS:2720, IS:73, IRC:SP:55).",
          "Use QC & Inspection Register to log RFI, WIR and NCR records per project.",
        ),
        screenId = GuideScreenId.TOOLS,
        targetAnchorId = "tools_grid",
        iconKey = "verified",
      ),
      GuideStep(
        stepId = "tools_quantity_equipment_standards",
        featureId = "tools_quantity_equipment_standards",
        contentVersion = 2,
        title = "Equipment, Utilities & Standards (5 Tools)",
        description = "Includes Road Marking & Furniture, Equipment Productivity, Unit Converter, Working Days & Coordinates, and MoRTH & IRC Standards.",
        howToUse = listOf(
          "Use Equipment Productivity to estimate sensor paver MT/hr and tipper cycles.",
          "Open MoRTH & IRC Standards anytime to check verified specification clauses.",
        ),
        screenId = GuideScreenId.TOOLS,
        targetAnchorId = "tools_grid",
        iconKey = "menu_book",
      ),
    ),
  )

  // --------------------------------------------------------------------------
  // 7B. SETTINGS
  // --------------------------------------------------------------------------
  private fun settingsModule() = GuideModule(
    moduleId = "mod_settings",
    categoryId = GuideCategoryId.TOOLS_SETTINGS,
    title = "Settings & Preferences",
    subtitle = "Camera, watermarks, GPS, appearance, local backup, updates & guide",
    screenId = GuideScreenId.SETTINGS,
    iconKey = "settings",
    tutorialVersion = 2,
    steps = listOf(
      GuideStep(
        stepId = "settings_camera_watermark",
        featureId = "settings_camera_watermark",
        contentVersion = 2,
        title = "Camera, Timestamp & Logo Settings",
        description = "Customises capture behaviour, burn-in timestamp fields, default/custom logo and text below the logo.",
        howToUse = listOf(
          "Open Camera & Media to adjust photo/video, timestamp and logo branding.",
          "Preview watermark layouts live before heading to site.",
        ),
        screenId = GuideScreenId.SETTINGS,
        targetAnchorId = "settings_categories",
        iconKey = "camera",
      ),
      GuideStep(
        stepId = "settings_gps_map_alerts",
        featureId = "settings_gps_map_alerts",
        contentVersion = 1,
        title = "GPS, Mini-Map & KM Stone Alerts",
        description = "Configures coordinate format (Decimal/DMS/UTM), mini-map zoom style and KM stone arrival alerts.",
        howToUse = listOf(
          "Open GPS & Mini-Map or Navigation & Alerts to tune site tracking.",
          "Enable Navigation Notifications for live lock-screen chainage updates.",
        ),
        screenId = GuideScreenId.SETTINGS,
        targetAnchorId = "settings_categories",
        iconKey = "gps",
      ),
      GuideStep(
        stepId = "settings_appearance_backup_updates",
        featureId = "settings_appearance_backup_updates",
        contentVersion = 1,
        title = "Appearance, Local Backup & Updates",
        description = "Switches AMOLED Dark/Light theme, manages local ZIP backup/restore and checks Stable/Beta updates.",
        howToUse = listOf(
          "Open Display & Widgets for AMOLED theme, Screensaver HUD or Home Widgets.",
          "Use Backup & System for local backups and App Info for software updates.",
        ),
        screenId = GuideScreenId.SETTINGS,
        targetAnchorId = "settings_categories",
        iconKey = "settings",
      ),
      GuideStep(
        stepId = "settings_beginner_guide",
        featureId = "settings_beginner_guide",
        contentVersion = 2,
        title = "Beginner Guide Hub",
        description = "Replays any tutorial category, restarts all tutorials or toggles automatic hints and update guides.",
        howToUse = listOf(
          "Tap Beginner Guide in Settings anytime you want a refresher.",
          "Replay individual tutorials without resetting your entire progress.",
        ),
        screenId = GuideScreenId.SETTINGS,
        targetAnchorId = "settings_beginner_guide_card",
        iconKey = "help",
        changeType = GuideChangeType.ADDED,
      ),
    ),
  )
}
