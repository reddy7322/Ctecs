package com.example.ui.photos

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.graphics.drawable.ColorDrawable
import android.util.Log
import android.util.LruCache
import android.view.Gravity
import android.view.WindowManager
import android.widget.VideoView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import coil.compose.AsyncImage
import com.example.data.PhotoRecordEntity
import com.example.model.GeoPoint
import com.example.ui.camera.MiniMapPreview
import com.example.ui.map.MiniMapViewDistancePreference
import com.example.ui.theme.SmartFadeDivider
import com.example.ui.theme.rememberDialogColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object VideoThumbnailCache {
    private val maxCacheBytes: Int = (Runtime.getRuntime().maxMemory() / 16L)
        .coerceIn(4L * 1024L * 1024L, 12L * 1024L * 1024L)
        .toInt()

    private val cache = object : LruCache<String, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount.coerceAtLeast(1)
    }

    fun get(path: String): Bitmap? {
        val bmp = cache.get(path)
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun put(path: String, bitmap: Bitmap) {
        cache.put(path, bitmap)
    }

    fun clear() {
        cache.evictAll()
    }
}

@Composable
fun rememberAsyncVideoThumbnail(
    filePath: String,
    isVideo: Boolean
): Bitmap? {
    val cached = remember(filePath, isVideo) {
        if (isVideo) VideoThumbnailCache.get(filePath) else null
    }
    val loaded by produceState<Bitmap?>(
        initialValue = cached,
        key1 = filePath,
        key2 = isVideo
    ) {
        if (!isVideo) {
            value = null
            return@produceState
        }
        val existing = VideoThumbnailCache.get(filePath)
        if (existing != null) {
            value = existing
            return@produceState
        }
        val decoded = withContext(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                ThumbnailUtils.createVideoThumbnail(filePath, MediaStore.Images.Thumbnails.MINI_KIND)
            } catch (_: Throwable) {
                null
            }
        }
        if (decoded != null) {
            VideoThumbnailCache.put(filePath, decoded)
            value = decoded
        }
    }
    return loaded
}

