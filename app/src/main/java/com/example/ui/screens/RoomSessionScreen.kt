package com.example.ui.screens

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.RoomMember
import com.example.data.model.UiState
import com.example.data.presence.PresenceEvaluator
import com.example.ui.components.GisMapView
import com.example.ui.components.MapLayersBottomSheet
import com.example.ui.components.MapSearchAndCategoryOverlay
import com.example.ui.components.MemberAvatar
import com.example.ui.components.MembersBottomSheet
import com.example.ui.components.MembersPanelContent
import com.example.ui.components.PlaceDetailsBottomSheet
import com.example.ui.components.RoomChatDock
import com.example.ui.components.RoomChatPanelContent
import com.example.ui.components.formatCoordinatePair
import com.example.ui.viewmodel.RoomSessionViewModel

@Composable
fun RoomSessionScreen(
    viewModel: RoomSessionViewModel,
    onExitRoom: () -> Unit
) {
    val context = LocalContext.current

    val roomState by viewModel.roomState.collectAsStateWithLifecycle()
    val membersState by viewModel.membersState.collectAsStateWithLifecycle()
    val messagesState by viewModel.messagesState.collectAsStateWithLifecycle()
    val selectedMapStyle by viewModel.selectedMapStyle.collectAsStateWithLifecycle()
    val showCoordinateGrid by viewModel.showCoordinateGrid.collectAsStateWithLifecycle()
    val showEstablishments by viewModel.showEstablishments.collectAsStateWithLifecycle()
    val selectedPlaceCategory by viewModel.selectedPlaceCategory.collectAsStateWithLifecycle()
    val nearbyPlaces by viewModel.nearbyPlaces.collectAsStateWithLifecycle()
    val isLoadingPlaces by viewModel.isLoadingPlaces.collectAsStateWithLifecycle()
    val placesZoomTooLow by viewModel.placesZoomTooLow.collectAsStateWithLifecycle()
    val selectedPlace by viewModel.selectedPlace.collectAsStateWithLifecycle()
    val focusPlace by viewModel.focusPlace.collectAsStateWithLifecycle()
    val focusPlaceTrigger by viewModel.focusPlaceTrigger.collectAsStateWithLifecycle()
    val placeSearchQuery by viewModel.placeSearchQuery.collectAsStateWithLifecycle()
    val placeSearchResults by viewModel.placeSearchResults.collectAsStateWithLifecycle()
    val isSearchingPlaces by viewModel.isSearchingPlaces.collectAsStateWithLifecycle()
    val placeSearchError by viewModel.placeSearchError.collectAsStateWithLifecycle()
    val locationPermissionGranted by viewModel.locationPermissionGranted.collectAsStateWithLifecycle()
    val isSharingLocation by viewModel.isSharingLocation.collectAsStateWithLifecycle()
    val myLocation by viewModel.myLocation.collectAsStateWithLifecycle()
    val isSendingMessage by viewModel.isSendingMessage.collectAsStateWithLifecycle()
    val statusNotice by viewModel.statusNotice.collectAsStateWithLifecycle()
    val roomClosed by viewModel.roomClosed.collectAsStateWithLifecycle()
    val nowEpochMs by viewModel.nowEpochMs.collectAsStateWithLifecycle()
    val networkConnected by viewModel.networkConnected.collectAsStateWithLifecycle()
    val onlineInRoomCount by viewModel.onlineInRoomCount.collectAsStateWithLifecycle()
    val gpsSharingCount by viewModel.gpsSharingCount.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.setForegroundPresence(true)
                Lifecycle.Event.ON_STOP -> viewModel.setForegroundPresence(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var showLayersSheet by remember { mutableStateOf(false) }
    var showMembersSheet by remember { mutableStateOf(false) }
    var showCloseConfirm by remember { mutableStateOf(false) }
    var showSearchBar by remember { mutableStateOf(false) }
    var selectedMember by remember { mutableStateOf<RoomMember?>(null) }
    var recenterTrigger by remember { mutableIntStateOf(0) }
    var expandedPaneTab by remember { mutableIntStateOf(0) }

    val locationPermissions = remember {
        arrayOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
    }

    val locationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = (results[Manifest.permission.ACCESS_FINE_LOCATION] == true) ||
            (results[Manifest.permission.ACCESS_COARSE_LOCATION] == true) ||
            (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) ||
            (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
        viewModel.onLocationPermissionResult(granted = granted, startSharingIfGranted = true)
    }

    LaunchedEffect(Unit) {
        val loc = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        viewModel.initializeLocationPermission(locationGranted = loc)
    }

    BackHandler {
        viewModel.leaveRoom(onExitRoom)
    }

    val room = (roomState as? UiState.Success)?.data
    val members = (membersState as? UiState.Success)?.data.orEmpty()
    val isOwner = room?.ownerId == viewModel.currentUserId
    val coordinatesLabel = myLocation?.let { formatCoordinatePair(it.latitude, it.longitude) }
        ?: if (isSharingLocation) "Acquiring GPS fix…" else "GPS sharing off"

    if (roomClosed) {
        AlertDialog(
            onDismissRequest = onExitRoom,
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Room Closed") },
            text = { Text("This room session has ended and chat is now closed.") },
            confirmButton = {
                Button(onClick = onExitRoom) { Text("Back to Rooms") }
            }
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        val isExpanded = maxWidth >= 840.dp

        Row(modifier = Modifier.fillMaxSize()) {
            // PRIMARY MAP & OVERLAY AREA
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                GisMapView(
                    selectedStyle = selectedMapStyle,
                    showCoordinateGrid = showCoordinateGrid,
                    members = members,
                    activeSpeakerUid = "",
                    myUid = viewModel.currentUserId,
                    nowEpochMs = nowEpochMs,
                    focusLocation = myLocation,
                    recenterTrigger = recenterTrigger,
                    onMemberClick = { member -> selectedMember = member },
                    places = nearbyPlaces,
                    selectedPlace = selectedPlace,
                    showEstablishments = showEstablishments,
                    focusPlace = focusPlace,
                    focusPlaceTrigger = focusPlaceTrigger,
                    onPlaceClick = { place -> viewModel.selectPlace(place) },
                    onCameraViewportChanged = { bounds, lat, lon, zoom ->
                        viewModel.onCameraViewportChanged(bounds, lat, lon, zoom)
                    },
                    modifier = Modifier.fillMaxSize()
                )

                // Top Command Header + Free OSM Search & Establishment Category Filters
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                        shape = RoundedCornerShape(16.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 6.dp, vertical = 4.dp)
                        ) {
                            IconButton(
                                onClick = { viewModel.leaveRoom(onExitRoom) },
                                modifier = Modifier.testTag("back_to_rooms_button")
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "Leave room"
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = room?.name ?: "Connecting…",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (!networkConnected) MaterialTheme.colorScheme.error
                                                else MaterialTheme.colorScheme.primary
                                            )
                                    )
                                    Text(
                                        text = if (!networkConnected) {
                                            "Offline • reconnecting…"
                                        } else {
                                            "$onlineInRoomCount online • $gpsSharingCount GPS"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (!networkConnected) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (room != null) {
                                        Text(
                                            text = "• ${room.joinCode}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.clickable {
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                cm.setPrimaryClip(ClipData.newPlainText("Room Code", room.joinCode))
                                                Toast.makeText(context, "Copied code ${room.joinCode}", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = {
                                    showSearchBar = !showSearchBar
                                    if (!showSearchBar) viewModel.clearPlaceSearch()
                                },
                                modifier = Modifier.testTag("toggle_place_search_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = if (showSearchBar) "Close place search" else "Search establishments",
                                    tint = if (showSearchBar) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(
                                onClick = { showMembersSheet = true },
                                modifier = Modifier.testTag("open_members_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Group,
                                    contentDescription = "Connected members",
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    MapSearchAndCategoryOverlay(
                        searchVisible = showSearchBar,
                        searchQuery = placeSearchQuery,
                        searchResults = placeSearchResults,
                        isSearching = isSearchingPlaces,
                        searchError = placeSearchError,
                        showEstablishments = showEstablishments,
                        selectedCategory = selectedPlaceCategory,
                        isLoadingPlaces = isLoadingPlaces,
                        placesZoomTooLow = placesZoomTooLow,
                        onQueryChange = { viewModel.updatePlaceSearchQuery(it) },
                        onClearSearch = {
                            if (placeSearchQuery.isBlank()) showSearchBar = false
                            viewModel.clearPlaceSearch()
                        },
                        onSelectSearchResult = { place ->
                            showSearchBar = false
                            viewModel.selectPlaceFromSearch(place)
                        },
                        onSelectCategory = { cat -> viewModel.selectPlaceCategory(cat) }
                    )
                }

                // Right-Side Floating GIS Map Controls (MAP LAYERS, Share Location, Recenter)
                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(top = 148.dp, end = 12.dp)
                ) {
                    Surface(
                        onClick = { showLayersSheet = true },
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shape = RoundedCornerShape(14.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                            .testTag("map_layers_button")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Layers,
                                contentDescription = "Map layers",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "MAP LAYERS",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            if (!locationPermissionGranted) {
                                locationPermissionLauncher.launch(locationPermissions)
                            } else {
                                viewModel.toggleLocationSharing()
                            }
                        },
                        color = if (isSharingLocation) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shape = CircleShape,
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .border(
                                1.dp,
                                if (isSharingLocation) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                                CircleShape
                            )
                            .testTag("toggle_location_sharing_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = if (isSharingLocation) Icons.Outlined.LocationOn else Icons.Outlined.LocationOff,
                                contentDescription = if (isSharingLocation) "Stop sharing location" else "Share GPS location",
                                tint = if (isSharingLocation) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }

                    Surface(
                        onClick = { recenterTrigger++ },
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                        shape = CircleShape,
                        shadowElevation = 6.dp,
                        modifier = Modifier
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
                            .testTag("recenter_map_button")
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.MyLocation,
                                contentDescription = "Center map on active member",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                // Bottom Chat Dock (Compact Phones & Medium Screens) or Reactions Strip (Expanded Tablets)
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Transparent,
                                0.35f to MaterialTheme.colorScheme.background.copy(alpha = 0.80f),
                                1f to MaterialTheme.colorScheme.background.copy(alpha = 0.96f)
                            )
                        )
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .imePadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (statusNotice != null) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewModel.clearNotice() }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.WarningAmber,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = statusNotice.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    if (isExpanded) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 4.dp)
                        ) {
                            Text(
                                text = coordinatesLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                listOf("👍", "📍", "⚠️", "🫡").forEach { emoji ->
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(CircleShape)
                                            .clickable { viewModel.sendReaction(emoji) }
                                            .testTag("reaction_${emoji.hashCode()}")
                                    ) {
                                        Text(text = emoji, fontSize = 18.sp)
                                    }
                                }
                            }
                        }
                    } else {
                        RoomChatDock(
                            messagesState = messagesState,
                            myUid = viewModel.currentUserId,
                            isOwner = isOwner,
                            isSending = isSendingMessage,
                            networkConnected = networkConnected,
                            nowEpochMs = nowEpochMs,
                            coordinatesLabel = coordinatesLabel,
                            onSendMessage = { text, onSent -> viewModel.sendChatMessage(text, onSent) },
                            onDeleteMessage = { messageId -> viewModel.deleteChatMessage(messageId) },
                            onSendReaction = { emoji -> viewModel.sendReaction(emoji) }
                        )
                    }
                }
            }

            // EXPANDED TABLET SUPPORTING PANE (CHAT | MEMBERS tabs)
            if (isExpanded) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .width(360.dp)
                        .fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .imePadding()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        val msgCount = (messagesState as? UiState.Success)?.data?.size ?: 0
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PaneTabButton(
                                label = "CHAT ($msgCount)",
                                selected = expandedPaneTab == 0,
                                onClick = { expandedPaneTab = 0 },
                                testTag = "pane_tab_chat",
                                modifier = Modifier.weight(1f)
                            )
                            PaneTabButton(
                                label = "MEMBERS (${members.size})",
                                selected = expandedPaneTab == 1,
                                onClick = { expandedPaneTab = 1 },
                                testTag = "pane_tab_members",
                                modifier = Modifier.weight(1f)
                            )
                        }

                        if (expandedPaneTab == 0) {
                            RoomChatPanelContent(
                                messagesState = messagesState,
                                myUid = viewModel.currentUserId,
                                isOwner = isOwner,
                                isSending = isSendingMessage,
                                networkConnected = networkConnected,
                                nowEpochMs = nowEpochMs,
                                onSendMessage = { text, onSent -> viewModel.sendChatMessage(text, onSent) },
                                onDeleteMessage = { messageId -> viewModel.deleteChatMessage(messageId) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                        } else {
                            MembersPanelContent(
                                roomName = room?.name ?: "Room",
                                joinCode = room?.joinCode.orEmpty(),
                                members = members,
                                myUid = viewModel.currentUserId,
                                nowEpochMs = nowEpochMs,
                                onlineCount = onlineInRoomCount,
                                gpsSharingCount = gpsSharingCount,
                                isOwner = isOwner,
                                onLeaveRoom = { viewModel.leaveRoom(onExitRoom) },
                                onCloseRoom = { showCloseConfirm = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showLayersSheet) {
        MapLayersBottomSheet(
            selectedStyle = selectedMapStyle,
            showCoordinateGrid = showCoordinateGrid,
            showEstablishments = showEstablishments,
            onSelectStyle = { style -> viewModel.selectMapStyle(style) },
            onToggleCoordinateGrid = { viewModel.toggleCoordinateGrid() },
            onToggleEstablishments = { viewModel.toggleEstablishments() },
            onDismiss = { showLayersSheet = false }
        )
    }

    selectedPlace?.let { place ->
        PlaceDetailsBottomSheet(
            place = place,
            myLocation = myLocation,
            onShareToChat = { p -> viewModel.sharePlaceToChat(p) },
            onDismiss = { viewModel.dismissSelectedPlace() }
        )
    }

    if (showMembersSheet) {
        MembersBottomSheet(
            roomName = room?.name ?: "Room",
            joinCode = room?.joinCode.orEmpty(),
            members = members,
            myUid = viewModel.currentUserId,
            nowEpochMs = nowEpochMs,
            onlineCount = onlineInRoomCount,
            gpsSharingCount = gpsSharingCount,
            isOwner = isOwner,
            onLeaveRoom = {
                showMembersSheet = false
                viewModel.leaveRoom(onExitRoom)
            },
            onCloseRoom = {
                showMembersSheet = false
                showCloseConfirm = true
            },
            onDismiss = { showMembersSheet = false }
        )
    }

    if (selectedMember != null) {
        val m = members.firstOrNull { it.userId == selectedMember!!.userId } ?: selectedMember!!
        val isOnline = m.currentlyOnlineInRoom(nowEpochMs)
        val lastLocLabel = PresenceEvaluator.formatRelativeTime(m.lastLocationAt?.toDate()?.time, nowEpochMs)
        val lastHbLabel = PresenceEvaluator.formatRelativeTime(m.lastHeartbeatAt?.toDate()?.time, nowEpochMs)
        AlertDialog(
            onDismissRequest = { selectedMember = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MemberAvatar(
                        displayName = m.displayName,
                        photoUrl = m.photoUrl,
                        size = 46.dp
                    )
                    Column {
                        Text(
                            text = buildString {
                                append(m.displayName)
                                if (m.callsign.isNotBlank()) append(" [${m.callsign}]")
                            },
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = if (isOnline) "Room: Online" else "Offline • Last seen $lastHbLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Coordinates: ${formatCoordinatePair(m.latitude, m.longitude)}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = "GPS Accuracy: ±${m.accuracyMeters.toInt()} m • Elevation: ${m.altitudeMeters.toInt()} m",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Last Location Update: $lastLocLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (m.currentlySharingLocation()) "Live GPS sharing consent active" else "Location sharing paused",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (m.currentlySharingLocation()) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedMember = null }) { Text("Close") }
            }
        )
    }

    if (showCloseConfirm) {
        AlertDialog(
            onDismissRequest = { showCloseConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            title = { Text("Close Room for Everyone?") },
            text = { Text("Closing this room ends the live session and locks chat permanently.") },
            confirmButton = {
                Button(
                    onClick = {
                        showCloseConfirm = false
                        viewModel.closeRoomAsOwner(onExitRoom)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                ) { Text("Close Room") }
            },
            dismissButton = {
                TextButton(onClick = { showCloseConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun PaneTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else Color.Transparent
            )
            .clickable(onClick = onClick)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
