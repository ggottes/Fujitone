package app.fujitone.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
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
 * Apple Music's Radio tab (iOS 27): the editorial "radio" grouping as one
 * vertical feed — the live on-air heroes first, then Apple's station and show
 * shelves, and the broadcaster links at the foot.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadioScreen(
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
                        val key = "radio:$index:${shelf.style}:${shelf.title}"
                        val showAll = shelfShowAllAction(shelf, onShelfShowAll)
                        val shelfTitle = shelf.title.ifBlank { title }
                        val openItem: (ShelfItem) -> Unit = { item -> onItemClick(item, shelfTitle) }
                        when (shelf.style) {
                            "hero", "featured" -> item(key = key) {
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
                            // On Air Now: live stations as wide 16:9 cards with
                            // their station art, tinted caption band below.
                            "live" -> item(key = key) {
                                Shelf(
                                    shelf = shelf,
                                    onItemClick = openItem,
                                    onItemLongPress = onItemLongPress,
                                    currentSong = currentSong,
                                    isPlaying = isPlaying,
                                    largeHeader = true,
                                    cardWidth = EDITORIAL_LIVE_CARD_WIDTH,
                                    onShowAll = showAll,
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

/** Live radio cards run wider than the square shelves, as iOS 27 lays them out. */
private val EDITORIAL_LIVE_CARD_WIDTH = 230.dp
