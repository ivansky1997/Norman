package com.example.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.ChatMessage
import com.example.data.model.GpsLocation
import com.example.data.model.MapLayerStyle
import com.example.data.model.MapPlace
import com.example.data.model.PlaceCategory
import com.example.data.model.Room
import com.example.data.model.RoomMember
import com.example.data.model.RoomStatus
import com.example.data.model.UiState
import com.example.data.preferences.MapPreferencesStore
import com.example.data.presence.NetworkMonitor
import com.example.data.presence.PresenceEvaluator
import com.example.data.repository.RoomlyRepository
import com.example.gis.OsmPlacesClient
import com.example.location.GpsLocationProvider
import com.google.firebase.firestore.FirebaseFirestoreException
import org.maplibre.android.geometry.LatLngBounds
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

class RoomSessionViewModel(
    @Suppress("UNUSED_PARAMETER") appContext: Context,
    private val repository: RoomlyRepository,
    private val preferencesStore: MapPreferencesStore,
    private val locationProvider: GpsLocationProvider,
    private val networkMonitor: NetworkMonitor,
    val roomId: String,
    val currentUserId: String
) : ViewModel() {

    // Flipped to false before leave/close so Firestore listeners detach before memberUids shrinks
    private val sessionActive = MutableStateFlow(true)

    @OptIn(ExperimentalCoroutinesApi::class)
    val roomState: StateFlow<UiState<Room?>> = sessionActive
        .flatMapLatest { active ->
            if (!active) emptyFlow()
            else repository.observeRoom(roomId, currentUserId)
                .map<Room?, UiState<Room?>> { UiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    emit(UiState.Error((firestoreError ?: error).localizedMessage ?: "Failed to sync room."))
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(0L),
            initialValue = UiState.Loading
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val membersState: StateFlow<UiState<List<RoomMember>>> = sessionActive
        .flatMapLatest { active ->
            if (!active) emptyFlow()
            else repository.observeRoomMembers(roomId, currentUserId)
                .map<List<RoomMember>, UiState<List<RoomMember>>> { UiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    emit(UiState.Error((firestoreError ?: error).localizedMessage ?: "Failed to sync members."))
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(0L),
            initialValue = UiState.Loading
        )

    @OptIn(ExperimentalCoroutinesApi::class)
    val messagesState: StateFlow<UiState<List<ChatMessage>>> = sessionActive
        .flatMapLatest { active ->
            if (!active) emptyFlow()
            else repository.observeRoomMessages(roomId, currentUserId)
                .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    emit(UiState.Error((firestoreError ?: error).localizedMessage ?: "Failed to sync messages."))
                }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(0L),
            initialValue = UiState.Loading
        )

    private val _nowEpochMs = MutableStateFlow(System.currentTimeMillis())
    val nowEpochMs: StateFlow<Long> = _nowEpochMs.asStateFlow()

    val networkConnected: StateFlow<Boolean> = networkMonitor.isConnected
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = networkMonitor.isCurrentlyConnected()
        )

    val onlineInRoomCount: StateFlow<Int> = combine(membersState, nowEpochMs) { state, now ->
        val list = (state as? UiState.Success)?.data.orEmpty()
        list.count { it.currentlyOnlineInRoom(now) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    val gpsSharingCount: StateFlow<Int> = membersState
        .map { state ->
            (state as? UiState.Success)?.data.orEmpty().count { it.currentlySharingLocation() }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000L), 0)

    val selectedMapStyle: StateFlow<MapLayerStyle> = preferencesStore.selectedMapStyle
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = MapLayerStyle.DARK_TACTICAL
        )

    val showCoordinateGrid: StateFlow<Boolean> = preferencesStore.showCoordinateGrid
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = true
        )

    val showEstablishments: StateFlow<Boolean> = preferencesStore.showEstablishments
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = true
        )

    private val osmPlacesClient = OsmPlacesClient()

    private val _selectedPlaceCategory = MutableStateFlow(PlaceCategory.ALL)
    val selectedPlaceCategory: StateFlow<PlaceCategory> = _selectedPlaceCategory.asStateFlow()

    private val _nearbyPlaces = MutableStateFlow<List<MapPlace>>(emptyList())
    val nearbyPlaces: StateFlow<List<MapPlace>> = _nearbyPlaces.asStateFlow()

    private val _isLoadingPlaces = MutableStateFlow(false)
    val isLoadingPlaces: StateFlow<Boolean> = _isLoadingPlaces.asStateFlow()

    private val _placesZoomTooLow = MutableStateFlow(false)
    val placesZoomTooLow: StateFlow<Boolean> = _placesZoomTooLow.asStateFlow()

    private val _selectedPlace = MutableStateFlow<MapPlace?>(null)
    val selectedPlace: StateFlow<MapPlace?> = _selectedPlace.asStateFlow()

    private val _focusPlace = MutableStateFlow<MapPlace?>(null)
    val focusPlace: StateFlow<MapPlace?> = _focusPlace.asStateFlow()

    private val _focusPlaceTrigger = MutableStateFlow(0)
    val focusPlaceTrigger: StateFlow<Int> = _focusPlaceTrigger.asStateFlow()

    private val _placeSearchQuery = MutableStateFlow("")
    val placeSearchQuery: StateFlow<String> = _placeSearchQuery.asStateFlow()

    private val _placeSearchResults = MutableStateFlow<List<MapPlace>>(emptyList())
    val placeSearchResults: StateFlow<List<MapPlace>> = _placeSearchResults.asStateFlow()

    private val _isSearchingPlaces = MutableStateFlow(false)
    val isSearchingPlaces: StateFlow<Boolean> = _isSearchingPlaces.asStateFlow()

    private val _placeSearchError = MutableStateFlow<String?>(null)
    val placeSearchError: StateFlow<String?> = _placeSearchError.asStateFlow()

    private var lastViewportBounds: LatLngBounds? = null
    private var lastViewportCenterLat: Double? = null
    private var lastViewportCenterLon: Double? = null
    private var lastViewportZoom: Double = 12.0
    private var placesFetchJob: Job? = null
    private var placeSearchJob: Job? = null

    private val _locationPermissionGranted = MutableStateFlow(false)
    val locationPermissionGranted: StateFlow<Boolean> = _locationPermissionGranted.asStateFlow()

    private val _isSharingLocation = MutableStateFlow(false)
    val isSharingLocation: StateFlow<Boolean> = _isSharingLocation.asStateFlow()

    private val _myLocation = MutableStateFlow<GpsLocation?>(null)
    val myLocation: StateFlow<GpsLocation?> = _myLocation.asStateFlow()

    private val _isSendingMessage = MutableStateFlow(false)
    val isSendingMessage: StateFlow<Boolean> = _isSendingMessage.asStateFlow()

    private val _statusNotice = MutableStateFlow<String?>(null)
    val statusNotice: StateFlow<String?> = _statusNotice.asStateFlow()

    private val _roomClosed = MutableStateFlow(false)
    val roomClosed: StateFlow<Boolean> = _roomClosed.asStateFlow()

    private var locationJob: Job? = null
    private var reactionClearJob: Job? = null
    private var heartbeatJob: Job? = null
    private var clockTickerJob: Job? = null
    private var networkObserverJob: Job? = null
    private var isForeground = true
    private var isExiting = false

    init {
        observeRoomLifecycle()
        startClockTicker()
        observeNetworkTransitions()
        startHeartbeatLoop()
    }

    private fun startClockTicker() {
        clockTickerJob?.cancel()
        clockTickerJob = viewModelScope.launch {
            while (isActive) {
                delay(5_000L)
                _nowEpochMs.value = System.currentTimeMillis()
            }
        }
    }

    private fun observeNetworkTransitions() {
        networkObserverJob?.cancel()
        var previouslyConnected = networkMonitor.isCurrentlyConnected()
        networkObserverJob = viewModelScope.launch {
            networkMonitor.isConnected.collect { connected ->
                if (!previouslyConnected && connected && !_roomClosed.value && !isExiting) {
                    _statusNotice.value = "Connection restored — syncing room chat & presence…"
                    if (isForeground) {
                        repository.updateRoomHeartbeat(roomId, appOnline = true, inRoomOnline = true)
                    }
                } else if (previouslyConnected && !connected && !_roomClosed.value && !isExiting) {
                    _statusNotice.value = "Network lost — messages will send once back online."
                }
                previouslyConnected = connected
            }
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatJob?.cancel()
        heartbeatJob = viewModelScope.launch {
            while (isActive) {
                if (!_roomClosed.value && !isExiting && isForeground && networkConnected.value) {
                    repository.updateRoomHeartbeat(roomId, appOnline = true, inRoomOnline = true)
                }
                delay(PresenceEvaluator.HEARTBEAT_INTERVAL_MS)
            }
        }
    }

    fun setForegroundPresence(inForeground: Boolean) {
        if (isExiting || _roomClosed.value) return
        isForeground = inForeground
        viewModelScope.launch {
            if (inForeground) {
                if (networkConnected.value) {
                    repository.updateRoomHeartbeat(roomId, appOnline = true, inRoomOnline = true)
                    repository.updateAppPresence(true)
                }
            } else {
                repository.updateRoomHeartbeat(roomId, appOnline = false, inRoomOnline = false)
                repository.updateAppPresence(false)
            }
        }
    }

    fun initializeLocationPermission(locationGranted: Boolean) {
        _locationPermissionGranted.value = locationGranted
        if (!locationGranted && _isSharingLocation.value) {
            stopLocationSharing()
        }
    }

    fun onLocationPermissionResult(granted: Boolean, startSharingIfGranted: Boolean) {
        _locationPermissionGranted.value = granted
        if (granted && startSharingIfGranted && !_isSharingLocation.value) {
            startLocationSharing()
        } else if (!granted && startSharingIfGranted) {
            _statusNotice.value = "Location permission denied — GPS sharing remains off."
        }
    }

    private fun observeRoomLifecycle() {
        viewModelScope.launch {
            roomState.collect { state ->
                if (state is UiState.Success) {
                    val room = state.data
                    if (room == null || room.parsedStatus == RoomStatus.CLOSED) {
                        _roomClosed.value = true
                        heartbeatJob?.cancel()
                        stopLocationSharing()
                    }
                }
            }
        }
    }

    fun sendChatMessage(text: String, onSent: () -> Unit = {}) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _isSendingMessage.value || _roomClosed.value || isExiting) return
        if (!networkConnected.value) {
            _statusNotice.value = "You are offline — reconnect to send messages."
            return
        }
        _isSendingMessage.value = true
        viewModelScope.launch {
            repository.sendChatMessage(roomId, trimmed)
                .onSuccess {
                    onSent()
                }
                .onFailure { error ->
                    _statusNotice.value = error.localizedMessage ?: "Failed to send message."
                }
            _isSendingMessage.value = false
        }
    }

    fun deleteChatMessage(messageId: String) {
        if (messageId.isBlank() || _roomClosed.value || isExiting) return
        viewModelScope.launch {
            repository.deleteChatMessage(roomId, messageId)
                .onFailure { error ->
                    _statusNotice.value = error.localizedMessage ?: "Could not delete message."
                }
        }
    }

    fun toggleLocationSharing() {
        if (!_locationPermissionGranted.value) {
            _statusNotice.value = "Grant location permission to share GPS coordinates."
            return
        }
        if (_isSharingLocation.value) {
            stopLocationSharing()
        } else {
            startLocationSharing()
        }
    }

    private fun startLocationSharing() {
        if (!_locationPermissionGranted.value) return
        _isSharingLocation.value = true
        locationJob?.cancel()
        locationJob = viewModelScope.launch {
            locationProvider.locationUpdates(4000L)
                .catch { error ->
                    _isSharingLocation.value = false
                    _statusNotice.value = "GPS unavailable: ${error.localizedMessage}"
                }
                .collect { loc ->
                    _myLocation.value = loc
                    if (!isExiting && !_roomClosed.value) {
                        repository.updateMyLocation(roomId, sharing = true, location = loc)
                    }
                }
        }
    }

    private fun stopLocationSharing(pushUpdate: Boolean = true) {
        locationJob?.cancel()
        locationJob = null
        _isSharingLocation.value = false
        if (pushUpdate && !isExiting) {
            viewModelScope.launch {
                repository.updateMyLocation(roomId, sharing = false, location = null)
            }
        }
    }

    fun selectMapStyle(style: MapLayerStyle) {
        viewModelScope.launch {
            preferencesStore.saveMapStyle(style)
        }
    }

    fun toggleCoordinateGrid() {
        viewModelScope.launch {
            preferencesStore.saveShowCoordinateGrid(!showCoordinateGrid.value)
        }
    }

    fun toggleEstablishments() {
        val next = !showEstablishments.value
        viewModelScope.launch {
            preferencesStore.saveShowEstablishments(next)
        }
        if (next) {
            scheduleNearbyPlacesFetch(debounceMs = 150L)
        } else {
            placesFetchJob?.cancel()
            _isLoadingPlaces.value = false
            _placesZoomTooLow.value = false
            _nearbyPlaces.value = emptyList()
        }
    }

    fun onCameraViewportChanged(
        bounds: LatLngBounds,
        centerLat: Double,
        centerLon: Double,
        zoom: Double
    ) {
        lastViewportBounds = bounds
        lastViewportCenterLat = centerLat
        lastViewportCenterLon = centerLon
        lastViewportZoom = zoom
        if (showEstablishments.value) {
            scheduleNearbyPlacesFetch(debounceMs = 800L)
        }
    }

    fun selectPlaceCategory(category: PlaceCategory) {
        if (_selectedPlaceCategory.value == category) return
        _selectedPlaceCategory.value = category
        scheduleNearbyPlacesFetch(debounceMs = 120L)
    }

    private fun scheduleNearbyPlacesFetch(debounceMs: Long) {
        placesFetchJob?.cancel()
        val bounds = lastViewportBounds ?: return
        if (!networkConnected.value) return
        if (lastViewportZoom < 13.5) {
            _placesZoomTooLow.value = true
            _isLoadingPlaces.value = false
            _nearbyPlaces.value = emptyList()
            return
        }
        _placesZoomTooLow.value = false
        val category = _selectedPlaceCategory.value
        placesFetchJob = viewModelScope.launch {
            delay(debounceMs)
            _isLoadingPlaces.value = true
            osmPlacesClient.fetchNearbyPlaces(bounds, category)
                .onSuccess { list ->
                    _nearbyPlaces.value = list
                }
                .onFailure {
                    // Keep previous markers on transient Overpass congestion
                }
            _isLoadingPlaces.value = false
        }
    }

    fun updatePlaceSearchQuery(query: String) {
        _placeSearchQuery.value = query
        _placeSearchError.value = null
        placeSearchJob?.cancel()
        if (query.trim().length < 2) {
            _placeSearchResults.value = emptyList()
            _isSearchingPlaces.value = false
            return
        }
        if (!networkConnected.value) {
            _placeSearchError.value = "Offline — cannot search places right now."
            _isSearchingPlaces.value = false
            return
        }
        placeSearchJob = viewModelScope.launch {
            delay(450L)
            _isSearchingPlaces.value = true
            val biasLat = lastViewportCenterLat ?: _myLocation.value?.latitude
            val biasLon = lastViewportCenterLon ?: _myLocation.value?.longitude
            osmPlacesClient.searchPlaces(query, biasLat, biasLon)
                .onSuccess { results ->
                    _placeSearchResults.value = results
                    if (results.isEmpty()) {
                        _placeSearchError.value = "No matching places found in OpenStreetMap."
                    }
                }
                .onFailure {
                    _placeSearchResults.value = emptyList()
                    _placeSearchError.value = "Place search temporarily unavailable."
                }
            _isSearchingPlaces.value = false
        }
    }

    fun clearPlaceSearch() {
        placeSearchJob?.cancel()
        _placeSearchQuery.value = ""
        _placeSearchResults.value = emptyList()
        _placeSearchError.value = null
        _isSearchingPlaces.value = false
    }

    fun selectPlaceFromSearch(place: MapPlace) {
        clearPlaceSearch()
        _focusPlace.value = place
        _focusPlaceTrigger.value += 1
        _selectedPlace.value = place
    }

    fun selectPlace(place: MapPlace) {
        _selectedPlace.value = place
    }

    fun dismissSelectedPlace() {
        _selectedPlace.value = null
    }

    fun sharePlaceToChat(place: MapPlace) {
        val coord = String.format(Locale.US, "%.5f, %.5f", place.latitude, place.longitude)
        val message = buildString {
            append("📍 ${place.name} (${place.subType})")
            if (place.address.isNotBlank()) append("\n${place.address}")
            append("\n$coord")
        }
        sendChatMessage(message) {
            _statusNotice.value = "Shared \"${place.name}\" to room chat."
        }
    }

    fun sendReaction(emoji: String) {
        viewModelScope.launch {
            repository.sendEmojiReaction(roomId, emoji)
        }
        reactionClearJob?.cancel()
        reactionClearJob = viewModelScope.launch {
            delay(5000L)
            if (!isExiting && !_roomClosed.value) {
                repository.sendEmojiReaction(roomId, "")
            }
        }
    }

    fun clearNotice() {
        _statusNotice.value = null
    }

    fun leaveRoom(onLeft: () -> Unit) {
        if (isExiting) return
        isExiting = true
        sessionActive.value = false
        heartbeatJob?.cancel()
        viewModelScope.launch {
            stopLocationSharing(pushUpdate = false)
            yield()
            repository.updateRoomHeartbeat(roomId, appOnline = true, inRoomOnline = false)
            repository.leaveRoom(roomId)
            onLeft()
        }
    }

    fun closeRoomAsOwner(onClosed: () -> Unit) {
        val room = (roomState.value as? UiState.Success)?.data ?: return
        if (isExiting) return
        isExiting = true
        sessionActive.value = false
        heartbeatJob?.cancel()
        viewModelScope.launch {
            stopLocationSharing(pushUpdate = false)
            yield()
            repository.updateRoomHeartbeat(roomId, appOnline = true, inRoomOnline = false)
            repository.closeRoom(room.id, room.joinCode, room.memberUids)
            onClosed()
        }
    }

    override fun onCleared() {
        super.onCleared()
        locationJob?.cancel()
        reactionClearJob?.cancel()
        heartbeatJob?.cancel()
        clockTickerJob?.cancel()
        networkObserverJob?.cancel()
        placesFetchJob?.cancel()
        placeSearchJob?.cancel()
    }
}
