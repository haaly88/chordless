package app.chordless.music.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.Icons
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import app.chordless.music.data.Track
import coil.compose.AsyncImage

// ---------- backdrop ----------
@Composable
fun AuroraBackground(content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxSize()) {
        val scheme = MaterialTheme.colorScheme
        val dark = scheme.background.red < 0.5f
        val tint = scheme.primary.copy(alpha = if (dark) 0.20f else 0.10f)
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.linearGradient(
                    listOf(
                        tint,
                        scheme.background,
                        scheme.background,
                    ),
                )
            )
        )
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    0.5f to tint.copy(alpha = if (dark) 0.14f else 0.08f),
                    1.2f to Color.Transparent,
                    center = androidx.compose.ui.geometry.Offset(0.5f, 0.0f),
                    radius = 1400f,
                )
            )
        )
        content()
    }
}

// ---------- header / sections ----------
/** Section header — large, bold, with generous spacing. */
@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.W800,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

// ---------- cover & cards ----------
@Composable
fun Artwork(
    url: String,
    size: Dp = 56.dp,
    radius: Dp = 12.dp,
) {
    if (url.isBlank()) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(radius))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text("♪", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.titleLarge)
        }
    } else {
        AsyncImage(
            model = url,
            contentDescription = null,
            modifier = Modifier
                .size(size)
                .clip(RoundedCornerShape(radius)),
            contentScale = ContentScale.Crop,
        )
    }
}

@Composable
fun CoverCard(
    title: String,
    subtitle: String,
    image: String,
    onClick: () -> Unit,
    size: Dp = 210.dp,
) {
    // Title/subtitle are overlaid on the cover scrim — no duplicate text below.
    BigCoverTile(
        title = title,
        subtitle = subtitle,
        image = image,
        onClick = onClick,
        modifier = Modifier
            .width(size)
            .height(size),
    )
}

private fun Modifier.paddingTop() = this.then(padding(top = 10.dp))

// ---------- marquee title ----------
@Composable
fun MarqueeText(
    text: String,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyLarge,
    color: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier,
    textAlign: TextAlign = TextAlign.Start,
) {
    // Reset the measurement whenever the text (i.e. the track) changes.
    var needsScroll by remember(text) { mutableStateOf(false) }
    var viewportW by remember(text) { mutableStateOf(0) }
    var textW by remember(text) { mutableStateOf(0) }
    val density = LocalDensity.current
    Box(
        modifier = modifier
            .clipToBounds()
            .onSizeChanged { viewportW = it.width },
    ) {
        if (!needsScroll) {
            Text(
                text,
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = textAlign,
                modifier = Modifier.fillMaxWidth(),
                onTextLayout = {
                    textW = it.size.width
                    needsScroll = textW > viewportW && viewportW > 0
                },
            )
        } else {
            val transition = rememberInfiniteTransition(label = "marquee")
            val travel = with(density) { (textW + with(density) { 48.dp.toPx() }).toDp() }
            val offsetX by transition.animateFloat(
                initialValue = 0f,
                targetValue = -travel.value,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = (travel.value * 28).toInt().coerceAtLeast(4000), easing = LinearEasing),
                ),
                label = "marqueeX",
            )
            Row(modifier = Modifier.offset(x = offsetX.dp)) {
                Text(text, style = style, color = color, maxLines = 1, softWrap = false)
                Spacer(Modifier.width(48.dp))
                Text(text, style = style, color = color, maxLines = 1, softWrap = false)
            }
        }
    }
}

// ---------- track row ----------
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    onClick: () -> Unit,
    index: Int = -1,
    isFavorite: Boolean = false,
    onToggleFavorite: (() -> Unit)? = null,
    isCurrent: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    val chip = kindChip(track.kind)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(onClick = onClick, onLongClick = { onLongClick() })
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            )
            .background(
                if (isCurrent) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.60f)
                else Color.Transparent
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (index >= 0) {
            Text(
                "%02d".format(index + 1),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(24.dp),
            )
        }
        Artwork(track.thumbnail, size = 56.dp, radius = 16.dp)
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (chip != null) KindBadge(chip)
                Text(
                    track.title.ifBlank { "Unknown title" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Text(
                track.artist.ifBlank { "Unknown artist" },
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (track.duration > 0) {
            Text(
                fmtDur(track.duration),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (onRemove != null) {
            // Explicit remove affordance (e.g. removing from a playlist) —
            // never reuse the heart icon for a destructive action.
            IconButton(onClick = onRemove) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Remove",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else if (onToggleFavorite != null) {
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    if (isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                    contentDescription = "Favorite",
                    tint = if (isFavorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun Modifier.paddingRow() = this.then(padding(horizontal = 8.dp, vertical = 6.dp))

@Composable
fun KindBadge(kind: String) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .paddingRow2(),
    ) {
        Text(kind.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun Modifier.paddingRow2() = this.then(padding(horizontal = 7.dp, vertical = 2.dp))

private fun kindChip(kind: String): String? = when (kind) {
    "song" -> "Song"
    "video" -> "Video"
    "album" -> "Album"
    "artist" -> "Artist"
    else -> null
}

// ---------- states ----------
@Composable
fun ErrorBox(message: String, onRetry: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.size(56.dp))
        Text(message.ifBlank { "Something went wrong" }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onRetry) { Text("Retry") }
    }
}

@Composable
fun LoadingBox() {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Spacer(Modifier.size(56.dp))
        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
fun EmptyState(title: String, subtitle: String? = null) {
    Box(
        modifier = Modifier.fillMaxSize().padding(40.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("♪", style = MaterialTheme.typography.displaySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(14.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
    }
}

fun fmtDur(sec: Long): String {
    val s = sec.coerceAtLeast(0)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
    else "%d:%02d".format(s / 60, s % 60)
}

fun fmtMs(ms: Long): String {
    val s = (ms / 1000).toInt().coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
