package com.example.data.repository

import android.content.Context
import android.util.Log
import com.example.R
import com.example.data.firebase.OperationType
import com.example.data.firebase.handleFirestoreError
import com.example.data.model.ChatMessage
import com.example.data.model.GpsLocation
import com.example.data.model.NetworkQuality
import com.example.data.model.Room
import com.example.data.model.RoomDirectoryEntry
import com.example.data.model.RoomInvite
import com.example.data.model.RoomMember
import com.example.data.model.RoomStatus
import com.example.data.model.SignalType
import com.example.data.model.UserProfile
import com.example.data.model.VoiceConnectionStatus
import com.example.data.model.VoiceMode
import com.example.data.model.WebRtcSignal
import com.google.firebase.Firebase
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.security.SecureRandom

class RoomlyRepository(
    private val db: FirebaseFirestore,
    private val auth: FirebaseAuth = Firebase.auth
) {
    constructor(context: Context) : this(
        FirebaseFirestore.getInstance(
            context.applicationContext.getString(R.string.firestore_database_id)
        )
    )

    private val random = SecureRandom()

    private fun requireUserId(): String =
        auth.currentUser?.uid
            ?: throw IllegalStateException("You must be signed in with Google to access ROOMLY.")

    private fun generateJoinCode(length: Int = 6): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(length) {
            repeat(length) {
                append(alphabet[random.nextInt(alphabet.length)])
            }
        }
    }

    /** Computes lowercase hex SHA-256 proof scoped to roomId + joinCode so plaintext passwords are never stored. */
    private fun computePasswordProofHash(roomId: String, joinCode: String, rawPassword: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$roomId:$joinCode:$rawPassword".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    suspend fun ensureUserProfile(user: FirebaseUser): Result<Unit> {
        val uid = user.uid
        val path = "users/$uid"
        return try {
            val docRef = db.collection("users").document(uid)
            val publicRef = db.collection("public_profiles").document(uid)
            val snapshot = docRef.get().await()
            val fallbackName = (user.displayName?.takeIf { it.isNotBlank() }
                ?: user.email?.substringBefore("@") ?: "Operator").take(80)
            val fallbackPhoto = user.photoUrl?.toString()?.take(1024).orEmpty()

            if (!snapshot.exists()) {
                val payload = mapOf(
                    "userId" to uid,
                    "displayName" to fallbackName,
                    "callsign" to "",
                    "photoUrl" to fallbackPhoto,
                    "createdAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                val publicPayload = mapOf(
                    "userId" to uid,
                    "displayName" to fallbackName,
                    "callsign" to "",
                    "photoUrl" to fallbackPhoto,
                    "appOnline" to true,
                    "lastSeenAt" to FieldValue.serverTimestamp(),
                    "updatedAt" to FieldValue.serverTimestamp()
                )
                db.runBatch { batch ->
                    batch.set(docRef, payload)
                    batch.set(publicRef, publicPayload)
                }.await()
            } else {
                // Preserve user-uploaded cloud avatar & custom display name across restarts!
                val currentName = snapshot.getString("displayName")?.takeIf { it.isNotBlank() } ?: fallbackName
                val currentCallsign = snapshot.getString("callsign").orEmpty()
                val currentPhoto = snapshot.getString("photoUrl")?.takeIf { it.isNotBlank() } ?: fallbackPhoto

                val pubSnap = publicRef.get().await()
                if (!pubSnap.exists()) {
                    publicRef.set(
                        mapOf(
                            "userId" to uid,
                            "displayName" to currentName,
                            "callsign" to currentCallsign,
                            "photoUrl" to currentPhoto,
                            "appOnline" to true,
                            "lastSeenAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                } else {
                    publicRef.update(
                        mapOf(
                            "displayName" to currentName,
                            "callsign" to currentCallsign,
                            "photoUrl" to currentPhoto,
                            "appOnline" to true,
                            "lastSeenAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    ).await()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    fun observeUserProfile(currentUserId: String): Flow<UserProfile?> = flow {
        val path = "users/$currentUserId"
        emitAll(
            db.collection("users").document(currentUserId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(UserProfile::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val fe = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fe == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUserId) {
                        handleFirestoreError(fe ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    suspend fun updateAppPresence(appOnline: Boolean): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.success(Unit)
        val path = "public_profiles/$uid"
        return try {
            val publicRef = db.collection("public_profiles").document(uid)
            val snap = publicRef.get().await()
            // Bail out if user signed out while the read was in flight
            if (auth.currentUser?.uid != uid) return Result.success(Unit)

            if (!snap.exists()) {
                if (!appOnline) return Result.success(Unit)
                val (displayName, callsign, photoUrl) = loadSelfProfileSnapshot(uid)
                if (auth.currentUser?.uid != uid) return Result.success(Unit)
                publicRef.set(
                    mapOf(
                        "userId" to uid,
                        "displayName" to displayName,
                        "callsign" to callsign,
                        "photoUrl" to photoUrl,
                        "appOnline" to true,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            } else {
                publicRef.update(
                    mapOf(
                        "appOnline" to appOnline,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (auth.currentUser?.uid == uid) {
                handleFirestoreError(e, OperationType.UPDATE, path)
            }
            Result.failure(e)
        }
    }

    suspend fun updateMyProfile(
        displayName: String,
        callsign: String,
        photoUrl: String?
    ): Result<Unit> {
        val cleanName = displayName.trim().take(80)
        val cleanCallsign = callsign.trim().take(24)
        if (cleanName.isBlank()) {
            return Result.failure(IllegalArgumentException("Display name cannot be empty."))
        }
        return try {
            val uid = requireUserId()
            val userRef = db.collection("users").document(uid)
            val publicRef = db.collection("public_profiles").document(uid)

            val existingPhoto = userRef.get().await().getString("photoUrl").orEmpty()
            val finalPhoto = (photoUrl?.takeIf { it.isNotBlank() } ?: existingPhoto).take(1024)

            // Reject local device paths explicitly so other devices never receive broken URIs
            if (finalPhoto.startsWith("content://") || finalPhoto.startsWith("file://")) {
                return Result.failure(IllegalArgumentException("Profile photo must be uploaded to cloud storage first."))
            }

            // Propagate updated profile & avatar URL to all rooms this user belongs to
            val myRoomsSnap = db.collection("rooms")
                .whereArrayContains("memberUids", uid)
                .get()
                .await()

            db.runBatch { batch ->
                batch.update(
                    userRef,
                    mapOf(
                        "displayName" to cleanName,
                        "callsign" to cleanCallsign,
                        "photoUrl" to finalPhoto,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    publicRef,
                    mapOf(
                        "displayName" to cleanName,
                        "callsign" to cleanCallsign,
                        "photoUrl" to finalPhoto,
                        "appOnline" to true,
                        "lastSeenAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                myRoomsSnap.documents.forEach { roomDoc ->
                    if (roomDoc.getString("status") == RoomStatus.ACTIVE.raw) {
                        batch.update(
                            roomDoc.reference.collection("members").document(uid),
                            mapOf(
                                "displayName" to cleanName,
                                "callsign" to cleanCallsign,
                                "photoUrl" to finalPhoto,
                                "updatedAt" to FieldValue.serverTimestamp()
                            )
                        )
                    }
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, "users/${auth.currentUser?.uid}")
            Result.failure(e)
        }
    }

    fun observeMyRooms(currentUserId: String): Flow<List<Room>> = flow {
        require(currentUserId.isNotBlank()) { "Authenticated UID required." }
        val path = "rooms"
        emitAll(
            db.collection(path)
                .whereArrayContains("memberUids", currentUserId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(Room::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareBy<Room> { it.parsedStatus != RoomStatus.ACTIVE }
                                .thenByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                        )
                }
                .catch { error ->
                    val fe = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fe == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUserId) {
                        handleFirestoreError(fe ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    /** Real-time cross-device discoverable directory of all active cloud rooms. */
    fun observeDiscoverableRooms(currentUserId: String): Flow<List<RoomDirectoryEntry>> = flow {
        require(currentUserId.isNotBlank()) { "Authenticated UID required." }
        val path = "room_directory"
        emitAll(
            db.collection(path)
                .whereEqualTo("status", RoomStatus.ACTIVE.raw)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(RoomDirectoryEntry::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedByDescending { it.updatedAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fe = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fe == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUserId) {
                        handleFirestoreError(fe ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeRoom(roomId: String, currentUserId: String): Flow<Room?> = flow {
        val path = "rooms/$roomId"
        emitAll(
            db.collection("rooms").document(roomId)
                .snapshots()
                .map { snapshot ->
                    if (snapshot.exists()) {
                        snapshot.toObject(Room::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                    } else null
                }
                .catch { error ->
                    val fe = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fe == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUserId) {
                        handleFirestoreError(fe ?: error, OperationType.GET, path)
                    }
                    throw error
                }
        )
    }

    fun observeRoomMembers(roomId: String, currentUserId: String): Flow<List<RoomMember>> = flow {
        val path = "rooms/$roomId/members"
        emitAll(
            db.collection("rooms").document(roomId).collection("members")
                .whereArrayContains("memberUids", currentUserId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(RoomMember::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedWith(
                            compareByDescending<RoomMember> { it.inRoomOnline }
                                .thenByDescending { it.ownerRole }
                                .thenBy { it.displayName.lowercase() }
                        )
                }
                .catch { error ->
                    val fe = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fe == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUserId) {
                        handleFirestoreError(fe ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    fun observeRoomMessages(roomId: String, currentUserId: String): Flow<List<ChatMessage>> = flow {
        val path = "rooms/$roomId/messages"
        emitAll(
            db.collection("rooms").document(roomId).collection("messages")
                .whereArrayContains("memberUids", currentUserId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(ChatMessage::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fe = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fe == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUserId) {
                        handleFirestoreError(fe ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    suspend fun sendChatMessage(roomId: String, rawText: String): Result<Unit> {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Message cannot be empty."))
        }
        if (trimmed.length > 1000) {
            return Result.failure(IllegalArgumentException("Message must be 1,000 characters or fewer."))
        }
        val path = "rooms/$roomId/messages"
        return try {
            val uid = requireUserId()
            val roomSnap = db.collection("rooms").document(roomId).get().await()
            val room = roomSnap.toObject(Room::class.java)
                ?: return Result.failure(IllegalStateException("Room no longer exists."))
            if (room.parsedStatus != RoomStatus.ACTIVE) {
                return Result.failure(IllegalStateException("This room has been closed."))
            }
            if (uid !in room.memberUids) {
                return Result.failure(IllegalStateException("You are no longer a member of this room."))
            }

            val (displayName, callsign, photoUrl) = loadSelfProfileSnapshot(uid)
            val safeName = displayName.trim().ifBlank { "Operator" }.take(80)
            val safeCallsign = callsign.trim().take(24)
            val safePhoto = photoUrl.trim().take(1024)

            val payload = mapOf(
                "roomId" to roomId,
                "senderUid" to uid,
                "senderName" to safeName,
                "senderCallsign" to safeCallsign,
                "senderPhotoUrl" to safePhoto,
                "text" to trimmed,
                "memberUids" to room.memberUids,
                "createdAt" to FieldValue.serverTimestamp()
            )
            db.collection("rooms").document(roomId)
                .collection("messages")
                .add(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteChatMessage(roomId: String, messageId: String): Result<Unit> {
        val path = "rooms/$roomId/messages/$messageId"
        return try {
            requireUserId()
            db.collection("rooms").document(roomId)
                .collection("messages").document(messageId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    fun observeIncomingSignals(roomId: String, currentUserId: String): Flow<List<WebRtcSignal>> = flow {
        val path = "rooms/$roomId/signals"
        emitAll(
            db.collection("rooms").document(roomId).collection("signals")
                .whereEqualTo("targetUid", currentUserId)
                .snapshots()
                .map { snapshot ->
                    snapshot.toObjects(WebRtcSignal::class.java, DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                        .sortedBy { it.createdAt?.toDate()?.time ?: 0L }
                }
                .catch { error ->
                    val fe = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (fe == null && error is CancellationException) throw error
                    if (auth.currentUser?.uid == currentUserId) {
                        handleFirestoreError(fe ?: error, OperationType.LIST, path)
                    }
                    throw error
                }
        )
    }

    private suspend fun loadSelfProfileSnapshot(uid: String): Triple<String, String, String> {
        val user = auth.currentUser
        val fallbackName = (user?.displayName?.takeIf { it.isNotBlank() }
            ?: user?.email?.substringBefore("@") ?: "Operator").take(80)
        val fallbackPhoto = user?.photoUrl?.toString()?.take(1024).orEmpty()
        return try {
            val snap = db.collection("users").document(uid).get().await()
            val name = snap.getString("displayName")?.takeIf { it.isNotBlank() } ?: fallbackName
            val callsign = snap.getString("callsign").orEmpty()
            val photo = snap.getString("photoUrl")?.takeIf { it.isNotBlank() } ?: fallbackPhoto
            Triple(name, callsign, photo)
        } catch (_: Exception) {
            Triple(fallbackName, "", fallbackPhoto)
        }
    }

    suspend fun createRoom(
        roomName: String,
        voiceMode: VoiceMode,
        rawPassword: String,
        micPermissionGranted: Boolean
    ): Result<Room> {
        val cleanName = roomName.trim()
        val cleanPassword = rawPassword.trim()
        if (cleanName.length !in 2..60) {
            return Result.failure(IllegalArgumentException("Room name must be between 2 and 60 characters."))
        }
        if (cleanPassword.isNotEmpty() && cleanPassword.length < 4) {
            return Result.failure(IllegalArgumentException("Room password must be at least 4 characters (or leave empty for open join)."))
        }
        return try {
            val uid = requireUserId()
            val (displayName, callsign, photoUrl) = loadSelfProfileSnapshot(uid)
            val passwordProtected = cleanPassword.isNotEmpty()

            val roomRef = db.collection("rooms").document()
            val roomId = roomRef.id
            val joinCode = generateJoinCode()
            val inviteRef = db.collection("room_invites").document(joinCode)
            val dirRef = db.collection("room_directory").document(roomId)
            val memberRef = roomRef.collection("members").document(uid)
            val memberUids = listOf(uid)

            val roomData = mapOf(
                "ownerId" to uid,
                "name" to cleanName,
                "joinCode" to joinCode,
                "status" to RoomStatus.ACTIVE.raw,
                "voiceMode" to voiceMode.raw,
                "passwordProtected" to passwordProtected,
                "activeSpeakerUid" to "",
                "activeSpeakerName" to "",
                "activeSpeakerPhotoUrl" to "",
                "memberUids" to memberUids,
                "memberCount" to 1L,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val directoryData = mapOf(
                "roomId" to roomId,
                "ownerId" to uid,
                "name" to cleanName,
                "joinCode" to joinCode,
                "status" to RoomStatus.ACTIVE.raw,
                "voiceMode" to voiceMode.raw,
                "memberUids" to memberUids,
                "memberCount" to 1L,
                "passwordProtected" to passwordProtected,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val inviteData = mapOf(
                "roomId" to roomId,
                "roomName" to cleanName,
                "ownerId" to uid,
                "status" to RoomStatus.ACTIVE.raw,
                "passwordProtected" to passwordProtected,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            val memberData = mapOf(
                "userId" to uid,
                "roomId" to roomId,
                "displayName" to displayName,
                "callsign" to callsign,
                "photoUrl" to photoUrl,
                "role" to "owner",
                "appOnline" to true,
                "inRoomOnline" to true,
                "lastHeartbeatAt" to FieldValue.serverTimestamp(),
                "voiceStatus" to VoiceConnectionStatus.CONNECTING.raw,
                "networkQuality" to NetworkQuality.UNKNOWN.raw,
                "speaking" to false,
                "micMuted" to (voiceMode == VoiceMode.PTT),
                "micPermissionGranted" to micPermissionGranted,
                "sharingLocation" to false,
                "hasLocation" to false,
                "latitude" to 0.0,
                "longitude" to 0.0,
                "altitudeMeters" to 0.0,
                "headingDeg" to 0.0,
                "accuracyMeters" to 0.0,
                "reactionEmoji" to "",
                "memberUids" to memberUids,
                "roomStatus" to RoomStatus.ACTIVE.raw,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            db.runBatch { batch ->
                batch.set(inviteRef, inviteData)
                batch.set(roomRef, roomData)
                batch.set(dirRef, directoryData)
                if (passwordProtected) {
                    val proofHash = computePasswordProofHash(roomId, joinCode, cleanPassword)
                    batch.set(
                        roomRef.collection("security").document("access"),
                        mapOf(
                            "roomId" to roomId,
                            "ownerId" to uid,
                            "proofHash" to proofHash,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.set(memberRef, memberData)
            }.await()

            Result.success(
                Room(
                    id = roomId,
                    ownerId = uid,
                    name = cleanName,
                    joinCode = joinCode,
                    status = RoomStatus.ACTIVE.raw,
                    voiceMode = voiceMode.raw,
                    passwordProtected = passwordProtected,
                    memberUids = memberUids,
                    memberCount = 1L
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, "rooms")
            Result.failure(e)
        }
    }

    suspend fun joinRoomByCode(
        rawCode: String,
        rawPassword: String,
        micPermissionGranted: Boolean
    ): Result<String> {
        val code = rawCode.trim().uppercase()
        if (!code.matches(Regex("^[A-Z0-9]{6,12}$"))) {
            return Result.failure(IllegalArgumentException("Enter a valid 6–12 character room code."))
        }
        return try {
            val uid = requireUserId()
            val (displayName, callsign, photoUrl) = loadSelfProfileSnapshot(uid)

            val inviteSnap = db.collection("room_invites").document(code).get().await()
            if (!inviteSnap.exists()) {
                return Result.failure(IllegalArgumentException("Room code \"$code\" was not found."))
            }
            val invite = inviteSnap.toObject(RoomInvite::class.java)
                ?: return Result.failure(IllegalArgumentException("Invalid invite record."))
            if (invite.status != RoomStatus.ACTIVE.raw) {
                return Result.failure(IllegalStateException("This room has been closed."))
            }

            // Read directory entry for room membership capacity and lock flag (safe for non-members)
            val dirRef = db.collection("room_directory").document(invite.roomId)
            val dirSnap = dirRef.get().await()
            val dirEntry = dirSnap.toObject(RoomDirectoryEntry::class.java)
                ?: return Result.failure(IllegalStateException("Room listing unavailable."))
            if (dirEntry.parsedStatus != RoomStatus.ACTIVE) {
                return Result.failure(IllegalStateException("This room is closed."))
            }
            if (dirEntry.passwordProtected && rawPassword.isBlank()) {
                return Result.failure(IllegalArgumentException("Password required to join \"${dirEntry.name}\"."))
            }

            val roomRef = db.collection("rooms").document(invite.roomId)

            // If user is already a member, allow immediate re-entry
            if (uid in dirEntry.memberUids) {
                return Result.success(invite.roomId)
            }

            if (dirEntry.memberUids.size >= 20) {
                return Result.failure(IllegalStateException("Room is full (max 20 participants)."))
            }

            val existingMemberUids = dirEntry.memberUids.distinct()
            val newMemberUids = (existingMemberUids + uid).distinct()
            val selfMemberRef = roomRef.collection("members").document(uid)
            val selfMemberData = mapOf(
                "userId" to uid,
                "roomId" to invite.roomId,
                "displayName" to displayName,
                "callsign" to callsign,
                "photoUrl" to photoUrl,
                "role" to if (dirEntry.ownerId == uid) "owner" else "member",
                "appOnline" to true,
                "inRoomOnline" to true,
                "lastHeartbeatAt" to FieldValue.serverTimestamp(),
                "voiceStatus" to VoiceConnectionStatus.CONNECTING.raw,
                "networkQuality" to NetworkQuality.UNKNOWN.raw,
                "speaking" to false,
                "micMuted" to (dirEntry.parsedVoiceMode == VoiceMode.PTT),
                "micPermissionGranted" to micPermissionGranted,
                "sharingLocation" to false,
                "hasLocation" to false,
                "latitude" to 0.0,
                "longitude" to 0.0,
                "altitudeMeters" to 0.0,
                "headingDeg" to 0.0,
                "accuracyMeters" to 0.0,
                "reactionEmoji" to "",
                "memberUids" to newMemberUids,
                "roomStatus" to RoomStatus.ACTIVE.raw,
                "createdAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )

            db.runBatch { batch ->
                if (dirEntry.passwordProtected) {
                    val proofHash = computePasswordProofHash(invite.roomId, code, rawPassword.trim())
                    batch.set(
                        roomRef.collection("join_attempts").document(uid),
                        mapOf(
                            "userId" to uid,
                            "proofHash" to proofHash,
                            "createdAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
                batch.update(
                    roomRef,
                    mapOf(
                        "memberUids" to newMemberUids,
                        "memberCount" to newMemberUids.size.toLong(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    dirRef,
                    mapOf(
                        "memberUids" to newMemberUids,
                        "memberCount" to newMemberUids.size.toLong(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.set(selfMemberRef, selfMemberData)
                existingMemberUids.forEach { existingUid ->
                    batch.update(
                        roomRef.collection("members").document(existingUid),
                        mapOf(
                            "memberUids" to newMemberUids,
                            "roomStatus" to RoomStatus.ACTIVE.raw,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()

            Result.success(invite.roomId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            handleFirestoreError(e, OperationType.WRITE, "room_invites/$code")
            val msg = if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                "Incorrect room password or unauthorized join."
            } else {
                e.localizedMessage ?: "Failed to join room."
            }
            Result.failure(IllegalStateException(msg, e))
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, "room_invites/$code")
            Result.failure(e)
        }
    }

    suspend fun leaveRoom(roomId: String): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            val uid = requireUserId()
            val roomRef = db.collection("rooms").document(roomId)
            val snap = roomRef.get().await()
            if (!snap.exists()) return Result.success(Unit)
            val room = snap.toObject(Room::class.java) ?: return Result.success(Unit)
            if (room.ownerId == uid) {
                return closeRoom(roomId, room.joinCode, room.memberUids)
            }
            if (uid !in room.memberUids || room.parsedStatus != RoomStatus.ACTIVE) {
                return Result.success(Unit)
            }
            val remainingUids = room.memberUids.filter { it != uid }
            val roomUpdates = mutableMapOf<String, Any>(
                "memberUids" to remainingUids,
                "memberCount" to remainingUids.size.toLong(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (room.activeSpeakerUid == uid) {
                roomUpdates["activeSpeakerUid"] = ""
                roomUpdates["activeSpeakerName"] = ""
                roomUpdates["activeSpeakerPhotoUrl"] = ""
            }
            db.runBatch { batch ->
                batch.update(roomRef, roomUpdates)
                batch.update(
                    db.collection("room_directory").document(roomId),
                    mapOf(
                        "memberUids" to remainingUids,
                        "memberCount" to remainingUids.size.toLong(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.delete(roomRef.collection("members").document(uid))
                remainingUids.forEach { otherUid ->
                    batch.update(
                        roomRef.collection("members").document(otherUid),
                        mapOf(
                            "memberUids" to remainingUids,
                            "roomStatus" to RoomStatus.ACTIVE.raw,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: FirebaseFirestoreException) {
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                e.code == FirebaseFirestoreException.Code.NOT_FOUND
            ) {
                Result.success(Unit)
            } else {
                handleFirestoreError(e, OperationType.UPDATE, path)
                Result.failure(e)
            }
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun closeRoom(roomId: String, joinCode: String, memberUids: List<String>): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            requireUserId()
            val roomRef = db.collection("rooms").document(roomId)
            val inviteRef = db.collection("room_invites").document(joinCode)
            val dirRef = db.collection("room_directory").document(roomId)
            db.runBatch { batch ->
                batch.update(
                    roomRef,
                    mapOf(
                        "status" to RoomStatus.CLOSED.raw,
                        "activeSpeakerUid" to "",
                        "activeSpeakerName" to "",
                        "activeSpeakerPhotoUrl" to "",
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    dirRef,
                    mapOf(
                        "status" to RoomStatus.CLOSED.raw,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                batch.update(
                    inviteRef,
                    mapOf(
                        "status" to RoomStatus.CLOSED.raw,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                memberUids.forEach { memberUid ->
                    batch.update(
                        roomRef.collection("members").document(memberUid),
                        mapOf(
                            "memberUids" to memberUids,
                            "roomStatus" to RoomStatus.CLOSED.raw,
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    /**
     * Permanently deletes a room owned by the current user along with its invite,
     * directory listing, password hash, members, and owner-visible chat messages.
     *
     * Deletes companion/child documents individually/in small batches so a missing
     * or already-removed doc (which causes PERMISSION_DENIED when rules dereference
     * existing().ownerId) never aborts deletion of the room itself.
     */
    suspend fun deleteRoom(room: Room): Result<Unit> {
        val roomId = room.id
        if (roomId.isBlank()) {
            return Result.failure(IllegalArgumentException("Invalid room ID."))
        }
        val roomPath = "rooms/$roomId"
        return try {
            val uid = requireUserId()
            if (room.ownerId != uid) {
                return Result.failure(IllegalStateException("Only the room host can delete this room."))
            }
            val roomRef = db.collection("rooms").document(roomId)

            // 1. Delete subcollection docs BEFORE deleting rooms/{roomId} so rules checking
            //    exists(roomPath(roomId)) && get(roomPath(roomId)).data.ownerId == uid succeed.
            val msgDocs = runCatching {
                roomRef.collection("messages")
                    .whereArrayContains("memberUids", uid)
                    .get()
                    .await()
                    .documents
            }.getOrDefault(emptyList())
            deleteDocsBestEffort(msgDocs, roomId, "messages")

            val memberDocs = runCatching {
                roomRef.collection("members")
                    .whereArrayContains("memberUids", uid)
                    .get()
                    .await()
                    .documents
            }.getOrDefault(emptyList())
            deleteDocsBestEffort(memberDocs, roomId, "members")

            // 2. Delete password hash separately (if absent on legacy/migrated rooms,
            //    existing().ownerId triggers PERMISSION_DENIED on the delete rule).
            if (room.passwordProtected) {
                val securityPath = "rooms/$roomId/security/access"
                try {
                    roomRef.collection("security").document("access").delete().await()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: FirebaseFirestoreException) {
                    if (e.code != FirebaseFirestoreException.Code.NOT_FOUND &&
                        e.code != FirebaseFirestoreException.Code.PERMISSION_DENIED
                    ) {
                        handleFirestoreError(e, OperationType.DELETE, securityPath)
                    } else {
                        Log.w("RoomlyRepository", "Skipping $securityPath delete (${e.code})")
                    }
                }
            }

            // 3. Delete room_directory/{roomId} only if it exists and is owned by uid.
            //    (allow get on room_directory succeeds cleanly when the doc is missing.)
            val dirPath = "room_directory/$roomId"
            try {
                val dirRef = db.collection("room_directory").document(roomId)
                val dirSnap = dirRef.get().await()
                if (dirSnap.exists() && dirSnap.getString("ownerId") == uid) {
                    dirRef.delete().await()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("RoomlyRepository", "Skipping $dirPath delete: ${e.message}")
            }

            // 4. Delete room_invites/{joinCode} only if format is valid, exists, and owned by uid.
            val cleanJoinCode = room.joinCode.trim().uppercase()
            if (cleanJoinCode.matches(Regex("^[A-Z0-9]{6,12}$"))) {
                val invitePath = "room_invites/$cleanJoinCode"
                try {
                    val inviteRef = db.collection("room_invites").document(cleanJoinCode)
                    val inviteSnap = inviteRef.get().await()
                    if (inviteSnap.exists() && inviteSnap.getString("ownerId") == uid) {
                        inviteRef.delete().await()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("RoomlyRepository", "Skipping $invitePath delete: ${e.message}")
                }
            }

            // 5. Delete the room document itself last so MY ROOMS updates immediately.
            try {
                roomRef.delete().await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: FirebaseFirestoreException) {
                if (e.code == FirebaseFirestoreException.Code.NOT_FOUND) {
                    return Result.success(Unit)
                }
                handleFirestoreError(e, OperationType.DELETE, roomPath)
                return Result.failure(e)
            }

            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, roomPath)
            Result.failure(e)
        }
    }

    private suspend fun deleteDocsBestEffort(
        docs: List<DocumentSnapshot>,
        roomId: String,
        subcollection: String
    ) {
        docs.chunked(10).forEach { chunk ->
            try {
                db.runBatch { batch ->
                    chunk.forEach { batch.delete(it.reference) }
                }.await()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Fall back to individual deletes so a single already-deleted or
                // restricted doc never aborts cleanup of the remaining documents.
                chunk.forEach { doc ->
                    val docPath = "rooms/$roomId/$subcollection/${doc.id}"
                    try {
                        doc.reference.delete().await()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (fe: FirebaseFirestoreException) {
                        if (fe.code != FirebaseFirestoreException.Code.NOT_FOUND) {
                            Log.w("RoomlyRepository", "Skipping $docPath delete (${fe.code})")
                        }
                    }
                }
            }
        }
    }

    suspend fun setRoomVoiceMode(roomId: String, mode: VoiceMode): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            requireUserId()
            db.runBatch { batch ->
                batch.update(
                    db.collection("rooms").document(roomId),
                    mapOf("voiceMode" to mode.raw, "updatedAt" to FieldValue.serverTimestamp())
                )
                batch.update(
                    db.collection("room_directory").document(roomId),
                    mapOf("voiceMode" to mode.raw, "updatedAt" to FieldValue.serverTimestamp())
                )
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateRoomHeartbeat(
        roomId: String,
        appOnline: Boolean,
        inRoomOnline: Boolean
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.success(Unit)
        val path = "rooms/$roomId/members/$uid"
        return try {
            db.collection("rooms").document(roomId)
                .collection("members").document(uid)
                .update(
                    mapOf(
                        "appOnline" to appOnline,
                        "inRoomOnline" to inRoomOnline,
                        "lastHeartbeatAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                ).await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun acquireSpeakerFloor(roomId: String): Result<Boolean> {
        val path = "rooms/$roomId"
        return try {
            val uid = requireUserId()
            val (displayName, _, photoUrl) = loadSelfProfileSnapshot(uid)
            val roomRef = db.collection("rooms").document(roomId)

            val granted = db.runTransaction { tx ->
                val snap = tx.get(roomRef)
                val status = snap.getString("status") ?: RoomStatus.CLOSED.raw
                if (status != RoomStatus.ACTIVE.raw) return@runTransaction false
                val currentSpeaker = snap.getString("activeSpeakerUid").orEmpty()
                val acquiredAt = snap.getTimestamp("speakerAcquiredAt")
                val stale = acquiredAt != null && (System.currentTimeMillis() - acquiredAt.toDate().time) > 15_000L
                if (currentSpeaker.isEmpty() || currentSpeaker == uid || stale) {
                    tx.update(
                        roomRef,
                        mapOf(
                            "activeSpeakerUid" to uid,
                            "activeSpeakerName" to displayName,
                            "activeSpeakerPhotoUrl" to photoUrl,
                            "speakerAcquiredAt" to FieldValue.serverTimestamp(),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    true
                } else {
                    false
                }
            }.await()
            Result.success(granted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun releaseSpeakerFloor(roomId: String): Result<Unit> {
        val path = "rooms/$roomId"
        return try {
            val uid = requireUserId()
            val roomRef = db.collection("rooms").document(roomId)
            db.runTransaction { tx ->
                val snap = tx.get(roomRef)
                val currentSpeaker = snap.getString("activeSpeakerUid").orEmpty()
                val ownerId = snap.getString("ownerId").orEmpty()
                if (currentSpeaker == uid || ownerId == uid) {
                    tx.update(
                        roomRef,
                        mapOf(
                            "activeSpeakerUid" to "",
                            "activeSpeakerName" to "",
                            "activeSpeakerPhotoUrl" to "",
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMyVoiceState(
        roomId: String,
        voiceStatus: VoiceConnectionStatus? = null,
        networkQuality: NetworkQuality? = null,
        speaking: Boolean? = null,
        micMuted: Boolean? = null,
        micPermissionGranted: Boolean? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Unauthenticated"))
        val path = "rooms/$roomId/members/$uid"
        return try {
            val updates = mutableMapOf<String, Any>(
                "lastHeartbeatAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            voiceStatus?.let { updates["voiceStatus"] = it.raw }
            networkQuality?.let { updates["networkQuality"] = it.raw }
            speaking?.let { updates["speaking"] = it }
            micMuted?.let { updates["micMuted"] = it }
            micPermissionGranted?.let { updates["micPermissionGranted"] = it }

            db.collection("rooms").document(roomId)
                .collection("members").document(uid)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun updateMyLocation(
        roomId: String,
        sharing: Boolean,
        location: GpsLocation?
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Unauthenticated"))
        val path = "rooms/$roomId/members/$uid"
        return try {
            val updates = mutableMapOf<String, Any>(
                "sharingLocation" to sharing,
                "lastHeartbeatAt" to FieldValue.serverTimestamp(),
                "updatedAt" to FieldValue.serverTimestamp()
            )
            if (location != null) {
                updates["hasLocation"] = true
                updates["latitude"] = location.latitude.coerceIn(-90.0, 90.0)
                updates["longitude"] = location.longitude.coerceIn(-180.0, 180.0)
                updates["altitudeMeters"] = location.altitudeMeters.coerceIn(-1000.0, 100000.0)
                updates["headingDeg"] = location.headingDeg.coerceIn(-360.0, 360.0)
                updates["accuracyMeters"] = location.accuracyMeters.coerceIn(0.0, 100000.0)
                updates["lastLocationAt"] = FieldValue.serverTimestamp()
            }
            db.collection("rooms").document(roomId)
                .collection("members").document(uid)
                .update(updates)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendEmojiReaction(roomId: String, emoji: String): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Unauthenticated"))
        val path = "rooms/$roomId/members/$uid"
        return try {
            db.collection("rooms").document(roomId)
                .collection("members").document(uid)
                .update(
                    mapOf(
                        "reactionEmoji" to emoji.take(16),
                        "reactionUpdatedAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.UPDATE, path)
            Result.failure(e)
        }
    }

    suspend fun sendSignal(
        roomId: String,
        targetUid: String,
        type: SignalType,
        sessionId: String,
        sdp: String? = null,
        sdpMid: String? = null,
        sdpMLineIndex: Int? = null,
        candidate: String? = null
    ): Result<Unit> {
        val uid = auth.currentUser?.uid ?: return Result.failure(IllegalStateException("Unauthenticated"))
        val path = "rooms/$roomId/signals"
        return try {
            val payload = mapOf(
                "roomId" to roomId,
                "senderUid" to uid,
                "targetUid" to targetUid,
                "type" to type.raw,
                "sessionId" to sessionId.take(64),
                "sdp" to sdp?.take(24000),
                "sdpMid" to sdpMid?.take(128),
                "sdpMLineIndex" to sdpMLineIndex?.coerceIn(0, 16)?.toLong(),
                "candidate" to candidate?.take(4096),
                "createdAt" to FieldValue.serverTimestamp()
            ).filterValues { it != null }
            db.collection("rooms").document(roomId)
                .collection("signals")
                .add(payload)
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.CREATE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteSignal(roomId: String, signalId: String): Result<Unit> {
        val path = "rooms/$roomId/signals/$signalId"
        return try {
            requireUserId()
            db.collection("rooms").document(roomId)
                .collection("signals").document(signalId)
                .delete()
                .await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
