package com.example.data.model

import androidx.annotation.Keep
import com.example.data.presence.PresenceEvaluator
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class RoomStatus(val raw: String) {
    ACTIVE("active"),
    CLOSED("closed");

    companion object {
        fun fromRaw(raw: String?): RoomStatus =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: ACTIVE
    }
}

enum class VoiceMode(val raw: String, val label: String) {
    PTT("ptt", "Push-to-Talk"),
    OPEN("open", "Open Voice");

    companion object {
        fun fromRaw(raw: String?): VoiceMode =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: PTT
    }
}

enum class VoiceConnectionStatus(val raw: String, val label: String) {
    DISCONNECTED("disconnected", "Offline"),
    CONNECTING("connecting", "Connecting"),
    CONNECTED("connected", "Live"),
    RECONNECTING("reconnecting", "Reconnecting"),
    FAILED("failed", "Failed");

    companion object {
        fun fromRaw(raw: String?): VoiceConnectionStatus =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: DISCONNECTED
    }
}

enum class NetworkQuality(val raw: String, val label: String, val bars: Int) {
    EXCELLENT("excellent", "Excellent", 4),
    GOOD("good", "Good", 3),
    FAIR("fair", "Fair", 2),
    POOR("poor", "Poor", 1),
    UNKNOWN("unknown", "Measuring", 0);

    companion object {
        fun fromRaw(raw: String?): NetworkQuality =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: UNKNOWN
    }
}

enum class SignalType(val raw: String) {
    OFFER("offer"),
    ANSWER("answer"),
    ICE("ice"),
    HANGUP("hangup");

    companion object {
        fun fromRaw(raw: String?): SignalType =
            entries.firstOrNull { it.raw.equals(raw, ignoreCase = true) } ?: ICE
    }
}

enum class AudioRoute(val label: String) {
    EARPIECE("Earpiece"),
    SPEAKER("Speaker"),
    BLUETOOTH("Bluetooth"),
    WIRED("Headset")
}

enum class MapLayerStyle(
    val id: String,
    val title: String,
    val subtitle: String,
    val attribution: String
) {
    DARK_TACTICAL(
        id = "dark_tactical",
        title = "Dark Tactical",
        subtitle = "Low-light grid, buildings & live POI markers (Free OSM)",
        attribution = "© OpenFreeMap © OpenStreetMap contributors"
    ),
    BRIGHT(
        id = "bright",
        title = "Classic Map",
        subtitle = "Clean Google-Maps-style streets & establishments (Free OSM)",
        attribution = "© OpenFreeMap © OpenStreetMap contributors"
    ),
    STREET(
        id = "street",
        title = "Street & 3D",
        subtitle = "Detailed Liberty vector roads, 3D buildings & POI icons",
        attribution = "© OpenFreeMap © OpenStreetMap contributors"
    ),
    TOPOGRAPHIC(
        id = "topographic",
        title = "Topographic",
        subtitle = "Terrain relief, contour lines & elevation detail",
        attribution = "© OpenStreetMap contributors, SRTM | © OpenTopoMap (CC-BY-SA)"
    ),
    SATELLITE(
        id = "satellite",
        title = "Satellite",
        subtitle = "Aerial imagery with roads & place boundaries",
        attribution = "Imagery © Esri, Maxar, Earthstar Geographics"
    );

    val isLightBasemap: Boolean
        get() = this == BRIGHT || this == STREET

    companion object {
        fun fromId(id: String?): MapLayerStyle =
            entries.firstOrNull { it.id == id } ?: DARK_TACTICAL
    }
}

enum class PlaceCategory(val id: String, val label: String) {
    ALL("all", "All"),
    FOOD("food", "Food"),
    SHOPS("shops", "Shops"),
    HEALTH("health", "Health"),
    FUEL("fuel", "Fuel"),
    BANKS("banks", "Banks"),
    HOTELS("hotels", "Hotels"),
    PUBLIC("public", "Services");

    companion object {
        fun fromOsmTags(
            amenity: String?,
            shop: String?,
            tourism: String?,
            healthcare: String?,
            osmClass: String? = null
        ): PlaceCategory {
            val a = amenity.orEmpty().lowercase()
            val s = shop.orEmpty().lowercase()
            val t = tourism.orEmpty().lowercase()
            val h = healthcare.orEmpty().lowercase()
            val c = osmClass.orEmpty().lowercase()

            return when {
                a in setOf("restaurant", "cafe", "fast_food", "bakery", "bar", "pub", "food_court", "ice_cream", "coffee_shop") ||
                    s in setOf("bakery", "coffee", "tea", "pastry", "confectionery") ||
                    c in setOf("food_and_drink", "restaurant", "cafe", "fast_food") -> FOOD
                a in setOf("hospital", "clinic", "pharmacy", "doctors", "dentist", "veterinary") ||
                    h.isNotBlank() ||
                    c in setOf("hospital", "pharmacy", "clinic", "doctor", "dentist") -> HEALTH
                a in setOf("fuel", "charging_station", "car_wash", "car_repair", "parking") ||
                    c in setOf("fuel", "parking") -> FUEL
                a in setOf("bank", "atm", "bureau_de_change") ||
                    c in setOf("bank", "atm") -> BANKS
                t in setOf("hotel", "motel", "hostel", "guest_house", "resort", "apartment", "chalet") ||
                    c in setOf("lodging", "hotel") -> HOTELS
                s.isNotBlank() || a in setOf("marketplace", "vending_machine") ||
                    c in setOf("shop", "grocery", "supermarket", "mall", "convenience") -> SHOPS
                else -> PUBLIC
            }
        }
    }
}

