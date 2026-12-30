package com.example.ui.weather

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.TimeZone

/**
 * Compact, minimalist AMOLED dark popup / bottom-sheet opened by the unified Share button
 * in the Weather Page top navigation bar.
 *
 * Exposes exactly two selectable export formats:
 * 1. Screenshot — Minimalist 16:9 Weather Summary PNG
 * 2. PDF Report — Complete Official A4 Multi-Page Weather Report
 *
 * Dismisses cleanly on outside tap or Android Back.
 */
@Composable
fun WeatherShareMenuDialog(
    onSelectOption: (WeatherExportType) -> Unit,
    onDismiss: () -> Unit
) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xB802050A))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .padding(horizontal = 16.dp, vertical = 22.dp),
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(
                    animationSpec = tween(220),
                    initialOffsetY = { it / 3 }
                ) + fadeIn(animationSpec = tween(200)),
                exit = slideOutVertically(
                    animationSpec = tween(160),
                    targetOffsetY = { it / 3 }
                ) + fadeOut(animationSpec = tween(150))
            ) {
                val dlgColors = com.example.ui.theme.CtecsTheme.colors
                val sheetShape = RoundedCornerShape(if (dlgColors.isPencilArt) 8.dp else 22.dp)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 420.dp)
                        .clip(sheetShape)
                        .background(if (dlgColors.isPencilArt) dlgColors.surface else Color(0xFF050A14))
                        .border(1.dp, if (dlgColors.isPencilArt) dlgColors.outline else Color(0xFF1D3252), sheetShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("weather_share_menu_sheet"),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Subtle drag handle indicator
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(34.dp)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF263B5E))
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Share Weather",
                            color = Color(0xFFF8FAFC),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("weather_share_menu_close")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Close share options",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        WeatherShareOptionTile(
                            icon = Icons.Rounded.Image,
                            label = "Screenshot",
                            accentColor = Color(0xFF38BDF8),
                            iconBg = Color(0xFF0E2542),
                            tag = "weather_share_option_screenshot",
                            onClick = { onSelectOption(WeatherExportType.SCREENSHOT) },
                            modifier = Modifier.weight(1f)
                        )
                        WeatherShareOptionTile(
                            icon = Icons.Rounded.PictureAsPdf,
                            label = "PDF Report",
                            accentColor = Color(0xFF60A5FA),
                            iconBg = Color(0xFF132A52),
                            tag = "weather_share_option_pdf",
                            onClick = { onSelectOption(WeatherExportType.PDF_REPORT) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WeatherShareOptionTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accentColor: Color,
    iconBg: Color,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF0B1424))
            .border(1.dp, Color(0xFF1E3559), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 16.dp, horizontal = 12.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(iconBg)
                .border(0.75.dp, Color(0xFF2563EB).copy(alpha = 0.45f), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = accentColor,
                modifier = Modifier.size(22.dp)
            )
        }
        Text(
            text = label,
            color = Color(0xFFF8FAFC),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Clean, minimalist export options modal displayed before generating a Weather Screenshot or
 * Official PDF Weather Report.
 *
 * - "Include Site Photos" is OFF by default so the standard weather export remains fast and uninterrupted.
 * - When turned ON, exposes Take Photo (device camera) and Choose from Gallery (multi-select Photo Picker),
 *   thumbnail previews, editable captions, quick highway-activity chips, auto-populated verified metadata,
 *   reordering, retaking, replacing, and removing.
 */
@Composable
fun WeatherExportOptionsDialog(
    exportType: WeatherExportType,
    snapshot: WeatherReportSnapshot,
    onDismiss: () -> Unit,
    onProceed: (selectedPhotos: List<WeatherSitePhoto>) -> Unit,
    initialIncludeSitePhotos: Boolean = false,
    initialSitePhotos: List<WeatherSitePhoto> = emptyList()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val timeZone = remember(snapshot) {
        snapshot.forecastBundle?.resolvedTimeZone() ?: TimeZone.getDefault()
    }

    var includeSitePhotos by remember { mutableStateOf(initialIncludeSitePhotos) }
    var selectedPhotos by remember { mutableStateOf(initialSitePhotos) }
    var isProcessingPhoto by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    // Pending camera / single-replace state
    var pendingCameraTarget by remember { mutableStateOf<Pair<File, Uri>?>(null) }
    var replacingPhotoId by remember { mutableStateOf<String?>(null) }
    var pendingCameraActionAfterPermission by remember { mutableStateOf(false) }

    // Camera capture launcher (native Android TakePicture via FileProvider — zero duplicate camera engine)
    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val target = pendingCameraTarget
        val targetReplaceId = replacingPhotoId
        pendingCameraTarget = null
        replacingPhotoId = null

        if (!success || target == null || !target.first.exists() || target.first.length() <= 0L) {
            target?.first?.let { runCatching { if (it.exists()) it.delete() } }
            return@rememberLauncherForActivityResult
        }

        isProcessingPhoto = true
        statusMessage = null
        scope.launch {
            val extracted = withContext(Dispatchers.IO) {
                runCatching {
                    val prevCaption = selectedPhotos.firstOrNull { it.id == targetReplaceId }?.caption.orEmpty()
                    WeatherSitePhotoProcessor.stageAndExtractPhotoMetadata(
                        context = context,
                        uri = target.second,
                        source = WeatherSitePhotoSource.CAMERA,
                        snapshot = snapshot,
                        localTempFilePath = target.first.absolutePath,
                        existingCaption = prevCaption
                    )
                }.getOrNull()
            }
            isProcessingPhoto = false
            if (extracted == null) {
                runCatching { target.first.delete() }
                statusMessage = "Unable to read captured photograph. Please try again."
                return@launch
            }
            selectedPhotos = if (targetReplaceId != null) {
                val old = selectedPhotos.firstOrNull { it.id == targetReplaceId }
                if (old != null) WeatherSitePhotoProcessor.cleanupTempFiles(listOf(old))
                selectedPhotos.map { if (it.id == targetReplaceId) extracted else it }
            } else {
                (selectedPhotos + extracted).take(WeatherSitePhotoProcessor.MAX_ATTACHED_PHOTOS)
            }
        }
    }

    fun launchCameraCapture(replaceId: String?) {
        statusMessage = null
        val hasCameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasCameraPerm) {
            replacingPhotoId = replaceId
            pendingCameraActionAfterPermission = true
            return
        }
        runCatching {
            val target = WeatherSitePhotoProcessor.createCameraCaptureTarget(context)
            pendingCameraTarget = target
            replacingPhotoId = replaceId
            takePictureLauncher.launch(target.second)
        }.onFailure { err ->
            pendingCameraTarget = null
            replacingPhotoId = null
            statusMessage = "Unable to open camera: ${err.message ?: "Check device storage or camera availability."}"
        }
    }

    // Request CAMERA permission strictly on demand when user taps Take Photo / Retake
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        val replaceId = replacingPhotoId
        pendingCameraActionAfterPermission = false
        if (granted) {
            runCatching {
                val target = WeatherSitePhotoProcessor.createCameraCaptureTarget(context)
                pendingCameraTarget = target
                replacingPhotoId = replaceId
                takePictureLauncher.launch(target.second)
            }.onFailure { err ->
                pendingCameraTarget = null
                replacingPhotoId = null
                statusMessage = "Unable to open camera: ${err.message ?: "Camera unavailable."}"
            }
        } else {
            replacingPhotoId = null
            statusMessage = "Camera permission denied. You can still choose existing photos from Gallery or continue without photos."
        }
    }

    LaunchedEffect(pendingCameraActionAfterPermission) {
        if (pendingCameraActionAfterPermission) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    // Multi-select Android Photo Picker (no broad storage permissions required)
    val pickMultipleGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(WeatherSitePhotoProcessor.MAX_ATTACHED_PHOTOS)
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        isProcessingPhoto = true
        statusMessage = null
        scope.launch {
            val remainingSlots = (WeatherSitePhotoProcessor.MAX_ATTACHED_PHOTOS - selectedPhotos.size).coerceAtLeast(0)
            if (remainingSlots <= 0) {
                isProcessingPhoto = false
                statusMessage = "Maximum ${WeatherSitePhotoProcessor.MAX_ATTACHED_PHOTOS} site photos reached."
                return@launch
            }
            val added = withContext(Dispatchers.IO) {
                uris.take(remainingSlots).mapNotNull { uri ->
                    runCatching {
                        WeatherSitePhotoProcessor.stageAndExtractPhotoMetadata(
                            context = context,
                            uri = uri,
                            source = WeatherSitePhotoSource.GALLERY,
                            snapshot = snapshot
                        )
                    }.getOrNull()
                }
            }
            isProcessingPhoto = false
            if (added.isEmpty()) {
                statusMessage = "Selected image(s) could not be read. Please pick another photo."
            } else {
                selectedPhotos = selectedPhotos + added
                if (uris.size > remainingSlots) {
                    statusMessage = "Added ${added.size} photo(s) (maximum ${WeatherSitePhotoProcessor.MAX_ATTACHED_PHOTOS})."
                }
            }
        }
    }

    // Single-select Android Photo Picker for replacing an individual photograph
    val replaceGalleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        val targetId = replacingPhotoId
        replacingPhotoId = null
        if (uri == null || targetId == null) return@rememberLauncherForActivityResult

        isProcessingPhoto = true
        statusMessage = null
        scope.launch {
            val replacement = withContext(Dispatchers.IO) {
                runCatching {
                    val prevCaption = selectedPhotos.firstOrNull { it.id == targetId }?.caption.orEmpty()
                    WeatherSitePhotoProcessor.stageAndExtractPhotoMetadata(
                        context = context,
                        uri = uri,
                        source = WeatherSitePhotoSource.GALLERY,
                        snapshot = snapshot,
                        existingCaption = prevCaption
                    )
                }.getOrNull()
            }
            isProcessingPhoto = false
            if (replacement == null) {
                statusMessage = "Unable to load replacement image."
            } else {
                val old = selectedPhotos.firstOrNull { it.id == targetId }
                if (old != null) WeatherSitePhotoProcessor.cleanupTempFiles(listOf(old))
                selectedPhotos = selectedPhotos.map { if (it.id == targetId) replacement else it }
            }
        }
    }

    val isPdf = exportType == WeatherExportType.PDF_REPORT
    val accentBlue = Color(0xFF2589FF)
    val accentCyan = Color(0xFF38BDF8)

    Dialog(
        onDismissRequest = {
            WeatherSitePhotoProcessor.cleanupTempFiles(selectedPhotos)
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xD902050A))
                .padding(horizontal = 14.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 680.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xFF070D18))
                    .border(1.dp, Color(0xFF1E3252), RoundedCornerShape(20.dp))
                    .padding(16.dp)
                    .testTag("weather_export_options_dialog"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isPdf) Color(0xFF1D4ED8) else Color(0xFF0F294A)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPdf) Icons.Rounded.PictureAsPdf else Icons.Rounded.Share,
                                contentDescription = null,
                                tint = if (isPdf) Color.White else accentCyan,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isPdf) "Export Official PDF Report" else "Share Weather Screenshot",
                                color = Color(0xFFF8FAFC),
                                fontSize = 15.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isPdf) {
                                    "Multi-page A4 engineering weather monitoring report"
                                } else {
                                    "High-resolution 16:9 dark AMOLED weather summary"
                                },
                                color = Color(0xFF94A3B8),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            WeatherSitePhotoProcessor.cleanupTempFiles(selectedPhotos)
                            onDismiss()
                        },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("weather_export_options_close")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Close export options",
                            tint = Color(0xFFCBD5E1),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // Optional Site Photos Toggle Card (OFF by default)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (includeSitePhotos) Color(0xFF0E1D34) else Color(0xFF0B1424))
                        .border(
                            1.dp,
                            if (includeSitePhotos) Color(0xFF2563EB) else Color(0xFF1B2B45),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable { includeSitePhotos = !includeSitePhotos }
                        .padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(if (includeSitePhotos) Color(0xFF153463) else Color(0xFF121E33)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PhotoCamera,
                                contentDescription = null,
                                tint = if (includeSitePhotos) accentCyan else Color(0xFF94A3B8),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "Include Site Photos",
                                    color = Color(0xFFF8FAFC),
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (includeSitePhotos) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color(0xFF132A4F))
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "${selectedPhotos.size} Selected",
                                            color = accentCyan,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.testTag("weather_site_photos_count_badge")
                                        )
                                    }
                                }
                            }
                            Text(
                                text = if (includeSitePhotos) {
                                    "Attach actual site or road surface photos locally"
                                } else {
                                    "Optional · Off by default for quick weather export"
                                },
                                color = Color(0xFF94A3B8),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(Modifier.width(8.dp))
                    Switch(
                        checked = includeSitePhotos,
                        onCheckedChange = { includeSitePhotos = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = accentBlue,
                            uncheckedThumbColor = Color(0xFF94A3B8),
                            uncheckedTrackColor = Color(0xFF172235),
                            uncheckedBorderColor = Color(0xFF283A56)
                        ),
                        modifier = Modifier.testTag("weather_include_site_photos_switch")
                    )
                }

                // Expandable Compact Site Photo Capture & Gallery Panel
                AnimatedVisibility(
                    visible = includeSitePhotos,
                    modifier = Modifier.weight(1f, fill = false),
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("weather_site_photos_panel"),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        // Take Photo & Choose from Gallery Action Row
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val canAddMore = selectedPhotos.size < WeatherSitePhotoProcessor.MAX_ATTACHED_PHOTOS && !isProcessingPhoto
                            OutlinedButton(
                                onClick = { launchCameraCapture(replaceId = null) },
                                enabled = canAddMore,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF2563EB)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = Color(0xFF0E1E38),
                                    contentColor = Color(0xFF60A5FA),
                                    disabledContentColor = Color(0xFF64748B)
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("weather_take_site_photo_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CameraAlt,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Take Photo",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    statusMessage = null
                                    runCatching {
                                        pickMultipleGalleryLauncher.launch(
                                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                        )
                                    }.onFailure { err ->
                                        statusMessage = "Unable to open photo picker: ${err.message ?: "Try again."}"
                                    }
                                },
                                enabled = canAddMore,
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, Color(0xFF2A4A7A)),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    containerColor = Color(0xFF0B182D),
                                    contentColor = accentCyan,
                                    disabledContentColor = Color(0xFF64748B)
                                ),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("weather_pick_gallery_photos_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PhotoLibrary,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Choose from Gallery",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (isProcessingPhoto) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF0C182B))
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = accentCyan,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Loading photograph & reading EXIF metadata locally…",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.5.sp
                                )
                            }
                        }

                        statusMessage?.let { msg ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF2C181B))
                                    .border(1.dp, Color(0xFF991B1B), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ErrorOutline,
                                    contentDescription = null,
                                    tint = Color(0xFFFCA5A5),
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = msg,
                                    color = Color(0xFFFECACA),
                                    fontSize = 11.5.sp,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        if (selectedPhotos.isEmpty()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color(0xFF0A1322))
                                    .border(1.dp, Color(0xFF192842), RoundedCornerShape(12.dp))
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Image,
                                        contentDescription = null,
                                        tint = Color(0xFF475569),
                                        modifier = Modifier.size(22.dp)
                                    )
                                    Text(
                                        text = "No site photographs selected yet",
                                        color = Color(0xFFCBD5E1),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Capture road surface, DBM/BC laying, tack coat, or site weather conditions. Photos stay local on your device.",
                                        color = Color(0xFF64748B),
                                        fontSize = 11.sp
                                    )
                                }
                            }
                        } else {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .heightIn(max = 310.dp)
                                    .testTag("weather_site_photos_list"),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                itemsIndexed(selectedPhotos, key = { _, item -> item.id }) { idx, photo ->
                                    SitePhotoItemCard(
                                        index = idx,
                                        totalCount = selectedPhotos.size,
                                        photo = photo,
                                        is24HourFormat = snapshot.is24HourFormat,
                                        timeZone = timeZone,
                                        onCaptionChange = { updatedCaption ->
                                            selectedPhotos = selectedPhotos.map {
                                                if (it.id == photo.id) it.copy(caption = updatedCaption) else it
                                            }
                                        },
                                        onMoveUp = {
                                            if (idx > 0) {
                                                val mutable = selectedPhotos.toMutableList()
                                                val moved = mutable.removeAt(idx)
                                                mutable.add(idx - 1, moved)
                                                selectedPhotos = mutable
                                            }
                                        },
                                        onMoveDown = {
                                            if (idx < selectedPhotos.lastIndex) {
                                                val mutable = selectedPhotos.toMutableList()
                                                val moved = mutable.removeAt(idx)
                                                mutable.add(idx + 1, moved)
                                                selectedPhotos = mutable
                                            }
                                        },
                                        onRetake = { launchCameraCapture(replaceId = photo.id) },
                                        onReplaceFromGallery = {
                                            replacingPhotoId = photo.id
                                            runCatching {
                                                replaceGalleryLauncher.launch(
                                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                                )
                                            }.onFailure { err ->
                                                replacingPhotoId = null
                                                statusMessage = "Unable to open photo picker: ${err.message ?: "Try again."}"
                                            }
                                        },
                                        onRemove = {
                                            WeatherSitePhotoProcessor.cleanupTempFiles(listOf(photo))
                                            selectedPhotos = selectedPhotos.filterNot { it.id == photo.id }
                                        }
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom Action Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = {
                            WeatherSitePhotoProcessor.cleanupTempFiles(selectedPhotos)
                            onDismiss()
                        },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, Color(0xFF26354F)),
                        colors = ButtonDefaults.outlinedButtonColors(
                            containerColor = Color(0xFF0B1220),
                            contentColor = Color(0xFFCBD5E1)
                        ),
                        modifier = Modifier
                            .weight(0.75f)
                            .height(44.dp)
                            .testTag("weather_export_options_cancel")
                    ) {
                        Text(
                            text = "Cancel",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1
                        )
                    }

                    val photosToInclude = if (includeSitePhotos) selectedPhotos else emptyList()
                    val ctaLabel = when {
                        includeSitePhotos && selectedPhotos.isNotEmpty() -> {
                            val noun = if (selectedPhotos.size == 1) "Photo" else "Photos"
                            "Generate (${selectedPhotos.size} $noun)"
                        }
                        includeSitePhotos -> "Continue Without Photos"
                        isPdf -> "Generate PDF Report"
                        else -> "Generate Screenshot"
                    }

                    Button(
                        onClick = {
                            if (isSubmitting) return@Button
                            isSubmitting = true
                            if (!includeSitePhotos && selectedPhotos.isNotEmpty()) {
                                WeatherSitePhotoProcessor.cleanupTempFiles(selectedPhotos)
                            }
                            onProceed(photosToInclude)
                        },
                        enabled = !isProcessingPhoto && !isSubmitting,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentBlue,
                            contentColor = Color.White,
                            disabledContainerColor = Color(0xFF1A2D4A),
                            disabledContentColor = Color(0xFF64748B)
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.4f)
                            .height(44.dp)
                            .testTag("weather_export_options_generate")
                    ) {
                        Text(
                            text = ctaLabel,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SitePhotoItemCard(
    index: Int,
    totalCount: Int,
    photo: WeatherSitePhoto,
    is24HourFormat: Boolean,
    timeZone: TimeZone,
    onCaptionChange: (String) -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRetake: () -> Unit,
    onReplaceFromGallery: () -> Unit,
    onRemove: () -> Unit
) {
    val context = LocalContext.current
    var thumbBitmap by remember(photo.id, photo.uri, photo.stagedLocalPath) { mutableStateOf<Bitmap?>(null) }
    var showSuggestions by remember(photo.id) { mutableStateOf(false) }

    LaunchedEffect(photo.id, photo.uri, photo.stagedLocalPath) {
        val decoded = withContext(Dispatchers.IO) {
            WeatherSitePhotoProcessor.decodeThumbnail(context, photo, maxEdgePx = 300)
        }
        val old = thumbBitmap
        thumbBitmap = decoded
        if (old != null && old !== decoded && !old.isRecycled) {
            runCatching { old.recycle() }
        }
    }

    val bmpRef = thumbBitmap
    DisposableEffect(bmpRef) {
        onDispose {
            if (bmpRef != null && !bmpRef.isRecycled) {
                runCatching { bmpRef.recycle() }
            }
        }
    }

    val metaLine = remember(photo, is24HourFormat, timeZone) {
        WeatherSitePhotoProcessor.buildMetadataParts(
            photo = photo,
            is24HourFormat = is24HourFormat,
            timeZone = timeZone,
            includeProject = true
        ).joinToString(" · ")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF0C1628))
            .border(1.dp, Color(0xFF1D3152), RoundedCornerShape(12.dp))
            .padding(10.dp)
            .testTag("weather_site_photo_card_$index"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Oriented Thumbnail with Photo # Badge
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF060C17))
                    .border(1.dp, Color(0xFF23385A), RoundedCornerShape(8.dp)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbBitmap
                if (bmp != null && !bmp.isRecycled) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "Site photo ${index + 1}",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = null,
                        tint = Color(0xFF475569),
                        modifier = Modifier.size(22.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(3.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color(0xD91D4ED8))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = "#${index + 1}",
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Photo ${index + 1}",
                        color = Color(0xFFF8FAFC),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (photo.source == WeatherSitePhotoSource.CAMERA) "Camera" else "Gallery",
                        color = Color(0xFF38BDF8),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(Color(0xFF102442))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }

                Text(
                    text = metaLine.ifBlank { "No EXIF date/GPS metadata in source image" },
                    color = Color(0xFF94A3B8),
                    fontSize = 10.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                // Compact Reorder / Retake / Replace / Remove Controls
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    SmallPhotoActionChip(
                        icon = Icons.Rounded.ArrowUpward,
                        contentDesc = "Move photo up",
                        enabled = index > 0,
                        onClick = onMoveUp,
                        tag = "weather_photo_up_$index"
                    )
                    SmallPhotoActionChip(
                        icon = Icons.Rounded.ArrowDownward,
                        contentDesc = "Move photo down",
                        enabled = index < totalCount - 1,
                        onClick = onMoveDown,
                        tag = "weather_photo_down_$index"
                    )
                    SmallPhotoActionChip(
                        icon = Icons.Rounded.Refresh,
                        contentDesc = "Retake photo",
                        enabled = true,
                        onClick = onRetake,
                        tag = "weather_photo_retake_$index"
                    )
                    SmallPhotoActionChip(
                        icon = Icons.Rounded.SwapHoriz,
                        contentDesc = "Replace from gallery",
                        enabled = true,
                        onClick = onReplaceFromGallery,
                        tag = "weather_photo_replace_$index"
                    )
                    SmallPhotoActionChip(
                        icon = Icons.Rounded.DeleteOutline,
                        contentDesc = "Remove photo",
                        enabled = true,
                        tint = Color(0xFFF87171),
                        onClick = onRemove,
                        tag = "weather_photo_remove_$index"
                    )
                }
            }
        }

        // Editable Caption Field (never modifies source file)
        OutlinedTextField(
            value = photo.caption,
            onValueChange = { if (it.length <= 140) onCaptionChange(it) },
            placeholder = {
                Text(
                    text = "Optional caption / observation (e.g., Wet DBM surface)",
                    color = Color(0xFF64748B),
                    fontSize = 11.5.sp
                )
            },
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(
                color = Color(0xFFF8FAFC),
                fontSize = 12.sp
            ),
            trailingIcon = {
                Text(
                    text = if (showSuggestions) "Hide" else "Presets",
                    color = Color(0xFF38BDF8),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clickable { showSuggestions = !showSuggestions }
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                )
            },
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = Color(0xFF2589FF),
                unfocusedBorderColor = Color(0xFF1F3252),
                focusedContainerColor = Color(0xFF070E1B),
                unfocusedContainerColor = Color(0xFF070E1B),
                cursorColor = Color(0xFF38BDF8)
            ),
            shape = RoundedCornerShape(9.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("weather_photo_caption_input_$index")
        )

        if (showSuggestions) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(WeatherSitePhotoProcessor.QUICK_CAPTION_SUGGESTIONS) { preset ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF10223E))
                            .border(0.75.dp, Color(0xFF254B80), RoundedCornerShape(8.dp))
                            .clickable {
                                onCaptionChange(preset)
                                showSuggestions = false
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = preset,
                            color = Color(0xFFBAE6FD),
                            fontSize = 10.5.sp,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SmallPhotoActionChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDesc: String,
    enabled: Boolean,
    tint: Color = Color(0xFFCBD5E1),
    onClick: () -> Unit,
    tag: String
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(if (enabled) Color(0xFF14233C) else Color(0xFF0B1322))
            .border(0.75.dp, if (enabled) Color(0xFF253C63) else Color(0xFF152236), CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDesc,
            tint = if (enabled) tint else Color(0xFF3B4B66),
            modifier = Modifier.size(14.dp)
        )
    }
}
