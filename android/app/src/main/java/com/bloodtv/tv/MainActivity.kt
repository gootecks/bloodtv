package com.bloodtv.tv

import android.os.Bundle
import android.view.KeyEvent
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BgCanvas = Color(0xFF0B0C10)
private val BgPanel = Color(0xFF12151E)
private val BgCard = Color(0xFF181C28)
private val BgCardFocused = Color(0xFF251A22)
private val Crimson = Color(0xFFDC2626)
private val CrimsonSoft = Color(0x33DC2626)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextMuted = Color(0xFF94A3B8)
private val BorderSubtle = Color(0xFF232838)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            BloodTvTheme {
                BloodTvApp()
            }
        }
    }
}

@Composable
private fun BloodTvTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Crimson,
        onPrimary = Color.White,
        background = BgCanvas,
        surface = BgPanel,
        onBackground = TextPrimary,
        onSurface = TextPrimary,
    )
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
private fun BloodTvApp(vm: BloodTvViewModel = viewModel()) {
    val state by vm.state.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgCanvas)
    ) {
        val playing = state.activeChannel
        if (playing != null) {
            BackHandler { vm.closePlayer() }
            PlayerScreen(
                channel = playing,
                epgEntry = state.epg.entries[playing.epgKey()],
                isFavorite = playing.url in state.favorites,
                initialResumeMs = if (playing.isVod) state.resumePositionsMs[playing.url] ?: 0L else 0L,
                onSaveResume = { posMs, durMs ->
                    if (playing.isVod) vm.saveResumePosition(playing.url, posMs, durMs)
                },
                onBack = { vm.closePlayer() },
                onToggleFavorite = { vm.toggleFavorite(playing.url) },
                onZapPrev = { vm.zapChannel(-1) },
                onZapNext = { vm.zapChannel(1) },
            )
        } else {
            BrowseScreen(state = state, vm = vm)
        }

        if (state.showAddDialog) {
            AddSourceDialog(
                onDismiss = { vm.openAddDialog(false) },
                onAddM3u = { name, url, epg -> vm.addM3uSource(name, url, epg) },
                onAddXtream = { name, server, user, pass ->
                    vm.addXtreamSource(name, server, user, pass)
                },
            )
        }

        if (state.showEpgDialog) {
            EpgUrlDialog(
                initialUrl = state.epgUrl,
                onDismiss = { vm.openEpgDialog(false) },
                onSubmit = { vm.loadEpg(it) },
            )
        }

        if (state.showSyncDialog) {
            SyncBackupDialog(
                onDismiss = { vm.openSyncDialog(false) },
                onSyncLan = { vm.syncFromLanUrl(it) },
                onImportJson = { vm.importBackupJson(it) },
                onExportBackup = { vm.exportBackupToFile() },
            )
        }
    }
}