data class MapPlace(
    val id: String,
    val name: String,
    val category: PlaceCategory,
    val subType: String,
    val latitude: Double,
    val longitude: Double,
    val address: String = "",
    val openingHours: String = "",
    val phone: String = "",
    val website: String = "",
    val source: String = "OpenStreetMap"
)

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val callsign: String = "",
    val photoUrl: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class PublicProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val callsign: String = "",
    val photoUrl: String = "",
    val appOnline: Boolean = false,
    @ServerTimestamp val lastSeenAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomDirectoryEntry(
    @DocumentId val id: String = "",
    val roomId: String = "",
    val ownerId: String = "",
    val name: String = "",
    val joinCode: String = "",
    val status: String = RoomStatus.ACTIVE.raw,
    val voiceMode: String = VoiceMode.PTT.raw,
    val memberUids: List<String> = emptyList(),
    val memberCount: Long = 1L,
    val passwordProtected: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedStatus: RoomStatus get() = RoomStatus.fromRaw(status)
    val parsedVoiceMode: VoiceMode get() = VoiceMode.fromRaw(voiceMode)
}

@Keep
@IgnoreExtraProperties
data class Room(
    @DocumentId val id: String = "",
    val ownerId: String = "",
    val name: String = "",
    val joinCode: String = "",
    val status: String = RoomStatus.ACTIVE.raw,
    val voiceMode: String = VoiceMode.PTT.raw,
    val passwordProtected: Boolean = false,
    val activeSpeakerUid: String = "",
    val activeSpeakerName: String = "",
    val activeSpeakerPhotoUrl: String = "",
    val speakerAcquiredAt: Timestamp? = null,
    val memberUids: List<String> = emptyList(),
    val memberCount: Long = 1L,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedStatus: RoomStatus get() = RoomStatus.fromRaw(status)
    val parsedVoiceMode: VoiceMode get() = VoiceMode.fromRaw(voiceMode)
}

@Keep
@IgnoreExtraProperties
data class RoomInvite(
    @DocumentId val id: String = "",
    val roomId: String = "",
    val roomName: String = "",
    val ownerId: String = "",
    val status: String = RoomStatus.ACTIVE.raw,
    val passwordProtected: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class RoomMember(
    @DocumentId val id: String = "",
    val userId: String = "",
    val roomId: String = "",
    val displayName: String = "",
    val callsign: String = "",
    val photoUrl: String = "",
    val role: String = "member",
    val appOnline: Boolean = true,
    val inRoomOnline: Boolean = true,
    @ServerTimestamp val lastHeartbeatAt: Timestamp? = null,
    val voiceStatus: String = VoiceConnectionStatus.DISCONNECTED.raw,
    val networkQuality: String = NetworkQuality.UNKNOWN.raw,
    val speaking: Boolean = false,
    val micMuted: Boolean = true,
    val micPermissionGranted: Boolean = false,
    val sharingLocation: Boolean = false,
    val hasLocation: Boolean = false,
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitudeMeters: Double = 0.0,
    val headingDeg: Double = 0.0,
    val accuracyMeters: Double = 0.0,
    val lastLocationAt: Timestamp? = null,
    val reactionEmoji: String = "",
    val reactionUpdatedAt: Timestamp? = null,
    val memberUids: List<String> = emptyList(),
    val roomStatus: String = RoomStatus.ACTIVE.raw,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    val parsedVoiceStatus: VoiceConnectionStatus get() = VoiceConnectionStatus.fromRaw(voiceStatus)
    val parsedNetworkQuality: NetworkQuality get() = NetworkQuality.fromRaw(networkQuality)
    val ownerRole: Boolean get() = role == "owner"

    /** True only when member has explicitly marked presence in-room AND heartbeat is fresh. */
    fun currentlyOnlineInRoom(nowMs: Long = System.currentTimeMillis()): Boolean {
        val hbMs = lastHeartbeatAt?.toDate()?.time
        return inRoomOnline && roomStatus == RoomStatus.ACTIVE.raw && PresenceEvaluator.isFresh(hbMs, nowMs)
    }

    /** True only when device is online in-room AND WebRTC peer voice is live/connected. */
    fun currentlyConnectedToVoice(nowMs: Long = System.currentTimeMillis()): Boolean {
        return currentlyOnlineInRoom(nowMs) && parsedVoiceStatus == VoiceConnectionStatus.CONNECTED
    }

    /** True only when user explicitly consented to sharing AND has a valid GPS fix. */
    fun currentlySharingLocation(): Boolean = sharingLocation && hasLocation
}

@Keep
@IgnoreExtraProperties
data class WebRtcSignal(
    @DocumentId val id: String = "",
    val roomId: String = "",
    val senderUid: String = "",
    val targetUid: String = "",
    val type: String = SignalType.ICE.raw,
    val sdp: String = "",
    val sdpMid: String = "",
    val sdpMLineIndex: Long = 0L,
    val candidate: String = "",
    val sessionId: String = "",
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    val parsedType: SignalType get() = SignalType.fromRaw(type)
}

@Keep
@IgnoreExtraProperties
data class ChatMessage(
    @DocumentId val id: String = "",
    val roomId: String = "",
    val senderUid: String = "",
    val senderName: String = "",
    val senderCallsign: String = "",
    val senderPhotoUrl: String = "",
    val text: String = "",
    val memberUids: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
)

data class GpsLocation(
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Double,
    val headingDeg: Double,
    val accuracyMeters: Double
)

data class PeerVoiceState(
    val uid: String,
    val connectionStatus: VoiceConnectionStatus,
    val networkQuality: NetworkQuality,
    val rttMs: Int? = null,
    val audioLevel: Float = 0f
)
