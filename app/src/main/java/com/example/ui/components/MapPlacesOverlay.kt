package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Directions
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Phone
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Hotel
import androidx.compose.material.icons.rounded.LocalGasStation
import androidx.compose.material.icons.rounded.LocalHospital
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material.icons.rounded.Restaurant
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.GpsLocation
import com.example.data.model.MapPlace
import com.example.data.model.PlaceCategory
import com.example.gis.OsmPlacesClient
import java.util.Locale

fun placeCategoryIcon(category: PlaceCategory): ImageVector = when (category) {
    PlaceCategory.FOOD -> Icons.Rounded.Restaurant
    PlaceCategory.SHOPS -> Icons.Rounded.Storefront
    PlaceCategory.HEALTH -> Icons.Rounded.LocalHospital
    PlaceCategory.FUEL -> Icons.Rounded.LocalGasStation
    PlaceCategory.BANKS -> Icons.Rounded.AccountBalance
    PlaceCategory.HOTELS -> Icons.Rounded.Hotel
    PlaceCategory.PUBLIC, PlaceCategory.ALL -> Icons.Rounded.Place
}

fun placeCategoryColor(category: PlaceCategory): Color = when (category) {
    PlaceCategory.FOOD -> Color(0xFFF97316)     // warm orange
    PlaceCategory.SHOPS -> Color(0xFF0EA5E9)    // retail blue
    PlaceCategory.HEALTH -> Color(0xFFEF4444)   // medical red
    PlaceCategory.FUEL -> Color(0xFFEAB308)     // fuel amber
    PlaceCategory.BANKS -> Color(0xFF10B981)    // emerald green
    PlaceCategory.HOTELS -> Color(0xFF8B5CF6)   // violet
    PlaceCategory.PUBLIC, PlaceCategory.ALL -> Color(0xFF14B8A6) // teal
}

@Composable
fun MapPlacePinMarker(
    place: MapPlace,
    showLabel: Boolean,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accent = placeCategoryColor(place.category)
    val icon = placeCategoryIcon(place.category)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .widthIn(min = 48.dp, max = 128.dp)
            .clickable(onClick = onClick)
            .testTag("poi_marker_${place.id}")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(if (isSelected) 34.dp else 26.dp)
                .shadow(if (isSelected) 8.dp else 4.dp, CircleShape)
                .clip(CircleShape)
                .background(accent)
                .border(
                    width = if (isSelected) 2.5.dp else 1.5.dp,
                    color = Color.White,
                    shape = CircleShape
                )
        ) {
            Icon(
                imageVector = icon,
                contentDescription = "${place.name} (${place.subType})",
                tint = Color.White,
                modifier = Modifier.size(if (isSelected) 18.dp else 14.dp)
            )
        }
        if (showLabel || isSelected) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = place.name,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 9.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                ),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xFF0A1012).copy(alpha = 0.86f))
                    .padding(horizontal = 5.dp, vertical = 1.dp)
            )
        }
    }
}

