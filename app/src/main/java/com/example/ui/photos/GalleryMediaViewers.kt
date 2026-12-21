package com.example.ui.photos

import android.graphics.Bitmap
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.util.LruCache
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.filled.Forward5
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay5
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
    var isPlaying by remember { mutableStateOf(true) }
    var currentPositionMs by remember { mutableIntStateOf(0) }
    var durationMs by remember { mutableIntStateOf(0) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var showControls by remember { mutableStateOf(true) }
    var showInfoSheet by remember { mutableStateOf(false) }
    var isFullscreen by remember { mutableStateOf(false) }
    var isFillMode by remember { mutableStateOf(false) }
    var playbackSpeedIndex by remember { mutableIntStateOf(2) } // 1.0x default
    var interactionTick by remember { mutableIntStateOf(0) }
    var videoViewRef by remember { mutableStateOf<VideoView?>(null) }
    var mediaPlayerRef by remember { mutableStateOf<MediaPlayer?>(null) }
    var isDraggingSlider by remember { mutableStateOf(false) }
    var sliderValue by remember { mutableFloatStateOf(0f) }
    var isCompleted by remember { mutableStateOf(false) }

    val playbackSpeed = VIDEO_SPEED_OPTIONS[playbackSpeedIndex]
    val resolvedFile = remember(video.filePath) { resolveExistingMediaFile(context, video) }
    val fileSizeMb = remember(video.filePath) {
        formatMediaFileSize(resolveMediaFileSizeBytes(context, video))
    }
    val sdf = remember { SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.US) }

    val togglePlayPause: () -> Unit = {
        interactionTick++
        videoViewRef?.let { vv ->
            if (isCompleted) {
                vv.seekTo(0)
                vv.start()
                applyPlaybackSpeed(mediaPlayerRef, playbackSpeed, isCurrentlyPlaying = true)
                isPlaying = true
                isCompleted = false
            } else if (isPlaying) {
                vv.pause()
                isPlaying = false
            } else {
                vv.start()
                applyPlaybackSpeed(mediaPlayerRef, playbackSpeed, isCurrentlyPlaying = true)
                isPlaying = true
            }
        }
    }

    val seekByMs: (Int) -> Unit = { deltaMs ->
        interactionTick++
        videoViewRef?.let { vv ->
            val maxDur = durationMs.coerceAtLeast(vv.duration.coerceAtLeast(0))
            val newPos = (vv.currentPosition + deltaMs).coerceIn(0, maxDur)
            vv.seekTo(newPos)
            currentPositionMs = newPos
            if (isCompleted && newPos < maxDur) isCompleted = false
        }
    }

    LaunchedEffect(video.filePath, isPlaying) {
        while (true) {
            videoViewRef?.let { vv ->
                if (!isDraggingSlider) {
                    currentPositionMs = vv.currentPosition
                    if (vv.duration > 0) durationMs = vv.duration
                }
            }
            delay(250L)
        }
    }

    LaunchedEffect(showControls, isPlaying, showInfoSheet, isDraggingSlider, interactionTick) {
        if (showControls && isPlaying && !showInfoSheet && !isDraggingSlider) {
            delay(3000L)
            showControls = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        val view = LocalView.current
        DisposableEffect(isFullscreen, view) {
            val window = (view.parent as? DialogWindowProvider)?.window
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            if (window != null && controller != null) {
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
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = Color.Black
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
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
                    .testTag("video_player_root")
            ) {
                val containerW = maxWidth
                val containerH = maxHeight
                val videoModifier = remember(containerW, containerH, videoWidth, videoHeight, isFillMode) {
                    if (videoWidth > 0 && videoHeight > 0 && containerW.value > 0f && containerH.value > 0f) {
                        val vRatio = videoWidth.toFloat() / videoHeight.toFloat()
                        val cRatio = containerW.value / containerH.value
                        val useFill = isFillMode
                        if ((!useFill && vRatio > cRatio) || (useFill && vRatio < cRatio)) {
                            Modifier
                                .width(containerW)
                                .height(containerW / vRatio)
                        } else {
                            Modifier
                                .height(containerH)
                                .width(containerH * vRatio)
                        }
                    } else {
                        Modifier.fillMaxSize()
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(0.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                when {
                                    resolvedFile != null -> setVideoPath(resolvedFile.absolutePath)
                                    video.filePath.startsWith("content://") -> setVideoURI(Uri.parse(video.filePath))
                                    else -> setVideoPath(video.filePath)
                                }
                                setOnPreparedListener { mp ->
                                    mediaPlayerRef = mp
                                    durationMs = mp.duration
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
                                    start()
                                    applyPlaybackSpeed(mp, playbackSpeed, isCurrentlyPlaying = true)
                                    isPlaying = true
                                    isCompleted = false
                                }
                                setOnCompletionListener {
                                    isPlaying = false
                                    isCompleted = true
                                    showControls = true
                                }
                                setOnErrorListener { _, what, extra ->
                                    Log.e("FullScreenVideoPlayer", "Video error: $what, extra: $extra")
                                    true
                                }
                            }.also { videoViewRef = it }
                        },
                        update = { vv -> videoViewRef = vv },
                        modifier = videoModifier
                    )
                }

                // Minimalist transparent top overlay bar
                AnimatedVisibility(
                    visible = showControls,
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Black.copy(alpha = 0.72f),
                                    0.7f to Color.Black.copy(alpha = 0.36f),
                                    1.0f to Color.Transparent
                                )
                            )
                            .statusBarsPadding()
                            .padding(start = 2.dp, end = 4.dp, top = 4.dp, bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onDismiss,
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
                            text = video.fileName,
                            color = Color.White,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp)
                                .testTag("video_player_filename")
                        )

                        IconButton(
                            onClick = {
                                interactionTick++
                                showInfoSheet = !showInfoSheet
                            },
                            modifier = Modifier.testTag("video_info_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Info,
                                contentDescription = "Video info",
                                tint = if (showInfoSheet) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                interactionTick++
                                onExport()
                            },
                            modifier = Modifier.testTag("export_gallery_video_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.FileDownload,
                                contentDescription = "Download video",
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                interactionTick++
                                onShare()
                            },
                            modifier = Modifier.testTag("video_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share video",
                                tint = Color.White.copy(alpha = 0.92f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                interactionTick++
                                onDelete()
                            },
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
                }

                // Compact floating metadata panel (shown only when Info icon is tapped)
                AnimatedVisibility(
                    visible = showControls && showInfoSheet,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .statusBarsPadding()
                        .padding(top = 54.dp, start = 16.dp, end = 12.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth(0.86f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xD9101520))
                            .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("video_info_panel"),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = video.fileName,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 12.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val metaParts = buildList {
                            if (durationMs > 0) add(formatVideoTime(durationMs))
                            if (videoWidth > 0 && videoHeight > 0) add("${videoWidth}×${videoHeight}")
                            add(fileSizeMb)
                        }
                        Text(
                            text = metaParts.joinToString(" · "),
                            color = Color(0xFFCBD5E1),
                            fontSize = 11.sp
                        )
                        Text(
                            text = sdf.format(Date(video.timestamp)),
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                        val summary = listOfNotNull(
                            video.displayHighwaySummary().takeIf { it.isNotBlank() },
                            video.chainageLabel?.takeIf { it.isNotBlank() }
                        ).joinToString(" · ")
                        if (summary.isNotBlank()) {
                            Text(
                                text = summary,
                                color = Color(0xFFE2E8F0),
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (video.latitude != 0.0 || video.longitude != 0.0) {
                            Text(
                                text = "%.5f, %.5f (±%.1fm)".format(Locale.US, video.latitude, video.longitude, video.accuracy),
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp
                            )
                        }
                    }
                }

                // Minimalist transparent bottom playback controls
                AnimatedVisibility(
                    visible = showControls,
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(180)),
                    modifier = Modifier.align(Alignment.BottomCenter)
                ) {
                    val safeMax = durationMs.toFloat().coerceAtLeast(1f)
                    val activePos = if (isDraggingSlider) {
                        sliderValue
                    } else {
                        currentPositionMs.toFloat().coerceIn(0f, safeMax)
                    }
                    val sliderFraction = (activePos / safeMax).coerceIn(0f, 1f)
                    val accentColor = MaterialTheme.colorScheme.primary

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    0.3f to Color.Black.copy(alpha = 0.42f),
                                    1.0f to Color.Black.copy(alpha = 0.78f)
                                )
                            )
                            .navigationBarsPadding()
                            .padding(start = 12.dp, end = 8.dp, top = 16.dp, bottom = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = formatVideoTime(activePos.toInt()),
                                color = Color.White,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(end = 6.dp)
                            )
                            Slider(
                                value = activePos,
                                onValueChange = {
                                    interactionTick++
                                    isDraggingSlider = true
                                    sliderValue = it
                                },
                                onValueChangeFinished = {
                                    isDraggingSlider = false
                                    val target = sliderValue.toInt()
                                    videoViewRef?.seekTo(target)
                                    currentPositionMs = target
                                    if (isCompleted && target < durationMs) isCompleted = false
                                    interactionTick++
                                },
                                valueRange = 0f..safeMax,
                                thumb = {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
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
                                    .height(28.dp)
                                    .testTag("video_seek_bar")
                            )
                            Text(
                                text = formatVideoTime(durationMs),
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(start = 6.dp, end = 6.dp)
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            // Compact playback speed toggle pill
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .clickable {
                                        interactionTick++
                                        playbackSpeedIndex = (playbackSpeedIndex + 1) % VIDEO_SPEED_OPTIONS.size
                                        applyPlaybackSpeed(
                                            mediaPlayerRef,
                                            VIDEO_SPEED_OPTIONS[playbackSpeedIndex],
                                            isCurrentlyPlaying = isPlaying
                                        )
                                    }
                                    .padding(horizontal = 9.dp, vertical = 5.dp)
                                    .testTag("video_speed_button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = formatVideoSpeedLabel(playbackSpeed),
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Spacer(modifier = Modifier.weight(1f))

                            IconButton(
                                onClick = { seekByMs(-5000) },
                                modifier = Modifier.testTag("video_seek_back_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Replay5,
                                    contentDescription = "Back 5 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                            }

                            IconButton(
                                onClick = togglePlayPause,
                                modifier = Modifier.testTag("video_play_pause_button")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.18f)),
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
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }

                            IconButton(
                                onClick = { seekByMs(5000) },
                                modifier = Modifier.testTag("video_seek_forward_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Forward5,
                                    contentDescription = "Forward 5 seconds",
                                    tint = Color.White,
                                    modifier = Modifier.size(21.dp)
                                )
                            }

                            Spacer(modifier = Modifier.weight(1f))

                            IconButton(
                                onClick = {
                                    interactionTick++
                                    isFillMode = !isFillMode
                                },
                                modifier = Modifier.testTag("video_fit_mode_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AspectRatio,
                                    contentDescription = if (isFillMode) "Fit to screen" else "Fill screen",
                                    tint = if (isFillMode) accentColor else Color.White.copy(alpha = 0.88f),
                                    modifier = Modifier.size(19.dp)
                                )
                            }

                            IconButton(
                                onClick = {
                                    interactionTick++
                                    isFullscreen = !isFullscreen
                                },
                                modifier = Modifier.testTag("video_fullscreen_button")
                            ) {
                                Icon(
                                    imageVector = if (isFullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                                    contentDescription = if (isFullscreen) "Exit fullscreen" else "Fullscreen",
                                    tint = Color.White.copy(alpha = 0.92f),
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                        }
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
