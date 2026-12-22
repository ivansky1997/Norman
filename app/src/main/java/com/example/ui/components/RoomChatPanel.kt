package com.example.ui.components

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.ChatMessage
import com.example.data.model.UiState
import com.example.data.presence.PresenceEvaluator

private data class ReactionOption(
    val emoji: String,
    val label: String,
    val key: String
)

private val QUICK_REACTIONS = listOf(
    ReactionOption("👍", "Thumbs up", "thumbs_up"),
    ReactionOption("☕", "Coffee", "coffee"),
    ReactionOption("📍", "Here", "pin"),
    ReactionOption("⚠️", "Alert", "alert"),
    ReactionOption("🫡", "Roger", "salute"),
    ReactionOption("🍔", "Food", "food"),
    ReactionOption("🍻", "Drinks", "drinks"),
    ReactionOption("🚗", "Driving", "car"),
    ReactionOption("❤️", "Love", "heart"),
    ReactionOption("😂", "Laugh", "laugh"),
    ReactionOption("🔥", "Fire", "fire"),
    ReactionOption("🎉", "Celebrate", "party")
)

private val ALL_REACTION_GROUPS = listOf(
    "Hangout & Break" to listOf(
        ReactionOption("☕", "Coffee", "coffee"),
        ReactionOption("🧋", "Milk tea", "boba"),
        ReactionOption("🍔", "Food", "food"),
        ReactionOption("🍕", "Pizza", "pizza"),
        ReactionOption("🍻", "Drinks", "drinks"),
        ReactionOption("🚗", "Driving", "car"),
        ReactionOption("🚶", "Walking", "walk"),
        ReactionOption("🏠", "Home", "home"),
        ReactionOption("🏢", "Work", "work")
    ),
    "Reactions" to listOf(
        ReactionOption("👍", "Thumbs up", "thumbs_up"),
        ReactionOption("❤️", "Love", "heart"),
        ReactionOption("😂", "Laugh", "laugh"),
        ReactionOption("🔥", "Fire", "fire"),
        ReactionOption("🎉", "Celebrate", "party"),
        ReactionOption("👏", "Clap", "clap"),
        ReactionOption("🙌", "Cheers", "hands"),
        ReactionOption("😎", "Cool", "cool")
    ),
    "Status & Alerts" to listOf(
        ReactionOption("📍", "Here", "pin"),
        ReactionOption("⚠️", "Alert", "alert"),
        ReactionOption("🫡", "Roger", "salute"),
        ReactionOption("🆘", "Help", "sos"),
        ReactionOption("⏱️", "On my way", "timer"),
        ReactionOption("✅", "OK", "ok"),
        ReactionOption("❓", "Question", "question"),
        ReactionOption("🌧️", "Rain", "rain")
    )
)

