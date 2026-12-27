package com.lagradost.cloudstream4

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.lagradost.cloudstream4.compose.WhiteButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.lagradost.cloudstream3.SearchResponse

private enum class LibrarySection(val label: String) {
    Bookmarks("Bookmarks"),
    Collections("Collections"),
}

@Composable
fun DesktopLibraryScreen(
    libraryStore: DesktopLibraryStore,
    onOpenItem: (item: SearchResponse, sourceId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by libraryStore.state.collectAsState()
    var section by remember { mutableStateOf(LibrarySection.Bookmarks) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = section == LibrarySection.Bookmarks,
                    onClick = { section = LibrarySection.Bookmarks },
                    label = { Text("★ Bookmarks (${state.bookmarks.size})") },
                )
                FilterChip(
                    selected = section == LibrarySection.Collections,
                    onClick = { section = LibrarySection.Collections },
                    label = { Text("▤ Collections (${state.collections.size})") },
                )
            }
        }

        when (section) {
            LibrarySection.Bookmarks -> {
                if (state.bookmarks.isEmpty()) {
                    EmptyLibraryCard(
                        title = "No Bookmarks Yet",
                        subtitle = "Open any movie or TV series and click '☆ Bookmark' to save it locally on Windows.",
                    )
                } else {
                    ScrollGrid(
                        columns = GridCells.Adaptive(minSize = 170.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(end = 16.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(state.bookmarks, key = { it.url }) { bookmark ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaPosterCard(
                                    item = bookmark.toSearchResponse(),
                                    onClick = { onOpenItem(bookmark.toSearchResponse(), bookmark.sourceId) },
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = bookmark.sourceName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { libraryStore.removeBookmark(bookmark.url) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.height(24.dp),
                                    ) {
                                        Text("Remove", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            LibrarySection.Collections -> {
                val collectionNames = state.collections.keys.toList()
                var selectedCollection by remember(collectionNames) {
                    mutableStateOf(collectionNames.firstOrNull() ?: "Watchlist")
                }
                var newListName by remember { mutableStateOf("") }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = newListName,
                        onValueChange = { newListName = it },
                        placeholder = { Text("Create new list (e.g. Anime, Weekend)...") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                    )
                    WhiteButton(text = "+ Create") {
                        if (newListName.isNotBlank()) {
                            val created = newListName.trim()
                            libraryStore.createCollection(created)
                            selectedCollection = created
                            newListName = ""
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    collectionNames.forEach { name ->
                        val count = state.collections[name]?.size ?: 0
                        FilterChip(
                            selected = selectedCollection == name,
                            onClick = { selectedCollection = name },
                            label = { Text("$name ($count)") },
                        )
                    }
                    if (selectedCollection !in listOf("Watchlist", "Favorites") && state.collections.containsKey(selectedCollection)) {
                        TextButton(onClick = { libraryStore.deleteCollection(selectedCollection) }) {
                            Text("Delete List", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }

                val listItems = state.collections[selectedCollection].orEmpty()
                if (listItems.isEmpty()) {
                    EmptyLibraryCard(
                        title = "$selectedCollection is Empty",
                        subtitle = "Open any movie or series and click '+ List' to add it to $selectedCollection.",
                    )
                } else {
                    ScrollGrid(
                        columns = GridCells.Adaptive(minSize = 170.dp),
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(end = 16.dp, bottom = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        items(listItems, key = { "${selectedCollection}_${it.url}" }) { entry ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MediaPosterCard(
                                    item = entry.toSearchResponse(),
                                    onClick = { onOpenItem(entry.toSearchResponse(), entry.sourceId) },
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = entry.sourceName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(
                                        onClick = { libraryStore.removeFromCollection(selectedCollection, entry.url) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                                        modifier = Modifier.height(24.dp),
                                    ) {
                                        Text("Remove", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyLibraryCard(title: String, subtitle: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Card(
            modifier = Modifier.width(460.dp),
            shape = RoundedCornerShape(12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
