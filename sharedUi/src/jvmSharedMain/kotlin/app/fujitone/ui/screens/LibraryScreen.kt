package app.fujitone.ui.screens

import app.fujitone.sharedui.resources.*
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.painterResource
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.data.AppleRepository
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.LibraryPage
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.UiState
import app.fujitone.data.settings.LibrarySort
import app.fujitone.data.settings.LibraryViewType
import app.fujitone.ui.AppUi
import app.fujitone.ui.components.LIBRARY_GRID_SPACING
import app.fujitone.ui.components.MessageState
import app.fujitone.ui.components.PAGE_GUTTER
import app.fujitone.ui.components.PillTextField
import app.fujitone.ui.components.PullToRefresh
import app.fujitone.ui.components.ShelfRow
import app.fujitone.ui.components.libraryGrid
import app.fujitone.ui.components.librarySkeleton
import app.fujitone.ui.components.longPressMenuClickable
import app.fujitone.ui.icons.FujitoneIcons
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The signed-in library, laid out after iOS 27: a large title with its sort and
 * grid/list actions, the filter chips, the pinned shelf, Recently Added, and a
 * shelf per collection. Each chip opens the matching paged Apple Music library
 * listing, with sort, favorites-only and a debounced search term passed to the
 * Go core, which does the sorting and filtering server-side or locally as the
 * kind allows.
 *
 * On-device content stays where it always was — Replay, the device folders
 * ([links]) and the "On device" shelf — and the Downloads chip collects the
 * device folders and downloaded releases on their own.
 *
 * Pins are optimistic: the caller ([onSetPin]) writes through and rolls the
 * list back if Apple refuses, while this screen simply draws [pins].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    signedIn: Boolean,
    state: UiState<LibraryPage>,
    listState: LazyListState,
    /** The live pin list, already optimistic over the writes in flight. */
    pins: List<ShelfItem>,
    onSetPin: (ShelfItem, Boolean) -> Unit,
    onShelfItemClick: (ShelfItem) -> Unit,
    onSongClick: (ShelfItem) -> Unit,
    onShelfItemLongPress: (ShelfItem) -> Unit,
    onNewPlaylist: () -> Unit,
    /** A shelf's "Show all" — every shelf's row here stops at five cards. */
    onShowAll: (HomeShelf) -> Unit,
    /** The way in to Replay at the head of the page. */
    replay: @Composable () -> Unit,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    /** The device's folders — downloads, local files, the remote libraries. */
    links: List<LibraryLink>,
    /** The "On device" shelf: the releases kept on this device whole. */
    deviceItems: List<ShelfItem>,
    /** The big "Library" heading; the desktop's pages carry none. */
    showTitle: Boolean = true,
    /**
     * Opens one of the Library's own pages (iOS 27 hub). When set, the root
     * shows the section rows and never the old inline filter chips.
     */
    onOpenSection: ((LibrarySectionKind) -> Unit)? = null,
) {
    if (onOpenSection != null) {
        LibraryHub(
            signedIn = signedIn,
            listState = listState,
            replay = replay,
            onOpenSection = onOpenSection,
            onSignIn = onSignIn,
            onRetry = onRetry,
            state = state,
            refreshing = refreshing,
            onRefresh = onRefresh,
            pullState = pullState,
            modifier = modifier,
            contentPadding = contentPadding,
            showTitle = showTitle,
            links = links,
        )
        return
    }
    val librarySort by AppUi.host.librarySort.collectAsStateWithLifecycle()
    val libraryViewType by AppUi.host.libraryViewType.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(LibraryFilter.ALL) }
    var term by rememberSaveable { mutableStateOf("") }
    var debouncedTerm by remember { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(term) {
        delay(300)
        debouncedTerm = term.trim()
    }
    // Bump on each completed pull-to-refresh so the paged chip listing reloads
    // with the rest of the tab.
    var refreshNonce by remember { mutableStateOf(0) }
    var wasRefreshing by remember { mutableStateOf(refreshing) }
    LaunchedEffect(refreshing) {
        if (wasRefreshing && !refreshing) refreshNonce++
        wasRefreshing = refreshing
    }
    var retryNonce by remember { mutableStateOf(0) }
    val favoritesApplies = filter == LibraryFilter.ALBUMS || filter == LibraryFilter.SONGS

    // The paged listing for the selected remote chip.
    var pageItems by remember { mutableStateOf<List<ShelfItem>>(emptyList()) }
    var continuation by remember { mutableStateOf<String?>(null) }
    var pageLoading by remember { mutableStateOf(false) }
    var pageError by remember { mutableStateOf<String?>(null) }
    var pageLoaded by remember { mutableStateOf(false) }
    val loadFailedMessage = stringResource(Res.string.library_load_failed)
    val scope = rememberCoroutineScope()

    LaunchedEffect(filter, librarySort, debouncedTerm, favoritesOnly, signedIn, refreshNonce, retryNonce) {
        if (!filter.isPaged) return@LaunchedEffect
        pageItems = emptyList()
        continuation = null
        pageError = null
        pageLoading = true
        pageLoaded = false
        if (!signedIn) {
            pageLoading = false
            pageLoaded = true
            return@LaunchedEffect
        }
        AppleRepository.libraryKind(
            kind = filter.kind,
            sort = librarySortParam(librarySort),
            term = debouncedTerm,
            favorites = favoritesApplies && favoritesOnly,
            offset = 0,
            limit = LIBRARY_PAGE_SIZE,
        ).fold(
            onSuccess = { page ->
                pageItems = page.items
                continuation = page.continuation
            },
            onFailure = { error ->
                pageError = error.message?.takeIf { it.isNotBlank() } ?: loadFailedMessage
            },
        )
        pageLoading = false
        pageLoaded = true
    }

    val loadMore: () -> Unit = {
        val token = continuation
        if (token != null && !pageLoading) {
            scope.launch {
                pageLoading = true
                AppleRepository.libraryKindMore(token).fold(
                    onSuccess = { page ->
                        pageItems = mergeLibraryItems(pageItems, page.items)
                        continuation = page.continuation
                    },
                    onFailure = { error ->
                        continuation = null
                        AppUi.host.showMessage(
                            error.message?.takeIf { it.isNotBlank() } ?: loadFailedMessage,
                        )
                    },
                )
                pageLoading = false
            }
        }
    }

    val itemClick: (ShelfItem) -> Unit = { item ->
        if (item.browseId == null && item.videoId != null) onSongClick(item) else onShelfItemClick(item)
    }
    val onDevice = stringResource(Res.string.on_device)

    PullToRefresh(
        refreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            item(key = "library:header") {
                LibraryHeader(
                    showTitle = showTitle,
                    sort = librarySort,
                    viewType = libraryViewType,
                    onSort = { AppUi.host.setLibrarySort(it) },
                    onViewType = { AppUi.host.setLibraryViewType(it) },
                )
            }
            item(key = "library:chips") {
                LibraryChipRow(
                    selected = filter,
                    onSelect = {
                        if (filter != it) {
                            filter = it
                            if (!it.isPaged) term = ""
                        }
                    },
                )
            }
            if (filter.isPaged || filter == LibraryFilter.DOWNLOADS) {
                item(key = "library:search") {
                    PillTextField(
                        value = term,
                        onValueChange = { term = it },
                        placeholder = stringResource(Res.string.search_library_hint),
                        modifier = Modifier.padding(horizontal = PAGE_GUTTER, vertical = 6.dp),
                    )
                }
            }
            if (favoritesApplies && filter.isPaged) {
                item(key = "library:favorites") {
                    LibraryChip(
                        label = stringResource(Res.string.favorites_only),
                        selected = favoritesOnly,
                        onClick = { favoritesOnly = !favoritesOnly },
                        modifier = Modifier.padding(horizontal = PAGE_GUTTER, vertical = 4.dp),
                    )
                }
            }

            if (filter == LibraryFilter.ALL) {
                item(key = "replay") { replay() }
                if (links.isNotEmpty()) {
                    item(key = "links") { LibraryLinkList(links = links, onClick = onShelfItemClick) }
                }
                if (deviceItems.isNotEmpty()) {
                    item(key = "shelf:$onDevice") {
                        val onDeviceShelf = HomeShelf(title = onDevice, items = deviceItems)
                        LibraryGridShelf(
                            shelf = onDeviceShelf,
                            onItemClick = itemClick,
                            onItemLongPress = onShelfItemLongPress,
                            onShowAll = { onShowAll(onDeviceShelf) },
                        )
                    }
                }
                if (!signedIn) {
                    item(key = "library:new") {
                        NewPlaylistShelf(
                            shelf = HomeShelf(PLAYLISTS, emptyList()),
                            onItemClick = itemClick,
                            onItemLongPress = onShelfItemLongPress,
                            onNewPlaylist = onNewPlaylist,
                            onShowAll = { onShowAll(HomeShelf(PLAYLISTS, emptyList())) },
                        )
                    }
                    item(key = "library:signin") {
                        MessageState(
                            message = stringResource(Res.string.library_sign_in_description),
                            actionLabel = stringResource(Res.string.sign_in),
                            onAction = onSignIn,
                        )
                    }
                } else {
                    when (state) {
                        is UiState.Loading -> librarySkeleton()
                        is UiState.Error -> item(key = "library:error") {
                            MessageState(
                                state.message,
                                actionLabel = stringResource(Res.string.retry),
                                onAction = onRetry,
                            )
                        }
                        is UiState.Success -> libraryAllItems(
                            page = state.data,
                            pins = pins,
                            viewType = libraryViewType,
                            itemClick = itemClick,
                            itemLongPress = onShelfItemLongPress,
                            onNewPlaylist = onNewPlaylist,
                            onShowAll = onShowAll,
                        )
                    }
                }
            } else if (filter == LibraryFilter.DOWNLOADS) {
                val filteredDevices = filterLibraryItems(deviceItems, debouncedTerm)
                if (filteredDevices.isEmpty() && links.isEmpty()) {
                    item(key = "downloads:empty") {
                        MessageState(
                            message = stringResource(
                                if (debouncedTerm.isBlank()) Res.string.search_library_empty else Res.string.search_library_no_results,
                            ),
                        )
                    }
                }
                if (links.isNotEmpty()) {
                    item(key = "links") {
                        if (debouncedTerm.isBlank()) {
                            LibraryLinkList(links = links, onClick = onShelfItemClick)
                        } else {
                            val matching = links.filter {
                                it.item.title.contains(debouncedTerm, ignoreCase = true)
                            }
                            if (matching.isNotEmpty()) LibraryLinkList(links = matching, onClick = onShelfItemClick)
                        }
                    }
                }
                if (filteredDevices.isNotEmpty()) {
                    item(key = "downloads:items") {
                        LibraryItemsGrid(
                            items = sortLibraryItems(filteredDevices, librarySort),
                            pins = pins,
                            viewType = libraryViewType,
                            onClick = itemClick,
                            onLongPress = onShelfItemLongPress,
                        )
                    }
                }
            } else {
                // A paged remote chip: Playlists, Albums, Artists or Songs.
                when {
                    !signedIn -> item(key = "chip:signin") {
                        MessageState(
                            message = stringResource(Res.string.library_sign_in_description),
                            actionLabel = stringResource(Res.string.sign_in),
                            onAction = onSignIn,
                        )
                    }
                    pageLoading && pageItems.isEmpty() -> librarySkeleton()
                    pageError != null -> item(key = "chip:error") {
                        MessageState(
                            pageError.orEmpty(),
                            actionLabel = stringResource(Res.string.retry),
                            onAction = { retryNonce++ },
                        )
                    }
                    pageLoaded && pageItems.isEmpty() -> item(key = "chip:empty") {
                        MessageState(
                            message = stringResource(
                                if (debouncedTerm.isBlank()) Res.string.search_library_empty else Res.string.search_library_no_results,
                            ),
                        )
                    }
                    else -> {
                        item(key = "chip:items") {
                            LibraryItemsGrid(
                                items = pageItems,
                                pins = pins,
                                viewType = libraryViewType,
                                onClick = itemClick,
                                onLongPress = onShelfItemLongPress,
                            )
                        }
                        if (continuation != null) {
                            item(key = "chip:more") {
                                LaunchedEffect(continuation) { loadMore() }
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** One page of a remote chip listing; matches the Go core's default paging. */
private const val LIBRARY_PAGE_SIZE = 50

/** The big title and the sort / grid-list actions beside it. */
@Composable
private fun LibraryHeader(
    showTitle: Boolean,
    sort: LibrarySort,
    viewType: LibraryViewType,
    onSort: (LibrarySort) -> Unit,
    onViewType: (LibraryViewType) -> Unit,
) {
    var sortMenuOpen by remember { mutableStateOf(false) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = PAGE_GUTTER, end = 4.dp, top = 8.dp, bottom = 2.dp),
    ) {
        if (showTitle) {
            Text(
                text = stringResource(Res.string.library),
                style = MaterialTheme.typography.displayLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f),
            )
        } else {
            Spacer(Modifier.weight(1f))
        }
        Box {
            IconButton(onClick = { sortMenuOpen = true }) {
                Icon(
                    imageVector = Icons.Rounded.Sort,
                    contentDescription = stringResource(Res.string.library_sort),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            DropdownMenu(
                expanded = sortMenuOpen,
                onDismissRequest = { sortMenuOpen = false },
            ) {
                LibrarySort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(librarySortLabel(option)) },
                        trailingIcon = if (option == sort) {
                            { Icon(FujitoneIcons.Check, contentDescription = null) }
                        } else {
                            null
                        },
                        onClick = {
                            onSort(option)
                            sortMenuOpen = false
                        },
                    )
                }
            }
        }
        IconButton(
            onClick = {
                onViewType(
                    if (viewType == LibraryViewType.LIST) LibraryViewType.GRID else LibraryViewType.LIST,
                )
            },
        ) {
            Icon(
                imageVector = if (viewType == LibraryViewType.LIST) FujitoneIcons.GridView else FujitoneIcons.ListView,
                contentDescription = stringResource(
                    if (viewType == LibraryViewType.LIST) Res.string.library_grid_view else Res.string.library_list_view,
                ),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
internal fun librarySortLabel(sort: LibrarySort): String = when (sort) {
    LibrarySort.DEFAULT -> stringResource(Res.string.library_recently_added)
    LibrarySort.TITLE_ASC -> stringResource(Res.string.sort_title_ascending)
    LibrarySort.TITLE_DESC -> stringResource(Res.string.sort_title_descending)
    LibrarySort.ARTIST_ASC -> stringResource(Res.string.sort_artist_ascending)
    LibrarySort.ARTIST_DESC -> stringResource(Res.string.sort_artist_descending)
}

/** The filter chips across the head of the Library. */
@Composable
private fun LibraryChipRow(
    selected: LibraryFilter,
    onSelect: (LibraryFilter) -> Unit,
) {
    val labels = mapOf(
        LibraryFilter.ALL to stringResource(Res.string.library_all),
        LibraryFilter.PLAYLISTS to stringResource(Res.string.playlists),
        LibraryFilter.ALBUMS to stringResource(Res.string.albums),
        LibraryFilter.ARTISTS to stringResource(Res.string.artists),
        LibraryFilter.SONGS to stringResource(Res.string.library_songs),
        LibraryFilter.DOWNLOADS to stringResource(Res.string.library_downloads),
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = PAGE_GUTTER, vertical = 8.dp),
    ) {
        LibraryFilter.entries.forEach { option ->
            LibraryChip(
                label = labels[option].orEmpty(),
                selected = option == selected,
                onClick = { onSelect(option) },
            )
        }
    }
}

/**
 * The Library root as a hub: the large title, Replay and one row per section.
 * Every row opens its own page ([LibrarySectionScreen]); the root no longer
 * dumps every grid inline.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryHub(
    signedIn: Boolean,
    listState: LazyListState,
    replay: @Composable () -> Unit,
    onOpenSection: (LibrarySectionKind) -> Unit,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
    state: UiState<LibraryPage>,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    pullState: PullToRefreshState,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues,
    showTitle: Boolean = true,
    links: List<LibraryLink> = emptyList(),
) {
    val rows = listOf(
        LibraryLink(
            item = ShelfItem(
                title = stringResource(Res.string.playlists),
                subtitle = "",
                thumbnailUrl = null,
                videoId = null,
                browseId = LibrarySectionKind.PLAYLISTS.kind,
            ),
            icon = FujitoneIcons.Library,
        ),
        LibraryLink(
            item = ShelfItem(
                title = stringResource(Res.string.albums),
                subtitle = "",
                thumbnailUrl = null,
                videoId = null,
                browseId = LibrarySectionKind.ALBUMS.kind,
            ),
            icon = FujitoneIcons.MusicNote,
        ),
        LibraryLink(
            item = ShelfItem(
                title = stringResource(Res.string.artists),
                subtitle = "",
                thumbnailUrl = null,
                videoId = null,
                browseId = LibrarySectionKind.ARTISTS.kind,
            ),
            icon = FujitoneIcons.Library,
        ),
        LibraryLink(
            item = ShelfItem(
                title = stringResource(Res.string.library_songs),
                subtitle = "",
                thumbnailUrl = null,
                videoId = null,
                browseId = LibrarySectionKind.SONGS.kind,
            ),
            icon = FujitoneIcons.MusicNote,
        ),
        LibraryLink(
            item = ShelfItem(
                title = stringResource(Res.string.library_downloads),
                subtitle = "",
                thumbnailUrl = null,
                videoId = null,
                browseId = LibrarySectionKind.DOWNLOADS.kind,
            ),
            icon = FujitoneIcons.Download,
        ),
        LibraryLink(
            item = ShelfItem(
                title = stringResource(Res.string.local_files),
                subtitle = "",
                thumbnailUrl = null,
                videoId = null,
                browseId = LibrarySectionKind.LOCAL_FILES.kind,
            ),
            icon = FujitoneIcons.Library,
        ),
    )
    val kindByKey = LibrarySectionKind.entries.associateBy { it.kind }
    PullToRefresh(
        refreshing = refreshing,
        onRefresh = onRefresh,
        state = pullState,
        modifier = modifier,
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            if (showTitle) {
                item(key = "library:hub:title") {
                    Text(
                        text = stringResource(Res.string.library),
                        style = MaterialTheme.typography.displayLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.padding(
                            start = PAGE_GUTTER,
                            end = PAGE_GUTTER,
                            top = 8.dp,
                            bottom = 2.dp,
                        ),
                    )
                }
            }
            item(key = "replay") { replay() }
            item(key = "library:hub:rows") {
                LibraryLinkList(
                    links = rows,
                    onClick = { item ->
                        kindByKey[item.browseId]?.let(onOpenSection)
                    },
                )
            }
            if (!signedIn) {
                item(key = "library:signin") {
                    MessageState(
                        message = stringResource(Res.string.library_sign_in_description),
                        actionLabel = stringResource(Res.string.sign_in),
                        onAction = onSignIn,
                    )
                }
            } else if (state is UiState.Error) {
                item(key = "library:error") {
                    MessageState(
                        state.message,
                        actionLabel = stringResource(Res.string.retry),
                        onAction = onRetry,
                    )
                }
            }
            if (links.isEmpty() && !signedIn) {
                // Nothing else to draw under the sign-in prompt.
            }
        }
    }
}

/** The pill-shaped selection chip the Library's filters and toggles share. */
@Composable
internal fun LibraryChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        maxLines = 1,
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(
                if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

/** The "all" view's body: Pinned, Recently Added, then one shelf per collection. */
private fun androidx.compose.foundation.lazy.LazyListScope.libraryAllItems(
    page: LibraryPage,
    pins: List<ShelfItem>,
    viewType: LibraryViewType,
    itemClick: (ShelfItem) -> Unit,
    itemLongPress: (ShelfItem) -> Unit,
    onNewPlaylist: () -> Unit,
    onShowAll: (HomeShelf) -> Unit,
) {
    if (pins.isNotEmpty()) {
        item(key = "library:pinned") {
            val keys = remember(pins) { shelfCardKeys(pins) }
            Column(Modifier.padding(bottom = 26.dp)) {
                SectionHeader(title = stringResource(Res.string.pinned))
                ShelfRow(
                    contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                    horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING),
                    flingBehavior = ScrollableDefaults.flingBehavior(),
                ) {
                    items(pins.size, key = { keys[it] }) { index ->
                        val item = pins[index]
                        ShelfCard(
                            item = item,
                            onClick = { itemClick(item) },
                            onLongPress = { itemLongPress(item) },
                            isPinned = true,
                        )
                    }
                }
            }
        }
    }
    val shelves = page.shelves
    if (shelves.none { it.title == PLAYLISTS }) {
        item(key = "shelf:$PLAYLISTS") {
            val emptyPlaylists = HomeShelf(PLAYLISTS, emptyList())
            NewPlaylistShelf(
                shelf = emptyPlaylists,
                onItemClick = itemClick,
                onItemLongPress = itemLongPress,
                onNewPlaylist = onNewPlaylist,
                onShowAll = { onShowAll(emptyPlaylists) },
            )
        }
    }
    shelves.forEach { shelf ->
        item(key = "shelf:${shelf.title}") {
            if (shelf.title == PLAYLISTS) {
                NewPlaylistShelf(
                    shelf = shelf,
                    onItemClick = itemClick,
                    onItemLongPress = itemLongPress,
                    onNewPlaylist = onNewPlaylist,
                    onShowAll = { onShowAll(shelf) },
                )
            } else {
                LibraryGridShelf(
                    shelf = shelf,
                    onItemClick = itemClick,
                    onItemLongPress = itemLongPress,
                    onShowAll = { onShowAll(shelf) },
                )
            }
        }
    }
    if (page.shelves.isEmpty() && page.likedSongs.isEmpty() && page.librarySongs.isEmpty() && pins.isEmpty()) {
        item(key = "library:empty") {
            MessageState(message = stringResource(Res.string.search_library_empty))
        }
    }
}

/** A collection shelf drawn as either the 2-column card grid or the compact row list. */
@Composable
internal fun LibraryItemsGrid(
    items: List<ShelfItem>,
    pins: List<ShelfItem>,
    viewType: LibraryViewType,
    onClick: (ShelfItem) -> Unit,
    onLongPress: (ShelfItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    if (viewType == LibraryViewType.LIST) {
        Column(modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER, vertical = 4.dp)) {
            items.forEach { item ->
                LibraryListRow(
                    item = item,
                    pinned = isItemPinned(item, pins),
                    onClick = { onClick(item) },
                    onLongPress = { onLongPress(item) },
                )
            }
        }
    } else {
        BoxWithConstraints(
            modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER),
        ) {
            val grid = libraryGrid(maxWidth)
            Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
                items.chunked(grid.columns).forEach { row ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        row.forEach { item ->
                            ShelfCard(
                                item = item,
                                onClick = { onClick(item) },
                                onLongPress = { onLongPress(item) },
                                modifier = Modifier.width(grid.cardWidth),
                                isPinned = isItemPinned(item, pins),
                            )
                        }
                        repeat(grid.columns - row.size) {
                            Spacer(Modifier.width(grid.cardWidth))
                        }
                    }
                }
            }
        }
    }
}

/** One compact library row: cover, title, subtitle, and a pin mark when pinned. */
@Composable
private fun LibraryListRow(
    item: ShelfItem,
    pinned: Boolean,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .padding(vertical = 6.dp),
    ) {
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (!item.thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    imageVector = FujitoneIcons.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (item.subtitle.isNotBlank()) {
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (pinned) {
            Icon(
                imageVector = FujitoneIcons.Pin,
                contentDescription = stringResource(Res.string.pinned),
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** One of the Library's folder rows: the page [item] opens, behind [icon]. */
/** [logo], when set, is drawn in place of [icon] — a service's own mark. */
data class LibraryLink(val item: ShelfItem, val icon: ImageVector, val logo: DrawableResource? = null)

/**
 * The folders as a plain list — icon, name, chevron, hairlines between — the
 * way a music app's library has always opened, rather than as cards that all
 * look alike because none of them has artwork.
 */
@Composable
internal fun LibraryLinkList(links: List<LibraryLink>, onClick: (ShelfItem) -> Unit) {
    Column(Modifier.padding(top = 4.dp, bottom = 22.dp)) {
        links.forEachIndexed { index, link ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .clickable { onClick(link.item) }
                    .padding(horizontal = PAGE_GUTTER),
            ) {
                if (link.logo != null) {
                    // A mark, not a glyph: white on dark, black on light, with
                    // its cut-outs left clear.
                    Icon(
                        painter = painterResource(link.logo),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(LINK_ICON_SIZE),
                    )
                } else {
                    Icon(
                        imageVector = link.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(LINK_ICON_SIZE),
                    )
                }
                Spacer(Modifier.width(LINK_ICON_GAP))
                Text(
                    text = link.item.title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = FujitoneIcons.ChevronRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = .6f),
                    modifier = Modifier.size(20.dp),
                )
            }
            if (index < links.lastIndex) {
                HorizontalDivider(
                    modifier = Modifier.padding(start = PAGE_GUTTER + LINK_ICON_SIZE + LINK_ICON_GAP),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

private val LINK_ICON_SIZE = 24.dp
private val LINK_ICON_GAP = 16.dp

/**
 * The one shelf on this page that can be written to: it leads with the tile
 * that creates a playlist, and holding a card gets rename and delete on top of
 * the queue actions every other shelf's menu offers.
 */
@Composable
private fun NewPlaylistShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    onNewPlaylist: () -> Unit,
    onShowAll: () -> Unit,
) {
    val creationCard: @Composable () -> Unit = {
        NewShelfCard(
            icon = FujitoneIcons.Plus,
            label = stringResource(Res.string.new_playlist),
            subtitle = stringResource(Res.string.saved_to_youtube_music),
            onClick = onNewPlaylist,
        )
    }
    val hasPlaylists = shelf.items.isNotEmpty()
    LibraryGridShelf(
        shelf = shelf,
        onItemClick = onItemClick,
        onItemLongPress = onItemLongPress,
        onShowAll = onShowAll,
        leadingCard = if (!hasPlaylists) creationCard else null,
        trailingCard = if (hasPlaylists) creationCard else null,
    )
}

/** A Library shelf's preview row never swipes past this many cards. */
private const val LIBRARY_ROW_MAX_ITEMS = 5

/**
 * A Library shelf: a sideways-scrolling row of [SHELF_CARD_WIDTH] cards, the
 * same as every other shelf, but stopped at [LIBRARY_ROW_MAX_ITEMS] rather
 * than left to run the shelf's whole length — with a "Show all" beside the
 * title whenever there's more than that, opening the rest as a
 * vertically-scrolling grid instead. See [LibraryGridPage].
 *
 * [leadingCard], if given, occupies the first slot and counts against that
 * cap — see [NewPlaylistShelf].
 */
@Composable
internal fun LibraryGridShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    onShowAll: () -> Unit,
    leadingCard: (@Composable () -> Unit)? = null,
    trailingCard: (@Composable () -> Unit)? = null,
    pinnedPlaylists: List<String> = emptyList(),
) {
    val extraCount = (if (leadingCard != null) 1 else 0) + (if (trailingCard != null) 1 else 0)
    val visibleItems = shelf.items.take((LIBRARY_ROW_MAX_ITEMS - extraCount).coerceAtLeast(0))
    val cardKeys = remember(visibleItems) { shelfCardKeys(visibleItems) }
    Column(Modifier.padding(bottom = 26.dp)) {
        SectionHeader(
            title = shelf.title,
            subtitle = shelf.subtitle,
            onShowAll = onShowAll.takeIf { shelf.items.size + extraCount > LIBRARY_ROW_MAX_ITEMS },
        )
        ShelfRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING),
            flingBehavior = ScrollableDefaults.flingBehavior(),
        ) {
            leadingCard?.let { card -> item(key = "leading") { card() } }
            items(visibleItems.size, key = { cardKeys[it] }) { index ->
                val item = visibleItems[index]
                ShelfCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongPress = { onItemLongPress(item) },
                    isPinned = (item.browseId != null && item.browseId in pinnedPlaylists) || item.pinned,
                )
            }
            trailingCard?.let { card -> item(key = "trailing") { card() } }
        }
    }
}

/**
 * One key per card in a shelf row, unique however the cards repeat. A lazy row
 * throws on a key it has seen twice, and two cards can share a browse id (a
 * shelf that lists one twice) or, with none, a title. Prefixed so no card's
 * key can be the row's "leading" or "trailing" card's.
 */
internal fun shelfCardKeys(items: List<ShelfItem>): List<String> {
    val seen = HashMap<String, Int>()
    return items.map { item ->
        val base = "card:" + (item.browseId ?: item.videoId ?: item.title)
        val count = (seen[base] ?: 0) + 1
        seen[base] = count
        if (count == 1) base else "$base#$count"
    }
}

/**
 * Everything a Library shelf's "Show all" opens onto — the same cards, at the
 * same [libraryGrid] width, run down the screen instead of stopping at one row.
 */
@Composable
fun LibraryGridPage(
    shelf: HomeShelf,
    gridState: LazyGridState,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    onNewPlaylist: (() -> Unit)? = null,
) {
    // Re-read live rather than trusting [shelf] to already be sorted: this page
    // is opened from a snapshot (see `AppRoute.LibraryShowAll`), and a
    // pin toggled from this page's own long-press menu must move the card
    // immediately rather than waiting for the row underneath to be revisited.
    val pinnedPlaylists by AppUi.host.pinnedPlaylists.collectAsStateWithLifecycle()
    val librarySort by AppUi.host.librarySort.collectAsStateWithLifecycle()
    // Pinning wins over the default order, but an explicit sort is a stronger,
    // more deliberate signal than a pin and is left to reorder the whole grid,
    // pinned cards included.
    val sortedShelf = shelf.pinnedFirst(pinnedPlaylists).sortedForLibrary(librarySort)
    BoxWithConstraints(modifier.fillMaxSize()) {
        val grid = libraryGrid(maxWidth - PAGE_GUTTER * 2)
        LazyVerticalGrid(
            columns = GridCells.Fixed(grid.columns),
            state = gridState,
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(LIBRARY_GRID_SPACING),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.padding(horizontal = PAGE_GUTTER),
        ) {
            if (onNewPlaylist != null) {
                item(key = "leading") {
                    NewShelfCard(
                        icon = FujitoneIcons.Plus,
                        label = stringResource(Res.string.new_playlist),
                        subtitle = stringResource(Res.string.saved_to_youtube_music),
                        onClick = onNewPlaylist,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            items(sortedShelf.items, key = { it.browseId ?: it.title }) { item ->
                ShelfCard(
                    item = item,
                    onClick = { onItemClick(item) },
                    onLongPress = { onItemLongPress(item) },
                    modifier = Modifier.fillMaxWidth(),
                    isPinned = item.pinned || (item.browseId != null && item.browseId in pinnedPlaylists),
                )
            }
        }
    }
}

/**
 * Moves whichever of this shelf's cards are in [pinned] to the front, in the
 * order they were pinned, leaving everything else in its existing order behind
 * them.
 *
 * A no-op on any shelf that isn't Playlists: [pinned] only ever holds playlist
 * browse ids, so an album or artist shelf never has a card that matches.
 */
private fun HomeShelf.pinnedFirst(pinned: List<String>): HomeShelf {
    if (pinned.isEmpty()) return this
    val byId = items.filter { it.browseId != null }.associateBy { it.browseId }
    val pinnedItems = pinned.mapNotNull { byId[it] }
    if (pinnedItems.isEmpty()) return this
    val pinnedSet = pinnedItems.toSet()
    return copy(items = pinnedItems + items.filter { it !in pinnedSet })
}

private fun HomeShelf.sortedForLibrary(sort: LibrarySort): HomeShelf =
    copy(items = sortLibraryItems(items, sort))

/** The library feed whose cards are the account's own — see [NewPlaylistShelf]. */
private const val PLAYLISTS = AppleRepository.PLAYLISTS_SHELF
