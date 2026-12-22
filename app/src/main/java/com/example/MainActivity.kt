package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.credentials.CredentialManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.data.auth.signOut
import com.example.data.preferences.MapPreferencesStore
import com.example.data.presence.NetworkMonitor
import com.example.data.repository.RoomlyRepository
import com.example.data.storage.ProfilePhotoManager
import com.example.location.GpsLocationProvider
import com.example.ui.screens.AuthScreen
import com.example.ui.screens.RoomSessionScreen
import com.example.ui.screens.RoomsLobbyScreen
import com.example.ui.theme.RoomlyTheme
import com.example.ui.viewmodel.RoomSessionViewModel
import com.example.ui.viewmodel.RoomsViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RoomlyTheme {
                RoomlyAppRoot()
            }
        }
    }
}

@Composable
private fun RoomlyAppRoot() {
    var currentUser by remember { mutableStateOf<FirebaseUser?>(Firebase.auth.currentUser) }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { auth ->
            currentUser = auth.currentUser
        }
        Firebase.auth.addAuthStateListener(listener)
        onDispose { Firebase.auth.removeAuthStateListener(listener) }
    }

    val user = currentUser
    if (user == null) {
        AuthScreen(
            onAuthSuccess = { currentUser = Firebase.auth.currentUser }
        )
    } else {
        key(user.uid) {
            AuthenticatedRoomlyFlow(currentUser = user)
        }
    }
}

@Composable
private fun AuthenticatedRoomlyFlow(
    currentUser: FirebaseUser
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
    var activeRoomId by remember(currentUser.uid) { mutableStateOf<String?>(null) }

    val roomsViewModel: RoomsViewModel = viewModel(
        key = "rooms_${currentUser.uid}",
        factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                val databaseId = app.getString(R.string.firestore_database_id)
                val db = FirebaseFirestore.getInstance(databaseId)
                RoomsViewModel(
                    repository = RoomlyRepository(db),
                    photoManager = ProfilePhotoManager(app.applicationContext),
                    currentUserId = currentUser.uid
                )
            }
        }
    )

    // Keep app-level online presence synchronized with foreground/background transitions
    DisposableEffect(lifecycleOwner, roomsViewModel) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> roomsViewModel.setAppOnline(true)
                Lifecycle.Event.ON_STOP -> roomsViewModel.setAppOnline(false)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val roomId = activeRoomId
    if (roomId == null) {
        RoomsLobbyScreen(
            currentUser = currentUser,
            viewModel = roomsViewModel,
            onOpenRoom = { id -> activeRoomId = id },
            onSignOut = {
                signOut(
                    credentialManager = credentialManager,
                    scope = scope,
                    onBeforeSignOut = { roomsViewModel.markAppOfflineBeforeSignOut() },
                    onSignOutComplete = { activeRoomId = null }
                )
            }
        )
    } else {
        key(roomId) {
            val roomStoreOwner = remember(currentUser.uid, roomId) {
                object : ViewModelStoreOwner {
                    override val viewModelStore: ViewModelStore = ViewModelStore()
                }
            }
            DisposableEffect(roomStoreOwner) {
                onDispose { roomStoreOwner.viewModelStore.clear() }
            }
            val appContext = context.applicationContext
            val sessionViewModel: RoomSessionViewModel = viewModel(
                viewModelStoreOwner = roomStoreOwner,
                key = "session_${currentUser.uid}_$roomId",
                factory = viewModelFactory {
                    initializer {
                        val databaseId = appContext.getString(R.string.firestore_database_id)
                        val db = FirebaseFirestore.getInstance(databaseId)
                        RoomSessionViewModel(
                            appContext = appContext,
                            repository = RoomlyRepository(db),
                            preferencesStore = MapPreferencesStore(appContext),
                            locationProvider = GpsLocationProvider(appContext),
                            networkMonitor = NetworkMonitor(appContext),
                            roomId = roomId,
                            currentUserId = currentUser.uid
                        )
                    }
                }
            )
            RoomSessionScreen(
                viewModel = sessionViewModel,
                onExitRoom = { activeRoomId = null }
            )
        }
    }
}
