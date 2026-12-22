package app.fujitone.ui.screens

import app.fujitone.sharedui.resources.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.fujitone.data.AppleRepository
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.settings.LibrarySort
import app.fujitone.data.settings.LibraryViewType
import app.fujitone.ui.AppUi
import app.fujitone.ui.components.MessageState
import app.fujitone.ui.components.PAGE_GUTTER
import app.fujitone.ui.components.PillTextField
import app.fujitone.ui.components.librarySkeleton
import app.fujitone.ui.icons.FujitoneIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** One page of a remote section listing; matches the Go core's default paging. */
private const val SECTION_PAGE_SIZE = 50

/**
 * One section of the Library hub (iOS 27): Playlists, Albums, Artists, Songs,
 * Downloads or Local Files. Each gets its own page with its own sort, search,
 * favorites toggle, paging and empty/error states.
 */
@Composable
fun LibrarySectionScreen(
    kind: LibrarySectionKind,
    signedIn: Boolean,
    pins: List<ShelfItem>,
    downloads: LibraryDownloads,
    links: List<LibraryLink>,
    deviceItems: List<ShelfItem>,
    contentPadding: PaddingValues,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: (ShelfItem) -> Unit,
    onNewPlaylist: () -> Unit,
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val librarySort by AppUi.host.librarySort.collectAsStateWithLifecycle()
    val libraryViewType by AppUi.host.libraryViewType.collectAsStateWithLifecycle()
    var term by rememberSaveable(kind) { mutableStateOf("") }
    var debouncedTerm by remember(kind) { mutableStateOf("") }
    var favoritesOnly by rememberSaveable(kind) { mutableStateOf(false) }
    LaunchedEffect(term) {
        delay(300)
        debouncedTerm = term.trim()
    }
    var retryNonce by remember(kind) { mutableStateOf(0) }

    var pageItems by remember(kind) { mutableStateOf<List<ShelfItem>>(emptyList()) }
    var continuation by remember(kind) { mutableStateOf<String?>(null) }
    var pageLoading by remember(kind) { mutableStateOf(false) }
    var pageError by remember(kind) { mutableStateOf<String?>(null) }
    var pageLoaded by remember(kind) { mutableStateOf(false) }
    val loadFailedMessage = stringResource(Res.string.library_load_failed)
    val scope = rememberCoroutineScope()
    val remote = kind.isRemotePaged
    val favoritesApplies = kind.hasFavoritesFilter

    LaunchedEffect(kind, librarySort, debouncedTerm, favoritesOnly, signedIn, retryNonce) {
        if (!remote) return@LaunchedEffect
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
            kind = kind.kind,
            sort = librarySortParam(librarySort),
            term = debouncedTerm,
            favorites = favoritesApplies && favoritesOnly,
            offset = 0,
            limit = SECTION_PAGE_SIZE,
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
        if (item.browseId == null && item.videoId != null) onItemClick(item) else onItemClick(item)
    }
    val title = sectionTitle(kind)
    val albumsLabel = stringResource(Res.string.albums)
    val playlistsLabel = stringResource(Res.string.playlists)
    val artistsLabel = stringResource(Res.string.artists)
    val songsLabel = stringResource(Res.string.library_songs)
    val emptyLabel = stringResource(Res.string.search_library_empty)
    val noResultsLabel = stringResource(Res.string.search_library_no_results)

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        item(key = "section:header") {
            LibrarySectionHeader(
                title = title,
                sort = librarySort,
                viewType = libraryViewType,
                onSort = { AppUi.host.setLibrarySort(it) },
                onViewType = { AppUi.host.setLibraryViewType(it) },
            )
        }
        if (remote || kind == LibrarySectionKind.DOWNLOADS) {
            item(key = "section:search") {
                PillTextField(
                    value = term,
                    onValueChange = { term = it },
                    placeholder = stringResource(Res.string.search_library_hint),
                    modifier = Modifier.padding(horizontal = PAGE_GUTTER, vertical = 6.dp),
                )
            }
        }
        if (favoritesApplies && remote) {
            item(key = "section:favorites") {
                LibraryChip(
                    label = stringResource(Res.string.favorites_only),
                    selected = favoritesOnly,
                    onClick = { favoritesOnly = !favoritesOnly },
                    modifier = Modifier.padding(horizontal = PAGE_GUTTER, vertical = 4.dp),
                )
            }
        }

        when {
            kind == LibrarySectionKind.DOWNLOADS -> downloadsPage(
                downloads = downloads,
                term = debouncedTerm,
                links = links,
                pins = pins,
                viewType = libraryViewType,
                itemClick = itemClick,
                itemLongPress = onItemLongPress,
                labels = listOf(albumsLabel, playlistsLabel, artistsLabel, songsLabel),
                emptyLabel = emptyLabel,
                noResultsLabel = noResultsLabel,
            )
            kind == LibrarySectionKind.LOCAL_FILES -> localFilesPage(
                links = links,
                deviceItems = filterLibraryItems(deviceItems, debouncedTerm),
                windowed = false,
                pins = pins,
                viewType = libraryViewType,
                sort = librarySort,
                itemClick = itemClick,
                itemLongPress = onItemLongPress,
            )
            !signedIn -> item(key = "section:signin") {
                MessageState(
                    message = stringResource(Res.string.library_sign_in_description),
                    actionLabel = stringResource(Res.string.sign_in),
                    onAction = onSignIn,
                )
            }
            pageLoading && pageItems.isEmpty() -> librarySkeleton()
            pageError != null -> item(key = "section:error") {
                MessageState(
                    pageError.orEmpty(),
                    actionLabel = stringResource(Res.string.retry),
                    onAction = { retryNonce++ },
                )
            }
            pageLoaded && pageItems.isEmpty() -> item(key = "section:empty") {
                MessageState(
                    message = stringResource(
                        if (debouncedTerm.isBlank()) Res.string.search_library_empty else Res.string.search_library_no_results,
                    ),
                )
            }
            else -> {
                if (kind == LibrarySectionKind.PLAYLISTS) {
                    item(key = "section:new-playlist") {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = PAGE_GUTTER, vertical = 6.dp),
                        ) {
                            LibraryChip(
                                label = stringResource(Res.string.new_playlist),
                                selected = false,
                                onClick = onNewPlaylist,
                            )
                        }
                    }
                }
                item(key = "section:items") {
                    LibraryItemsGrid(
                        items = sortLibraryItems(pageItems, librarySort),
                        pins = pins,
                        viewType = libraryViewType,
                        onClick = itemClick,
                        onLongPress = onItemLongPress,
                    )
                }
                if (continuation != null) {
                    item(key = "section:more") {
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

@Composable
private fun sectionTitle(kind: LibrarySectionKind): String = when (kind) {
    LibrarySectionKind.PLAYLISTS -> stringResource(Res.string.playlists)
    LibrarySectionKind.ALBUMS -> stringResource(Res.string.albums)
    LibrarySectionKind.ARTISTS -> stringResource(Res.string.artists)
    LibrarySectionKind.SONGS -> stringResource(Res.string.library_songs)
    LibrarySectionKind.DOWNLOADS -> stringResource(Res.string.library_downloads)
    LibrarySectionKind.LOCAL_FILES -> stringResource(Res.string.local_files)
}

/** The page's large heading with the sort and grid/list actions beside it. */
@Composable
private fun LibrarySectionHeader(
    title: String,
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
        Text(
            text = title,
            style = MaterialTheme.typography.displayLarge,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f),
        )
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

/** The Downloads page: Albums, Playlists, Artists and Songs sub-sections. */
private fun androidx.compose.foundation.lazy.LazyListScope.downloadsPage(
    downloads: LibraryDownloads,
    term: String,
    links: List<LibraryLink>,
    pins: List<ShelfItem>,
    viewType: LibraryViewType,
    itemClick: (ShelfItem) -> Unit,
    itemLongPress: (ShelfItem) -> Unit,
    labels: List<String>,
    emptyLabel: String,
    noResultsLabel: String,
) {
    val filtered = filterDownloads(downloads, term)
    val deviceFolder = links.firstOrNull { it.item.browseId == "local:downloads" }
    val hasFolderMatch = deviceFolder != null && (
        term.isBlank() || deviceFolder.item.title.contains(term, ignoreCase = true)
        )
    if (filtered.isEmpty && !hasFolderMatch && links.none { it.item.browseId == "local:all" }) {
        item(key = "downloads:empty") {
            MessageState(message = if (term.isBlank()) emptyLabel else noResultsLabel)
        }
        return
    }
    val subLists = listOf(filtered.albums, filtered.playlists, filtered.artists, filtered.songs)
    subLists.forEachIndexed { index, items ->
        if (items.isNotEmpty()) {
            item(key = "downloads:sub:$index") {
                Column(Modifier.padding(bottom = 18.dp)) {
                    SectionHeader(title = labels.getOrElse(index) { "" })
                    LibraryItemsGrid(
                        items = sortLibraryItems(items, LibrarySort.DEFAULT),
                        pins = pins,
                        viewType = viewType,
                        onClick = itemClick,
                        onLongPress = itemLongPress,
                    )
                }
            }
        }
    }
    if (hasFolderMatch || links.any { it.item.browseId == "local:all" }) {
        val folderLinks = links.filter {
            it.item.browseId == "local:downloads" || it.item.browseId == "local:all" || it.item.browseId == "local:cache"
        }.filter { term.isBlank() || it.item.title.contains(term, ignoreCase = true) }
        if (folderLinks.isNotEmpty()) {
            item(key = "downloads:folders") {
                Column(Modifier.padding(bottom = 18.dp)) {
                    SectionHeader(title = stringResource(Res.string.library_downloads))
                    LibraryLinkList(links = folderLinks, onClick = itemClick)
                }
            }
        }
    }
}

/** The Local Files page: the device's local folders and any on-device items. */
private fun androidx.compose.foundation.lazy.LazyListScope.localFilesPage(
    links: List<LibraryLink>,
    deviceItems: List<ShelfItem>,
    windowed: Boolean,
    pins: List<ShelfItem>,
    viewType: LibraryViewType,
    sort: LibrarySort,
    itemClick: (ShelfItem) -> Unit,
    itemLongPress: (ShelfItem) -> Unit,
) {
    val localLinks = links.filter {
        it.item.browseId == "local:all" || it.item.browseId == CACHE_FOLDER_KEY || it.item.browseId == "local:downloads"
    }
    if (localLinks.isEmpty() && deviceItems.isEmpty()) {
        item(key = "local:empty") {
            MessageState(message = stringResource(Res.string.search_library_empty))
        }
        return
    }
    if (localLinks.isNotEmpty()) {
        item(key = "local:links") {
            LibraryLinkList(links = localLinks, onClick = itemClick)
        }
    }
    if (deviceItems.isNotEmpty()) {
        item(key = "local:items") {
            Column(Modifier.padding(bottom = 18.dp)) {
                SectionHeader(title = stringResource(Res.string.on_device))
                LibraryItemsGrid(
                    items = sortLibraryItems(deviceItems, sort),
                    pins = pins,
                    viewType = viewType,
                    onClick = itemClick,
                    onLongPress = itemLongPress,
                )
            }
        }
    }
}

/** The cached-songs device folder id; mirrors the app's `CACHE_FOLDER_BROWSE_ID`. */
private const val CACHE_FOLDER_KEY = "local:cache"
