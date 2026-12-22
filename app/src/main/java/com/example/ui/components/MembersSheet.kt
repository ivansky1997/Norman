package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOff
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.RoomMember
import com.example.data.presence.PresenceEvaluator

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MembersBottomSheet(
    roomName: String,
    joinCode: String,
    members: List<RoomMember>,
    myUid: String,
    nowEpochMs: Long,
    onlineCount: Int,
    gpsSharingCount: Int,
    isOwner: Boolean,
    onLeaveRoom: () -> Unit,
    onCloseRoom: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        MembersPanelContent(
            roomName = roomName,
            joinCode = joinCode,
            members = members,
            myUid = myUid,
            nowEpochMs = nowEpochMs,
            onlineCount = onlineCount,
            gpsSharingCount = gpsSharingCount,
            isOwner = isOwner,
            onLeaveRoom = onLeaveRoom,
            onCloseRoom = onCloseRoom,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
        )
    }
}

@Composable
fun MembersPanelContent(
    roomName: String,
    joinCode: String,
    members: List<RoomMember>,
    myUid: String,
    nowEpochMs: Long,
    onlineCount: Int,
    gpsSharingCount: Int,
    isOwner: Boolean,
    onLeaveRoom: () -> Unit,
    onCloseRoom: () -> Unit,
    modifier: Modifier = Modifier
) {
    val onlineMembers = members.filter { it.currentlyOnlineInRoom(nowEpochMs) }
    val offlineMembers = members.filter { !it.currentlyOnlineInRoom(nowEpochMs) }

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = roomName,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Code $joinCode • $onlineCount online • ${members.size} joined",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
        }

        // Concise summary pills sized so nothing truncates on compact phones
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            PresenceSummaryPill(
                label = "$onlineCount Online",
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f)
            )
            PresenceSummaryPill(
                label = "$gpsSharingCount GPS",
                color = MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.weight(1f)
            )
            PresenceSummaryPill(
                label = "${members.size} Joined",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
        }

        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
        ) {
            if (onlineMembers.isNotEmpty()) {
                item(key = "header_online") {
                    Text(
                        text = "ONLINE (${onlineMembers.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                items(onlineMembers, key = { it.userId }) { member ->
                    MemberStatusRow(
                        member = member,
                        nowEpochMs = nowEpochMs,
                        isSelf = member.userId == myUid
                    )
                }
            }
            if (offlineMembers.isNotEmpty()) {
                item(key = "header_offline") {
                    Text(
                        text = "AWAY / OFFLINE (${offlineMembers.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                items(offlineMembers, key = { "off_${it.userId}" }) { member ->
                    MemberStatusRow(
                        member = member,
                        nowEpochMs = nowEpochMs,
                        isSelf = member.userId == myUid
                    )
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedButton(
                onClick = onLeaveRoom,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("leave_room_button")
            ) {
                Text("Leave Room")
            }
            if (isOwner) {
                OutlinedButton(
                    onClick = onCloseRoom,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("close_room_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Close Room")
                }
            }
        }
    }
}

@Composable
private fun PresenceSummaryPill(
    label: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier.border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun MemberStatusRow(
    member: RoomMember,
    nowEpochMs: Long,
    isSelf: Boolean
) {
    val isOnlineInRoom = member.currentlyOnlineInRoom(nowEpochMs)
    val presenceColor = if (isOnlineInRoom) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outline
    }
    val lastHbLabel = PresenceEvaluator.formatRelativeTime(member.lastHeartbeatAt?.toDate()?.time, nowEpochMs)
    val lastGpsLabel = PresenceEvaluator.formatRelativeTime(member.lastLocationAt?.toDate()?.time, nowEpochMs)

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(14.dp)
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Box {
                MemberAvatar(
                    displayName = member.displayName,
                    photoUrl = member.photoUrl,
                    size = 40.dp
                )
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(11.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(2.dp)
                        .clip(CircleShape)
                        .background(presenceColor)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = buildString {
                            append(member.displayName)
                            if (member.callsign.isNotBlank()) append(" [${member.callsign}]")
                            if (isSelf) append(" (You)")
                        },
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isOnlineInRoom) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (member.ownerRole) {
                        Text(
                            text = "HOST",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (member.reactionEmoji.isNotBlank()) {
                        Text(text = member.reactionEmoji)
                    }
                }
                Text(
                    text = if (isOnlineInRoom) "Online • $lastHbLabel" else "Offline • $lastHbLabel",
                    style = MaterialTheme.typography.labelSmall,
                    color = presenceColor
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (member.currentlySharingLocation()) Icons.Outlined.LocationOn
                        else Icons.Outlined.LocationOff,
                        contentDescription = if (member.currentlySharingLocation()) "Sharing GPS" else "GPS paused",
                        tint = if (member.currentlySharingLocation()) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = if (member.currentlySharingLocation()) "GPS active • $lastGpsLabel"
                        else if (member.hasLocation) "GPS paused • $lastGpsLabel"
                        else "GPS off",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (member.currentlySharingLocation()) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
