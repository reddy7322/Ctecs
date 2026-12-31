package com.example.ui.photos

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FormatListBulleted
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.data.PhotoRecordEntity
import com.example.model.CaptureAnimationStyle
import com.example.ui.MainViewModel
import com.example.ui.theme.CtecsTheme
import com.example.ui.theme.PencilRulerOrientation
import com.example.ui.theme.PencilScaleRuler
import com.example.ui.theme.PencilStrokeStyle
import com.example.ui.theme.ctecsBorderlessInputColors
import com.example.ui.theme.pencilDraftingSheetBackground
import com.example.ui.theme.rememberDialogColors
import com.example.ui.video.VideoExportProgressPill
import java.io.File
import java.util.Locale

enum class GalleryMediaTab {
    ALL,
    PHOTOS,
    VIDEOS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotosScreen(
    viewModel: MainViewModel,
    onNavigateBack: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val haptic = LocalHapticFeedback.current
    val c = CtecsTheme.colors

    val photos by viewModel.allPhotos.collectAsStateWithLifecycle()
    val galleryViewModeRaw by viewModel.galleryViewMode.collectAsStateWithLifecycle()
    val gallerySortOption by viewModel.gallerySortOption.collectAsStateWithLifecycle()
    val galleryGroupOption by viewModel.galleryGroupOption.collectAsStateWithLifecycle()
    val galleryDateFilterRaw by viewModel.galleryDateFilter.collectAsStateWithLifecycle()
    val miniMapViewDistance by viewModel.miniMapViewDistancePreference.collectAsStateWithLifecycle()
    val videoExportState by viewModel.videoExportState.collectAsStateWithLifecycle()
    val galleryCameraSettings by viewModel.cameraSettings.collectAsStateWithLifecycle()
    val recentlyAddedPhotoId by viewModel.recentlyAddedPhotoId.collectAsStateWithLifecycle()

    val displayMode = remember(galleryViewModeRaw) {
        GalleryDisplayMode.fromPrefValue(galleryViewModeRaw)
    }
    val groupMode = remember(galleryGroupOption) {
        GalleryGroupMode.fromPrefValue(galleryGroupOption)
    }
    val dateFilter = remember(galleryDateFilterRaw) {
        GalleryDateFilter.fromStorageJson(galleryDateFilterRaw)
    }

    var selectedMediaTab by rememberSaveable { mutableStateOf(GalleryMediaTab.ALL) }
    var isSearchVisible by rememberSaveable { mutableStateOf(false) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showDateFilterSheet by remember { mutableStateOf(false) }
    var lastViewToggleMs by remember { mutableLongStateOf(0L) }
    var viewPulseActive by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()

    var viewingPhoto by remember { mutableStateOf<PhotoRecordEntity?>(null) }
    var viewingVideo by remember { mutableStateOf<PhotoRecordEntity?>(null) }
    var photoToDelete by remember { mutableStateOf<PhotoRecordEntity?>(null) }
    var photoForDetails by remember { mutableStateOf<PhotoRecordEntity?>(null) }
    var photoForOptions by remember { mutableStateOf<PhotoRecordEntity?>(null) }

    var isSelectionMode by rememberSaveable { mutableStateOf(false) }
    val selectedPhotoIds = remember { mutableStateListOf<Long>() }
    var showBulkDeleteDialog by remember { mutableStateOf(false) }
    val collapsedGroupKeys = remember { mutableStateListOf<String>() }

    // Scoped storage system delete approval
    val pendingDeleteRequest by viewModel.pendingMediaDeleteRequest.collectAsStateWithLifecycle()
    val deletePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        viewModel.onSystemDeleteApprovalResult(result.resultCode == Activity.RESULT_OK)
    }

    LaunchedEffect(pendingDeleteRequest) {
        val request = pendingDeleteRequest ?: return@LaunchedEffect
        try {
            deletePermissionLauncher.launch(IntentSenderRequest.Builder(request.intentSender).build())
        } catch (_: Exception) {
            viewModel.onSystemDeleteApprovalResult(false)
        }
    }

    LaunchedEffect(photos) {
        val activeIds = photos.map { it.id }.toSet()
        selectedPhotoIds.retainAll { it in activeIds }
        if (viewingPhoto != null && viewingPhoto?.id !in activeIds) viewingPhoto = null
        if (viewingVideo != null && viewingVideo?.id !in activeIds) viewingVideo = null
        if (photoForDetails != null && photoForDetails?.id !in activeIds) photoForDetails = null
        if (photoForOptions != null && photoForOptions?.id !in activeIds) photoForOptions = null
        if (isSelectionMode && activeIds.isEmpty()) {
            isSelectionMode = false
        }
    }

    LaunchedEffect(Unit) {
        viewModel.syncGalleryMedia()
    }

    val tabAndSearchFiltered = remember(photos, searchQuery, selectedMediaTab) {
        photos.filter { p ->
            val isVid = isVideoRecord(p)
            val matchesTab = when (selectedMediaTab) {
                GalleryMediaTab.ALL -> true
                GalleryMediaTab.PHOTOS -> !isVid
                GalleryMediaTab.VIDEOS -> isVid
            }
            if (!matchesTab) return@filter false

            if (searchQuery.isBlank()) true else {
                p.chainageLabel?.contains(searchQuery, ignoreCase = true) == true ||
                    p.cleanActivity().contains(searchQuery, ignoreCase = true) ||
                    p.cleanSubActivity().contains(searchQuery, ignoreCase = true) ||
                    p.fileName.contains(searchQuery, ignoreCase = true) ||
                    p.cleanHighwayId().contains(searchQuery, ignoreCase = true) ||
                    p.cleanPackageSection().contains(searchQuery, ignoreCase = true) ||
                    p.formattedOverlayText.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    val filteredSortedPhotos = remember(tabAndSearchFiltered, dateFilter, gallerySortOption, context) {
        val dateFiltered = filterGalleryMediaByDate(tabAndSearchFiltered, dateFilter)

        when (gallerySortOption) {
            "OLDEST_FIRST" -> dateFiltered.sortedBy { it.timestamp }
            "NAME_ASC" -> dateFiltered.sortedBy { it.fileName.lowercase(Locale.US) }
            "NAME_DESC" -> dateFiltered.sortedByDescending { it.fileName.lowercase(Locale.US) }
            "SIZE_DESC" -> dateFiltered.sortedByDescending { resolveMediaFileSizeBytes(context, it) }
            "SIZE_ASC" -> dateFiltered.sortedBy { resolveMediaFileSizeBytes(context, it) }
            "RES_DESC" -> dateFiltered.sortedByDescending {
                val r = resolveMediaResolution(context, it)
                r.first * r.second
            }
            "RES_ASC" -> dateFiltered.sortedBy {
                val r = resolveMediaResolution(context, it)
                r.first * r.second
            }
            else -> dateFiltered.sortedByDescending { it.timestamp }
        }
    }

    val effectiveGroupMode = remember(groupMode, dateFilter) {
        if (dateFilter.isActive && groupMode == GalleryGroupMode.NONE) {
            GalleryGroupMode.DAY
        } else {
            groupMode
        }
    }

    val groupedMedia = remember(filteredSortedPhotos, effectiveGroupMode) {
        groupGalleryMedia(filteredSortedPhotos, effectiveGroupMode)
    }

    val galleryBg = if (c.isPencilArt) c.background else Color(0xFF0B0D12)

    BackHandler(enabled = isSelectionMode || showOptionsSheet || showDateFilterSheet || isSearchVisible) {
        when {
            showDateFilterSheet -> showDateFilterSheet = false
            showOptionsSheet -> showOptionsSheet = false
            isSelectionMode -> {
                isSelectionMode = false
                selectedPhotoIds.clear()
            }
            isSearchVisible -> {
                isSearchVisible = false
                searchQuery = ""
            }
        }
    }

    Scaffold(
        modifier = modifier.then(
            if (c.isPencilArt) Modifier.pencilDraftingSheetBackground(enabled = true, isDarkGraphite = c.isDark)
            else Modifier
        ),
        containerColor = if (c.isPencilArt) Color.Transparent else galleryBg,
        topBar = {
            if (isSelectionMode) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = if (c.isPencilArt) c.surface else Color(0xFF141821),
                        titleContentColor = if (c.isPencilArt) c.textPrimary else Color.White
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = {
                                isSelectionMode = false
                                selectedPhotoIds.clear()
                            },
                            modifier = Modifier.testTag("selection_cancel_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Cancel Selection",
                                tint = Color.White
                            )
                        }
                    },
                    title = {
                        Text(
                            text = "${selectedPhotoIds.size}",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = Color.White,
                            modifier = Modifier.testTag("selection_count_text")
                        )
                    },
                    actions = {
                        val allVisibleSelected = filteredSortedPhotos.isNotEmpty() &&
                            filteredSortedPhotos.all { it.id in selectedPhotoIds }
                        IconButton(
                            onClick = {
                                if (allVisibleSelected) {
                                    val visibleSet = filteredSortedPhotos.mapTo(HashSet()) { it.id }
                                    selectedPhotoIds.removeAll(visibleSet)
                                } else {
                                    val existing = selectedPhotoIds.toHashSet()
                                    filteredSortedPhotos.forEach { item ->
                                        if (existing.add(item.id)) selectedPhotoIds.add(item.id)
                                    }
                                }
                            },
                            modifier = Modifier.testTag("selection_select_all_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Checklist,
                                contentDescription = if (allVisibleSelected) "Deselect All" else "Select All",
                                tint = if (allVisibleSelected) c.accent else Color.White
                            )
                        }
                        IconButton(
                            enabled = selectedPhotoIds.isNotEmpty(),
                            onClick = {
                                val selectedItems = photos.filter { it.id in selectedPhotoIds }
                                shareGalleryMedia(context, selectedItems)
                            },
                            modifier = Modifier.testTag("selection_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share Selected",
                                tint = if (selectedPhotoIds.isNotEmpty()) Color.White else Color(0xFF475569)
                            )
                        }
                        IconButton(
                            enabled = selectedPhotoIds.isNotEmpty(),
                            onClick = { showBulkDeleteDialog = true },
                            modifier = Modifier.testTag("selection_delete_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Delete,
                                contentDescription = "Delete Selected",
                                tint = if (selectedPhotoIds.isNotEmpty()) Color(0xFFEF4444) else Color(0xFF475569)
                            )
                        }
                        IconButton(
                            onClick = { showOptionsSheet = true },
                            modifier = Modifier.testTag("selection_more_options_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "More Options",
                                tint = Color.White
                            )
                        }
                    }
                )
            } else {
                // Ultra-clean minimalist toolbar (Google Photos-inspired, compact icons)
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = galleryBg,
                        titleContentColor = if (c.isPencilArt) c.textPrimary else Color.White
                    ),
                    navigationIcon = {
                        IconButton(
                            onClick = onNavigateBack,
                            modifier = Modifier.testTag("gallery_back_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "Back",
                                tint = if (c.isPencilArt) c.textPrimary else Color.White
                            )
                        }
                    },
                    title = {
                        Text(
                            text = "Gallery",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 17.sp,
                            color = if (c.isPencilArt) c.textPrimary else Color.White
                        )
                    },
                    actions = {
                        // Single smart dynamic view-selection button cycling: Grid -> Compact -> List -> Grid
                        val pulseScale by animateFloatAsState(
                            targetValue = if (viewPulseActive) 0.86f else 1f,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioMediumBouncy,
                                stiffness = Spring.StiffnessHigh
                            ),
                            label = "view_cycle_scale"
                        )
                        IconButton(
                            onClick = {
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (now - lastViewToggleMs >= 180L) {
                                    lastViewToggleMs = now
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    val nextMode = displayMode.next()
                                    viewModel.updateGalleryPrefs(viewMode = nextMode.prefValue)
                                    viewPulseActive = true
                                    uiScope.launch {
                                        delay(110L)
                                        viewPulseActive = false
                                    }
                                }
                            },
                            modifier = Modifier.testTag("gallery_view_cycle_button")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.graphicsLayer {
                                    scaleX = pulseScale
                                    scaleY = pulseScale
                                }
                            ) {
                                AnimatedContent(
                                    targetState = displayMode,
                                    transitionSpec = {
                                        (fadeIn(tween(140)) + scaleIn(initialScale = 0.78f, animationSpec = tween(140))) togetherWith
                                            (fadeOut(tween(110)) + scaleOut(targetScale = 0.78f, animationSpec = tween(110)))
                                    },
                                    label = "dynamic_view_mode_icon"
                                ) { mode ->
                                    val icon = when (mode) {
                                        GalleryDisplayMode.BIG_THUMBNAILS -> Icons.Default.GridView
                                        GalleryDisplayMode.MEDIUM_THUMBNAILS -> Icons.Default.Apps
                                        GalleryDisplayMode.DETAILS -> Icons.Default.FormatListBulleted
                                    }
                                    val desc = when (mode) {
                                        GalleryDisplayMode.BIG_THUMBNAILS -> "Grid View (tap for Compact Grid)"
                                        GalleryDisplayMode.MEDIUM_THUMBNAILS -> "Compact Grid View (tap for List View)"
                                        GalleryDisplayMode.DETAILS -> "List View (tap for Grid View)"
                                    }
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = desc,
                                        tint = c.accent,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(top = 24.dp)
                                        .size(width = 10.dp, height = 2.dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(c.accent.copy(alpha = 0.75f))
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                isSearchVisible = !isSearchVisible
                                if (!isSearchVisible) searchQuery = ""
                            },
                            modifier = Modifier.testTag("gallery_search_toggle")
                        ) {
                            Icon(
                                imageVector = if (isSearchVisible) Icons.Default.Close else Icons.Default.Search,
                                contentDescription = "Search Media",
                                tint = if (isSearchVisible || searchQuery.isNotBlank()) c.accent else Color(0xFF94A3B8),
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = { showOptionsSheet = true },
                            modifier = Modifier.testTag("gallery_options_button")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Tune,
                                    contentDescription = "Filter & Options",
                                    tint = if (groupMode != GalleryGroupMode.NONE || dateFilter.isActive) c.accent else Color(0xFF94A3B8),
                                    modifier = Modifier.size(20.dp)
                                )
                                if (dateFilter.isActive || groupMode != GalleryGroupMode.NONE) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .size(6.dp)
                                            .background(c.accent, CircleShape)
                                    )
                                }
                            }
                        }
                    }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(galleryBg)
        ) {
            if (!isSelectionMode) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactMediaTabChip(
                        label = "All",
                        selected = selectedMediaTab == GalleryMediaTab.ALL,
                        accent = c.accent,
                        onClick = { selectedMediaTab = GalleryMediaTab.ALL },
                        modifier = Modifier.testTag("tab_all")
                    )
                    CompactMediaTabChip(
                        label = "Photos",
                        selected = selectedMediaTab == GalleryMediaTab.PHOTOS,
                        accent = c.accent,
                        onClick = { selectedMediaTab = GalleryMediaTab.PHOTOS },
                        modifier = Modifier.testTag("tab_photos")
                    )
                    CompactMediaTabChip(
                        label = "Videos",
                        selected = selectedMediaTab == GalleryMediaTab.VIDEOS,
                        accent = c.accent,
                        onClick = { selectedMediaTab = GalleryMediaTab.VIDEOS },
                        modifier = Modifier.testTag("tab_videos")
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    // Compact Date Filter pill showing current range + instant All Time clear when active
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .height(30.dp)
                            .clip(RoundedCornerShape(15.dp))
                            .background(if (dateFilter.isActive) c.accent.copy(alpha = 0.2f) else Color(0xFF141821))
                            .clickable { showDateFilterSheet = true }
                            .padding(horizontal = 10.dp)
                            .testTag("gallery_date_filter_pill"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CalendarMonth,
                                contentDescription = "Filter by date",
                                tint = if (dateFilter.isActive) c.accent else Color(0xFF94A3B8),
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = if (dateFilter.isActive) {
                                    "${dateFilter.displayLabel()} · ${filteredSortedPhotos.size}"
                                } else {
                                    "${filteredSortedPhotos.size}"
                                },
                                color = if (dateFilter.isActive) Color.White else Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                fontWeight = if (dateFilter.isActive) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1
                            )
                        }
                    }
                    if (dateFilter.isActive) {
                        IconButton(
                            onClick = {
                                viewModel.updateGalleryPrefs(
                                    dateFilter = GalleryDateFilter.ALL_TIME.toStorageJson()
                                )
                            },
                            modifier = Modifier.testTag("gallery_date_filter_clear")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Reset date filter to All Time",
                                tint = c.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (videoExportState.isActive) {
                VideoExportProgressPill(
                    state = videoExportState,
                    onCancel = { viewModel.cancelVideoExport(context) },
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            AnimatedVisibility(
                visible = isSearchVisible || searchQuery.isNotBlank(),
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    leadingIcon = {
                        Icon(imageVector = Icons.Default.Search, contentDescription = null, tint = Color(0xFF94A3B8))
                    },
                    trailingIcon = {
                        if (searchQuery.isNotBlank()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = "Clear Search", tint = Color(0xFF94A3B8))
                            }
                        }
                    },
                    placeholder = { Text("Search chainage, activity…", fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(if (c.isPencilArt) 6.dp else 14.dp),
                    colors = ctecsBorderlessInputColors(
                        containerColor = if (c.isPencilArt) c.surface else Color(0xFF141821),
                        accentColor = c.accent
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            keyboardController?.hide()
                            focusManager.clearFocus()
                        }
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag("photo_search_input")
                )
            }

            // Main Gallery Content with Two-Finger Tap Options Gesture & Smooth View Transitions
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .detectTwoFingerTap { showOptionsSheet = true }
                    .testTag("gallery_browsing_surface")
            ) {
                val mediumColumns = when {
                    maxWidth < 320.dp -> 3
                    maxWidth < 600.dp -> 4
                    else -> 5
                }
                val bigColumns = if (maxWidth < 600.dp) 2 else 3

                if (filteredSortedPhotos.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CalendarMonth,
                            contentDescription = null,
                            tint = Color(0xFF475569),
                            modifier = Modifier.size(30.dp)
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = when {
                                photos.isEmpty() -> "No media yet"
                                dateFilter.isActive -> "No media for ${dateFilter.displayLabel()}"
                                else -> "No matching media"
                            },
                            color = Color(0xFF94A3B8),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        if (dateFilter.isActive) {
                            Spacer(modifier = Modifier.height(10.dp))
                            TextButton(
                                onClick = {
                                    viewModel.updateGalleryPrefs(
                                        dateFilter = GalleryDateFilter.ALL_TIME.toStorageJson()
                                    )
                                },
                                modifier = Modifier.testTag("gallery_empty_reset_date_button")
                            ) {
                                Text(
                                    text = "Show All Time",
                                    color = c.accent,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                } else {
                    AnimatedContent(
                        targetState = displayMode,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(160)) togetherWith fadeOut(animationSpec = tween(120))
                        },
                        label = "gallery_display_mode_transition"
                    ) { activeMode ->
                        val showGroupHeaders = effectiveGroupMode != GalleryGroupMode.NONE || groupedMedia.size > 1
                        val isDateGrouping = effectiveGroupMode == GalleryGroupMode.DAY ||
                            effectiveGroupMode == GalleryGroupMode.WEEK ||
                            effectiveGroupMode == GalleryGroupMode.MONTH

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("gallery_media_list_${activeMode.name.lowercase()}"),
                            contentPadding = PaddingValues(bottom = 84.dp)
                        ) {
                            groupedMedia.forEach { group ->
                                val isCollapsed = group.key in collapsedGroupKeys
                                val allGroupSelected = areAllGroupItemsSelected(group, selectedPhotoIds)

                                if (showGroupHeaders) {
                                    item(key = "header_${group.key}") {
                                        GalleryGroupHeader(
                                            group = group,
                                            isCollapsed = isCollapsed,
                                            showCheckbox = isSelectionMode || isDateGrouping,
                                            isChecked = allGroupSelected,
                                            accent = c.accent,
                                            onToggleCollapse = {
                                                if (isCollapsed) collapsedGroupKeys.remove(group.key)
                                                else collapsedGroupKeys.add(group.key)
                                            },
                                            onToggleSelectGroup = {
                                                if (!isSelectionMode) isSelectionMode = true
                                                toggleGroupSelection(group, selectedPhotoIds)
                                                if (selectedPhotoIds.isEmpty() && !isDateGrouping) {
                                                    isSelectionMode = false
                                                }
                                            }
                                        )
                                    }
                                }

                                if (!isCollapsed) {
                                    when (activeMode) {
                                        GalleryDisplayMode.BIG_THUMBNAILS -> {
                                            val rows = group.items.chunked(bigColumns)
                                            items(rows, key = { row -> "big_${group.key}_${row.first().id}" }) { rowItems ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 2.dp, vertical = 1.5.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                                ) {
                                                    rowItems.forEach { photo ->
                                                        val isSelected = selectedPhotoIds.contains(photo.id)
                                                        val isFreshlyAdded = galleryCameraSettings.galleryAddAnimationEnabled &&
                                                            (recentlyAddedPhotoId == photo.id || (System.currentTimeMillis() - photo.timestamp) in 0L..4_500L)
                                                        GalleryThumbnailEntranceBox(
                                                            photoId = photo.id,
                                                            animateEntrance = isFreshlyAdded,
                                                            animationStyle = galleryCameraSettings.captureAnimationStyle,
                                                            highlightAccent = c.accent,
                                                            modifier = Modifier.weight(1f)
                                                        ) {
                                                            MinimalThumbnailTile(
                                                                photo = photo,
                                                                isSelectionMode = isSelectionMode,
                                                                isSelected = isSelected,
                                                                isMediumDensity = false,
                                                                aspectRatio = 1f,
                                                                onClick = {
                                                                    if (isSelectionMode) {
                                                                        if (isSelected) selectedPhotoIds.remove(photo.id)
                                                                        else selectedPhotoIds.add(photo.id)
                                                                    } else if (isVideoRecord(photo)) {
                                                                        viewingVideo = photo
                                                                    } else {
                                                                        viewingPhoto = photo
                                                                    }
                                                                },
                                                                onLongClick = {
                                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                    if (!isSelectionMode) {
                                                                        isSelectionMode = true
                                                                    }
                                                                    if (!selectedPhotoIds.contains(photo.id)) {
                                                                        selectedPhotoIds.add(photo.id)
                                                                    }
                                                                }
                                                            )
                                                        }
                                                    }
                                                    repeat(bigColumns - rowItems.size) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }

                                        GalleryDisplayMode.MEDIUM_THUMBNAILS -> {
                                            val rows = group.items.chunked(mediumColumns)
                                            items(rows, key = { row -> "med_${group.key}_${row.first().id}" }) { rowItems ->
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 1.dp, vertical = 1.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    rowItems.forEach { photo ->
                                                        val isSelected = selectedPhotoIds.contains(photo.id)
                                                        MinimalThumbnailTile(
                                                            photo = photo,
                                                            isSelectionMode = isSelectionMode,
                                                            isSelected = isSelected,
                                                            isMediumDensity = true,
                                                            aspectRatio = 1f,
                                                            onClick = {
                                                                if (isSelectionMode) {
                                                                    if (isSelected) selectedPhotoIds.remove(photo.id)
                                                                    else selectedPhotoIds.add(photo.id)
                                                                } else if (isVideoRecord(photo)) {
                                                                    viewingVideo = photo
                                                                } else {
                                                                    viewingPhoto = photo
                                                                }
                                                            },
                                                            onLongClick = {
                                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                                if (!isSelectionMode) {
                                                                    isSelectionMode = true
                                                                }
                                                                if (!selectedPhotoIds.contains(photo.id)) {
                                                                    selectedPhotoIds.add(photo.id)
                                                                }
                                                            },
                                                            modifier = Modifier.weight(1f)
                                                        )
                                                    }
                                                    repeat(mediumColumns - rowItems.size) {
                                                        Spacer(modifier = Modifier.weight(1f))
                                                    }
                                                }
                                            }
                                        }

                                        GalleryDisplayMode.DETAILS -> {
                                            items(group.items, key = { "det_${group.key}_${it.id}" }) { photo ->
                                                val isSelected = selectedPhotoIds.contains(photo.id)
                                                GalleryDetailsCard(
                                                    photo = photo,
                                                    isSelectionMode = isSelectionMode,
                                                    isSelected = isSelected,
                                                    onClick = {
                                                        if (isSelectionMode) {
                                                            if (isSelected) selectedPhotoIds.remove(photo.id)
                                                            else selectedPhotoIds.add(photo.id)
                                                        } else if (isVideoRecord(photo)) {
                                                            viewingVideo = photo
                                                        } else {
                                                            viewingPhoto = photo
                                                        }
                                                    },
                                                    onLongClick = {
                                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                        if (!isSelectionMode) {
                                                            isSelectionMode = true
                                                        }
                                                        if (!selectedPhotoIds.contains(photo.id)) {
                                                            selectedPhotoIds.add(photo.id)
                                                        }
                                                    },
                                                    onShare = { shareGalleryMedia(context, listOf(photo)) },
                                                    onDelete = { photoToDelete = photo },
                                                    onShowDetails = { photoForDetails = photo },
                                                    onSelect = {
                                                        isSelectionMode = true
                                                        if (!selectedPhotoIds.contains(photo.id)) {
                                                            selectedPhotoIds.add(photo.id)
                                                        }
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showOptionsSheet) {
        GalleryOptionsSheet(
            displayMode = displayMode,
            groupMode = groupMode,
            sortOption = gallerySortOption,
            dateFilter = dateFilter,
            isSelectionMode = isSelectionMode,
            onSelectDisplayMode = { mode ->
                viewModel.updateGalleryPrefs(viewMode = mode.prefValue)
            },
            onSelectGroupMode = { mode ->
                viewModel.updateGalleryPrefs(groupOption = mode.prefValue)
            },
            onSelectSortOption = { code ->
                viewModel.updateGalleryPrefs(sortOption = code)
            },
            onOpenDateFilter = {
                showDateFilterSheet = true
            },
            onResetDateFilter = {
                viewModel.updateGalleryPrefs(dateFilter = GalleryDateFilter.ALL_TIME.toStorageJson())
            },
            onEnterSelectionMode = {
                isSelectionMode = true
            },
            onSelectAllVisible = {
                val existing = selectedPhotoIds.toHashSet()
                filteredSortedPhotos.forEach { if (existing.add(it.id)) selectedPhotoIds.add(it.id) }
            },
            onDismiss = { showOptionsSheet = false }
        )
    }

    if (showDateFilterSheet) {
        GalleryDateFilterSheet(
            currentFilter = dateFilter,
            matchingCountProvider = { draft ->
                filterGalleryMediaByDate(tabAndSearchFiltered, draft).size
            },
            onApply = { selected ->
                viewModel.updateGalleryPrefs(dateFilter = selected.toStorageJson())
            },
            onReset = {
                viewModel.updateGalleryPrefs(dateFilter = GalleryDateFilter.ALL_TIME.toStorageJson())
            },
            onDismiss = { showDateFilterSheet = false }
        )
    }

    viewingPhoto?.let { photo ->
        FullScreenPhotoViewer(
            photo = photo,
            photosList = filteredSortedPhotos,
            onPhotoSelect = { viewingPhoto = it },
            onDismiss = { viewingPhoto = null },
            onShare = { shareGalleryMedia(context, listOf(photo)) },
            onDelete = {
                viewingPhoto = null
                photoToDelete = photo
            }
        )
    }

    viewingVideo?.let { video ->
        FullScreenVideoPlayer(
            video = video,
            onDismiss = { viewingVideo = null },
            onExport = { viewModel.exportGalleryVideo(context, video) },
            onShare = { shareGalleryMedia(context, listOf(video)) },
            onDelete = {
                viewingVideo = null
                photoToDelete = video
            }
        )
    }

    photoForDetails?.let { photo ->
        PhotoDetailsDialog(
            photo = photo,
            miniMapViewDistance = miniMapViewDistance,
            onDismiss = { photoForDetails = null }
        )
    }

    photoToDelete?.let { photo ->
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { photoToDelete = null },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            tonalElevation = 0.dp,
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = c.error) },
            title = { Text("Delete Media", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = dialogColors.titleColor) },
            text = {
                Text(
                    text = "Permanently delete '${photo.fileName}' from gallery and device storage?",
                    fontSize = 13.sp,
                    color = dialogColors.textSecondaryColor
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deletePhoto(photo)
                        photoToDelete = null
                    },
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Delete", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { photoToDelete = null }) {
                    Text("Cancel", fontSize = 12.sp, color = dialogColors.textSecondaryColor)
                }
            }
        )
    }

    if (showBulkDeleteDialog) {
        val dialogColors = rememberDialogColors()
        AlertDialog(
            onDismissRequest = { showBulkDeleteDialog = false },
            shape = dialogColors.shape,
            containerColor = dialogColors.containerColor,
            tonalElevation = 0.dp,
            icon = { Icon(Icons.Default.Delete, contentDescription = null, tint = c.error) },
            title = { Text("Delete ${selectedPhotoIds.size} Selected", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = dialogColors.titleColor) },
            text = {
                Text(
                    text = "Permanently remove ${selectedPhotoIds.size} media files from device storage?",
                    fontSize = 13.sp,
                    color = dialogColors.textSecondaryColor
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val selectedList = photos.filter { it.id in selectedPhotoIds }
                        viewModel.deletePhotos(selectedList)
                        selectedPhotoIds.clear()
                        isSelectionMode = false
                        showBulkDeleteDialog = false
                    },
                    elevation = ButtonDefaults.buttonElevation(0.dp, 0.dp, 0.dp, 0.dp, 0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.error, contentColor = Color.White),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("Delete All (${selectedPhotoIds.size})", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showBulkDeleteDialog = false }) {
                    Text("Cancel", fontSize = 12.sp, color = dialogColors.textSecondaryColor)
                }
            }
        )
    }

    photoForOptions?.let { photo ->
        PhotoLongPressOptionsDialog(
            photo = photo,
            isSelected = selectedPhotoIds.contains(photo.id),
            selectedCount = selectedPhotoIds.size,
            onDismiss = { photoForOptions = null },
            onShare = {
                photoForOptions = null
                shareGalleryMedia(context, listOf(photo))
            },
            onDelete = {
                photoForOptions = null
                photoToDelete = photo
            },
            onSelect = {
                photoForOptions = null
                isSelectionMode = true
                if (!selectedPhotoIds.contains(photo.id)) selectedPhotoIds.add(photo.id)
            },
            onShareSelected = {
                val selectedList = photos.filter { it.id in selectedPhotoIds }
                photoForOptions = null
                shareGalleryMedia(context, selectedList)
            },
            onDeleteSelected = {
                photoForOptions = null
                showBulkDeleteDialog = true
            },
            onViewFullscreen = {
                photoForOptions = null
                if (isVideoRecord(photo)) viewingVideo = photo else viewingPhoto = photo
            },
            onShowDetails = {
                photoForOptions = null
                photoForDetails = photo
            },
            onCopyText = { text ->
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Survey Details", text))
                Toast.makeText(context, "Copied survey details", Toast.LENGTH_SHORT).show()
                photoForOptions = null
            }
        )
    }
}

@Composable
private fun CompactMediaTabChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(30.dp)
            .clip(RoundedCornerShape(15.dp))
            .background(if (selected) accent.copy(alpha = 0.22f) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color(0xFF94A3B8),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
        )
    }
}

@Composable
private fun GalleryGroupHeader(
    group: GalleryMediaGroup,
    isCollapsed: Boolean,
    showCheckbox: Boolean,
    isChecked: Boolean,
    accent: Color,
    onToggleCollapse: () -> Unit,
    onToggleSelectGroup: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleCollapse)
            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp)
            .testTag("group_header_${group.key}")
    ) {
        Icon(
            imageVector = if (isCollapsed) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
            contentDescription = if (isCollapsed) "Expand" else "Collapse",
            tint = Color(0xFF94A3B8),
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = group.title,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = "${group.items.size}",
            color = Color(0xFF64748B),
            fontSize = 11.5.sp,
            modifier = Modifier.padding(end = if (showCheckbox) 4.dp else 8.dp)
        )
        if (showCheckbox) {
            Checkbox(
                checked = isChecked,
                onCheckedChange = { onToggleSelectGroup() },
                colors = CheckboxDefaults.colors(
                    checkedColor = accent,
                    uncheckedColor = Color(0xFF64748B),
                    checkmarkColor = Color.White
                ),
                modifier = Modifier.testTag("group_checkbox_${group.key}")
            )
        }
    }
}

/**
 * Pure minimalist Google Photos-inspired thumbnail tile:
 * - No titles, filenames, descriptions, or metadata text
 * - Subtle play icon on video thumbnails
 * - Selection highlight + checkmark overlay in selection mode
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MinimalThumbnailTile(
    photo: PhotoRecordEntity,
    isSelectionMode: Boolean,
    isSelected: Boolean,
    isMediumDensity: Boolean,
    aspectRatio: Float,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val c = CtecsTheme.colors
    val isVideo = remember(photo.fileName, photo.filePath) { isVideoRecord(photo) }
    val modelSource = remember(photo.filePath) {
        resolveExistingMediaFile(context, photo) ?: if (photo.filePath.startsWith("content://")) {
            Uri.parse(photo.filePath)
        } else {
            File(photo.filePath)
        }
    }
    val videoThumbnail = rememberAsyncVideoThumbnail(photo.filePath, isVideo)

    Box(
        modifier = modifier
            .aspectRatio(aspectRatio)
            .clip(RoundedCornerShape(if (isMediumDensity) 2.dp else 4.dp))
            .background(Color(0xFF141821))
            .then(
                if (isSelected) {
                    Modifier.border(2.dp, c.accent, RoundedCornerShape(if (isMediumDensity) 2.dp else 4.dp))
                } else {
                    Modifier
                }
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
            .testTag("photo_card_${photo.id}"),
        contentAlignment = Alignment.Center
    ) {
        val innerPadding = if (isSelected) 4.dp else 0.dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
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
        }

        // Subtle play badge on video thumbnails only
        if (isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(if (isMediumDensity) 4.dp else 6.dp)
                    .size(if (isMediumDensity) 20.dp else 26.dp)
                    .background(Color(0x88000000), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = "Video",
                    tint = Color.White,
                    modifier = Modifier.size(if (isMediumDensity) 13.dp else 17.dp)
                )
            }
        }

        if (isSelectionMode || isSelected) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(if (isMediumDensity) 4.dp else 6.dp)
                    .size(if (isMediumDensity) 20.dp else 24.dp)
                    .background(
                        if (isSelected) c.accent else Color(0x80000000),
                        CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isSelected) Icons.Default.Check else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isSelected) "Selected" else "Not selected",
                    tint = Color.White,
                    modifier = Modifier.size(if (isMediumDensity) 13.dp else 15.dp)
                )
            }
        }
    }
}

@Composable
private fun GalleryThumbnailEntranceBox(
    photoId: Long,
    animateEntrance: Boolean,
    animationStyle: CaptureAnimationStyle,
    highlightAccent: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val progress = remember(photoId, animateEntrance) {
        Animatable(if (animateEntrance) 0f else 1f)
    }
    val glowAlpha = remember(photoId, animateEntrance) {
        Animatable(if (animateEntrance) 0.85f else 0f)
    }

    LaunchedEffect(photoId, animateEntrance, animationStyle) {
        if (animateEntrance) {
            val isSmooth = animationStyle == CaptureAnimationStyle.SMOOTH
            progress.animateTo(
                targetValue = 1f,
                animationSpec = if (isSmooth) {
                    spring(
                        dampingRatio = Spring.DampingRatioLowBouncy,
                        stiffness = Spring.StiffnessMedium
                    )
                } else {
                    tween(durationMillis = 150, easing = FastOutSlowInEasing)
                }
            )
            glowAlpha.animateTo(
                targetValue = 0f,
                animationSpec = tween(durationMillis = if (isSmooth) 420 else 200)
            )
        } else {
            progress.snapTo(1f)
            glowAlpha.snapTo(0f)
        }
    }

    val p = progress.value.coerceIn(0f, 1.04f)
    Box(
        modifier = modifier
            .graphicsLayer {
                scaleX = 0.88f + (0.12f * p)
                scaleY = 0.88f + (0.12f * p)
                alpha = p.coerceIn(0f, 1f)
            }
            .then(
                if (glowAlpha.value > 0.02f) {
                    Modifier.border(
                        width = 1.5.dp,
                        color = highlightAccent.copy(alpha = glowAlpha.value),
                        shape = RoundedCornerShape(4.dp)
                    )
                } else {
                    Modifier
                }
            )
    ) {
        content()
    }
}
