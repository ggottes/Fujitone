package app.fujitone.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.Song
import app.fujitone.data.model.UiState
import app.fujitone.sharedui.resources.Res
import app.fujitone.sharedui.resources.retry
import app.fujitone.ui.components.MessageState
import app.fujitone.ui.components.feedMoreSkeleton
import app.fujitone.ui.components.feedSkeleton
import org.jetbrains.compose.resources.stringResource

/**
 * A shelf's heading chevron on Home, New and Radio: the shelf's full page,
 * which Apple returns as a browse page of sections of its own (a room, a
 * recommendation or a grouping). The top bar already carries the shelf title.
 */
@Composable
fun ShelfShowAllScreen(
    state: UiState<List<HomeShelf>>,
    listState: LazyListState,
    /** The tapped item and the shelf it came from. */
    onItemClick: (ShelfItem, String) -> Unit,
    onRetry: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onItemLongPress: ((ShelfItem) -> Unit)? = null,
    onShelfShowAll: ((HomeShelf) -> Unit)? = null,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    /** Asks for the next slice of a paginated page once its end is on screen. */
    onLoadMore: (() -> Unit)? = null,
    loadingMore: Boolean = false,
) {
    LazyColumn(
        state = listState,
        contentPadding = contentPadding,
        modifier = modifier.fillMaxSize(),
    ) {
        when (state) {
            UiState.Loading -> feedSkeleton()
            is UiState.Error -> item(key = "error") {
                MessageState(state.message, actionLabel = stringResource(Res.string.retry), onAction = onRetry)
            }
            is UiState.Success -> {
                state.data.forEachIndexed { index, shelf ->
                    val key = "showall:$index:${shelf.style}:${shelf.title}"
                    val showAll = shelfShowAllAction(shelf, onShelfShowAll)
                    val shelfTitle = shelf.title
                    val openItem: (ShelfItem) -> Unit = { item -> onItemClick(item, shelfTitle) }
                    item(key = key) {
                        EditorialShelfSection(
                            shelf = shelf,
                            onItemClick = openItem,
                            onItemLongPress = onItemLongPress,
                            onShowAll = showAll,
                            currentSong = currentSong,
                            isPlaying = isPlaying,
                        )
                    }
                }
                if (loadingMore) feedMoreSkeleton()
            }
        }
    }

    if (onLoadMore != null && state is UiState.Success) {
        val loadMore by rememberUpdatedState(onLoadMore)
        // Same rule as Home: re-checked whenever a slice settles, so a page
        // that keeps its tail on screen continues instead of dead-ending there.
        LaunchedEffect(listState, loadingMore) {
            snapshotFlow {
                val layout = listState.layoutInfo
                (layout.visibleItemsInfo.lastOrNull()?.index ?: -1) to layout.totalItemsCount
            }.collect { (lastVisible, total) ->
                if (!loadingMore && total > 0 && lastVisible >= total - 2) loadMore()
            }
        }
    }
}

/**
 * One editorial shelf drawn in Apple's own style: a hero carousel, a
 * paragraph, a link grid, a two-column track list, or a card row. Shared by
 * shelf "See All" pages and detail pages that carry editorial sections.
 */
@Composable
fun EditorialShelfSection(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)? = null,
    onShowAll: (() -> Unit)? = null,
    currentSong: Song? = null,
    isPlaying: Boolean = false,
    largeHeader: Boolean = true,
    cardWidth: Dp = EDITORIAL_SHELF_CARD_WIDTH,
) {
    when (shelf.style.lowercase()) {
        "hero", "featured" -> HeroCarousel(shelf, onItemClick, onItemLongPress)
        "text" -> if (shelf.subtitle.isNotBlank()) TextSection(shelf)
        "links" -> LinksSection(shelf, onItemClick)
        "tracks", "list" -> EditorialTrackShelf(
            shelf = shelf,
            onItemClick = onItemClick,
            onItemLongPress = onItemLongPress,
            onShowAll = onShowAll,
            currentSong = currentSong,
            isPlaying = isPlaying,
        )
        else -> Shelf(
            shelf = shelf,
            onItemClick = onItemClick,
            onItemLongPress = onItemLongPress,
            currentSong = currentSong,
            isPlaying = isPlaying,
            largeHeader = largeHeader,
            cardWidth = cardWidth,
            onShowAll = onShowAll,
        )
    }
}