@Composable
private fun BrowseScreen(state: BloodTvUiState, vm: BloodTvViewModel) {
    Row(modifier = Modifier.fillMaxSize()) {
        // Left TV Navigation Sidebar
        Column(
            modifier = Modifier
                .width(268.dp)
                .fillMaxHeight()
                .background(BgPanel)
                .padding(horizontal = 16.dp, vertical = 20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(bottom = 18.dp, start = 4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(12.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Crimson)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "BloodTV",
                    color = TextPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "v${state.coreVersion}",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                TvActionButton(
                    label = "+ Source",
                    accent = true,
                    modifier = Modifier.weight(1f),
                    onClick = { vm.openAddDialog(true) },
                )
                TvActionButton(
                    label = "EPG",
                    accent = false,
                    modifier = Modifier.weight(0.75f),
                    onClick = { vm.openEpgDialog(true) },
                )
            }
            TvActionButton(
                label = "Sync from Mac / Backup",
                accent = false,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                onClick = { vm.openSyncDialog(true) },
            )

            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                item {
                    SidebarItem(
                        label = "All Channels",
                        badge = "${state.channels.size}",
                        selected = state.section == NavSection.ALL,
                        onClick = { vm.selectSection(NavSection.ALL) },
                    )
                }
                item {
                    SidebarItem(
                        label = "Favorites",
                        badge = "${state.favorites.size}",
                        selected = state.section == NavSection.FAVORITES,
                        onClick = { vm.selectSection(NavSection.FAVORITES) },
                    )
                }
                val vodCount = state.channels.count { it.isVod }
                if (vodCount > 0) {
                    item {
                        SidebarItem(
                            label = "Movies (VOD)",
                            badge = "$vodCount",
                            selected = state.section == NavSection.VOD,
                            onClick = { vm.selectSection(NavSection.VOD) },
                        )
                    }
                }
                if (state.series.isNotEmpty()) {
                    item {
                        SidebarItem(
                            label = "Series",
                            badge = "${state.series.size}",
                            selected = state.section == NavSection.SERIES,
                            onClick = { vm.selectSection(NavSection.SERIES) },
                        )
                    }
                }
                item {
                    SidebarItem(
                        label = "TV Guide",
                        badge = if (state.epg.totalPrograms > 0) "${state.epg.totalPrograms}" else "",
                        selected = state.section == NavSection.TV_GUIDE,
                        onClick = { vm.selectSection(NavSection.TV_GUIDE) },
                    )
                }

                if (state.sources.isNotEmpty()) {
                    item {
                        SectionHeading("PLAYLISTS")
                    }
                    itemsIndexed(state.sources) { idx, src ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            SidebarItem(
                                label = src.name,
                                badge = if (src.isXtream) "XT" else "M3U",
                                selected = idx == state.activeSourceIndex,
                                modifier = Modifier.weight(1f),
                                onClick = { vm.loadSource(idx) },
                            )
                            IconButton(
                                onClick = { vm.removeSource(idx) },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "Remove playlist",
                                    tint = TextMuted,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }

                if (state.groups.isNotEmpty()) {
                    item {
                        SectionHeading("GROUPS")
                    }
                    items(state.groups) { g ->
                        SidebarItem(
                            label = g.name,
                            badge = "${g.count}",
                            selected = state.section == NavSection.GROUP && state.selectedGroup == g.name,
                            onClick = { vm.selectSection(NavSection.GROUP, g.name) },
                        )
                    }
                }
            }

            Text(
                text = state.status,
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp, start = 4.dp)
            )
        }

        // Main Content Pane
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {
            // Top Header + Fuzzy Search Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)
            ) {
                val heading = when (state.section) {
                    NavSection.ALL -> "All Channels"
                    NavSection.FAVORITES -> "Favorites"
                    NavSection.VOD -> "Movies (VOD)"
                    NavSection.SERIES -> state.activeSeries?.name?.ifBlank { "Series" } ?: "Series"
                    NavSection.TV_GUIDE -> "TV Guide"
                    NavSection.GROUP -> state.selectedGroup.ifEmpty { "Group" }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = heading,
                        color = TextPrimary,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${state.visibleIndices.size} channels · Powered by Blood Native Core",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                }

                if (state.section == NavSection.TV_GUIDE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvActionButton("-2h", false, onClick = { vm.shiftGuideHours(-2) })
                        TvActionButton("Now", true, onClick = { vm.shiftGuideHours(0) })
                        TvActionButton("+2h", false, onClick = { vm.shiftGuideHours(2) })
                    }
                } else {
                    OutlinedTextField(
                        value = state.query,
                        onValueChange = { vm.updateQuery(it) },
                        placeholder = { Text("Fuzzy search channels...", color = TextMuted) },
                        singleLine = true,
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = TextMuted) },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = Crimson,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedContainerColor = BgCard,
                            unfocusedContainerColor = BgCard,
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.width(300.dp)
                    )
                }
            }

            if (state.loading) {
                LinearProgressIndicator(
                    color = Crimson,
                    trackColor = BgCard,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                )
            }

            if (state.section == NavSection.TV_GUIDE) {
                TvGuideTimeline(state = state, onPlay = { vm.playChannel(it) })
            } else if (state.section == NavSection.SERIES) {
                SeriesBrowser(state = state, vm = vm)
            } else {
                ChannelList(
                    state = state,
                    onPlay = { vm.playChannel(it) },
                    onToggleFav = { vm.toggleFavorite(it.url) },
                )
            }
        }
    }
}