@Composable
fun MapSearchAndCategoryOverlay(
    searchVisible: Boolean,
    searchQuery: String,
    searchResults: List<MapPlace>,
    isSearching: Boolean,
    searchError: String?,
    showEstablishments: Boolean,
    selectedCategory: PlaceCategory,
    isLoadingPlaces: Boolean,
    placesZoomTooLow: Boolean,
    onQueryChange: (String) -> Unit,
    onClearSearch: () -> Unit,
    onSelectSearchResult: (MapPlace) -> Unit,
    onSelectCategory: (PlaceCategory) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Collapsible free Photon / OSM search bar + results card
        AnimatedVisibility(
            visible = searchVisible,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 8.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = onQueryChange,
                        placeholder = {
                            Text(
                                text = "Search establishments or places (OSM)…",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "Search places",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        },
                        trailingIcon = {
                            if (isSearching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                IconButton(
                                    onClick = onClearSearch,
                                    modifier = Modifier.testTag("clear_place_search_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "Clear search"
                                    )
                                }
                            }
                        },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Color.Transparent,
                            unfocusedBorderColor = Color.Transparent
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            searchResults.firstOrNull()?.let(onSelectSearchResult)
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("place_search_input")
                    )
                }

                if (searchError != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.96f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = searchError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                } else if (searchResults.isNotEmpty()) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.97f),
                        shape = RoundedCornerShape(16.dp),
                        shadowElevation = 10.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    ) {
                        LazyColumn {
                            items(searchResults, key = { it.id }) { place ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onSelectSearchResult(place) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp)
                                        .testTag("search_result_${place.id}")
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(placeCategoryColor(place.category).copy(alpha = 0.18f))
                                    ) {
                                        Icon(
                                            imageVector = placeCategoryIcon(place.category),
                                            contentDescription = null,
                                            tint = placeCategoryColor(place.category),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = place.name,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = listOf(place.subType, place.address)
                                                .filter { it.isNotBlank() }
                                                .joinToString(" • "),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            }
                        }
                    }
                }
            }
        }

        // Scrollable establishment category filter strip (Google-Maps-style)
        if (showEstablishments) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                PlaceCategory.entries.filter { it != PlaceCategory.PUBLIC }.forEach { category ->
                    val selected = selectedCategory == category
                    val accent = if (category == PlaceCategory.ALL) MaterialTheme.colorScheme.primary
                    else placeCategoryColor(category)
                    Surface(
                        color = if (selected) accent
                        else MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                        shape = RoundedCornerShape(999.dp),
                        shadowElevation = 4.dp,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .border(
                                width = 1.dp,
                                color = if (selected) accent else MaterialTheme.colorScheme.outlineVariant,
                                shape = RoundedCornerShape(999.dp)
                            )
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { onSelectCategory(category) }
                            .testTag("poi_filter_${category.id}")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        ) {
                            Icon(
                                imageVector = placeCategoryIcon(category),
                                contentDescription = null,
                                tint = if (selected) Color.White else accent,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = category.label,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            if (isLoadingPlaces) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = "Loading nearby places…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            } else if (placesZoomTooLow) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.86f),
                    shape = RoundedCornerShape(999.dp)
                ) {
                    Text(
                        text = "Zoom in to view nearby establishments",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceDetailsBottomSheet(
    place: MapPlace,
    myLocation: GpsLocation?,
    onShareToChat: (MapPlace) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val accent = placeCategoryColor(place.category)
    val coordText = String.format(Locale.US, "%.5f, %.5f", place.latitude, place.longitude)
    val distanceLabel = myLocation?.let {
        OsmPlacesClient.formatDistance(
            OsmPlacesClient.distanceMeters(it.latitude, it.longitude, place.latitude, place.longitude)
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.18f))
                        .border(1.5.dp, accent, CircleShape)
                ) {
                    Icon(
                        imageVector = placeCategoryIcon(place.category),
                        contentDescription = place.subType,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = place.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = place.subType,
                            style = MaterialTheme.typography.labelMedium,
                            color = accent
                        )
                        if (distanceLabel != null) {
                            Text(
                                text = "• $distanceLabel",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            if (place.address.isNotBlank()) {
                PlaceInfoRow(
                    icon = Icons.Outlined.LocationOn,
                    text = place.address,
                    contentDescription = "Address"
                )
            }
            if (place.openingHours.isNotBlank()) {
                PlaceInfoRow(
                    icon = Icons.Outlined.AccessTime,
                    text = place.openingHours,
                    contentDescription = "Opening hours"
                )
            }
            if (place.phone.isNotBlank()) {
                PlaceInfoRow(
                    icon = Icons.Outlined.Phone,
                    text = place.phone,
                    contentDescription = "Phone number",
                    isLink = true,
                    onClick = {
                        val intent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${place.phone}"))
                        runCatching { context.startActivity(intent) }
                            .onFailure {
                                Toast.makeText(context, "No phone app available", Toast.LENGTH_SHORT).show()
                            }
                    }
                )
            }
            if (place.website.isNotBlank()) {
                val safeUrl = if (place.website.startsWith("http://") || place.website.startsWith("https://")) {
                    place.website
                } else "https://${place.website}"
                PlaceInfoRow(
                    icon = Icons.Outlined.Language,
                    text = place.website,
                    contentDescription = "Website",
                    isLink = true,
                    onClick = {
                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))
                        runCatching { context.startActivity(intent) }
                            .onFailure {
                                Toast.makeText(context, "Could not open website", Toast.LENGTH_SHORT).show()
                            }
                    }
                )
            }

            // Copyable coordinates row + Free OSM source badge
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { copyCoords(context, coordText) }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = coordText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Free data • ${place.source}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.ContentCopy,
                    contentDescription = "Copy coordinates",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = {
                        onShareToChat(place)
                        onDismiss()
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("share_place_to_chat_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Share to Chat")
                }
                OutlinedButton(
                    onClick = {
                        val geoUri = Uri.parse(
                            String.format(
                                Locale.US,
                                "geo:%.5f,%.5f?q=%.5f,%.5f(%s)",
                                place.latitude,
                                place.longitude,
                                place.latitude,
                                place.longitude,
                                Uri.encode(place.name)
                            )
                        )
                        val intent = Intent(Intent.ACTION_VIEW, geoUri)
                        runCatching { context.startActivity(intent) }
                            .onFailure {
                                Toast.makeText(context, "No maps app installed for directions", Toast.LENGTH_SHORT).show()
                            }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("directions_place_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Directions,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Directions")
                }
            }
        }
    }
}

@Composable
private fun PlaceInfoRow(
    icon: ImageVector,
    text: String,
    contentDescription: String,
    isLink: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick)
                else Modifier
            )
            .padding(vertical = 2.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (isLink) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = if (isLink) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun copyCoords(context: Context, coordText: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Coordinates", coordText))
    Toast.makeText(context, "Copied $coordText", Toast.LENGTH_SHORT).show()
}
