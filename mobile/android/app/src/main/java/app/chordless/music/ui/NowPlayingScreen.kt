package app.chordless.music.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.chordless.music.R
import app.chordless.music.data.LocalStore
import app.chordless.music.data.LyricsRepo
import app.chordless.music.data.Track
import app.chordless.music.player.PlayerManager
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

@Composable
fun NowPlayingScreen(
    onOpenQueue: () -> Unit,
    onShareCard: (Track, Long, Long) -> Unit,
) {
    val track by PlayerManager.current.collectAsState()
    val position by PlayerManager.positionMs.collectAsState()
    val isPlaying by PlayerManager.isPlaying.collectAsState()
    val loading by PlayerManager.loading.collectAsState()
    val error by PlayerManager.error.collectAsState()
    val shuffle by PlayerManager.shuffle.collectAsState()
    val repeat by PlayerManager.repeat.collectAsState()
    val speed by PlayerManager.speed.collectAsState()
    val sleepRemaining by PlayerManager.sleepRemainingSec.collectAsState()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var favIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var showLyrics by remember { mutableStateOf(false) }
    var karaoke by remember { mutableStateOf(false) }
    var translating by remember { mutableStateOf(false) }
    var langTarget by remember { mutableStateOf("id") }
    var volume by remember { mutableStateOf(1f) }
    var vibes by remember { mutableStateOf<List<ArtworkTagger.Vibe>>(emptyList()) }

    val t = track
    LaunchedEffect(t?.id ?: "") {
        favIds = LocalStore.favorites(ctx).map { it.id }.toSet()
    }

    // On-device artwork classification -> vibe tags.
    LaunchedEffect(t?.id, t?.thumbnail) {
        val url = t?.thumbnail.orEmpty()
        vibes = if (url.isBlank()) emptyList() else ArtworkTagger.tag(ctx, url)
    }

    var syncedRaw by remember(t?.id) { mutableStateOf("") }
    LaunchedEffect(t?.id) {
        val tr = t
        syncedRaw = if (tr == null) "" else LyricsRepo.get(
            tr.artist,
            tr.title,
            tr.album,
            tr.duration.toInt(),
        ).synced
    }

    val syncedLines = remember(syncedRaw) { LyricsRepo.parseLrc(syncedRaw) }
    val palette = rememberArtworkColors(t?.thumbnail ?: "")
    val activeIdx = remember(syncedLines, position) {
        syncedLines.indexOfLast { it.first <= position }.coerceAtLeast(0)
    }
    val activeLine = syncedLines.getOrNull(activeIdx)?.second.orEmpty()
    val dur = PlayerManager.durationMs()

    Box(modifier = Modifier.fillMaxSize()) {
        // --- Full-bleed artwork backdrop (own composable: position ticks must
        // not re-render the expensive blurred artwork/cover every update) ---
        NowPlayingBackdrop(
            track = t,
            palette = palette,
            modifier = Modifier.fillMaxSize(),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Header zone takes all spare height; the transport controls below
            // always stay visible (they no longer scroll away).
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                val byWidth = maxWidth * 0.76f
                val byHeight = maxHeight * 0.52f
                val wanted = when {
                    byWidth < byHeight && byWidth < 280.dp -> byWidth
                    byHeight < 280.dp -> byHeight
                    else -> 280.dp
                }
                val cover = if (wanted < 110.dp) 110.dp else wanted

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Spacer(Modifier.height(10.dp))

                    NowPlayingHeader(track = t, palette = palette, coverSize = cover)

                    if (vibes.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        LazyRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            contentPadding = PaddingValues(horizontal = 2.dp),
                        ) {
                            items(vibes) { vibe ->
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        vibe.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    if (t == null) {
                        Text(
                            "Nothing playing",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    } else {
                        // --- Active lyric line: large, high-contrast card ---
                        if (activeLine.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.96f),
                                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.74f),
                                            )
                                        )
                                    )
                                    .border(
                                        1.dp,
                                        Color.White.copy(alpha = 0.10f),
                                        RoundedCornerShape(22.dp),
                                    )
                                    .clickable { showLyrics = true }
                                    .padding(horizontal = 18.dp, vertical = 14.dp),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                    Text(
                                        activeLine,
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.SemiBold,
                                            lineHeight = 22.sp,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                        }

                        // One status line only (error wins, then loading, then stats).
                        val statusText = when {
                            error != null -> error!!
                            loading -> "Loading…"
                            else -> PlayerManager.statsLine()
                        }
                        Text(
                            statusText,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (error != null) MaterialTheme.colorScheme.error
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            if (t != null) {
                // --- Progress (scrub locally, seek once on release so the
                // position tick does not fight the thumb while dragging) ---
                var scrubbing by remember(t.id) { mutableStateOf(false) }
                var scrubValue by remember(t.id) { mutableStateOf(0f) }
                Slider(
                    value = if (scrubbing) scrubValue
                    else position.toFloat().coerceIn(0f, dur.coerceAtLeast(1).toFloat()),
                    onValueChange = { scrubbing = true; scrubValue = it },
                    onValueChangeFinished = {
                        PlayerManager.seekTo(scrubValue.toLong())
                        scrubbing = false
                    },
                    valueRange = 0f..dur.coerceAtLeast(1).toFloat(),
                    colors = SliderDefaults.colors(
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        thumbColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        fmtMs(position),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        fmtMs(dur),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(Modifier.height(10.dp))

                // --- Transport controls ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { PlayerManager.setShuffle(!shuffle) }) {
                        Icon(
                            Icons.Filled.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (shuffle) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { PlayerManager.prev() }) {
                        Icon(
                            Icons.Filled.SkipPrevious,
                            contentDescription = "Previous",
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Button(
                        onClick = { PlayerManager.toggle() },
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
                        shape = CircleShape,
                        modifier = Modifier.size(78.dp),
                    ) {
                        Icon(
                            if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = if (isPlaying) "Pause" else "Play",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(38.dp),
                        )
                    }
                    IconButton(onClick = { PlayerManager.next() }) {
                        Icon(
                            Icons.Filled.SkipNext,
                            contentDescription = "Next",
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(onClick = { PlayerManager.setRepeat((repeat + 1) % 3) }) {
                        Icon(
                            if (repeat == 2) Icons.Filled.RepeatOne else Icons.Filled.Repeat,
                            contentDescription = "Repeat",
                            tint = if (repeat != 0) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // --- Secondary actions (evenly distributed, never overflowing) ---
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            scope.launch {
                                val nowFav = t.id !in favIds
                                LocalStore.setFavorite(ctx, t, nowFav)
                                favIds = LocalStore.favorites(ctx).map { it.id }.toSet()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            if (t.id in favIds) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                            contentDescription = "Like",
                            tint = if (t.id in favIds) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onOpenQueue, modifier = Modifier.weight(1f)) {
                        Icon(
                            Icons.Filled.QueueMusic,
                            contentDescription = "Queue",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = {
                            val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
                            val next = speeds[(speeds.indexOf(speed) + 1) % speeds.size]
                            PlayerManager.setSpeed(next)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            formatSpeed(speed),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { showLyrics = !showLyrics },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Filled.Translate,
                            contentDescription = "Lyrics",
                            tint = if (showLyrics) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { onShareCard(t, position, dur) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(
                            Icons.Filled.Share,
                            contentDescription = "Share card",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (sleepRemaining != null || PlayerManager.sleepEndsAt.value != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(onClick = { PlayerManager.setSleep(null) }) {
                            Text("Sleep ${PlayerManager.sleepChip() ?: ""} · tap to cancel")
                        }
                    }
                }

                // --- Volume ---
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        Icons.Filled.VolumeUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                    Slider(
                        value = volume,
                        onValueChange = { volume = it; PlayerManager.setVolume(it) },
                        colors = SliderDefaults.colors(
                            activeTrackColor = MaterialTheme.colorScheme.primary,
                            thumbColor = MaterialTheme.colorScheme.primary,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // --- Lyrics overlay: covers the content area and consumes touches so
        // the player controls underneath cannot be triggered through it ---
        if (showLyrics && t != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.97f))
                    .clickable(
                        interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                        indication = null,
                    ) { },
            ) {
                NowPlayingLyrics(
                    track = t,
                    showLyrics = true,
                    karaoke = karaoke,
                    translating = translating,
                    langTarget = langTarget,
                    onSeek = { PlayerManager.seekTo(it) },
                    onCloseLyrics = { showLyrics = false },
                    onToggleKaraoke = { karaoke = it },
                    onTranslate = { translating = !translating },
                )
            }
        }
    }
}

private fun formatSpeed(v: Float): String =
    if (v == v.toInt().toFloat()) "${v.toInt()}x" else "${v}x"

// fmtMs/fmtDur come from Components.kt (same package).

/**
 * Immersive backdrop for the Now Playing screen: a bundled gradient artwork
 * plus the track cover, washed with the palette colour.
 */
@Composable
private fun NowPlayingBackdrop(
    track: Track?,
    palette: ArtworkPalette.Colors?,
    modifier: Modifier = Modifier,
) {
    val backdropRes = remember(track?.id) {
        val index = ((track?.id?.hashCode() ?: 0) % 8 + 8) % 8 + 1
        when (index) {
            1 -> R.drawable.backdrop_1
            2 -> R.drawable.backdrop_2
            3 -> R.drawable.backdrop_3
            4 -> R.drawable.backdrop_4
            5 -> R.drawable.backdrop_5
            6 -> R.drawable.backdrop_6
            7 -> R.drawable.backdrop_7
            else -> R.drawable.backdrop_8
        }
    }
    // Melt between track palettes instead of snapping when the song changes.
    val backdropTint by animateColorAsState(
        targetValue = palette?.dominant ?: MaterialTheme.colorScheme.primary,
        animationSpec = tween(durationMillis = 750),
        label = "backdropTint",
    )
    Box(
        modifier = modifier.background(
            Brush.verticalGradient(
                listOf(
                    backdropTint.copy(alpha = 0.45f),
                    MaterialTheme.colorScheme.background,
                )
            )
        )
    ) {
        Image(
            painter = painterResource(backdropRes),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
            alpha = 0.55f,
        )
        if (!track?.thumbnail.isNullOrBlank()) {
            AsyncImage(
                model = track.thumbnail,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                alpha = 0.28f,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                        )
                    )
                )
        )
    }
}