@Composable
private fun ChannelList(
    state: BloodTvUiState,
    onPlay: (Channel) -> Unit,
    onToggleFav: (Channel) -> Unit,
) {
    if (state.visibleIndices.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No channels match this filter.", color = TextMuted, fontSize = 16.sp)
        }
        return
    }

    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(state.visibleIndices, key = { idx -> "${idx}_${state.channels[idx].url}" }) { idx ->
            val ch = state.channels[idx]
            val epgEntry = state.epg.entries[ch.epgKey()]
            val isFav = ch.url in state.favorites
            ChannelRow(
                channel = ch,
                nowNext = epgEntry?.nowNext,
                isFavorite = isFav,
                resumeMs = if (ch.isVod) state.resumePositionsMs[ch.url] ?: 0L else 0L,
                onClick = { onPlay(ch) },
                onToggleFav = { onToggleFav(ch) },
            )
        }
    }
}

@Composable
private fun ChannelRow(
    channel: Channel,
    nowNext: NowNext?,
    isFavorite: Boolean,
    resumeMs: Long = 0L,
    onClick: () -> Unit,
    onToggleFav: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg = if (focused) BgCardFocused else BgCard
    val border = if (focused) Crimson else BorderSubtle

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(if (focused) 2.dp else 1.dp, border, RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        // Channel Logo / Initials Badge
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(0xFF1F2433))
        ) {
            if (channel.logo.isNotBlank()) {
                AsyncImage(
                    model = channel.logo,
                    contentDescription = channel.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(4.dp)
                )
            } else {
                Text(
                    text = channel.name.take(2).uppercase(),
                    color = Crimson,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
            }
        }

        Spacer(Modifier.width(14.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = channel.name,
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (channel.isVod) {
                    Spacer(Modifier.width(8.dp))
                    val vodLabel = if (resumeMs >= 5_000L) "RESUME ${formatMmSs(resumeMs)}" else "VOD"
                    val vodBg = if (resumeMs >= 5_000L) Color(0xFF10B981) else Crimson
                    Text(
                        text = vodLabel,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(vodBg)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }
            val nowProg = nowNext?.now
            if (nowProg != null) {
                Text(
                    text = "Now: ${nowProg.title}" + (nowNext.next?.let { "  ·  Next: ${it.title}" } ?: ""),
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
                LinearProgressIndicator(
                    progress = { nowNext.progress.coerceIn(0f, 1f) },
                    color = Crimson,
                    trackColor = BorderSubtle,
                    modifier = Modifier
                        .fillMaxWidth(0.55f)
                        .height(3.dp)
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                )
            } else {
                Text(
                    text = channel.group,
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        IconButton(onClick = onToggleFav) {
            Icon(
                imageVector = if (isFavorite) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = "Favorite",
                tint = if (isFavorite) Color(0xFFFBBF24) else TextMuted,
            )
        }
    }
}

@Composable
private fun SeriesBrowser(state: BloodTvUiState, vm: BloodTvViewModel) {
    val active = state.activeSeries
    if (active != null) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
            ) {
                TvActionButton("<- Back", false, onClick = { vm.closeSeries() })
                if (active.seasons.isNotEmpty()) {
                    for (sNum in active.seasons.take(12)) {
                        TvActionButton(
                            label = "S$sNum",
                            accent = state.activeSeason == sNum,
                            onClick = { vm.selectSeason(sNum) },
                        )
                    }
                }
            }
            if (state.loadingSeriesInfo) {
                LinearProgressIndicator(
                    color = Crimson,
                    trackColor = BgCard,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp)
                )
            }
            val eps = active.episodes.filter { active.seasons.isEmpty() || it.season == state.activeSeason }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(eps, key = { "${it.season}_${it.id}" }) { ep ->
                    val resumeMs = state.resumePositionsMs[ep.url] ?: 0L
                    var focused by remember { mutableStateOf(false) }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (focused) BgCardFocused else BgCard)
                            .border(if (focused) 2.dp else 1.dp, if (focused) Crimson else BorderSubtle, RoundedCornerShape(12.dp))
                            .onFocusChanged { focused = it.isFocused }
                            .focusable()
                            .clickable { vm.playEpisode(ep, active.name) }
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "E${ep.episodeNum} · ${ep.title}",
                                color = TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (ep.plot.isNotBlank()) {
                                Text(
                                    text = ep.plot,
                                    color = TextMuted,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (resumeMs >= 5_000L) {
                            Text(
                                text = "RESUME ${formatMmSs(resumeMs)}",
                                color = Color.White,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(Color(0xFF10B981))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
        return
    }

    val q = state.query.trim().lowercase()
    val filtered = if (q.isEmpty()) state.series else state.series.filter {
        it.name.lowercase().contains(q) || it.group.lowercase().contains(q)
    }
    if (filtered.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No series available.", color = TextMuted, fontSize = 16.sp)
        }
        return
    }
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        items(filtered, key = { it.seriesId }) { s ->
            var focused by remember { mutableStateOf(false) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (focused) BgCardFocused else BgCard)
                    .border(if (focused) 2.dp else 1.dp, if (focused) Crimson else BorderSubtle, RoundedCornerShape(12.dp))
                    .onFocusChanged { focused = it.isFocused }
                    .focusable()
                    .clickable { vm.openSeries(s) }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = s.name,
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = s.group + (if (s.rating.isNotBlank()) " · ★ ${s.rating}" else ""),
                        color = TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private fun formatMmSs(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    val mm = m.toString().padStart(2, '0')
    val ss = s.toString().padStart(2, '0')
    return if (h > 0) "$h:$mm:$ss" else "$mm:$ss"
}

@Composable
private fun TvGuideTimeline(state: BloodTvUiState, onPlay: (Channel) -> Unit) {
    val nowSec = System.currentTimeMillis() / 1000L
    val baseStart = (nowSec - (nowSec % 1800L)) + state.guideOffsetHours * 3600L
    val windowSecs = 3 * 3600L
    val baseEnd = baseStart + windowSecs
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Time Ruler
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 200.dp, bottom = 8.dp)
        ) {
            for (slot in 0..5) {
                val ts = baseStart + slot * 1800L
                Text(
                    text = fmt.format(Date(ts * 1000L)),
                    color = TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.channels.take(120), key = { it.url + it.name }) { ch ->
                val progs = state.epg.entries[ch.epgKey()]?.window?.filter {
                    it.stop > baseStart && it.start < baseEnd
                }.orEmpty()

                var focused by remember { mutableStateOf(false) }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (focused) BgCardFocused else BgCard)
                        .border(if (focused) 2.dp else 1.dp, if (focused) Crimson else BorderSubtle, RoundedCornerShape(10.dp))
                        .onFocusChanged { focused = it.isFocused }
                        .focusable()
                        .clickable { onPlay(ch) }
                        .padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = ch.name,
                        color = TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.width(188.dp).padding(end = 10.dp)
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f).fillMaxHeight().padding(vertical = 6.dp)
                    ) {
                        if (progs.isEmpty()) {
                            Box(
                                contentAlignment = Alignment.CenterStart,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color(0xFF141824))
                                    .padding(horizontal = 10.dp)
                            ) {
                                Text("No EPG schedule · Press Select to watch", color = TextMuted, fontSize = 12.sp)
                            }
                        } else {
                            for (p in progs) {
                                val clippedStart = maxOf(p.start, baseStart)
                                val clippedStop = minOf(p.stop, baseEnd)
                                val weight = ((clippedStop - clippedStart).toFloat() / windowSecs.toFloat()).coerceAtLeast(0.08f)
                                val isLive = p.start <= nowSec && nowSec < p.stop
                                Box(
                                    contentAlignment = Alignment.CenterStart,
                                    modifier = Modifier
                                        .weight(weight)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (isLive) CrimsonSoft else Color(0xFF1F2433))
                                        .border(1.dp, if (isLive) Crimson else BorderSubtle, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp)
                                ) {
                                    Text(
                                        text = p.title,
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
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

@OptIn(UnstableApi::class)
@Composable
private fun PlayerScreen(
    channel: Channel,
    epgEntry: EpgEntry?,
    isFavorite: Boolean,
    initialResumeMs: Long = 0L,
    onSaveResume: (Long, Long) -> Unit = { _, _ -> },
    onBack: () -> Unit,
    onToggleFavorite: () -> Unit,
    onZapPrev: () -> Unit,
    onZapNext: () -> Unit,
) {
    val context = LocalContext.current
    var showOsd by remember { mutableStateOf(true) }
    var osdNonce by remember { mutableIntStateOf(0) }
    var isPlaying by remember { mutableStateOf(true) }
    var playbackError by remember { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }
    var audioTracks by remember { mutableStateOf<List<Pair<String, TrackSelectionOverride>>>(emptyList()) }
    var subtitleTracks by remember { mutableStateOf<List<Pair<String, TrackSelectionOverride?>>>(emptyList()) }
    var audioIndex by remember { mutableIntStateOf(0) }
    var subIndex by remember { mutableIntStateOf(0) }

    val exoPlayer = remember(channel.url, reloadNonce) {
        val headers = mutableMapOf<String, String>()
        if (channel.referrer.isNotBlank()) headers["Referer"] = channel.referrer
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent(channel.userAgent.ifBlank { "BloodTV/0.5.0 (Android TV)" })
            .setDefaultRequestProperties(headers)
        val mediaSourceFactory = DefaultMediaSourceFactory(httpFactory)

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
            .apply {
                setMediaItem(MediaItem.fromUri(channel.url))
                if (channel.isVod && initialResumeMs >= 5_000L) {
                    seekTo(initialResumeMs)
                }
                playWhenReady = true
                prepare()
            }
    }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayerError(error: PlaybackException) {
                playbackError = error.errorCodeName + (error.message?.let { ": $it" } ?: "")
                showOsd = true
            }

            override fun onTracksChanged(tracks: Tracks) {
                val audios = mutableListOf<Pair<String, TrackSelectionOverride>>()
                val subs = mutableListOf<Pair<String, TrackSelectionOverride?>>("Off" to null)
                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_AUDIO) {
                        for (i in 0 until group.length) {
                            val fmt = group.getTrackFormat(i)
                            val label = fmt.label ?: fmt.language?.uppercase() ?: "Audio ${audios.size + 1}"
                            audios += label to TrackSelectionOverride(group.mediaTrackGroup, i)
                        }
                    } else if (group.type == C.TRACK_TYPE_TEXT) {
                        for (i in 0 until group.length) {
                            val fmt = group.getTrackFormat(i)
                            val label = fmt.label ?: fmt.language?.uppercase() ?: "CC ${subs.size}"
                            subs += label to TrackSelectionOverride(group.mediaTrackGroup, i)
                        }
                    }
                }
                audioTracks = audios
                subtitleTracks = subs
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            if (channel.isVod) {
                onSaveResume(exoPlayer.currentPosition, exoPlayer.duration.coerceAtLeast(0L))
            }
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer, channel.url, channel.isVod) {
        if (channel.isVod) {
            while (true) {
                delay(5000L)
                val pos = exoPlayer.currentPosition
                val dur = exoPlayer.duration.coerceAtLeast(0L)
                if (pos >= 5_000L) {
                    onSaveResume(pos, dur)
                }
            }
        }
    }

    LaunchedEffect(showOsd, osdNonce, isPlaying, playbackError) {
        if (showOsd && isPlaying && playbackError == null) {
            delay(4500L)
            showOsd = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown) {
                    showOsd = true
                    osdNonce++
                    when (ev.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_CHANNEL_UP -> { onZapNext(); true }
                        KeyEvent.KEYCODE_CHANNEL_DOWN -> { onZapPrev(); true }
                        KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                            if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .clickable {
                showOsd = !showOsd
                osdNonce++
            }
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    player = exoPlayer
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                }
            },
            update = { view -> view.player = exoPlayer },
            modifier = Modifier.fillMaxSize()
        )

        if (showOsd) {
            // Top Gradient + Channel & EPG Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(listOf(Color(0xDD000000), Color.Transparent))
                    )
                    .padding(horizontal = 28.dp, vertical = 22.dp)
            ) {
                TvActionButton("← Guide", false, onClick = onBack)
                Spacer(Modifier.width(16.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = channel.name,
                        color = TextPrimary,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    val now = epgEntry?.nowNext?.now
                    Text(
                        text = if (now != null) "LIVE · ${now.title}" else channel.group,
                        color = TextMuted,
                        fontSize = 13.sp,
                    )
                }
                TvActionButton(
                    label = if (isFavorite) "★ Favorited" else "☆ Favorite",
                    accent = isFavorite,
                    onClick = onToggleFavorite,
                )
            }

            if (playbackError != null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xDD12151E))
                        .border(1.dp, Crimson, RoundedCornerShape(14.dp))
                        .padding(24.dp)
                ) {
                    Text("Stream Error", color = Crimson, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text(playbackError ?: "", color = TextMuted, fontSize = 13.sp)
                    Spacer(Modifier.height(14.dp))
                    TvActionButton("Retry Stream", true, onClick = {
                        playbackError = null
                        reloadNonce++
                    })
                }
            }

            // Bottom Control Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(listOf(Color.Transparent, Color(0xEE000000)))
                    )
                    .padding(horizontal = 28.dp, vertical = 22.dp)
            ) {
                TvActionButton(
                    label = if (isPlaying) "Pause" else "Play",
                    accent = true,
                    onClick = {
                        if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                        osdNonce++
                    },
                )
                TvActionButton("Prev Ch", false, onClick = onZapPrev)
                TvActionButton("Next Ch", false, onClick = onZapNext)
                TvActionButton("Retry", false, onClick = {
                    playbackError = null
                    reloadNonce++
                })

                Spacer(Modifier.weight(1f))

                if (audioTracks.size > 1) {
                    val label = audioTracks.getOrNull(audioIndex)?.first ?: "Audio"
                    TvActionButton("Audio: $label", false, onClick = {
                        audioIndex = (audioIndex + 1) % audioTracks.size
                        val ov = audioTracks[audioIndex].second
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setOverrideForType(ov)
                            .build()
                        osdNonce++
                    })
                }
                if (subtitleTracks.size > 1) {
                    val label = subtitleTracks.getOrNull(subIndex)?.first ?: "Off"
                    TvActionButton("CC: $label", false, onClick = {
                        subIndex = (subIndex + 1) % subtitleTracks.size
                        val ov = subtitleTracks[subIndex].second
                        val b = exoPlayer.trackSelectionParameters.buildUpon()
                        if (ov == null) {
                            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        } else {
                            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            b.setOverrideForType(ov)
                        }
                        exoPlayer.trackSelectionParameters = b.build()
                        osdNonce++
                    })
                }
            }
        }
    }
}

@Composable
private fun SidebarItem(
    label: String,
    badge: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val bg = when {
        focused -> BgCardFocused
        selected -> CrimsonSoft
        else -> Color.Transparent
    }
    val borderColor = when {
        focused -> Crimson
        selected -> Color(0x66DC2626)
        else -> Color.Transparent
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(8.dp))
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = if (selected || focused) TextPrimary else TextMuted,
            fontSize = 14.sp,
            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (badge.isNotEmpty()) {
            Text(
                text = badge,
                color = if (selected) Crimson else TextMuted,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun SectionHeading(title: String) {
    Text(
        text = title,
        color = TextMuted,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 8.dp)
    )
}

@Composable
private fun TvActionButton(
    label: String,
    accent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (accent) Crimson else BgCard,
            contentColor = TextPrimary,
        ),
        border = BorderStroke(if (focused) 2.dp else 1.dp, if (focused) Color.White else BorderSubtle),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = modifier.onFocusChanged { focused = it.isFocused }
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun AddSourceDialog(
    onDismiss: () -> Unit,
    onAddM3u: (String, String, String) -> Unit,
    onAddXtream: (String, String, String, String) -> Unit,
) {
    var tab by remember { mutableIntStateOf(0) } // 0 = M3U, 1 = Xtream
    var name by remember { mutableStateOf("") }
    var m3uUrl by remember { mutableStateOf("") }
    var epgUrl by remember { mutableStateOf("") }
    var xtServer by remember { mutableStateOf("") }
    var xtUser by remember { mutableStateOf("") }
    var xtPass by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BgPanel,
        titleContentColor = TextPrimary,
        textContentColor = TextPrimary,
        title = { Text("Add IPTV Source", fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.width(420.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TvActionButton("M3U / M3U8 URL", tab == 0, Modifier.weight(1f)) { tab = 0 }
                    TvActionButton("Xtream Codes", tab == 1, Modifier.weight(1f)) { tab = 1 }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Playlist Name (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (tab == 0) {
                    OutlinedTextField(
                        value = m3uUrl,
                        onValueChange = { m3uUrl = it },
                        label = { Text("M3U / M3U8 URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = epgUrl,
                        onValueChange = { epgUrl = it },
                        label = { Text("XMLTV EPG URL (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = xtServer,
                        onValueChange = { xtServer = it },
                        label = { Text("Server URL (http://host:port)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = xtUser,
                        onValueChange = { xtUser = it },
                        label = { Text("Username") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = xtPass,
                        onValueChange = { xtPass = it },
                        label = { Text("Password") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            TvActionButton("Add & Load", true) {
                if (tab == 0) {
                    onAddM3u(name, m3uUrl, epgUrl)
                } else {
                    onAddXtream(name, xtServer, xtUser, xtPass)
                }
            }
        },
        dismissButton = {
            TvActionButton("Cancel", false, onClick = onDismiss)
        }
    )
}

@Composable
private fun SyncBackupDialog(
    onDismiss: () -> Unit,
    onSyncLan: (String) -> Unit,
    onImportJson: (String) -> Unit,
    onExportBackup: () -> String,
) {
    var modeLan by remember { mutableStateOf(true) }
    var lanUrl by remember { mutableStateOf("") }
    var jsonText by remember { mutableStateOf("") }
    var exportMsg by remember { mutableStateOf("") }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .width(560.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(BgPanel)
                .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Sync from Mac & JSON Backup",
                color = TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TvActionButton("LAN Sync (Mac)", modeLan, onClick = { modeLan = true })
                TvActionButton("JSON Backup", !modeLan, onClick = { modeLan = false })
            }
            if (modeLan) {
                Text(
                    text = "Open 'Sync to TV / Backup' in BloodTV on your Mac (same Wi-Fi) and enter the short LAN address below:",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = lanUrl,
                    onValueChange = { lanUrl = it },
                    placeholder = { Text("192.168.1.42:54321/A7K9M2", color = TextMuted) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Crimson,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedContainerColor = BgCard,
                        unfocusedContainerColor = BgCard,
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TvActionButton("Cancel", false, onClick = onDismiss)
                    Spacer(Modifier.width(10.dp))
                    TvActionButton("Pull from Mac", true, onClick = { onSyncLan(lanUrl) })
                }
            } else {
                Text(
                    text = "Paste a BloodTV JSON backup to import, or export your current library to local storage:",
                    color = TextMuted,
                    fontSize = 12.sp,
                )
                OutlinedTextField(
                    value = jsonText,
                    onValueChange = { jsonText = it },
                    placeholder = { Text("{\"version\":1,\"playlists\":[...]}", color = TextMuted) },
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Crimson,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        focusedContainerColor = BgCard,
                        unfocusedContainerColor = BgCard,
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
                if (exportMsg.isNotEmpty()) {
                    Text(exportMsg, color = Color(0xFF10B981), fontSize = 11.sp)
                }
                Row(
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    TvActionButton("Export JSON", false, onClick = {
                        exportMsg = "Saved: ${onExportBackup()}"
                    })
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvActionButton("Cancel", false, onClick = onDismiss)
                        TvActionButton("Import JSON", true, onClick = { onImportJson(jsonText) })
                    }
                }
            }
        }
    }
}

@Composable
private fun EpgUrlDialog(
    initialUrl: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var url by remember { mutableStateOf(initialUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = BgPanel,
        titleContentColor = TextPrimary,
        textContentColor = TextPrimary,
        title = { Text("XMLTV EPG Feed", fontWeight = FontWeight.Bold) },
        text = {
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("XMLTV URL (.xml or .xml.gz)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TvActionButton("Load EPG", true) { onSubmit(url) }
        },
        dismissButton = {
            TvActionButton("Cancel", false, onClick = onDismiss)
        }
    )
}