@Composable
fun RoomChatDock(
    messagesState: UiState<List<ChatMessage>>,
    myUid: String,
    isOwner: Boolean,
    isSending: Boolean,
    networkConnected: Boolean,
    nowEpochMs: Long,
    coordinatesLabel: String,
    onSendMessage: (String, () -> Unit) -> Unit,
    onDeleteMessage: (String) -> Unit,
    onSendReaction: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var showEmojiPicker by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable { mutableStateOf("") }
    val messages = (messagesState as? UiState.Success)?.data.orEmpty()

    Column(
        modifier = modifier.animateContentSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (showEmojiPicker) {
            ReactionPickerPanel(
                onSelect = { emoji ->
                    onSendReaction(emoji)
                    showEmojiPicker = false
                },
                onClose = { showEmojiPicker = false }
            )
        }

        // Coordinates Strip + Scrollable Quick Emoji Bar + More Button
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = coordinatesLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    contentPadding = PaddingValues(end = 4.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(QUICK_REACTIONS, key = { it.key }) { item ->
                        ReactionEmojiButton(
                            option = item,
                            onClick = { onSendReaction(item.emoji) }
                        )
                    }
                }
                IconButton(
                    onClick = { showEmojiPicker = !showEmojiPicker },
                    modifier = Modifier.testTag("more_reactions_button")
                ) {
                    Icon(
                        imageVector = if (showEmojiPicker) Icons.Rounded.Close
                        else Icons.Outlined.AddReaction,
                        contentDescription = if (showEmojiPicker) "Close emoji picker" else "More reactions",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Chat Box Surface
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
            shape = RoundedCornerShape(20.dp),
            shadowElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                .animateContentSize()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Header Row
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(start = 4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.ChatBubbleOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "ROOM CHAT • ${messages.size}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 0.7.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.testTag("toggle_chat_expand_button")
                    ) {
                        Icon(
                            imageVector = if (expanded) Icons.Rounded.KeyboardArrowDown
                            else Icons.Rounded.KeyboardArrowUp,
                            contentDescription = if (expanded) "Collapse chat" else "Expand chat",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                // Messages Area
                val listHeightModifier = if (expanded) {
                    Modifier
                        .fillMaxWidth()
                        .height(290.dp)
                } else {
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp, max = 148.dp)
                }

                ChatMessageList(
                    messagesState = messagesState,
                    myUid = myUid,
                    isOwner = isOwner,
                    nowEpochMs = nowEpochMs,
                    compactPreview = !expanded,
                    onDeleteMessage = onDeleteMessage,
                    modifier = listHeightModifier
                )

                // Input Composer
                ChatComposerRow(
                    draft = draft,
                    onDraftChange = { if (it.length <= 1000) draft = it },
                    isSending = isSending,
                    networkConnected = networkConnected,
                    onSend = {
                        val toSend = draft
                        if (toSend.isNotBlank()) {
                            onSendMessage(toSend) { draft = "" }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun ReactionEmojiButton(
    option: ReactionOption,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .semantics { contentDescription = "React with ${option.label}" }
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("reaction_${option.key}")
    ) {
        Text(text = option.emoji, fontSize = 20.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReactionPickerPanel(
    onSelect: (String) -> Unit,
    onClose: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.97f),
        shape = RoundedCornerShape(18.dp),
        shadowElevation = 10.dp,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(18.dp))
            .testTag("reaction_picker_panel")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "SEND MAP REACTION",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.7.sp
                    ),
                    color = MaterialTheme.colorScheme.primary
                )
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("close_reaction_picker_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Close emoji picker",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            ALL_REACTION_GROUPS.forEach { (groupTitle, items) ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = groupTitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items.forEach { option ->
                            ReactionEmojiButton(
                                option = option,
                                onClick = { onSelect(option.emoji) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun RoomChatPanelContent(
    messagesState: UiState<List<ChatMessage>>,
    myUid: String,
    isOwner: Boolean,
    isSending: Boolean,
    networkConnected: Boolean,
    nowEpochMs: Long,
    onSendMessage: (String, () -> Unit) -> Unit,
    onDeleteMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by rememberSaveable { mutableStateOf("") }
    val count = (messagesState as? UiState.Success)?.data?.size ?: 0

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Outlined.ChatBubbleOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "Room Chat ($count)",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        ChatMessageList(
            messagesState = messagesState,
            myUid = myUid,
            isOwner = isOwner,
            nowEpochMs = nowEpochMs,
            compactPreview = false,
            onDeleteMessage = onDeleteMessage,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        )

        ChatComposerRow(
            draft = draft,
            onDraftChange = { if (it.length <= 1000) draft = it },
            isSending = isSending,
            networkConnected = networkConnected,
            onSend = {
                val toSend = draft
                if (toSend.isNotBlank()) {
                    onSendMessage(toSend) { draft = "" }
                }
            }
        )
    }
}

@Composable
private fun ChatMessageList(
    messagesState: UiState<List<ChatMessage>>,
    myUid: String,
    isOwner: Boolean,
    nowEpochMs: Long,
    compactPreview: Boolean,
    onDeleteMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    when (messagesState) {
        is UiState.Loading -> {
            Box(contentAlignment = Alignment.Center, modifier = modifier) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }

        is UiState.Error -> {
            Box(contentAlignment = Alignment.Center, modifier = modifier.padding(horizontal = 8.dp)) {
                Text(
                    text = messagesState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }

        is UiState.Success -> {
            val allMessages = messagesState.data
            val visibleMessages = if (compactPreview) allMessages.takeLast(3) else allMessages
            val listState = rememberLazyListState()

            LaunchedEffect(visibleMessages.size, visibleMessages.lastOrNull()?.id) {
                if (visibleMessages.isNotEmpty()) {
                    listState.animateScrollToItem(visibleMessages.lastIndex)
                }
            }

            if (visibleMessages.isEmpty()) {
                Box(contentAlignment = Alignment.Center, modifier = modifier.padding(vertical = 8.dp)) {
                    Text(
                        text = "No messages yet — say hi to the room!",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = modifier
                ) {
                    items(visibleMessages, key = { it.id.ifBlank { "${it.senderUid}_${it.createdAt}" } }) { msg ->
                        val isMine = msg.senderUid == myUid
                        ChatMessageBubble(
                            message = msg,
                            isMine = isMine,
                            canDelete = isMine || isOwner,
                            nowEpochMs = nowEpochMs,
                            onDelete = { onDeleteMessage(msg.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatMessageBubble(
    message: ChatMessage,
    isMine: Boolean,
    canDelete: Boolean,
    nowEpochMs: Long,
    onDelete: () -> Unit
) {
    val timeLabel = remember(message.createdAt, nowEpochMs) {
        PresenceEvaluator.formatRelativeTime(message.createdAt?.toDate()?.time, nowEpochMs)
    }

    Row(
        horizontalArrangement = if (isMine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("chat_message_${message.id}")
    ) {
        if (!isMine) {
            MemberAvatar(
                displayName = message.senderName.ifBlank { "Operator" },
                photoUrl = message.senderPhotoUrl,
                size = 30.dp
            )
            Spacer(modifier = Modifier.width(8.dp))
        }

        if (isMine && canDelete && message.id.isNotBlank()) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_message_${message.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete message",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Surface(
            color = if (isMine) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(
                topStart = 14.dp,
                topEnd = 14.dp,
                bottomStart = if (isMine) 14.dp else 4.dp,
                bottomEnd = if (isMine) 4.dp else 14.dp
            ),
            modifier = Modifier
                .widthIn(max = 260.dp)
                .border(
                    width = 1.dp,
                    color = if (isMine) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                    else MaterialTheme.colorScheme.outlineVariant,
                    shape = RoundedCornerShape(
                        topStart = 14.dp,
                        topEnd = 14.dp,
                        bottomStart = if (isMine) 14.dp else 4.dp,
                        bottomEnd = if (isMine) 4.dp else 14.dp
                    )
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = buildString {
                            append(if (isMine) "You" else message.senderName.ifBlank { "Operator" })
                            if (!isMine && message.senderCallsign.isNotBlank()) {
                                append(" [${message.senderCallsign}]")
                            }
                        },
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isMine) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = timeLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                    )
                }
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isMine) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurface
                )
            }
        }

        if (!isMine && canDelete && message.id.isNotBlank()) {
            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("delete_message_${message.id}")
            ) {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "Delete message",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ChatComposerRow(
    draft: String,
    onDraftChange: (String) -> Unit,
    isSending: Boolean,
    networkConnected: Boolean,
    onSend: () -> Unit
) {
    val canSend = networkConnected && !isSending && draft.isNotBlank()

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            placeholder = {
                Text(
                    text = if (networkConnected) "Message room…" else "Offline — reconnecting…",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            maxLines = 3,
            enabled = networkConnected,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.6f)
            ),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Send
            ),
            keyboardActions = KeyboardActions(
                onSend = { if (canSend) onSend() }
            ),
            modifier = Modifier
                .weight(1f)
                .testTag("chat_input")
        )

        FilledIconButton(
            onClick = onSend,
            enabled = canSend,
            shape = RoundedCornerShape(14.dp),
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant
            ),
            modifier = Modifier
                .size(48.dp)
                .testTag("send_message_button")
        ) {
            if (isSending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onPrimary
                )
            } else {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "Send message",
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