@Composable
fun PhotoLongPressOptionsDialog(
    photo: PhotoRecordEntity,
    isSelected: Boolean,
    selectedCount: Int,
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onSelect: () -> Unit,
    onShareSelected: () -> Unit,
    onDeleteSelected: () -> Unit,
    onViewFullscreen: () -> Unit,
    onShowDetails: () -> Unit,
    onCopyText: (String) -> Unit
) {
    val context = LocalContext.current
    val isVideo = isVideoRecord(photo)
    val modelSource = remember(photo.filePath) {
        resolveExistingMediaFile(context, photo) ?: if (photo.filePath.startsWith("content://")) {
            Uri.parse(photo.filePath)
        } else {
            File(photo.filePath)
        }
    }
    val fileSizeMb = remember(photo.filePath) {
        formatMediaFileSize(resolveMediaFileSizeBytes(context, photo))
    }
    val sdf = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US) }
    val resolution by produceState(initialValue = "", key1 = photo.filePath) {
        value = withContext(Dispatchers.IO) {
            val res = resolveMediaResolution(context, photo)
            if (res.first > 0 && res.second > 0) "${res.first}×${res.second}" else ""
        }
    }
    val videoThumbnail = rememberAsyncVideoThumbnail(photo.filePath, isVideo)
    val dialogColors = rememberDialogColors()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter
        ) {
            Surface(
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = dialogColors.containerColor,
                tonalElevation = 0.dp,
                shadowElevation = 0.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = false) {}
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 24.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp, bottom = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .width(36.dp)
                                .height(4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(dialogColors.textSecondaryColor.copy(alpha = 0.35f))
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(dialogColors.surfaceColor),
                            contentAlignment = Alignment.Center
                        ) {
                            if (isVideo && videoThumbnail != null) {
                                Image(
                                    bitmap = videoThumbnail.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            } else {
                                AsyncImage(
                                    model = modelSource,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(12.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = photo.chainageLabel?.ifBlank { photo.fileName } ?: photo.fileName,
                                fontWeight = FontWeight.Bold,
                                fontSize = 15.sp,
                                color = dialogColors.titleColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val dialogSummary = photo.displayHighwaySummary()
                            if (dialogSummary.isNotBlank()) {
                                Text(
                                    text = dialogSummary,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Text(
                                text = listOf(sdf.format(Date(photo.timestamp)), fileSizeMb, resolution)
                                    .filter { it.isNotBlank() && it != "--" }
                                    .joinToString(" • "),
                                fontSize = 11.sp,
                                color = dialogColors.textSecondaryColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = dialogColors.textSecondaryColor)
                        }
                    }

                    SmartFadeDivider(modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        LongPressActionRow(
                            icon = Icons.Default.Share,
                            iconTint = MaterialTheme.colorScheme.primary,
                            title = if (isVideo) "Share Video" else "Share Photo",
                            subtitle = "Send media file with metadata",
                            onClick = onShare
                        )
                        LongPressActionRow(
                            icon = Icons.Default.Delete,
                            iconTint = Color(0xFFEF4444),
                            title = if (isVideo) "Delete Video" else "Delete Photo",
                            subtitle = "Permanently remove from device",
                            titleColor = Color(0xFFEF4444),
                            onClick = onDelete
                        )
                        LongPressActionRow(
                            icon = Icons.Default.Checklist,
                            iconTint = Color(0xFF0284C7),
                            title = if (isSelected) "Selection Active" else "Select Items",
                            subtitle = "Batch share or delete photos and videos",
                            onClick = onSelect
                        )
                        if (selectedCount > 1) {
                            LongPressActionRow(
                                icon = Icons.Default.Share,
                                iconTint = Color(0xFF10B981),
                                title = "Share All $selectedCount Selected",
                                subtitle = "Send selected photos and videos",
                                onClick = onShareSelected
                            )
                            LongPressActionRow(
                                icon = Icons.Default.Delete,
                                iconTint = Color(0xFFDC2626),
                                title = "Delete All $selectedCount Selected",
                                subtitle = "Remove selected items permanently",
                                titleColor = Color(0xFFDC2626),
                                onClick = onDeleteSelected
                            )
                        }
                        LongPressActionRow(
                            icon = if (isVideo) Icons.Default.PlayArrow else Icons.Default.OpenInFull,
                            iconTint = Color(0xFF8B5CF6),
                            title = if (isVideo) "Play Video" else "View Fullscreen",
                            subtitle = if (isVideo) "Open full-screen video player" else "Pinch to zoom and swipe",
                            onClick = onViewFullscreen
                        )
                        LongPressActionRow(
                            icon = Icons.Default.Info,
                            iconTint = Color(0xFFF59E0B),
                            title = "Details & Map",
                            subtitle = "Chainage, GPS coordinates, and file info",
                            onClick = onShowDetails
                        )
                        LongPressActionRow(
                            icon = Icons.Default.ContentCopy,
                            iconTint = Color(0xFF059669),
                            title = "Copy Survey Details",
                            subtitle = "Copy chainage and alignment info",
                            onClick = {
                                val text = photo.formattedOverlayText.ifBlank {
                                    listOfNotNull(
                                        photo.cleanHighwayId().takeIf { it.isNotBlank() },
                                        photo.chainageLabel?.takeIf { it.isNotBlank() },
                                        photo.cleanRoadSide().takeIf { it.isNotBlank() },
                                        photo.displayActivityWithSub().takeIf { it.isNotBlank() }
                                    ).joinToString(" | ")
                                }
                                onCopyText(text)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LongPressActionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    titleColor: Color = Color.Unspecified,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(iconTint.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                fontWeight = FontWeight.SemiBold,
                fontSize = 14.sp,
                color = if (titleColor != Color.Unspecified) titleColor else MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun FullScreenPhotoViewer(
    photo: PhotoRecordEntity,
    photosList: List<PhotoRecordEntity> = emptyList(),
    onPhotoSelect: (PhotoRecordEntity) -> Unit = {},
    onDismiss: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var showInfoSheet by remember { mutableStateOf(true) }

    LaunchedEffect(photo.id) {
        scale = 1f
        offset = Offset.Zero
    }

    val photoOnlyList = remember(photosList) {
        photosList.filterNot { isVideoRecord(it) }.ifEmpty { listOf(photo) }
    }
    val currentIndex = remember(photo.id, photoOnlyList) {
        photoOnlyList.indexOfFirst { it.id == photo.id }
    }
    val hasPrev = currentIndex > 0
    val hasNext = currentIndex >= 0 && currentIndex < photoOnlyList.size - 1

    val modelSource = remember(photo.filePath) {
        resolveExistingMediaFile(context, photo) ?: if (photo.filePath.startsWith("content://")) {
            Uri.parse(photo.filePath)
        } else {
            File(photo.filePath)
        }
    }
    val fileSizeMb = remember(photo.filePath) {
        formatMediaFileSize(resolveMediaFileSizeBytes(context, photo))
    }
    val resolution by produceState(initialValue = "", key1 = photo.filePath) {
        value = withContext(Dispatchers.IO) {
            val res = resolveMediaResolution(context, photo)
            if (res.first > 0 && res.second > 0) {
                val mp = "%.1f MP".format(Locale.US, (res.first * res.second) / 1_000_000f)
                "${res.first} x ${res.second} ($mp)"
            } else ""
        }
    }
    val sdf = remember { SimpleDateFormat("dd MMMM yyyy, hh:mm:ss a", Locale.US) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color(0xFF090D16)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xDD090D16))
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                    ) {
                        Text(
                            text = photo.chainageLabel?.takeIf { it.isNotBlank() } ?: photo.fileName,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val headerSub = listOfNotNull(
                            photo.displayHighwaySummary().takeIf { it.isNotBlank() },
                            if (photoOnlyList.size > 1 && currentIndex >= 0) "${currentIndex + 1} / ${photoOnlyList.size}" else null
                        ).joinToString(" • ")
                        if (headerSub.isNotBlank()) {
                            Text(
                                text = headerSub,
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row {
                        IconButton(onClick = { showInfoSheet = !showInfoSheet }) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "Toggle Metadata Info",
                                tint = if (showInfoSheet) MaterialTheme.colorScheme.primary else Color.White
                            )
                        }
                        IconButton(onClick = onShare) {
                            Icon(imageVector = Icons.Default.Share, contentDescription = "Share", tint = Color.White)
                        }
                        IconButton(onClick = onDelete) {
                            Icon(imageVector = Icons.Default.Delete, contentDescription = "Delete", tint = Color(0xFFEF4444))
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .background(Color.Black)
                        .pointerInput(photo.id) {
                            var dragTotalX = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dragTotalX = 0f },
                                onHorizontalDrag = { change, dragAmount ->
                                    if (scale <= 1.05f) {
                                        change.consume()
                                        dragTotalX += dragAmount
                                    }
                                },
                                onDragEnd = {
                                    if (scale <= 1.05f) {
                                        if (dragTotalX < -40f && hasNext) {
                                            onPhotoSelect(photoOnlyList[currentIndex + 1])
                                        } else if (dragTotalX > 40f && hasPrev) {
                                            onPhotoSelect(photoOnlyList[currentIndex - 1])
                                        }
                                    }
                                }
                            )
                        }
                        .pointerInput(photo.id) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                scale = (scale * zoom).coerceIn(1f, 5f)
                                offset = if (scale > 1f) {
                                    Offset(offset.x + pan.x, offset.y + pan.y)
                                } else {
                                    Offset.Zero
                                }
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = modelSource,
                        contentDescription = photo.fileName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y
                            )
                    )

                    if (hasPrev && scale <= 1.05f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .padding(start = 12.dp)
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0x80000000))
                                .clickable { onPhotoSelect(photoOnlyList[currentIndex - 1]) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                contentDescription = "Previous Photo",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    if (hasNext && scale <= 1.05f) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 12.dp)
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(Color(0x80000000))
                                .clickable { onPhotoSelect(photoOnlyList[currentIndex + 1]) },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "Next Photo",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }

                    if (scale > 1f) {
                        TextButton(
                            onClick = {
                                scale = 1f
                                offset = Offset.Zero
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(12.dp)
                                .background(Color(0x99000000), RoundedCornerShape(20.dp))
                        ) {
                            Text("Reset Zoom", color = Color.White, fontSize = 11.sp)
                        }
                    }
                }

                AnimatedVisibility(
                    visible = showInfoSheet,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Surface(
                        color = Color(0xFF141821),
                        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = photo.formattedOverlayText.ifBlank {
                                    listOfNotNull(
                                        photo.displayHighwaySummary().takeIf { it.isNotBlank() },
                                        photo.chainageLabel?.takeIf { it.isNotBlank() }
                                    ).joinToString(" • ").ifBlank { photo.fileName }
                                },
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text("Activity:", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                Text(
                                    text = photo.displayActivityWithSub().ifBlank { "None" },
                                    color = Color(0xFFFACC15),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text("Captured:", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                Text(sdf.format(Date(photo.timestamp)), color = Color.White, fontSize = 12.sp)
                            }
                            if (resolution.isNotBlank()) {
                                Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                    Text("Resolution:", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                    Text(resolution, color = Color.White, fontSize = 12.sp)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text("Size:", color = Color(0xFF94A3B8), fontSize = 12.sp)
                                Text(fileSizeMb, color = Color.White, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val VIDEO_SPEED_OPTIONS = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private fun formatVideoSpeedLabel(speed: Float): String = when (speed) {
    0.5f -> "0.5x"
    0.75f -> "0.75x"
    1.0f -> "1x"
    1.25f -> "1.25x"
    1.5f -> "1.5x"
    2.0f -> "2x"
    else -> "${speed}x"
}

private fun formatVideoTime(ms: Int): String {
    val totalSec = (ms / 1000).coerceAtLeast(0)
    val hours = totalSec / 3600
    val minutes = (totalSec % 3600) / 60
    val seconds = totalSec % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(Locale.US, hours, minutes, seconds)
    } else {
        "%02d:%02d".format(Locale.US, minutes, seconds)
    }
}

private fun applyPlaybackSpeed(mp: MediaPlayer?, speed: Float, isCurrentlyPlaying: Boolean) {
    if (mp == null) return
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        try {
            val params = runCatching { mp.playbackParams }.getOrElse { PlaybackParams() }
            params.speed = speed
            mp.playbackParams = params
            if (!isCurrentlyPlaying && mp.isPlaying) {
                mp.pause()
            }
        } catch (e: Exception) {
            Log.w("FullScreenVideoPlayer", "Unable to set playback speed $speed", e)
        }
    }
}

internal const val VIDEO_CONTROLS_AUTO_HIDE_MS = 3500L
internal const val VIDEO_SEEK_STEP_MS = 10_000

internal enum class VideoAspectMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    ORIGINAL("Original");

    fun next(): VideoAspectMode = when (this) {
        FIT -> FILL
        FILL -> ORIGINAL
        ORIGINAL -> FIT
    }
}

internal fun shouldAutoHideVideoControls(
    showControls: Boolean,
    isPlaying: Boolean,
    isCompleted: Boolean,
    showInfoSheet: Boolean,
    isDraggingSlider: Boolean
): Boolean = showControls && isPlaying && !isCompleted && !showInfoSheet && !isDraggingSlider

internal fun computeVideoSeekTargetMs(
    currentPositionMs: Int,
    deltaMs: Int,
    durationMs: Int
): Int {
    val maxDur = durationMs.coerceAtLeast(0)
    return (currentPositionMs + deltaMs).coerceIn(0, maxDur)
}

internal fun computeVideoDisplaySizeDp(
    containerWidthDp: Float,
    containerHeightDp: Float,
    videoWidthPx: Int,
    videoHeightPx: Int,
    density: Float,
    aspectMode: VideoAspectMode
): Pair<Float, Float> {
    if (containerWidthDp <= 0f || containerHeightDp <= 0f || videoWidthPx <= 0 || videoHeightPx <= 0) {
        return containerWidthDp.coerceAtLeast(0f) to containerHeightDp.coerceAtLeast(0f)
    }
    val vRatio = videoWidthPx.toFloat() / videoHeightPx.toFloat()
    val cRatio = containerWidthDp / containerHeightDp
    return when (aspectMode) {
        VideoAspectMode.FIT -> {
            if (vRatio > cRatio) {
                containerWidthDp to (containerWidthDp / vRatio)
            } else {
                (containerHeightDp * vRatio) to containerHeightDp
            }
        }
        VideoAspectMode.FILL -> {
            if (vRatio < cRatio) {
                containerWidthDp to (containerWidthDp / vRatio)
            } else {
                (containerHeightDp * vRatio) to containerHeightDp
            }
        }
        VideoAspectMode.ORIGINAL -> {
            val safeDensity = density.takeIf { it.isFinite() && it > 0f } ?: 1f
            val nativeW = videoWidthPx / safeDensity
            val nativeH = videoHeightPx / safeDensity
            val fitScale = minOf(1f, containerWidthDp / nativeW, containerHeightDp / nativeH)
            (nativeW * fitScale) to (nativeH * fitScale)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FullScreenVideoPlayer(
    video: PhotoRecordEntity,
    onDismiss: () -> Unit,
    onExport: () -> Unit = {},
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    val context = LocalContext.current
    var isPlaying by rememberSaveable(video.id) { mutableStateOf(true) }
    var isPrepared by remember(video.filePath) { mutableStateOf(false) }
    var currentPositionMs by rememberSaveable(video.id) { mutableIntStateOf(0) }
    var durationMs by rememberSaveable(video.id) { mutableIntStateOf(0) }
    var videoWidth by rememberSaveable(video.id) { mutableIntStateOf(0) }
    var videoHeight by rememberSaveable(video.id) { mutableIntStateOf(0) }
    var showControls by rememberSaveable(video.id) { mutableStateOf(true) }
    var showInfoSheet by rememberSaveable(video.id) { mutableStateOf(false) }
    var isFullscreen by rememberSaveable(video.id) { mutableStateOf(false) }
    var aspectModeName by rememberSaveable(video.id) { mutableStateOf(VideoAspectMode.FIT.name) }
    var playbackSpeedIndex by rememberSaveable(video.id) { mutableIntStateOf(2) } // 1.0x default
    var interactionTick by remember { mutableIntStateOf(0) }
    var lastPlayToggleMs by remember { mutableStateOf(0L) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var sliderValue by remember { mutableFloatStateOf(0f) }
    var isCompleted by rememberSaveable(video.id) { mutableStateOf(false) }

    val aspectMode = runCatching { VideoAspectMode.valueOf(aspectModeName) }.getOrDefault(VideoAspectMode.FIT)
    val playbackSpeed = VIDEO_SPEED_OPTIONS[playbackSpeedIndex.coerceIn(0, VIDEO_SPEED_OPTIONS.lastIndex)]
    val resolvedFile = remember(video.filePath) { resolveExistingMediaFile(context, video) }
    val fileSizeMb = remember(video.filePath) {
        formatMediaFileSize(resolveMediaFileSizeBytes(context, video))
    }
    val sdf = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US) }

    // Always reveal all controls when opening a video
    LaunchedEffect(video.filePath) {
        showControls = true
        isCompleted = false
        showInfoSheet = false
        interactionTick++
    }

    // Show controls immediately whenever playback is paused or completed
    LaunchedEffect(isPlaying, isCompleted) {
        if (!isPlaying || isCompleted) {
            showControls = true
        }
    }

    // Keep controls visible and restart timer when entering/exiting fullscreen
    LaunchedEffect(isFullscreen) {
        showControls = true
        interactionTick++
    }

    val togglePlayPause: () -> Unit = {
        interactionTick++
        lastPlayToggleMs = SystemClock.elapsedRealtime()
        val vv = videoViewRef
        if (vv != null) {
            runCatching {
                when {
                    isCompleted -> {
                        vv.seekTo(0)
                        vv.start()
                        applyPlaybackSpeed(mediaPlayerRef, playbackSpeed, isCurrentlyPlaying = true)
                        currentPositionMs = 0
                        isPlaying = true
                        isCompleted = false
                    }
                    isPlaying -> {
                        vv.pause()
                        isPlaying = false
                        showControls = true
                    }
                    else -> {
                        vv.start()
                        applyPlaybackSpeed(mediaPlayerRef, playbackSpeed, isCurrentlyPlaying = true)
                        isPlaying = true
                    }
                }
            }
        } else {
            isPlaying = !isPlaying
            if (!isPlaying) showControls = true
        }
    }

    val seekByMs: (Int) -> Unit = { deltaMs ->
        interactionTick++
        showControls = true
        val vv = videoViewRef
        if (vv != null) {
            runCatching {
                val maxDur = durationMs.coerceAtLeast(vv.duration.coerceAtLeast(0))
                val newPos = computeVideoSeekTargetMs(vv.currentPosition, deltaMs, maxDur)
                vv.seekTo(newPos)
                currentPositionMs = newPos
                if (isCompleted && newPos < maxDur) isCompleted = false
            }
        } else if (durationMs > 0) {
            currentPositionMs = computeVideoSeekTargetMs(currentPositionMs, deltaMs, durationMs)
        }
    }

    val handleBackNavigation: () -> Unit = {
        when {
            showInfoSheet -> showInfoSheet = false
            isFullscreen -> {
                isFullscreen = false
                showControls = true
                interactionTick++
            }
            else -> onDismiss()
        }
    }

    // Safely observe playback position, duration, and external pause state changes
    LaunchedEffect(video.filePath, isPrepared) {
        while (true) {
            val vv = videoViewRef
            if (vv != null && isPrepared && !isDraggingSlider) {
                runCatching {
                    val dur = vv.duration
                    if (dur > 0) durationMs = dur
                    val pos = vv.currentPosition
                    if (pos >= 0) currentPositionMs = pos
                    val elapsedSinceToggle = SystemClock.elapsedRealtime() - lastPlayToggleMs
                    if (!isCompleted && elapsedSinceToggle > 600L) {
                        val actualPlaying = vv.isPlaying
                        if (actualPlaying != isPlaying) {
                            isPlaying = actualPlaying
                            if (!actualPlaying) showControls = true
                        }
                    }
                }
            }
            delay(250L)
        }
    }

    // Auto-hide controls after inactivity during active playback only
    LaunchedEffect(showControls, isPlaying, isCompleted, showInfoSheet, isDraggingSlider, interactionTick) {
        if (shouldAutoHideVideoControls(showControls, isPlaying, isCompleted, showInfoSheet, isDraggingSlider)) {
            delay(VIDEO_CONTROLS_AUTO_HIDE_MS)
            showControls = false
        }
    }

    // Use decorFitsSystemWindows = true so floating Dialog windows cannot shift the bottom
    // toolbar below the physical screen edge on Samsung One UI / Android 12-15.
    Dialog(
        onDismissRequest = handleBackNavigation,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = true
        )
    ) {
        val view = LocalView.current
        DisposableEffect(isFullscreen, view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            if (window != null) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
                window.setGravity(Gravity.FILL)
                window.setLayout(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT
                )
                WindowCompat.setDecorFitsSystemWindows(window, true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.attributes = window.attributes.apply {
                        layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                        } else {
                            WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                    }
                }
            }
            if (controller != null) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (isFullscreen) {
                    controller.hide(WindowInsetsCompat.Type.systemBars())
                } else {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
            onDispose {
                if (isFullscreen && controller != null) {
                    controller.show(WindowInsetsCompat.Type.systemBars())
                }
            }
        }

        val tapInteraction = remember { MutableInteractionSource() }
        val density = LocalDensity.current.density
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .testTag("video_player_root")
            ) {
                val (targetW, targetH) = remember(maxWidth, maxHeight, videoWidth, videoHeight, density, aspectMode) {
                    computeVideoDisplaySizeDp(
                        containerWidthDp = maxWidth.value,
                        containerHeightDp = maxHeight.value,
                        videoWidthPx = videoWidth,
                        videoHeightPx = videoHeight,
                        density = density,
                        aspectMode = aspectMode
                    )
                }
                val videoModifier = if (videoWidth > 0 && videoHeight > 0 && targetW > 0f && targetH > 0f) {
                    Modifier.size(width = targetW.dp, height = targetH.dp)
                } else {
                    Modifier.fillMaxSize()
                }

                // Layer 0: Video Surface clipped cleanly inside player bounds
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(0f)
                        .clipToBounds(),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                setZOrderOnTop(false)
                                setZOrderMediaOverlay(false)
                                when {
                                    resolvedFile != null -> setVideoPath(resolvedFile.absolutePath)
                                    video.filePath.startsWith("content://") -> setVideoURI(Uri.parse(video.filePath))
                                    else -> setVideoPath(video.filePath)
                                }
                                setOnPreparedListener { mp ->
                                    mediaPlayerRef = mp
                                    isPrepared = true
                                    durationMs = mp.duration.coerceAtLeast(0)
                                    if (mp.videoWidth > 0 && mp.videoHeight > 0) {
                                        videoWidth = mp.videoWidth
                                        videoHeight = mp.videoHeight
                                    }
                                    mp.setOnVideoSizeChangedListener { _, w, h ->
                                        if (w > 0 && h > 0) {
                                            videoWidth = w
                                            videoHeight = h
                                        }
                                    }
                                    mp.isLooping = false
                                    if (currentPositionMs > 0 && currentPositionMs < durationMs) {
                                        runCatching { seekTo(currentPositionMs) }
                                    }
                                    if (isPlaying) {
                                        start()
                                        applyPlaybackSpeed(mp, playbackSpeed, isCurrentlyPlaying = true)
                                    } else {
                                        pause()
                                        applyPlaybackSpeed(mp, playbackSpeed, isCurrentlyPlaying = false)
                                        showControls = true
                                    }
                                    isCompleted = false
                                    interactionTick++
                                }
                                setOnCompletionListener {
                                    isPlaying = false
                                    isCompleted = true
                                    showControls = true
                                }
                                setOnErrorListener { _, what, extra ->
                                    Log.e("FullScreenVideoPlayer", "Video error: $what, extra: $extra")
                                    isPlaying = false
                                    showControls = true
                                    true
                                }
                            }.also { videoViewRef = it }
                        },
                        update = { vv ->
                            videoViewRef = vv
                            vv.setZOrderOnTop(false)
                            vv.setZOrderMediaOverlay(false)
                        },
                        modifier = videoModifier
                    )
                }

                // Layer 1: Fullscreen tap overlay to toggle controls visibility
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(1f)
                        .clickable(
                            interactionSource = tapInteraction,
                            indication = null
                        ) {
                            if (showInfoSheet) {
                                showInfoSheet = false
                            } else {
                                showControls = !showControls
                                if (showControls) interactionTick++
                            }
                        }
                        .testTag("video_player_tap_surface")
                )

                // Layer 2: Single responsive controls container constrained strictly to safeDrawing area
                val metaParts = remember(durationMs, videoWidth, videoHeight, fileSizeMb) {
                    buildList {
                        if (durationMs > 0) add(formatVideoTime(durationMs))
                        if (videoWidth > 0 && videoHeight > 0) add("${videoWidth}×${videoHeight}")
                        add(fileSizeMb)
                    }.joinToString(" · ")
                }
                val videoSummary = remember(video) {
                    listOfNotNull(
                        video.displayHighwaySummary().takeIf { it.isNotBlank() },
                        video.chainageLabel?.takeIf { it.isNotBlank() }
                    ).joinToString(" · ")
                }
                val locationText = remember(video) {
                    if (video.latitude != 0.0 || video.longitude != 0.0) {
                        "%.5f, %.5f (±%.1fm)".format(Locale.US, video.latitude, video.longitude, video.accuracy)
                    } else {
                        null
                    }
                }
                val timestampText = remember(video.timestamp) { sdf.format(Date(video.timestamp)) }

                VideoPlayerControlsOverlay(
                    visible = showControls,
                    fileName = video.fileName,
                    isPlaying = isPlaying,
                    isCompleted = isCompleted,
                    isFullscreen = isFullscreen,
                    showInfoSheet = showInfoSheet,
                    currentPositionMs = if (isDraggingSlider) sliderValue.toInt() else currentPositionMs,
                    durationMs = durationMs,
                    playbackSpeed = playbackSpeed,
                    aspectMode = aspectMode,
                    metaSummary = metaParts,
                    timestampText = timestampText,
                    highwaySummary = videoSummary,
                    locationText = locationText,
                    onBack = handleBackNavigation,
                    onToggleInfo = {
                        interactionTick++
                        showInfoSheet = !showInfoSheet
                    },
                    onExport = {
                        interactionTick++
                        onExport()
                    },
                    onShare = {
                        interactionTick++
                        onShare()
                    },
                    onDelete = {
                        interactionTick++
                        onDelete()
                    },
                    onSeekBack = { seekByMs(-VIDEO_SEEK_STEP_MS) },
                    onTogglePlayPause = togglePlayPause,
                    onSeekForward = { seekByMs(VIDEO_SEEK_STEP_MS) },
                    onSliderChange = { nextValue ->
                        interactionTick++
                        isDraggingSlider = true
                        sliderValue = nextValue
                    },
                    onSliderChangeFinished = {
                        isDraggingSlider = false
                        val target = sliderValue.toInt().coerceIn(0, durationMs.coerceAtLeast(0))
                        videoViewRef?.let { vv -> runCatching { vv.seekTo(target) } }
                        currentPositionMs = target
                        if (isCompleted && target < durationMs) isCompleted = false
                        interactionTick++
                    },
                    onCycleSpeed = {
                        interactionTick++
                        playbackSpeedIndex = (playbackSpeedIndex + 1) % VIDEO_SPEED_OPTIONS.size
                        applyPlaybackSpeed(
                            mediaPlayerRef,
                            VIDEO_SPEED_OPTIONS[playbackSpeedIndex],
                            isCurrentlyPlaying = isPlaying
                        )
                    },
                    onToggleFullscreen = {
                        interactionTick++
                        isFullscreen = !isFullscreen
                    },
                    onCycleAspectMode = {
                        interactionTick++
                        aspectModeName = aspectMode.next().name
                    },
                    onUserInteraction = { interactionTick++ },
                    modifier = Modifier
                        .fillMaxSize()
                        .zIndex(2f)
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoPlayerControlsOverlay(
    visible: Boolean,
    fileName: String,
    isPlaying: Boolean,
    isCompleted: Boolean,
    isFullscreen: Boolean,
    showInfoSheet: Boolean,
    currentPositionMs: Int,
    durationMs: Int,
    playbackSpeed: Float,
    aspectMode: VideoAspectMode,
    metaSummary: String,
    timestampText: String,
    highwaySummary: String,
    locationText: String?,
    onBack: () -> Unit,
    onToggleInfo: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onSeekBack: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSeekForward: () -> Unit,
    onSliderChange: (Float) -> Unit,
    onSliderChangeFinished: () -> Unit,
    onCycleSpeed: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onCycleAspectMode: () -> Unit,
    onUserInteraction: () -> Unit,
    modifier: Modifier = Modifier
) {
    val consumeTapInteraction = remember { MutableInteractionSource() }
    val accentColor = MaterialTheme.colorScheme.primary

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(200)),
        modifier = modifier
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.22f))
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .testTag("video_controls_container")
        ) {
            val containerMaxWidth = maxWidth
            val isNarrow = containerMaxWidth < 360.dp
            val isShort = maxHeight < 380.dp
            val sideButtonVisualSize = if (isShort) 36.dp else 40.dp
            val playButtonVisualSize = if (isShort) 42.dp else 48.dp
            val playButtonTouchSize = if (isShort) 48.dp else 56.dp
            val centerSpacing = when {
                isNarrow -> 16.dp
                containerMaxWidth >= 600.dp -> 32.dp
                else -> 24.dp
            }

            // Single responsive Column: Top + Centre (weight 1f) + Bottom
            // Guarantees bottom toolbar can NEVER be pushed outside visible safe area.
            Column(
                modifier = Modifier.fillMaxSize()
            ) {
                // Top Toolbar: Back, Filename, Info, Download, Share, Delete
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Black.copy(alpha = 0.72f),
                                0.75f to Color.Black.copy(alpha = 0.34f),
                                1.0f to Color.Transparent
                            )
                        )
                        .clickable(
                            interactionSource = consumeTapInteraction,
                            indication = null
                        ) { onUserInteraction() }
                        .padding(horizontal = if (isNarrow) 2.dp else 4.dp, vertical = 2.dp)
                        .testTag("video_top_controls"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("video_player_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back",
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    Text(
                        text = fileName,
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
                        fontSize = if (isNarrow) 12.5.sp else 13.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 2.dp)
                            .testTag("video_player_filename")
                    )

                    IconButton(
                        onClick = onToggleInfo,
                        modifier = Modifier.testTag("video_info_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = "Video info",
                            tint = if (showInfoSheet) accentColor else Color.White.copy(alpha = 0.94f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = onExport,
                        modifier = Modifier.testTag("export_gallery_video_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.FileDownload,
                            contentDescription = "Download video",
                            tint = Color.White.copy(alpha = 0.94f),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = onShare,
                        modifier = Modifier.testTag("video_share_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Share,
                            contentDescription = "Share video",
                            tint = Color.White.copy(alpha = 0.94f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.testTag("video_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Delete,
                            contentDescription = "Delete video",
                            tint = Color(0xFFF87171),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                // Centre Playback Area (always dead-center inside remaining safe height)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(centerSpacing),
                        modifier = Modifier.testTag("video_center_controls")
                    ) {
                        IconButton(
                            onClick = onSeekBack,
                            modifier = Modifier.testTag("video_seek_back_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(sideButtonVisualSize)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.52f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.2f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Replay10,
                                    contentDescription = "Rewind 10 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isShort) 20.dp else 22.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onTogglePlayPause,
                            modifier = Modifier
                                .size(playButtonTouchSize)
                                .testTag("video_play_pause_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(playButtonVisualSize)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.62f))
                                    .border(1.dp, Color.White.copy(alpha = 0.3f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = when {
                                        isCompleted -> Icons.Default.Replay
                                        isPlaying -> Icons.Default.Pause
                                        else -> Icons.Default.PlayArrow
                                    },
                                    contentDescription = when {
                                        isCompleted -> "Replay"
                                        isPlaying -> "Pause"
                                        else -> "Play"
                                    },
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isShort) 24.dp else 26.dp)
                                )
                            }
                        }

                        IconButton(
                            onClick = onSeekForward,
                            modifier = Modifier.testTag("video_seek_forward_button")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(sideButtonVisualSize)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.52f))
                                    .border(0.75.dp, Color.White.copy(alpha = 0.2f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Forward10,
                                    contentDescription = "Forward 10 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(if (isShort) 20.dp else 22.dp)
                                )
                            }
                        }
                    }

                    // Compact floating metadata panel anchored safely inside the middle area
                    if (showInfoSheet) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(horizontal = 12.dp, vertical = 4.dp)
                                .fillMaxWidth(if (containerMaxWidth > 520.dp) 0.48f else 0.86f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xE6101520))
                                .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                                .clickable(
                                    interactionSource = consumeTapInteraction,
                                    indication = null
                                ) { onUserInteraction() }
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("video_info_panel"),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = fileName,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = metaSummary,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.sp
                            )
                            Text(
                                text = timestampText,
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                            if (highwaySummary.isNotBlank()) {
                                Text(
                                    text = highwaySummary,
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (!locationText.isNullOrBlank()) {
                                Text(
                                    text = locationText,
                                    color = Color(0xFF38BDF8),
                                    fontSize = 11.sp
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .clickable { onCycleAspectMode() }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("video_fit_mode_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AspectRatio,
                                    contentDescription = "Aspect mode: ${aspectMode.label}",
                                    tint = if (aspectMode != VideoAspectMode.FIT) accentColor else Color.White.copy(alpha = 0.9f),
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = aspectMode.label,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                // Bottom Playback Toolbar: Current Time, Seek bar, Total Duration, Speed, Fullscreen
                val safeMax = durationMs.toFloat().coerceAtLeast(1f)
                val activePos = currentPositionMs.toFloat().coerceIn(0f, safeMax)
                val sliderFraction = (activePos / safeMax).coerceIn(0f, 1f)
                val timeFontSize = if (isNarrow) 10.5.sp else 11.sp

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isNarrow) 2.dp else 4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.35f to Color.Black.copy(alpha = 0.48f),
                                1.0f to Color.Black.copy(alpha = 0.82f)
                            )
                        )
                        .clickable(
                            interactionSource = consumeTapInteraction,
                            indication = null
                        ) { onUserInteraction() }
                        .padding(
                            start = if (isNarrow) 8.dp else 12.dp,
                            end = if (isNarrow) 2.dp else 4.dp,
                            top = if (isShort) 4.dp else 8.dp,
                            bottom = if (isShort) 2.dp else 4.dp
                        )
                        .testTag("video_bottom_controls")
                ) {
                    Text(
                        text = formatVideoTime(activePos.toInt()),
                        color = Color.White,
                        fontSize = timeFontSize,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("video_current_time")
                    )

                    Slider(
                        value = activePos,
                        onValueChange = onSliderChange,
                        onValueChangeFinished = onSliderChangeFinished,
                        valueRange = 0f..safeMax,
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                            )
                        },
                        track = {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.28f))
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(sliderFraction)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(accentColor)
                                )
                            }
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = accentColor,
                            inactiveTrackColor = Color.White.copy(alpha = 0.28f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .padding(horizontal = if (isNarrow) 2.dp else 4.dp)
                            .testTag("video_seek_bar")
                    )

                    Text(
                        text = formatVideoTime(durationMs),
                        color = Color(0xFFCBD5E1),
                        fontSize = timeFontSize,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.testTag("video_total_duration")
                    )

                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .clickable { onCycleSpeed() }
                            .padding(horizontal = 2.dp)
                            .testTag("video_speed_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                                .border(0.75.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(6.dp))
                                .padding(horizontal = if (isNarrow) 5.dp else 6.dp, vertical = 3.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatVideoSpeedLabel(playbackSpeed),
                                color = Color.White,
                                fontSize = if (isNarrow) 10.sp else 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }

                    IconButton(
                        onClick = onToggleFullscreen,
                        modifier = Modifier.testTag("video_fullscreen_button")
                    ) {
                        Icon(
                            imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                            contentDescription = if (isFullscreen) "Exit fullscreen" else "Fullscreen",
                            tint = Color.White.copy(alpha = 0.94f),
                            modifier = Modifier.size(21.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun PhotoDetailsDialog(
    photo: PhotoRecordEntity,
    miniMapViewDistance: MiniMapViewDistancePreference = MiniMapViewDistancePreference(),
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sizeBytes = remember(photo.filePath) { resolveMediaFileSizeBytes(context, photo) }
    val fileSizeLabel = remember(sizeBytes) { formatMediaFileSize(sizeBytes) }
    val resolution by produceState(initialValue = "--", key1 = photo.filePath) {
        value = withContext(Dispatchers.IO) {
            val res = resolveMediaResolution(context, photo)
            if (res.first > 0 && res.second > 0) "${res.first} × ${res.second}" else "--"
        }
    }
    val sdf = remember { SimpleDateFormat("EEEE, dd MMMM yyyy 'at' hh:mm:ss a", Locale.US) }
    val dialogColors = rememberDialogColors()

    AlertDialog(
        onDismissRequest = onDismiss,
        shape = dialogColors.shape,
        containerColor = dialogColors.containerColor,
        tonalElevation = 0.dp,
        title = {
            Text(
                if (isVideoRecord(photo)) "Video Details" else "Photo Details",
                fontWeight = FontWeight.Bold,
                color = dialogColors.titleColor
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.verticalScroll(rememberScrollState())
            ) {
                DetailRow("Filename", photo.fileName, dialogColors)
                DetailRow("Chainage", photo.chainageLabel ?: "N/A", dialogColors)
                DetailRow("Captured Time", sdf.format(Date(photo.timestamp)), dialogColors)
                DetailRow("Resolution", resolution, dialogColors)
                DetailRow("File Size", "$fileSizeLabel ($sizeBytes bytes)", dialogColors)
                DetailRow("Highway / Project", photo.cleanHighwayId().ifBlank { "None" }, dialogColors)
                if (photo.cleanPackageSection().isNotBlank()) {
                    DetailRow("Stretch / Section", photo.cleanPackageSection(), dialogColors)
                }
                val cleanSideLane = listOf(photo.cleanRoadSide(), photo.cleanLane())
                    .filter { it.isNotBlank() }
                    .joinToString(" / ")
                    .ifBlank { "None" }
                DetailRow("Road Side / Lane", cleanSideLane, dialogColors)
                DetailRow("Activity", photo.displayActivityWithSub().ifBlank { "None" }, dialogColors)
                DetailRow("GPS Coordinates", "%.6f, %.6f (±%.1fm)".format(Locale.US, photo.latitude, photo.longitude, photo.accuracy), dialogColors)
                if (photo.cleanLocationName().isNotBlank()) {
                    DetailRow("Location", photo.cleanLocationName(), dialogColors)
                }
                if (photo.hasWeatherMetadata()) {
                    DetailRow("Weather", photo.formatWeatherMetadataSummary(), dialogColors)
                }
                DetailRow("File Path", photo.filePath, dialogColors)

                if (photo.latitude != 0.0 || photo.longitude != 0.0) {
                    Spacer(modifier = Modifier.height(4.dp))
                    MiniMapPreview(
                        location = GeoPoint(photo.latitude, photo.longitude),
                        bearing = null,
                        routeData = null,
                        highwayTag = photo.highwayId,
                        gpsAccuracy = photo.accuracy,
                        showGpsBadge = true,
                        showProjectTag = true,
                        interactive = true,
                        fadeToColor = dialogColors.containerColor,
                        viewDistancePreference = miniMapViewDistance,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(152.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", fontWeight = FontWeight.Bold, color = dialogColors.textColor)
            }
        }
    )
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    dialogColors: com.example.ui.theme.DialogThemeTokens = rememberDialogColors()
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(text = label, fontSize = 11.sp, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        Text(text = value.ifBlank { "N/A" }, fontSize = 13.sp, color = dialogColors.textColor)
    }
}
