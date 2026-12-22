package app.fujitone.ui.screens

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.Song
import app.fujitone.data.model.UiState
import app.fujitone.sharedui.resources.Res
import app.fujitone.sharedui.resources.retry
import app.fujitone.ui.components.MessageState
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
