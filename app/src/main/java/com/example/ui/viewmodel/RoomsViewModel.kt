package com.example.ui.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.Room
import com.example.data.model.RoomDirectoryEntry
import com.example.data.model.UiState
import com.example.data.model.UserProfile
import com.example.data.model.VoiceMode
import com.example.data.repository.RoomlyRepository
import com.example.data.storage.ProfilePhotoManager
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class RoomsViewModel(
    private val repository: RoomlyRepository,
    private val photoManager: ProfilePhotoManager,
    private val currentUserId: String
) : ViewModel() {

    val roomsState: StateFlow<UiState<List<Room>>> = repository.observeMyRooms(currentUserId)
        .map<List<Room>, UiState<List<Room>>> { UiState.Success(it) }
        .catch { error ->
            val fe = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fe == null && error is CancellationException) throw error
            emit(UiState.Error((fe ?: error).localizedMessage ?: "Failed to load rooms."))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = UiState.Loading
        )

    val discoverRoomsState: StateFlow<UiState<List<RoomDirectoryEntry>>> =
        repository.observeDiscoverableRooms(currentUserId)
            .map<List<RoomDirectoryEntry>, UiState<List<RoomDirectoryEntry>>> { UiState.Success(it) }
            .catch { error ->
                val fe = generateSequence(error) { it.cause }
                    .filterIsInstance<FirebaseFirestoreException>()
                    .firstOrNull()
                if (fe == null && error is CancellationException) throw error
                emit(UiState.Error((fe ?: error).localizedMessage ?: "Failed to load directory."))
            }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(5000L),
                initialValue = UiState.Loading
            )

    val userProfile: StateFlow<UserProfile?> = repository.observeUserProfile(currentUserId)
        .catch { error ->
            val fe = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (fe == null && error is CancellationException) throw error
            emit(null)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = null
        )

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _isUploadingPhoto = MutableStateFlow(false)
    val isUploadingPhoto: StateFlow<Boolean> = _isUploadingPhoto.asStateFlow()

    private val _actionError = MutableStateFlow<String?>(null)
    val actionError: StateFlow<String?> = _actionError.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val profileMutex = Mutex()

    fun syncUserProfile(user: FirebaseUser) {
        viewModelScope.launch {
            profileMutex.withLock {
                repository.ensureUserProfile(user).onFailure { err ->
                    _actionError.value = err.localizedMessage ?: "Failed to sync user profile."
                }
            }
        }
    }

    fun setAppOnline(online: Boolean) {
        viewModelScope.launch {
            profileMutex.withLock {
                repository.updateAppPresence(online)
            }
        }
    }

    suspend fun markAppOfflineBeforeSignOut() {
        profileMutex.withLock {
            repository.updateAppPresence(false)
        }
    }

    fun clearError() {
        _actionError.value = null
        _statusMessage.value = null
    }

    fun updateProfileDetails(displayName: String, callsign: String, onDone: () -> Unit = {}) {
        if (_isBusy.value) return
        _isBusy.value = true
        _actionError.value = null
        viewModelScope.launch {
            val result = repository.updateMyProfile(displayName, callsign, photoUrl = null)
            _isBusy.value = false
            result.onSuccess {
                _statusMessage.value = "Profile synced to cloud & active rooms."
                onDone()
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Failed to update profile."
            }
        }
    }

    fun uploadAndSaveProfilePhoto(imageUri: Uri) {
        if (_isUploadingPhoto.value) return
        _isUploadingPhoto.value = true
        _actionError.value = null
        viewModelScope.launch {
            val uploadResult = photoManager.uploadProfilePhoto(currentUserId, imageUri)
            uploadResult.onSuccess { downloadUrl ->
                val currentProfile = userProfile.value
                val name = currentProfile?.displayName?.takeIf { it.isNotBlank() } ?: "Operator"
                val callsign = currentProfile?.callsign.orEmpty()
                val saveResult = repository.updateMyProfile(name, callsign, downloadUrl)
                saveResult.onSuccess {
                    _statusMessage.value = "Profile photo uploaded and synced to all rooms."
                }.onFailure { err ->
                    _actionError.value = err.localizedMessage ?: "Photo uploaded, but failed to save profile URL."
                }
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Photo upload failed."
            }
            _isUploadingPhoto.value = false
        }
    }

    fun createRoom(
        name: String,
        voiceMode: VoiceMode,
        password: String,
        micPermissionGranted: Boolean,
        onCreated: (String) -> Unit
    ) {
        if (_isBusy.value) return
        _isBusy.value = true
        _actionError.value = null
        viewModelScope.launch {
            val result = repository.createRoom(name, voiceMode, password, micPermissionGranted)
            _isBusy.value = false
            result.onSuccess { room ->
                onCreated(room.id)
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Could not create room."
            }
        }
    }

    fun joinRoomByCode(
        code: String,
        password: String,
        micPermissionGranted: Boolean,
        onJoined: (String) -> Unit
    ) {
        if (_isBusy.value) return
        _isBusy.value = true
        _actionError.value = null
        viewModelScope.launch {
            val result = repository.joinRoomByCode(code, password, micPermissionGranted)
            _isBusy.value = false
            result.onSuccess { roomId ->
                onJoined(roomId)
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Could not join room."
            }
        }
    }

    fun deleteRoom(room: Room, onDeleted: () -> Unit = {}) {
        if (_isBusy.value) return
        _isBusy.value = true
        _actionError.value = null
        viewModelScope.launch {
            val result = repository.deleteRoom(room)
            _isBusy.value = false
            result.onSuccess {
                _statusMessage.value = "Deleted \"${room.name}\"."
                onDeleted()
            }.onFailure { err ->
                _actionError.value = err.localizedMessage ?: "Could not delete room."
            }
        }
    }
}
