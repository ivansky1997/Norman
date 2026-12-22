package com.example.ui.components

import android.graphics.PointF
import android.os.Bundle
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.LocationOff
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.GpsLocation
import com.example.data.model.MapLayerStyle
import com.example.data.model.MapPlace
import com.example.data.model.PlaceCategory
import com.example.data.model.RoomMember
import com.example.gis.MapLayerProvider
import com.example.gis.OsmPlacesClient
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private data class ProjectedMember(
    val member: RoomMember,
    val screenPoint: PointF
)

private data class ProjectedPlace(
    val place: MapPlace,
    val screenPoint: PointF
)

@Composable
fun GisMapView(
    selectedStyle: MapLayerStyle,
    showCoordinateGrid: Boolean,
    members: List<RoomMember>,
    activeSpeakerUid: String,
    myUid: String,
    nowEpochMs: Long = System.currentTimeMillis(),
    focusLocation: GpsLocation?,
    recenterTrigger: Int,
    onMemberClick: (RoomMember) -> Unit,
    places: List<MapPlace> = emptyList(),
    selectedPlace: MapPlace? = null,
    showEstablishments: Boolean = true,
    focusPlace: MapPlace? = null,
    focusPlaceTrigger: Int = 0,
    onPlaceClick: (MapPlace) -> Unit = {},
    onCameraViewportChanged: (LatLngBounds, Double, Double, Double) -> Unit = { _, _, _, _ -> },
    onMapErrorChanged: (String?) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val latestOnPlaceClick by rememberUpdatedState(onPlaceClick)
    val latestOnViewportChanged by rememberUpdatedState(onCameraViewportChanged)
    val latestShowGrid by rememberUpdatedState(showCoordinateGrid)
    val latestSelectedStyle by rememberUpdatedState(selectedStyle)

    var mapLibreMap by remember { mutableStateOf<MapLibreMap?>(null) }
    var currentLoadedStyle by remember { mutableStateOf<Style?>(null) }
    var isStyleLoading by remember { mutableStateOf(true) }
    var mapError by remember { mutableStateOf<String?>(null) }
    var retryNonce by remember { mutableIntStateOf(0) }
    var cameraRevision by remember { mutableIntStateOf(0) }
    var currentZoom by remember { mutableDoubleStateOf(11.5) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var hasAutoCentered by remember { mutableStateOf(false) }

    val mapView = remember {
        MapLibre.getInstance(context.applicationContext)
        MapView(context).apply {
            onCreate(Bundle())
        }
    }

    // Properly wire MapView lifecycle
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                Lifecycle.Event.ON_DESTROY -> mapView.onDestroy()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            try {
                mapView.onPause()
                mapView.onStop()
                mapView.onDestroy()
            } catch (_: Exception) {
            }
        }
    }

    // Load or switch MapLibre style whenever selectedStyle or retryNonce changes
    LaunchedEffect(mapLibreMap, selectedStyle, retryNonce) {
        val map = mapLibreMap ?: return@LaunchedEffect
        isStyleLoading = true
        mapError = null
        onMapErrorChanged(null)

        try {
            map.setStyle(MapLayerProvider.applyStyle(selectedStyle)) { style ->
                currentLoadedStyle = style
                isStyleLoading = false
                mapError = null
                onMapErrorChanged(null)
                val visibleBounds = try {
                    map.projection.visibleRegion.latLngBounds
                } catch (_: Exception) {
                    null
                }
                MapLayerProvider.applyPostLoadEnhancements(
                    style = style,
                    layer = selectedStyle,
                    showGrid = showCoordinateGrid,
                    visibleBounds = visibleBounds
                )
                cameraRevision++
                if (visibleBounds != null) {
                    val cam = map.cameraPosition
                    val target = cam.target
                    if (target != null) {
                        currentZoom = cam.zoom
                        onCameraViewportChanged(visibleBounds, target.latitude, target.longitude, cam.zoom)
                    }
                }
            }
        } catch (_: Exception) {
            val msg = "Map layer \"${selectedStyle.title}\" could not load. Check network connection."
            isStyleLoading = false
            mapError = msg
            onMapErrorChanged(msg)
        }
    }

    // Update coordinate grid toggle without reloading entire basemap
    LaunchedEffect(currentLoadedStyle, showCoordinateGrid, selectedStyle) {
        val style = currentLoadedStyle ?: return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val bounds = try {
            map.projection.visibleRegion.latLngBounds
        } catch (_: Exception) {
            null
        }
        MapLayerProvider.applyPostLoadEnhancements(
            style = style,
            layer = selectedStyle,
            showGrid = showCoordinateGrid,
            visibleBounds = bounds
        )
    }

    // Auto-center once on first valid GPS location at street/establishment zoom
    LaunchedEffect(mapLibreMap, focusLocation, members) {
        val map = mapLibreMap ?: return@LaunchedEffect
        if (hasAutoCentered) return@LaunchedEffect
        val target = focusLocation?.let { LatLng(it.latitude, it.longitude) }
            ?: members.firstOrNull { it.hasLocation }?.let { LatLng(it.latitude, it.longitude) }
        if (target != null) {
            hasAutoCentered = true
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 15.5), 900)
        }
    }

    // Explicit recenter button trigger
    LaunchedEffect(recenterTrigger) {
        if (recenterTrigger == 0) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        val target = focusLocation?.let { LatLng(it.latitude, it.longitude) }
            ?: members.firstOrNull { it.userId == myUid && it.hasLocation }?.let { LatLng(it.latitude, it.longitude) }
            ?: members.firstOrNull { it.hasLocation }?.let { LatLng(it.latitude, it.longitude) }
        if (target != null) {
            map.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 15.8), 650)
        }
    }

    // Animate camera to a searched or selected establishment
    LaunchedEffect(focusPlaceTrigger, focusPlace?.id) {
        if (focusPlaceTrigger == 0 || focusPlace == null) return@LaunchedEffect
        val map = mapLibreMap ?: return@LaunchedEffect
        map.animateCamera(
            CameraUpdateFactory.newLatLngZoom(
                LatLng(focusPlace.latitude, focusPlace.longitude),
                16.6
            ),
            700
        )
    }

    // Project visible establishments with light decluttering so pins stay readable
    val projectedPlaces = remember(places, selectedPlace, showEstablishments, mapLibreMap, cameraRevision, containerSize) {
        val map = mapLibreMap ?: return@remember emptyList()
        if (containerSize == IntSize.Zero) return@remember emptyList()
        val combined = buildList {
            if (selectedPlace != null) add(selectedPlace)
            if (showEstablishments) {
                places.forEach { p ->
                    if (selectedPlace == null || p.id != selectedPlace.id) add(p)
                }
            }
        }
        val placedPoints = mutableListOf<PointF>()
        val minSpacingPx = with(density) { 42.dp.toPx() }
        combined.mapNotNull { place ->
            val isSelected = selectedPlace?.id == place.id
            try {
                val pt = map.projection.toScreenLocation(LatLng(place.latitude, place.longitude))
                if (pt.x < -60f || pt.x > containerSize.width + 60f ||
                    pt.y < -60f || pt.y > containerSize.height + 60f
                ) {
                    return@mapNotNull null
                }
                // Always show selected pin; lightly declutter overlapping neighbors
                if (!isSelected && placedPoints.any {
                        abs(it.x - pt.x) < minSpacingPx && abs(it.y - pt.y) < minSpacingPx
                    }
                ) {
                    return@mapNotNull null
                }
                placedPoints.add(pt)
                ProjectedPlace(place, pt)
            } catch (_: Exception) {
                null
            }
        }
    }

    // Compute live projected pixel positions for authorized members with locations
    val projectedMembers = remember(members, mapLibreMap, cameraRevision, containerSize) {
        val map = mapLibreMap ?: return@remember emptyList()
        if (containerSize == IntSize.Zero) return@remember emptyList()
        members.filter { it.hasLocation }.mapNotNull { member ->
            try {
                val pt = map.projection.toScreenLocation(LatLng(member.latitude, member.longitude))
                if (pt.x >= -120f && pt.x <= containerSize.width + 120f &&
                    pt.y >= -120f && pt.y <= containerSize.height + 120f
                ) {
                    ProjectedMember(member, pt)
                } else null
            } catch (_: Exception) {
                null
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
    ) {
        AndroidView(
            factory = {
                mapView.apply {
                    addOnDidFailLoadingMapListener { errorMsg ->
                        if (errorMsg.isNotBlank()) {
                            isStyleLoading = false
                            val readable = "Tile provider unavailable: ${selectedStyle.title}. Tap Retry."
                            mapError = readable
                            onMapErrorChanged(readable)
                        }
                    }
                    addOnDidFinishLoadingMapListener {
                        isStyleLoading = false
                        mapError = null
                        onMapErrorChanged(null)
                    }
                    getMapAsync { map ->
                        mapLibreMap = map
                        map.uiSettings.apply {
                            isCompassEnabled = false
                            isLogoEnabled = true
                            isAttributionEnabled = false
                            isTiltGesturesEnabled = true
                            isRotateGesturesEnabled = true
                            isZoomGesturesEnabled = true
                        }
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(37.7749, -122.4194))
                            .zoom(12.0)
                            .build()
                        map.addOnCameraMoveListener {
                            cameraRevision++
                            currentZoom = map.cameraPosition.zoom
                        }
                        map.addOnCameraIdleListener {
                            cameraRevision++
                            val cam = map.cameraPosition
                            currentZoom = cam.zoom
                            val bounds = try {
                                map.projection.visibleRegion.latLngBounds
                            } catch (_: Exception) {
                                null
                            }
                            val style = currentLoadedStyle
                            val activeStyle = latestSelectedStyle
                            if (style != null) {
                                MapLayerProvider.updateCoordinateGrid(
                                    style = style,
                                    visible = latestShowGrid && (activeStyle == MapLayerStyle.DARK_TACTICAL || activeStyle == MapLayerStyle.TOPOGRAPHIC),
                                    bounds = bounds,
                                    lineColor = if (activeStyle == MapLayerStyle.DARK_TACTICAL) "#38D39F" else "#1E293B",
                                    opacity = if (activeStyle == MapLayerStyle.DARK_TACTICAL) 0.16f else 0.18f
                                )
                            }
                            val target = cam.target
                            if (bounds != null && target != null) {
                                latestOnViewportChanged(bounds, target.latitude, target.longitude, cam.zoom)
                            }
                        }
                        // Allow tapping native OpenFreeMap vector POI/establishment labels directly!
                        map.addOnMapClickListener { latLng ->
                            val tappedPoint = map.projection.toScreenLocation(latLng)
                            val poiPlace = queryNativePoiAtPoint(map, tappedPoint, latLng)
                            if (poiPlace != null) {
                                latestOnPlaceClick(poiPlace)
                                true
                            } else {
                                false
                            }
                        }
                    }
                }
            },
            update = { _ -> },
            modifier = Modifier
                .fillMaxSize()
                .testTag("maplibre_gis_view")
        )

        // Interactive establishment pins (drawn beneath teammate avatars)
        val showPlaceLabels = currentZoom >= 15.0
        val placeHalfWidthPx = with(density) { 44.dp.toPx() }
        val placePinHalfPx = with(density) { 15.dp.toPx() }
        projectedPlaces.forEach { projected ->
            val place = projected.place
            val isSelected = selectedPlace?.id == place.id
            MapPlacePinMarker(
                place = place,
                showLabel = showPlaceLabels,
                isSelected = isSelected,
                onClick = { onPlaceClick(place) },
                modifier = Modifier.offset {
                    IntOffset(
                        x = (projected.screenPoint.x - placeHalfWidthPx).roundToInt(),
                        y = (projected.screenPoint.y - placePinHalfPx).roundToInt()
                    )
                }
            )
        }

        // Projected interactive member markers visible across ALL map styles
        val markerHalfWidthPx = with(density) { 58.dp.toPx() }
        val markerAnchorYPx = with(density) { 64.dp.toPx() }
        projectedMembers.forEach { projected ->
            val member = projected.member
            val isOnline = member.currentlyOnlineInRoom(nowEpochMs)
            val isSpeaking = isOnline && (member.speaking || (activeSpeakerUid.isNotEmpty() && activeSpeakerUid == member.userId))
            GisMemberMarker(
                member = member,
                isOnline = isOnline,
                isSpeaking = isSpeaking,
                isSelf = member.userId == myUid,
                onClick = { onMemberClick(member) },
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (projected.screenPoint.x - markerHalfWidthPx).roundToInt(),
                            y = (projected.screenPoint.y - markerAnchorYPx).roundToInt()
                        )
                    }
            )
        }

        // Loading indicator overlay during style switch
        AnimatedVisibility(
            visible = isStyleLoading,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(top = 188.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f),
                shape = RoundedCornerShape(999.dp),
                shadowElevation = 6.dp
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Loading ${selectedStyle.title}…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        // Map provider error banner with Retry
        AnimatedVisibility(
            visible = mapError != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 24.dp)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                shape = RoundedCornerShape(16.dp),
                shadowElevation = 10.dp,
                modifier = Modifier.border(
                    1.dp,
                    MaterialTheme.colorScheme.error.copy(alpha = 0.6f),
                    RoundedCornerShape(16.dp)
                )
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = mapError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Button(
                        onClick = { retryNonce++ },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.testTag("retry_map_layer_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry Layer")
                    }
                }
            }
        }

        // Subtle attribution & live style badge
        Text(
            text = "${selectedStyle.title.uppercase()} • ${selectedStyle.attribution}",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
            color = if (selectedStyle.isLightBasemap) Color(0xFF1E293B).copy(alpha = 0.88f)
            else Color.White.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.TopStart)
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(start = 12.dp, top = 154.dp, end = 124.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(
                    if (selectedStyle.isLightBasemap) Color.White.copy(alpha = 0.76f)
                    else Color.Black.copy(alpha = 0.45f)
                )
                .padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun queryNativePoiAtPoint(
    map: MapLibreMap,
    screenPoint: PointF,
    fallbackLatLng: LatLng
): MapPlace? {
    return try {
        val style = map.style ?: return null
        val poiLayerIds = style.layers
            .map { it.id }
            .filter { id ->
                val lower = id.lowercase()
                lower.contains("poi") || lower.contains("airport") || lower.contains("attraction")
            }
            .toTypedArray()
        if (poiLayerIds.isEmpty()) return null

        val features = map.queryRenderedFeatures(screenPoint, *poiLayerIds)
        val feature = features.firstOrNull { f ->
            !f.getStringProperty("name").isNullOrBlank() ||
                !f.getStringProperty("name:en").isNullOrBlank() ||
                !f.getStringProperty("name_en").isNullOrBlank()
        } ?: return null

        val name = feature.getStringProperty("name")
            ?: feature.getStringProperty("name:en")
            ?: feature.getStringProperty("name_en")
            ?: return null
        val osmClass = feature.getStringProperty("class")
        val osmSubclass = feature.getStringProperty("subclass")
        val category = PlaceCategory.fromOsmTags(
            amenity = osmSubclass,
            shop = osmClass,
            tourism = osmSubclass,
            healthcare = null,
            osmClass = osmClass ?: osmSubclass
        )

        MapPlace(
            id = "tile_${name.lowercase().hashCode()}_${(fallbackLatLng.latitude * 1000).roundToInt()}",
            name = name.trim(),
            category = category,
            subType = OsmPlacesClient.formatOsmSubtype(osmSubclass ?: osmClass ?: "Establishment"),
            latitude = fallbackLatLng.latitude,
            longitude = fallbackLatLng.longitude,
            source = "OpenFreeMap / OpenStreetMap"
        )
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun GisMemberMarker(
    member: RoomMember,
    isOnline: Boolean,
    isSpeaking: Boolean,
    isSelf: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activelySharing = member.currentlySharingLocation()
    val accent = when {
        isSpeaking -> MaterialTheme.colorScheme.tertiary
        !isOnline -> MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)
        isSelf -> MaterialTheme.colorScheme.primary
        activelySharing -> Color(0xFF38BDF8)
        else -> MaterialTheme.colorScheme.outline
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .width(116.dp)
            .clickable(onClick = onClick)
            .testTag("gis_marker_${member.userId}")
    ) {
        if (member.reactionEmoji.isNotBlank()) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .shadow(6.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color(0xFF10181A).copy(alpha = 0.94f))
                    .border(1.dp, accent, CircleShape)
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(
                    text = member.reactionEmoji,
                    fontSize = 14.sp
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
        }

        Box(contentAlignment = Alignment.Center) {
            MemberAvatar(
                displayName = member.displayName,
                photoUrl = member.photoUrl,
                size = if (isSpeaking) 46.dp else 40.dp,
                isSpeaking = isSpeaking,
                ringColor = accent
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF0A0F10))
                    .padding(2.dp)
            ) {
                if (activelySharing && isOnline) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                } else if (!isOnline) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(CircleShape)
                            .background(Color(0xFF64748B))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.LocationOff,
                        contentDescription = "Location paused",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
            if (isSpeaking) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(18.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.tertiary)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Mic,
                        contentDescription = "Speaking",
                        tint = Color.Black,
                        modifier = Modifier.size(11.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .shadow(4.dp, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF0B1113).copy(alpha = 0.88f))
                .border(
                    width = 1.dp,
                    color = accent.copy(alpha = if (isSpeaking) 0.95f else 0.55f),
                    shape = RoundedCornerShape(8.dp)
                )
                .padding(horizontal = 6.dp, vertical = 2.dp)
        ) {
            Text(
                text = buildString {
                    append(if (isSelf) "YOU" else member.displayName.substringBefore(" "))
                    if (!isOnline) append(" • OFF")
                },
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 9.5.sp
                ),
                color = when {
                    isSpeaking -> MaterialTheme.colorScheme.tertiary
                    !isOnline -> Color(0xFF94A3B8)
                    else -> Color.White
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = String.format(
                    Locale.US,
                    "%.4f, %.4f",
                    member.latitude,
                    member.longitude
                ),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Color(0xFFB5CBC7),
                maxLines = 1
            )
        }
    }
}
