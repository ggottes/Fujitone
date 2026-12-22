package app.fujitone.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.Song
import app.fujitone.data.model.UiState
import app.fujitone.sharedui.resources.Res
import app.fujitone.sharedui.resources.retry
import app.fujitone.ui.components.MessageState
import app.fujitone.ui.components.PAGE_GUTTER
import app.fujitone.ui.components.PullToRefresh
import app.fujitone.ui.components.feedSkeleton
import org.jetbrains.compose.resources.stringResource

/**
 * Apple Music's New tab (iOS 27): the editorial "music" grouping as one
 * vertical feed — the hero carousel first, track shelves as a tidy two-column
 * list, everything else as a large card shelf, and the page's links at the foot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewScreen(
    title: String,
    state: UiState<List<HomeShelf>>,
    listState: LazyListState,
    /** The tapped item and the shelf it came from. */
    onItemClick: (ShelfItem, String) -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onItemLongPress: ((ShelfItem) -> Unit)? = null,
    /** A shelf's heading chevron: its full page. */
    onShelfShowAll: ((HomeShelf) -> Unit)? = null,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
) {
    PullToRefresh(
        refreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
    ) {
        LazyColumn(
            state = listState,
            contentPadding = contentPadding,
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "title") {
                Text(
                    text = title,
                    style = MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(
                        start = PAGE_GUTTER,
                        end = PAGE_GUTTER,
                        top = 8.dp,
                        bottom = 14.dp,
                    ),
                )
            }
            when (state) {
                UiState.Loading -> feedSkeleton()
                is UiState.Error -> item(key = "error") {
                    MessageState(state.message, actionLabel = stringResource(Res.string.retry), onAction = onRetry)
                }
                is UiState.Success -> {
                    state.data.forEachIndexed { index, shelf ->
                        val key = "new:$index:${shelf.style}:${shelf.title}"
                        val showAll = shelfShowAllAction(shelf, onShelfShowAll)
                        val shelfTitle = shelf.title.ifBlank { title }
                        val openItem: (ShelfItem) -> Unit = { item -> onItemClick(item, shelfTitle) }
                        when (shelf.style) {
                            "hero", "live", "featured" -> item(key = key) {
                                HeroCarousel(shelf, openItem, onItemLongPress)
                            }
                            "text" -> if (shelf.subtitle.isNotBlank()) item(key = key) { TextSection(shelf) }
                            "links" -> item(key = key) { LinksSection(shelf, openItem) }
                            "tracks", "list" -> item(key = key) {
                                EditorialTrackShelf(
                                    shelf = shelf,
                                    onItemClick = openItem,
                                    onItemLongPress = onItemLongPress,
                                    onShowAll = showAll,
                                    currentSong = currentSong,
                                    isPlaying = isPlaying,
                                )
                            }
                            else -> item(key = key) {
                                Shelf(
                                    shelf = shelf,
                                    onItemClick = openItem,
                                    onItemLongPress = onItemLongPress,
                                    currentSong = currentSong,
                                    isPlaying = isPlaying,
                                    largeHeader = true,
                                    cardWidth = EDITORIAL_SHELF_CARD_WIDTH,
                                    onShowAll = showAll,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * A track shelf as iOS 27's "Best New Songs": two columns of compact rows,
 * each row a cover, its title with the explicit mark, and the artist.
 */
@Composable
internal fun EditorialTrackShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
    onShowAll: (() -> Unit)?,
    currentSong: Song?,
    isPlaying: Boolean,
    showSubtitle: Boolean = false,
) {
    Column(Modifier.padding(bottom = 20.dp)) {
        if (shelf.title.isNotBlank()) {
            SectionHeader(
                shelf.title,
                shelf.subtitle,
                onShowAll = onShowAll,
                large = true,
                showSubtitle = showSubtitle,
            )
        }
        val isCurrentItem = shelf.items.playingItemMatcher(currentSong)
        Column(Modifier.padding(horizontal = PAGE_GUTTER)) {
            shelf.items.chunked(2).forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEach { item ->
                        CompactTrackRow(
                            title = item.title,
                            subtitle = item.subtitle,
                            thumbnailUrl = item.thumbnailUrl,
                            onClick = { onItemClick(item) },
                            onLongPress = onItemLongPress?.let { { it(item) } },
                            isCurrent = isCurrentItem(item),
                            isPlaying = isCurrentItem(item) && isPlaying,
                            isVideo = item.isVideo,
                            isExplicit = item.isExplicit,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (row.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
