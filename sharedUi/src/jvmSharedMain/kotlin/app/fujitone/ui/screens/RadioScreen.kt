package app.fujitone.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fujitone.data.model.CARD_ART_PX
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.RadioStation
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.Song
import app.fujitone.data.model.UiState
import app.fujitone.data.model.artworkAt
import app.fujitone.sharedui.resources.Res
import app.fujitone.sharedui.resources.nothing_to_explore
import app.fujitone.sharedui.resources.radio_live
import app.fujitone.sharedui.resources.radio_on_air
import app.fujitone.sharedui.resources.radio_your_station
import app.fujitone.sharedui.resources.retry
import app.fujitone.ui.components.MessageState
import app.fujitone.ui.components.PAGE_GUTTER
import app.fujitone.ui.components.PullToRefresh
import app.fujitone.ui.components.SearchPlayingBars
import app.fujitone.ui.components.contextClick
import app.fujitone.ui.components.feedSkeleton
import app.fujitone.ui.components.longPressMenuClickable
import app.fujitone.ui.components.thumbnailBorder
import app.fujitone.ui.icons.FujitoneIcons
import coil3.compose.AsyncImage
import org.jetbrains.compose.resources.stringResource

/**
 * Apple Music's Radio tab (iOS 27): the editorial "radio" grouping under a
 * large page title — live On Air broadcasts as 16:9 heroes first, then the
 * account's own station ("Your Station"), then Apple's program, station and
 * broadcaster shelves in the card style each Apple shelf style calls for, and
 * the broadcaster links at the foot.
 *
 * The section order, layout mapping and heading clean-up are pure functions in
 * [RadioBrowser.kt]; this screen only draws them.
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
    /** The account's own station(s), shown right after On Air when there are any. */
    personalStations: List<RadioStation> = emptyList(),
) {
    val liveLabel = stringResource(Res.string.radio_live)
    val onAirTitle = stringResource(Res.string.radio_on_air)
    val yourStationTitle = stringResource(Res.string.radio_your_station)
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
                    val sections = radioSections(
                        shelves = state.data,
                        personalStations = personalStations,
                        personalTitle = yourStationTitle,
                        onAirTitle = onAirTitle,
                        pageTitle = title,
                    )
                    if (sections.isEmpty()) {
                        item(key = "empty") {
                            MessageState(stringResource(Res.string.nothing_to_explore))
                        }
                    } else {
                        sections.forEachIndexed { index, section ->
                            val shelf = section.shelf
                            val key = "radio:$index:${section.layout}:${section.heading}:${shelf.style}"
                            val showAll = shelfShowAllAction(shelf, onShelfShowAll)
                            val openItem: (ShelfItem) -> Unit = { item ->
                                onItemClick(item, section.heading.ifBlank { title })
                            }
                            when (section.layout) {
                                RadioSectionLayout.YOUR_STATION -> item(key = key) {
                                    YourStationSection(
                                        shelf = shelf,
                                        heading = section.heading,
                                        onItemClick = openItem,
                                        onItemLongPress = onItemLongPress,
                                    )
                                }
                                RadioSectionLayout.ON_AIR -> item(key = key) {
                                    OnAirCarousel(
                                        shelf = shelf,
                                        heading = section.heading,
                                        liveLabel = liveLabel,
                                        onItemClick = openItem,
                                        onItemLongPress = onItemLongPress,
                                        onShowAll = showAll,
                                    )
                                }
                                RadioSectionLayout.HERO -> item(key = key) {
                                    HeroCarousel(shelf, openItem, onItemLongPress)
                                }
                                RadioSectionLayout.PORTRAIT_SHELF -> item(key = key) {
                                    RadioPortraitShelf(
                                        shelf = shelf.copy(title = section.heading),
                                        onItemClick = openItem,
                                        onItemLongPress = onItemLongPress,
                                        onShowAll = showAll,
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                    )
                                }
                                RadioSectionLayout.TRACKS -> item(key = key) {
                                    EditorialTrackShelf(
                                        shelf = shelf.copy(title = section.heading),
                                        onItemClick = openItem,
                                        onItemLongPress = onItemLongPress,
                                        onShowAll = showAll,
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                        showSubtitle = true,
                                    )
                                }
                                RadioSectionLayout.LINKS -> item(key = key) {
                                    LinksSection(shelf.copy(title = section.heading), openItem)
                                }
                                RadioSectionLayout.TEXT -> if (shelf.subtitle.isNotBlank()) item(key = key) {
                                    TextSection(shelf.copy(title = section.heading))
                                }
                                RadioSectionLayout.SQUARE_SHELF -> item(key = key) {
                                    Shelf(
                                        shelf = shelf.copy(title = section.heading),
                                        onItemClick = openItem,
                                        onItemLongPress = onItemLongPress,
                                        currentSong = currentSong,
                                        isPlaying = isPlaying,
                                        largeHeader = true,
                                        cardWidth = EDITORIAL_SHELF_CARD_WIDTH,
                                        onShowAll = showAll,
                                        showSubtitle = true,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Apple's 16:9 radio artwork runs at hero resolution. */
private const val RADIO_HERO_ART_PX = 1920

/** The red iOS uses for a live broadcast badge. */
private val LIVE_BADGE_COLOR = Color(0xFFE5322D)

/**
 * The account's own station ("Mertcan's Station"): large 16:9 cards under the
 * "Your Station" heading. Tapping one starts the station straight away (Faz 13);
 * the long-press menu still opens the station's own actions.
 */
@Composable
private fun YourStationSection(
    shelf: HomeShelf,
    heading: String,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
) {
    if (shelf.items.isEmpty()) return
    Column(Modifier.padding(bottom = 22.dp)) {
        if (heading.isNotBlank()) {
            SectionHeader(heading, subtitle = "", large = true)
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardWidth = if (maxWidth >= 700.dp) 520.dp else maxWidth * 0.86f
            LazyRow(
                contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(
                    items = shelf.items,
                    key = { index, item -> "station:$index:${item.browseId ?: item.title}" },
                ) { _, item ->
                    YourStationCard(
                        item = item,
                        modifier = Modifier.width(cardWidth),
                        onClick = { onItemClick(item) },
                        onLongPress = onItemLongPress?.let { { it(item) } },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun YourStationCard(
    item: ShelfItem,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(HERO_ASPECT)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .contextClick(onLongPress),
    ) {
        AsyncImage(
            model = (item.wideThumbnailUrl ?: item.thumbnailUrl)?.artworkAt(RADIO_HERO_ART_PX),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.05f),
                        0.45f to Color.Black.copy(alpha = 0.16f),
                        1f to Color.Black.copy(alpha = 0.82f),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = FujitoneIcons.Play,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            val blurb = item.subtitle.ifBlank { item.note }
            if (blurb.isNotBlank() && !blurb.equals(item.title, ignoreCase = true)) {
                Text(
                    text = blurb,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/**
 * Live "On Air" broadcasts: 16:9 hero cards with the station art, a vertical
 * gradient, a red LIVE badge in the corner and a coloured strip along the
 * bottom edge, scrolling horizontally.
 */
@Composable
private fun OnAirCarousel(
    shelf: HomeShelf,
    heading: String,
    liveLabel: String,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
    onShowAll: (() -> Unit)?,
) {
    if (shelf.items.isEmpty()) return
    Column(Modifier.padding(bottom = 22.dp)) {
        if (heading.isNotBlank()) {
            SectionHeader(
                heading,
                shelf.subtitle,
                onShowAll = onShowAll,
                large = true,
                showSubtitle = true,
            )
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val cardWidth = if (maxWidth >= 700.dp) 520.dp else maxWidth * 0.86f
            LazyRow(
                contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                itemsIndexed(
                    items = shelf.items,
                    key = { index, item -> "onair:$index:${item.browseId ?: item.title}" },
                ) { _, item ->
                    OnAirCard(
                        item = item,
                        liveLabel = liveLabel,
                        modifier = Modifier.width(cardWidth),
                        onClick = { onItemClick(item) },
                        onLongPress = onItemLongPress?.let { { it(item) } },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OnAirCard(
    item: ShelfItem,
    liveLabel: String,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(HERO_ASPECT)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .contextClick(onLongPress),
    ) {
        AsyncImage(
            model = (item.wideThumbnailUrl ?: item.thumbnailUrl)?.artworkAt(RADIO_HERO_ART_PX),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize(),
        )
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.10f),
                        0.45f to Color.Black.copy(alpha = 0.20f),
                        1f to Color.Black.copy(alpha = 0.84f),
                    ),
                ),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(4.dp)
                .background(MaterialTheme.colorScheme.primary),
        )
        Row(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(LIVE_BADGE_COLOR)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(Color.White),
            )
            Spacer(Modifier.width(5.dp))
            Text(
                text = liveLabel.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = Color.White,
                maxLines = 1,
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 18.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val blurb = item.subtitle.ifBlank { item.note }.ifBlank { item.badge }
            if (blurb.isNotBlank() && !blurb.equals(item.title, ignoreCase = true)) {
                Text(
                    text = blurb,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.86f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** Apple's portrait (2:3) station and show covers. */
@Composable
private fun RadioPortraitShelf(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
    onShowAll: (() -> Unit)?,
    currentSong: Song?,
    isPlaying: Boolean,
) {
    if (shelf.items.isEmpty()) return
    Column(Modifier.padding(bottom = 22.dp)) {
        if (shelf.title.isNotBlank()) {
            SectionHeader(
                shelf.title,
                shelf.subtitle,
                onShowAll = onShowAll,
                large = true,
                showSubtitle = true,
            )
        }
        val isCurrentItem = shelf.items.playingItemMatcher(currentSong)
        LazyRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(
                items = shelf.items,
                key = { index, item -> "portrait:$index:${item.browseId ?: item.title}" },
            ) { _, item ->
                RadioPortraitCard(
                    item = item,
                    isCurrent = isCurrentItem(item),
                    isPlaying = isCurrentItem(item) && isPlaying,
                    onClick = { onItemClick(item) },
                    onLongPress = onItemLongPress?.let { { it(item) } },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RadioPortraitCard(
    item: ShelfItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?,
) {
    Column(
        modifier = Modifier
            .width(132.dp)
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .contextClick(onLongPress),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .thumbnailBorder(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            AsyncImage(
                model = item.thumbnailUrl.artworkAt(CARD_ART_PX),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            if (isCurrent && isPlaying) SearchPlayingBars(Modifier.align(Alignment.Center))
        }
        Spacer(Modifier.height(10.dp))
        if (item.badge.isNotBlank()) {
            Text(
                text = item.badge,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = item.title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val subtitle = localizeCardSubtitle(item.subtitle)
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
