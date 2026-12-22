package app.fujitone.ui.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import app.fujitone.data.model.HEADER_ART_PX
import app.fujitone.data.model.HomeShelf
import app.fujitone.data.model.ShelfItem
import app.fujitone.data.model.artworkAt
import app.fujitone.ui.components.PAGE_GUTTER
import app.fujitone.ui.components.contextClick
import app.fujitone.ui.components.longPressMenuClickable
import app.fujitone.ui.icons.FujitoneIcons

/**
 * The editorial blocks Apple's New, Radio and Home pages share: the hero
 * carousel over wide artwork, the link grid at the foot of a page, and the
 * paragraph block.
 */

/** Apple's editorial heroes are 16:9 pictures with the badge, title and blurb over the foot. */
internal const val HERO_ASPECT = 16f / 9f

private val HERO_SHAPE = RoundedCornerShape(18.dp)

@Composable
internal fun HeroCarousel(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
    onItemLongPress: ((ShelfItem) -> Unit)?,
) {
    if (shelf.items.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().padding(bottom = 22.dp)) {
        // One full card and the corner of the next, as iOS 27's featured carousel.
        val cardWidth = if (maxWidth >= 700.dp) 520.dp else maxWidth * 0.86f
        LazyRow(
            contentPadding = PaddingValues(horizontal = PAGE_GUTTER),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shelf.items, key = { it.browseId ?: it.videoId ?: it.title }) { item ->
                HeroCard(
                    item = item,
                    modifier = Modifier.width(cardWidth),
                    onClick = { onItemClick(item) },
                    onLongPress = onItemLongPress?.let { { it(item) } },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HeroCard(
    item: ShelfItem,
    onClick: () -> Unit,
    onLongPress: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .aspectRatio(HERO_ASPECT)
            .clip(HERO_SHAPE)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .longPressMenuClickable(onClick = onClick, onLongClick = onLongPress)
            .contextClick(onLongPress),
    ) {
        AsyncImage(
            model = (item.wideThumbnailUrl ?: item.thumbnailUrl)?.artworkAt(HERO_ART_PX),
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
                        0.45f to Color.Black.copy(alpha = 0.18f),
                        1f to Color.Black.copy(alpha = 0.82f),
                    ),
                ),
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            if (item.badge.isNotBlank()) {
                Text(
                    text = item.badge.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 0.8.sp,
                    color = Color.White.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val blurb = item.subtitle.ifBlank { item.note }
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

/** Apple's 16:9 editorial heroes come at 1920px wide. */
private const val HERO_ART_PX = 1920

/**
 * A section's links ("More to Explore", its genre list) as a grid of compact
 * tiles, two columns on a phone and wider on a tablet.
 */
@Composable
internal fun LinksSection(
    shelf: HomeShelf,
    onItemClick: (ShelfItem) -> Unit,
) {
    Column(Modifier.padding(bottom = 24.dp)) {
        if (shelf.title.isNotBlank()) {
            SectionHeader(shelf.title, shelf.subtitle, large = true)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER)) {
            val columns = when {
                maxWidth >= 720.dp -> 4
                maxWidth >= 520.dp -> 3
                else -> 2
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shelf.items.chunked(columns).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { item ->
                            LinkTile(
                                title = item.title,
                                onClick = { onItemClick(item) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun LinkTile(title: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = FujitoneIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** Apple's paragraph block: a heading if it has one, then its words. */
@Composable
internal fun TextSection(shelf: HomeShelf) {
    if (shelf.subtitle.isBlank()) return
    Column(Modifier.padding(horizontal = PAGE_GUTTER).padding(bottom = 22.dp)) {
        if (shelf.title.isNotBlank()) {
            Text(
                text = shelf.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
        Text(
            text = shelf.subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 22.sp,
        )
    }
}

/** A shelf's heading chevron opens its full page when the caller can navigate and Apple gave one. */
internal fun shelfShowAllAction(
    shelf: HomeShelf,
    onShelfShowAll: ((HomeShelf) -> Unit)?,
): (() -> Unit)? =
    if (onShelfShowAll != null && shelf.moreBrowseId != null) {
        { onShelfShowAll(shelf) }
    } else {
        null
    }

/** The card width New and Radio use for their card shelves. */
internal val EDITORIAL_SHELF_CARD_WIDTH: Dp = 162.dp
