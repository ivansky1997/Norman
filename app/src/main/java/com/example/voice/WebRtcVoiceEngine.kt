package com.example.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.example.data.model.AudioRoute
import com.example.data.model.NetworkQuality
import com.example.data.model.PeerVoiceState
import com.example.data.model.SignalType
import com.example.data.model.VoiceConnectionStatus
import com.example.data.model.WebRtcSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "WebRtcVoiceEngine"

/**
 * Real bidirectional multi-peer WebRTC voice engine with:
 * - Full-mesh PeerConnections per room member (supports 2, 3, and N devices)
 * - Hardware AEC/NS/AGC via JavaAudioDeviceModule to prevent feedback
 * - Android AudioFocus & Bluetooth/Speaker/Earpiece routing
 * - Deterministic offerer tie-breaking + sessionId isolation
 * - Automatic ICE restart / reconnection
 * - Real-time RTCStats network quality & speaking-level telemetry (no audio recording)
 */
class WebRtcVoiceEngine(
    context: Context,
    private val myUid: String,
    private val onSendSignal: (
        targetUid: String,
        type: SignalType,
        sessionId: String,
        sdp: String?,
        sdpMid: String?,
        sdpMLineIndex: Int?,
        candidate: String?
    ) -> Unit
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var factory: PeerConnectionFactory? = null
    private var audioDeviceModule: JavaAudioDeviceModule? = null
    private var audioSource: AudioSource? = null
    private var localAudioTrack: AudioTrack? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var statsJob: Job? = null
    private var isInitialized = false
    private var isDisposed = false
    private var hasMicPermission = false
    private var isTransmitting = false

    private val peerConnections = ConcurrentHashMap<String, PeerConnection>()
    private val peerSessions = ConcurrentHashMap<String, String>()
    private val remoteIceQueues = ConcurrentHashMap<String, MutableList<Pair<String, IceCandidate>>>()
    private val remoteAudioTracks = ConcurrentHashMap<String, AudioTrack>()
    private val connectingSinceMs = ConcurrentHashMap<String, Long>()
    @Volatile private var lastAuthorizedUids: Set<String> = emptySet()
    @Volatile private var lastMicMeterUpdateMs: Long = 0L

    private val _overallStatus = MutableStateFlow(VoiceConnectionStatus.DISCONNECTED)
    val overallStatus: StateFlow<VoiceConnectionStatus> = _overallStatus.asStateFlow()

    private val _networkQuality = MutableStateFlow(NetworkQuality.UNKNOWN)
    val networkQuality: StateFlow<NetworkQuality> = _networkQuality.asStateFlow()

    private val _peerStates = MutableStateFlow<Map<String, PeerVoiceState>>(emptyMap())
    val peerStates: StateFlow<Map<String, PeerVoiceState>> = _peerStates.asStateFlow()

    private val _audioRoute = MutableStateFlow(AudioRoute.SPEAKER)
    val audioRoute: StateFlow<AudioRoute> = _audioRoute.asStateFlow()

    private val _bluetoothAvailable = MutableStateFlow(false)
    val bluetoothAvailable: StateFlow<Boolean> = _bluetoothAvailable.asStateFlow()

    private val _localAudioLevel = MutableStateFlow(0f)
    val localAudioLevel: StateFlow<Float> = _localAudioLevel.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val turnUris: List<String> = BuildConfig.WEBRTC_TURN_URL
        .split(",")
        .map { it.trim() }
        .filter { uri ->
            val lower = uri.lowercase()
            (lower.startsWith("turn:") || lower.startsWith("turns:")) &&
                !uri.contains("MY_TURN", ignoreCase = true) &&
                uri.length > 8
        }

    private val iceServers: List<PeerConnection.IceServer> = buildList {
        // Public STUN servers for direct peer-to-peer NAT traversal
        add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        add(PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer())
        add(PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer())
        add(PeerConnection.IceServer.builder("stun:stun.cloudflare.com:3478").createIceServer())

        // Optional TURN relay fallback configured via AI Studio Secrets panel (never hardcoded)
        val turnUser = BuildConfig.WEBRTC_TURN_USERNAME.trim()
            .takeIf { it.isNotEmpty() && !it.contains("MY_TURN", ignoreCase = true) }.orEmpty()
        val turnCred = BuildConfig.WEBRTC_TURN_CREDENTIAL.trim()
            .takeIf { it.isNotEmpty() && !it.contains("MY_TURN", ignoreCase = true) }.orEmpty()
        turnUris.forEach { uri ->
            val builder = PeerConnection.IceServer.builder(uri)
            if (turnUser.isNotEmpty() && turnCred.isNotEmpty()) {
                builder.setUsername(turnUser).setPassword(turnCred)
            }
            add(builder.createIceServer())
        }
    }

    val hasTurnConfigured: Boolean = turnUris.isNotEmpty()
    val iceConfigLabel: String = if (hasTurnConfigured) "STUN + TURN" else "STUN"

    private val audioConstraints = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
    }

    private val offerAnswerConstraints = MediaConstraints().apply {
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
        mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
    }

    fun start(micPermissionGranted: Boolean, preferSpeaker: Boolean) {
        if (isDisposed) return
        hasMicPermission = micPermissionGranted
        _errorMessage.value = null
        Log.i(TAG, "Initializing WebRTC ICE ($iceConfigLabel, ${iceServers.size} servers)")
        try {
            if (!isInitialized) {
                PeerConnectionFactory.initialize(
                    PeerConnectionFactory.InitializationOptions.builder(appContext)
                        .setEnableInternalTracer(false)
                        .createInitializationOptions()
                )
                val hwAecSupported = JavaAudioDeviceModule.isBuiltInAcousticEchoCancelerSupported()
                val hwNsSupported = JavaAudioDeviceModule.isBuiltInNoiseSuppressorSupported()
                if (!hwAecSupported || !hwNsSupported) {
                    Log.i(
                        TAG,
                        "Hardware audio DSP unavailable (HW AEC=$hwAecSupported, HW NS=$hwNsSupported); using WebRTC software AEC/NS fallback."
                    )
                }
                val adm = JavaAudioDeviceModule.builder(appContext)
                    .setUseHardwareAcousticEchoCanceler(hwAecSupported)
                    .setUseHardwareNoiseSuppressor(hwNsSupported)
                    .setSamplesReadyCallback { audioSamples ->
                        if (!isTransmitting) return@setSamplesReadyCallback
                        if (audioSamples.audioFormat != AudioFormat.ENCODING_PCM_16BIT) return@setSamplesReadyCallback
                        val now = System.currentTimeMillis()
                        if (now - lastMicMeterUpdateMs < 100L) return@setSamplesReadyCallback
                        lastMicMeterUpdateMs = now
                        val bytes = audioSamples.data
                        val sampleCount = bytes.size / 2
                        if (sampleCount <= 0) return@setSamplesReadyCallback
                        var sumSquares = 0.0
                        var i = 0
                        while (i + 1 < bytes.size) {
                            val lo = bytes[i].toInt() and 0xFF
                            val hi = bytes[i + 1].toInt()
                            val sample = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
                            sumSquares += sample * sample
                            i += 2
                        }
                        val rms = kotlin.math.sqrt(sumSquares / sampleCount).toFloat()
                        _localAudioLevel.value = (rms * 3.5f).coerceIn(0f, 1f)
                    }
                    .setAudioRecordErrorCallback(object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                        override fun onWebRtcAudioRecordInitError(errorMessage: String?) {
                            Log.e(TAG, "AudioRecord init error: $errorMessage")
                            _errorMessage.value = "Microphone initialization failed."
                        }
                        override fun onWebRtcAudioRecordStartError(
                            errorCode: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                            errorMessage: String?
                        ) {
                            Log.e(TAG, "AudioRecord start error ($errorCode): $errorMessage")
                            _errorMessage.value = "Microphone capture error. Check permissions."
                        }
                        override fun onWebRtcAudioRecordError(errorMessage: String?) {
                            Log.e(TAG, "AudioRecord error: $errorMessage")
                        }
                    })
                    .setAudioTrackErrorCallback(object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                        override fun onWebRtcAudioTrackInitError(errorMessage: String?) {
                            Log.e(TAG, "AudioTrack init error: $errorMessage")
                        }
                        override fun onWebRtcAudioTrackStartError(
                            errorCode: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                            errorMessage: String?
                        ) {
                            Log.e(TAG, "AudioTrack start error ($errorCode): $errorMessage")
                        }
                        override fun onWebRtcAudioTrackError(errorMessage: String?) {
                            Log.e(TAG, "AudioTrack error: $errorMessage")
                        }
                    })
                    .createAudioDeviceModule()
                audioDeviceModule = adm

                val f = PeerConnectionFactory.builder()
                    .setAudioDeviceModule(adm)
                    .createPeerConnectionFactory()
                factory = f

                if (micPermissionGranted) {
                    val src = f.createAudioSource(audioConstraints)
                    audioSource = src
                    localAudioTrack = f.createAudioTrack("roomly_audio_$myUid", src).apply {
                        setEnabled(false)
                    }
                }
                isInitialized = true
            } else if (micPermissionGranted && localAudioTrack == null) {
                attachLocalMicTrack()
            }

            requestAudioFocusAndMode()
            refreshBluetoothAvailability()
            setAudioRoute(
                when {
                    _bluetoothAvailable.value -> AudioRoute.BLUETOOTH
                    preferSpeaker -> AudioRoute.SPEAKER
                    else -> AudioRoute.EARPIECE
                }
            )
            _overallStatus.value = if (peerConnections.isEmpty()) {
                VoiceConnectionStatus.CONNECTED
            } else {
                computeOverallStatus()
            }
            startStatsPolling()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize WebRTC voice engine", e)
            _overallStatus.value = VoiceConnectionStatus.FAILED
            _errorMessage.value = e.localizedMessage ?: "Failed to initialize voice engine."
        }
    }

    fun onMicPermissionGranted() {
        if (isDisposed) return
        hasMicPermission = true
        _errorMessage.value = null
        attachLocalMicTrack()
    }

    private fun attachLocalMicTrack() {
        val f = factory ?: return
        if (localAudioTrack != null) return
        try {
            val src = f.createAudioSource(audioConstraints)
            audioSource = src
            val track = f.createAudioTrack("roomly_audio_$myUid", src).apply {
                setEnabled(isTransmitting)
            }
            localAudioTrack = track
            peerConnections.forEach { (remoteUid, pc) ->
                try {
                    pc.addTrack(track, listOf("roomly_stream_$myUid"))
                    if (myUid < remoteUid) {
                        val newSession = UUID.randomUUID().toString().take(16)
                        peerSessions[remoteUid] = newSession
                        createAndSendOffer(remoteUid, newSession, iceRestart = true)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Could not attach mic track to peer: ${e.message}")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to attach local mic track", e)
            _errorMessage.value = "Could not open device microphone."
        }
    }

    fun setTransmitting(enabled: Boolean) {
        isTransmitting = enabled && hasMicPermission
        localAudioTrack?.setEnabled(isTransmitting)
        if (!isTransmitting) {
            _localAudioLevel.value = 0f
        }
    }

    fun setAudioRoute(route: AudioRoute) {
        try {
            refreshBluetoothAvailability()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = audioManager.availableCommunicationDevices
                val targetDevice = when (route) {
                    AudioRoute.BLUETOOTH -> devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                    }
                    AudioRoute.SPEAKER -> devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    AudioRoute.WIRED -> devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                            it.type == AudioDeviceInfo.TYPE_USB_HEADSET
                    }
                    AudioRoute.EARPIECE -> devices.firstOrNull {
                        it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
                    }
                }
                if (targetDevice != null) {
                    audioManager.setCommunicationDevice(targetDevice)
                    _audioRoute.value = route
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = (route == AudioRoute.SPEAKER)
                    _audioRoute.value = if (route == AudioRoute.SPEAKER) AudioRoute.SPEAKER else AudioRoute.EARPIECE
                }
            } else {
                @Suppress("DEPRECATION")
                when (route) {
                    AudioRoute.BLUETOOTH -> {
                        audioManager.startBluetoothSco()
                        audioManager.isBluetoothScoOn = true
                        audioManager.isSpeakerphoneOn = false
                        _audioRoute.value = AudioRoute.BLUETOOTH
                    }
                    AudioRoute.SPEAKER -> {
                        if (audioManager.isBluetoothScoOn) {
                            audioManager.stopBluetoothSco()
                            audioManager.isBluetoothScoOn = false
                        }
                        audioManager.isSpeakerphoneOn = true
                        _audioRoute.value = AudioRoute.SPEAKER
                    }
                    else -> {
                        if (audioManager.isBluetoothScoOn) {
                            audioManager.stopBluetoothSco()
                            audioManager.isBluetoothScoOn = false
                        }
                        audioManager.isSpeakerphoneOn = false
                        _audioRoute.value = AudioRoute.EARPIECE
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Audio route switch warning: ${e.message}")
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshBluetoothAvailability() {
        try {
            val available = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.availableCommunicationDevices.any {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isBluetoothScoAvailableOffCall
            }
            _bluetoothAvailable.value = available
        } catch (_: Exception) {
            _bluetoothAvailable.value = false
        }
    }

    fun syncPeers(authorizedMemberUids: Set<String>) {
        if (isDisposed || !isInitialized) return
        val remoteUids = authorizedMemberUids.filter { it != myUid && it.isNotBlank() }.toSet()
        lastAuthorizedUids = remoteUids

        // Disconnect removed peers immediately for strict room isolation
        peerConnections.keys.toList().forEach { existingUid ->
            if (existingUid !in remoteUids) {
                closePeer(existingUid)
            }
        }

        // Connect any new authorized peers using deterministic offerer tie-break
        remoteUids.forEach { remoteUid ->
            if (!peerConnections.containsKey(remoteUid)) {
                val shouldOffer = myUid < remoteUid
                val sessionId = if (shouldOffer) UUID.randomUUID().toString().take(16) else ""
                createPeerConnection(remoteUid, sessionId)
                if (shouldOffer) {
                    createAndSendOffer(remoteUid, sessionId)
                }
            }
        }

        _overallStatus.value = if (remoteUids.isEmpty()) {
            VoiceConnectionStatus.CONNECTED
        } else {
            computeOverallStatus()
        }
    }

    fun handleIncomingSignal(signal: WebRtcSignal) {
        if (isDisposed || !isInitialized) return
        val remoteUid = signal.senderUid
        if (remoteUid == myUid || remoteUid.isBlank()) return

        when (signal.parsedType) {
            SignalType.OFFER -> {
                if (signal.sdp.isBlank()) return
                val incomingSession = signal.sessionId
                val existingSession = peerSessions[remoteUid]
                if (existingSession != incomingSession) {
                    val savedIce = remoteIceQueues[remoteUid]
                        ?.filter { it.first == incomingSession }
                        ?.toMutableList()
                    closePeer(remoteUid)
                    if (!savedIce.isNullOrEmpty()) {
                        remoteIceQueues[remoteUid] = savedIce
                    }
                    createPeerConnection(remoteUid, incomingSession)
                }
                val pc = peerConnections[remoteUid] ?: return
                val remoteDesc = SessionDescription(SessionDescription.Type.OFFER, signal.sdp)
                pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        flushIceQueue(remoteUid, pc)
                        createAndSendAnswer(remoteUid, incomingSession, pc)
                    }
                    override fun onSetFailure(error: String?) {
                        Log.e(TAG, "setRemoteDescription(OFFER) failed for $remoteUid: $error")
                        updatePeerState(remoteUid, VoiceConnectionStatus.FAILED)
                    }
                }, remoteDesc)
            }

            SignalType.ANSWER -> {
                if (signal.sdp.isBlank()) return
                val pc = peerConnections[remoteUid] ?: return
                if (peerSessions[remoteUid] != signal.sessionId) return
                val remoteDesc = SessionDescription(SessionDescription.Type.ANSWER, signal.sdp)
                pc.setRemoteDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        flushIceQueue(remoteUid, pc)
                    }
                    override fun onSetFailure(error: String?) {
                        Log.e(TAG, "setRemoteDescription(ANSWER) failed for $remoteUid: $error")
                    }
                }, remoteDesc)
            }

            SignalType.ICE -> {
                if (signal.candidate.isBlank()) return
                val candidate = IceCandidate(
                    signal.sdpMid,
                    signal.sdpMLineIndex.toInt(),
                    signal.candidate
                )
                val pc = peerConnections[remoteUid]
                if (pc != null && pc.remoteDescription != null && peerSessions[remoteUid] == signal.sessionId) {
                    pc.addIceCandidate(candidate)
                } else {
                    val queue = remoteIceQueues.getOrPut(remoteUid) { mutableListOf() }
                    queue.add(signal.sessionId to candidate)
                }
            }

            SignalType.HANGUP -> {
                closePeer(remoteUid)
            }
        }
    }

    fun reconnectAllPeers() {
        if (isDisposed || !isInitialized) return
        _errorMessage.value = null
        val targets = (peerConnections.keys + lastAuthorizedUids).filter { it != myUid && it.isNotBlank() }.toSet()
        targets.forEach { remoteUid ->
            val newSession = UUID.randomUUID().toString().take(16)
            closePeer(remoteUid)
            createPeerConnection(remoteUid, newSession)
            createAndSendOffer(remoteUid, newSession, iceRestart = true)
        }
    }

    private fun createPeerConnection(remoteUid: String, sessionId: String): PeerConnection? {
        val f = factory ?: return null
        val config = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            iceTransportsType = PeerConnection.IceTransportsType.ALL
            iceCandidatePoolSize = 4
        }

        val pc = f.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}

            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
                Log.d(TAG, "ICE state [$remoteUid]: $state")
                val mapped = when (state) {
                    PeerConnection.IceConnectionState.CONNECTED,
                    PeerConnection.IceConnectionState.COMPLETED -> VoiceConnectionStatus.CONNECTED
                    PeerConnection.IceConnectionState.CHECKING -> VoiceConnectionStatus.CONNECTING
                    PeerConnection.IceConnectionState.DISCONNECTED -> {
                        VoiceConnectionStatus.RECONNECTING
                    }
                    PeerConnection.IceConnectionState.FAILED -> {
                        // Auto-attempt ICE restart if we are the offerer
                        if (myUid < remoteUid && !isDisposed) {
                            engineScope.launch {
                                delay(1500L)
                                if (!isDisposed && peerConnections.containsKey(remoteUid)) {
                                    val newSession = UUID.randomUUID().toString().take(16)
                                    peerSessions[remoteUid] = newSession
                                    createAndSendOffer(remoteUid, newSession, iceRestart = true)
                                }
                            }
                        }
                        VoiceConnectionStatus.FAILED
                    }
                    PeerConnection.IceConnectionState.CLOSED -> VoiceConnectionStatus.DISCONNECTED
                    else -> VoiceConnectionStatus.CONNECTING
                }
                updatePeerState(remoteUid, mapped)
                _overallStatus.value = computeOverallStatus()
            }

            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}

            override fun onIceCandidate(candidate: IceCandidate?) {
                candidate ?: return
                val activeSession = peerSessions[remoteUid] ?: sessionId
                if (activeSession.isBlank()) return
                onSendSignal(
                    remoteUid,
                    SignalType.ICE,
                    activeSession,
                    null,
                    candidate.sdpMid,
                    candidate.sdpMLineIndex,
                    candidate.sdp
                )
            }

            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(dc: DataChannel?) {}
            override fun onRenegotiationNeeded() {}

            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
                val track = receiver?.track()
                if (track is AudioTrack) {
                    track.setEnabled(true)
                    track.setVolume(1.0)
                    remoteAudioTracks[remoteUid] = track
                }
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (track is AudioTrack) {
                    track.setEnabled(true)
                    track.setVolume(1.0)
                    remoteAudioTracks[remoteUid] = track
                }
            }

            override fun onConnectionChange(newState: PeerConnection.PeerConnectionState?) {
                val mapped = when (newState) {
                    PeerConnection.PeerConnectionState.CONNECTED -> VoiceConnectionStatus.CONNECTED
                    PeerConnection.PeerConnectionState.CONNECTING -> VoiceConnectionStatus.CONNECTING
                    PeerConnection.PeerConnectionState.DISCONNECTED -> VoiceConnectionStatus.RECONNECTING
                    PeerConnection.PeerConnectionState.FAILED -> VoiceConnectionStatus.FAILED
                    PeerConnection.PeerConnectionState.CLOSED -> VoiceConnectionStatus.DISCONNECTED
                    else -> return
                }
                updatePeerState(remoteUid, mapped)
                _overallStatus.value = computeOverallStatus()
            }
        }) ?: return null

        peerConnections[remoteUid] = pc
        if (sessionId.isNotBlank()) {
            peerSessions[remoteUid] = sessionId
        }
        updatePeerState(remoteUid, VoiceConnectionStatus.CONNECTING)

        // Attach local microphone audio track (or receive-only audio transceiver if mic permission denied)
        val localTrack = localAudioTrack
        if (localTrack != null) {
            pc.addTrack(localTrack, listOf("roomly_stream_$myUid"))
        } else {
            pc.addTransceiver(
                org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY)
            )
        }
        return pc
    }

    private fun createAndSendOffer(remoteUid: String, sessionId: String, iceRestart: Boolean = false) {
        val pc = peerConnections[remoteUid] ?: return
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "false"))
            if (iceRestart) {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
            }
        }
        pc.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                desc ?: return
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        onSendSignal(
                            remoteUid,
                            SignalType.OFFER,
                            sessionId,
                            desc.description,
                            null,
                            null,
                            null
                        )
                    }
                    override fun onSetFailure(error: String?) {
                        Log.e(TAG, "setLocalDescription(OFFER) failed: $error")
                    }
                }, desc)
            }
            override fun onCreateFailure(error: String?) {
                Log.e(TAG, "createOffer failed for $remoteUid: $error")
                updatePeerState(remoteUid, VoiceConnectionStatus.FAILED)
            }
        }, constraints)
    }

    private fun createAndSendAnswer(remoteUid: String, sessionId: String, pc: PeerConnection) {
        pc.createAnswer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(desc: SessionDescription?) {
                desc ?: return
                pc.setLocalDescription(object : SimpleSdpObserver() {
                    override fun onSetSuccess() {
                        onSendSignal(
                            remoteUid,
                            SignalType.ANSWER,
                            sessionId,
                            desc.description,
                            null,
                            null,
                            null
                        )
                    }
                    override fun onSetFailure(error: String?) {
                        Log.e(TAG, "setLocalDescription(ANSWER) failed: $error")
                    }
                }, desc)
            }
            override fun onCreateFailure(error: String?) {
                Log.e(TAG, "createAnswer failed for $remoteUid: $error")
                updatePeerState(remoteUid, VoiceConnectionStatus.FAILED)
            }
        }, offerAnswerConstraints)
    }

    private fun flushIceQueue(remoteUid: String, pc: PeerConnection) {
        val activeSession = peerSessions[remoteUid] ?: return
        val pending = remoteIceQueues.remove(remoteUid) ?: return
        pending.forEach { (sessId, candidate) ->
            if (sessId == activeSession) {
                pc.addIceCandidate(candidate)
            }
        }
    }

    private fun closePeer(remoteUid: String) {
        peerConnections.remove(remoteUid)?.let { pc ->
            try {
                pc.close()
                pc.dispose()
            } catch (e: Exception) {
                Log.w(TAG, "Error closing peer $remoteUid: ${e.message}")
            }
        }
        peerSessions.remove(remoteUid)
        remoteIceQueues.remove(remoteUid)
        remoteAudioTracks.remove(remoteUid)
        connectingSinceMs.remove(remoteUid)
        _peerStates.value = _peerStates.value - remoteUid
    }

    private fun updatePeerState(uid: String, status: VoiceConnectionStatus) {
        if (status == VoiceConnectionStatus.CONNECTED) {
            connectingSinceMs.remove(uid)
            val err = _errorMessage.value
            if (err != null && err.startsWith("Voice stuck connecting")) {
                _errorMessage.value = null
            }
        } else if (status == VoiceConnectionStatus.CONNECTING || status == VoiceConnectionStatus.RECONNECTING) {
            connectingSinceMs.putIfAbsent(uid, System.currentTimeMillis())
        } else {
            connectingSinceMs.remove(uid)
        }
        val existing = _peerStates.value[uid]
        _peerStates.value = _peerStates.value + (uid to PeerVoiceState(
            uid = uid,
            connectionStatus = status,
            networkQuality = existing?.networkQuality ?: NetworkQuality.UNKNOWN,
            rttMs = existing?.rttMs,
            audioLevel = existing?.audioLevel ?: 0f
        ))
    }

    private fun computeOverallStatus(): VoiceConnectionStatus {
        val states = _peerStates.value.values.map { it.connectionStatus }
        return when {
            states.isEmpty() -> VoiceConnectionStatus.CONNECTED
            states.any { it == VoiceConnectionStatus.CONNECTED } -> VoiceConnectionStatus.CONNECTED
            states.any { it == VoiceConnectionStatus.RECONNECTING } -> VoiceConnectionStatus.RECONNECTING
            states.any { it == VoiceConnectionStatus.CONNECTING } -> VoiceConnectionStatus.CONNECTING
            states.all { it == VoiceConnectionStatus.FAILED } -> VoiceConnectionStatus.FAILED
            else -> VoiceConnectionStatus.CONNECTING
        }
    }

    private fun startStatsPolling() {
        statsJob?.cancel()
        statsJob = engineScope.launch {
            while (isActive && !isDisposed) {
                pollPeerStats()
                delay(1500L)
            }
        }
    }

    private fun pollPeerStats() {
        val entries = peerConnections.entries.toList()
        if (entries.isEmpty()) {
            _networkQuality.value = NetworkQuality.UNKNOWN
            return
        }
        val now = System.currentTimeMillis()
        val stuck = entries.any { (uid, _) ->
            val started = connectingSinceMs[uid]
            started != null && (now - started) > 12_000L
        }
        if (stuck && _errorMessage.value == null) {
            _errorMessage.value = if (hasTurnConfigured) {
                "Voice stuck connecting — tap Retry or verify TURN credentials / network."
            } else {
                "Voice stuck connecting (STUN only). Mobile data may block direct audio — test on same Wi-Fi, tap Retry, or add TURN."
            }
        }
        var bestQuality = NetworkQuality.UNKNOWN
        entries.forEach { (uid, pc) ->
            pc.getStats { report ->
                var rttMs: Int? = null
                var level = 0f
                report.statsMap.values.forEach { stat ->
                    when (stat.type) {
                        "candidate-pair" -> {
                            val state = stat.members["state"] as? String
                            val nominated = stat.members["nominated"] as? Boolean ?: false
                            if (state == "succeeded" || nominated) {
                                val rttSeconds = (stat.members["currentRoundTripTime"] as? Number)?.toDouble()
                                if (rttSeconds != null && rttSeconds > 0.0) {
                                    rttMs = (rttSeconds * 1000.0).toInt()
                                }
                            }
                        }
                        "media-source" -> {
                            val kind = stat.members["kind"] as? String
                            if (kind == "audio") {
                                val audioLevel = (stat.members["audioLevel"] as? Number)?.toFloat() ?: 0f
                                if (audioLevel > level) level = audioLevel
                            }
                        }
                    }
                }
                val quality = when {
                    rttMs == null -> NetworkQuality.UNKNOWN
                    rttMs < 80 -> NetworkQuality.EXCELLENT
                    rttMs < 160 -> NetworkQuality.GOOD
                    rttMs < 300 -> NetworkQuality.FAIR
                    else -> NetworkQuality.POOR
                }
                if (isTransmitting && level > 0f) {
                    _localAudioLevel.value = level.coerceIn(0f, 1f)
                }
                val current = _peerStates.value[uid]
                if (current != null) {
                    _peerStates.value = _peerStates.value + (uid to current.copy(
                        networkQuality = quality,
                        rttMs = rttMs,
                        audioLevel = level
                    ))
                }
                if (quality != NetworkQuality.UNKNOWN &&
                    (bestQuality == NetworkQuality.UNKNOWN || quality.bars > bestQuality.bars)
                ) {
                    bestQuality = quality
                    _networkQuality.value = bestQuality
                }
            }
        }
    }

    private fun requestAudioFocusAndMode() {
        try {
            previousAudioMode = audioManager.mode
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attrs)
                    .setOnAudioFocusChangeListener { /* keep comms active cleanly */ }
                    .build()
                audioFocusRequest = req
                audioManager.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                audioManager.requestAudioFocus(
                    null,
                    AudioManager.STREAM_VOICE_CALL,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "AudioFocus request warning: ${e.message}")
        }
    }

    private fun abandonAudioFocusAndRestore() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                if (audioManager.isBluetoothScoOn) {
                    audioManager.stopBluetoothSco()
                    audioManager.isBluetoothScoOn = false
                }
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(null)
            }
            audioManager.mode = previousAudioMode
        } catch (e: Exception) {
            Log.w(TAG, "AudioFocus release warning: ${e.message}")
        }
    }

    fun sendHangupToAll() {
        peerConnections.keys.toList().forEach { remoteUid ->
            val session = peerSessions[remoteUid].orEmpty()
            if (session.isNotBlank()) {
                onSendSignal(remoteUid, SignalType.HANGUP, session, null, null, null, null)
            }
        }
    }

    fun dispose() {
        if (isDisposed) return
        isDisposed = true
        statsJob?.cancel()
        sendHangupToAll()
        peerConnections.keys.toList().forEach { closePeer(it) }
        try {
            localAudioTrack?.setEnabled(false)
            localAudioTrack?.dispose()
            localAudioTrack = null
            audioSource?.dispose()
            audioSource = null
            audioDeviceModule?.release()
            audioDeviceModule = null
            factory?.dispose()
            factory = null
        } catch (e: Exception) {
            Log.w(TAG, "Error disposing WebRTC resources: ${e.message}")
        }
        abandonAudioFocusAndRestore()
        _overallStatus.value = VoiceConnectionStatus.DISCONNECTED
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(desc: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
