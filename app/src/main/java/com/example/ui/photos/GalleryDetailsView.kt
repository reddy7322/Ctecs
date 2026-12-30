package com.example.ui.photos

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import coil.compose.AsyncImage
import com.example.data.PhotoRecordEntity
import com.example.ui.theme.CtecsTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Compact Google Photos-inspired Details card:
 * Left thumbnail + neatly aligned right metadata (Chainage, Activity, Date & Time, Resolution, File Size)
 * plus a 3-dot overflow menu for individual media actions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryDetailsCard(
    photo: PhotoRecordEntity,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
    onShowDetails: () -> Unit,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    var showMenu by remember { mutableStateOf(false) }

    val isVideo = remember(photo.fileName, photo.filePath) { isVideoRecord(photo) }
    val modelSource = remember(photo.filePath) {
        resolveExistingMediaFile(context, photo) ?: if (photo.filePath.startsWith("content://")) {
            android.net.Uri.parse(photo.filePath)
        } else {
            File(photo.filePath)
        }
    }
    val videoThumbnail = rememberAsyncVideoThumbnail(photo.filePath, isVideo)

    val mediaMeta by produceState(
        initialValue = Pair("", ""),
        key1 = photo.filePath
    ) {
        value = withContext(Dispatchers.IO) {
            val bytes = resolveMediaFileSizeBytes(context, photo)
            val sizeLabel = formatMediaFileSize(bytes)
            val res = resolveMediaResolution(context, photo)
            val resLabel = if (res.first > 0 && res.second > 0) "${res.first}×${res.second}" else ""
            resLabel to sizeLabel
        }
    }

    val dateTimeText = remember(photo.timestamp) {
        if (photo.timestamp > 946_684_800_000L) {
            SimpleDateFormat("dd MMM yyyy • hh:mm a", Locale.US).format(Date(photo.timestamp))
        } else {
            "Undated"
        }
    }

    val primaryChainage = remember(photo.chainageLabel, photo.fileName) {
        photo.chainageLabel?.trim()?.takeIf { it.isNotBlank() } ?: photo.fileName
    }
    val activityLine = remember(photo) {
        photo.displayActivityWithSub().ifBlank { photo.cleanHighwayId() }
    }
    val specLine = remember(mediaMeta) {
        listOf(mediaMeta.first, mediaMeta.second)
            .filter { it.isNotBlank() && it != "--" }
            .joinToString(" • ")
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = if (isSelected) c.accent.copy(alpha = 0.16f) else Color(0xFF141821),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 3.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(
                if (isSelected) {
                    Modifier.border(1.2.dp, c.accent, RoundedCornerShape(12.dp))
                } else {
                    Modifier
                }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("photo_card_${photo.id}")
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, top = 7.dp, bottom = 7.dp, end = 2.dp)
        ) {
            // Small Thumbnail on the left
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(if (com.example.ui.theme.CtecsTheme.colors.isPencilArt) 5.dp else 8.dp))
                    .background(com.example.ui.theme.CtecsTheme.colors.secondarySurface),
                contentAlignment = Alignment.Center
            ) {
                if (isVideo && videoThumbnail != null) {
                    Image(
                        bitmap = videoThumbnail.asImageBitmap(),
                        contentDescription = photo.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AsyncImage(
                        model = modelSource,
                        contentDescription = photo.fileName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if (isVideo) {
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .background(Color(0x99000000), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Play Video",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                if (isSelectionMode) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(4.dp)
                            .size(20.dp)
                            .background(
                                if (isSelected) c.accent else Color(0x99000000),
                                CircleShape
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isSelected) Icons.Default.Check else Icons.Default.RadioButtonUnchecked,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            // Compact, neatly aligned details on the right (no repeated labels)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = primaryChainage,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (activityLine.isNotBlank()) {
                    Text(
                        text = activityLine,
                        color = Color(0xFF7DD3FC),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Text(
                    text = dateTimeText,
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (specLine.isNotBlank()) {
                    Text(
                        text = specLine,
                        color = Color(0xFF64748B),
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Three-dot overflow menu (preserves >= 48.dp touch target)
            if (!isSelectionMode) {
                Box {
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier.testTag("details_menu_${photo.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Media options",
                            tint = Color(0xFF94A3B8),
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Select", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Default.Checklist, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onSelect()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Details", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onShowDetails()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Share", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Default.Share, contentDescription = null) },
                            onClick = {
                                showMenu = false
                                onShare()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Delete", fontSize = 13.sp, color = Color(0xFFEF4444)) },
                            leadingIcon = {
                                Icon(Icons.Default.Delete, contentDescription = null, tint = Color(0xFFEF4444))
                            },
                            onClick = {
                                showMenu = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}
