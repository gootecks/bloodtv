package com.bloodtv.tv

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

enum class NavSection {
    ALL,
    FAVORITES,
    VOD,
    SERIES,
    TV_GUIDE,
    GROUP,
}

data class BloodTvUiState(
    val coreVersion: String = "0.5.0",
    val channels: List<Channel> = emptyList(),
    val groups: List<GroupCount> = emptyList(),
    val visibleIndices: List<Int> = emptyList(),
    val series: List<SeriesItem> = emptyList(),
    val activeSeries: SeriesInfo? = null,
    val activeSeason: Int = 1,
    val loadingSeriesInfo: Boolean = false,
    val resumePositionsMs: Map<String, Long> = emptyMap(),
    val favorites: Set<String> = emptySet(),
    val sources: List<SavedSource> = emptyList(),
    val activeSourceIndex: Int = -1,
    val section: NavSection = NavSection.ALL,
    val selectedGroup: String = "",
    val query: String = "",
    val epgUrl: String = "",
    val epg: EpgResponse = EpgResponse(),
    val guideOffsetHours: Int = 0,
    val activeChannel: Channel? = null,
    val loading: Boolean = false,
    val status: String = "Ready",
    val showAddDialog: Boolean = false,
    val showEpgDialog: Boolean = false,
    val showSyncDialog: Boolean = false,
)

class BloodTvViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("bloodtv_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(BloodTvUiState())
    val state: StateFlow<BloodTvUiState> = _state.asStateFlow()

    init {
        val ver = runCatching { NativeCore.version() }.getOrDefault("0.5.0")
        val savedFavs = prefs.getStringSet("favorites", emptySet())?.toSet() ?: emptySet()
        val savedSources = loadSavedSources()
        val savedResumes = loadResumePositions()
        val savedEpgUrl = prefs.getString("epg_url", "") ?: ""
        val activeIdx = prefs.getInt("active_source", -1)

        val sample = NativeCore.sampleChannels()
        _state.update {
            it.copy(
                coreVersion = ver,
                channels = sample.channels,
                groups = sample.groups,
                visibleIndices = sample.channels.indices.toList(),
                resumePositionsMs = savedResumes,
                favorites = savedFavs,
                sources = savedSources,
                activeSourceIndex = activeIdx,
                epgUrl = savedEpgUrl,
                status = "Blood Core v$ver · ${sample.channels.size} sample streams",
            )
        }

        if (activeIdx in savedSources.indices) {
            loadSource(activeIdx)
        }
    }

    fun selectSection(section: NavSection, group: String = "") {
        _state.update {
            it.copy(
                section = section,
                selectedGroup = group,
                activeSeries = if (section == NavSection.SERIES) it.activeSeries else null,
            )
        }
        recomputeFilter()
    }

    fun openSeries(item: SeriesItem) {
        val src = _state.value.sources.getOrNull(_state.value.activeSourceIndex) ?: return
        if (!src.isXtream) return
        _state.update {
            it.copy(
                activeSeries = SeriesInfo(
                    seriesId = item.seriesId,
                    name = item.name,
                    plot = item.plot,
                    cover = item.cover,
                ),
                loadingSeriesInfo = true,
                status = "Loading ${item.name}...",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val base = src.location.trimEnd('/')
                val auth = "username=${src.username}&password=${src.password}"
                val raw = httpGetBytes("$base/player_api.php?$auth&action=get_series_info&series_id=${item.seriesId}")
                    .decodeToString()
                NativeCore.parseXtreamSeriesInfo(base, src.username, src.password, item.seriesId, raw)
            }
            res.onSuccess { info ->
                _state.update {
                    it.copy(
                        activeSeries = info,
                        activeSeason = info.seasons.firstOrNull() ?: 1,
                        loadingSeriesInfo = false,
                        status = "${info.name.ifBlank { item.name }} · ${info.episodes.size} episodes",
                    )
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        loadingSeriesInfo = false,
                        status = "Series error: ${err.message ?: "failed"}",
                    )
                }
            }
        }
    }

    fun closeSeries() {
        _state.update { it.copy(activeSeries = null, loadingSeriesInfo = false) }
    }

    fun selectSeason(season: Int) {
        _state.update { it.copy(activeSeason = season) }
    }

    fun playEpisode(ep: Episode, seriesName: String) {
        playChannel(ep.toChannel(seriesName))
    }

    fun saveResumePosition(url: String, positionMs: Long, durationMs: Long) {
        val finished = durationMs > 30_000L && positionMs.toDouble() / durationMs.toDouble() >= 0.95
        _state.update { s ->
            val next = s.resumePositionsMs.toMutableMap()
            if (positionMs < 5_000L || finished) {
                next.remove(url)
            } else {
                next[url] = positionMs
            }
            persistResumePositions(next)
            s.copy(resumePositionsMs = next)
        }
    }

    fun updateQuery(q: String) {
        _state.update { it.copy(query = q) }
        recomputeFilter()
    }

    fun openAddDialog(open: Boolean) {
        _state.update { it.copy(showAddDialog = open) }
    }

    fun openEpgDialog(open: Boolean) {
        _state.update { it.copy(showEpgDialog = open) }
    }

    fun openSyncDialog(open: Boolean) {
        _state.update { it.copy(showSyncDialog = open) }
    }

    fun syncFromLanUrl(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return
        val fullUrl = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else {
            "http://$trimmed"
        }
        _state.update { it.copy(showSyncDialog = false, loading = true, status = "Syncing from Mac ($fullUrl)...") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val bytes = httpGetBytes(fullUrl)
                NativeCore.parseBackup(bytes) ?: throw IllegalArgumentException("Invalid BloodTV sync payload")
            }
            res.onSuccess { bundle ->
                applyBackupBundle(bundle, "Synced from Mac")
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        loading = false,
                        status = "LAN Sync failed: ${err.message ?: "check Wi-Fi & URL"}",
                    )
                }
            }
        }
    }

    fun importBackupJson(rawJson: String) {
        val clean = rawJson.trim()
        if (clean.isEmpty()) return
        _state.update { it.copy(showSyncDialog = false, loading = true, status = "Importing JSON backup...") }
        viewModelScope.launch(Dispatchers.IO) {
            val bundle = NativeCore.parseBackup(clean.toByteArray(Charsets.UTF_8))
            if (bundle == null) {
                _state.update { it.copy(loading = false, status = "Invalid BloodTV JSON backup") }
            } else {
                applyBackupBundle(bundle, "Imported backup")
            }
        }
    }

    fun exportBackupToFile(): String {
        val s = _state.value
        val plArr = JSONArray()
        for (src in s.sources) {
            plArr.put(JSONObject().apply {
                put("name", src.name)
                put("location", src.location)
                put("is_file", false)
                put("is_xtream", src.isXtream)
                put("username", src.username)
                put("password", src.password)
            })
        }
        val favArr = JSONArray()
        for (f in s.favorites) favArr.put(f)
        val resArr = JSONArray()
        for ((u, ms) in s.resumePositionsMs) {
            resArr.put(JSONObject().apply {
                put("url", u)
                put("position_secs", ms.toDouble() / 1000.0)
                put("duration_secs", 0.0)
            })
        }
        val root = JSONObject().apply {
            put("version", 1)
            put("exported_unix", System.currentTimeMillis() / 1000L)
            put("playlists", plArr)
            put("favorites", favArr)
            put("recents", JSONArray())
            put("resume_positions", resArr)
            put("epg_url", s.epgUrl)
        }
        val outFile = java.io.File(getApplication<Application>().filesDir, "bloodtv-backup.json")
        outFile.writeText(root.toString(2))
        _state.update { it.copy(status = "Exported backup: ${outFile.absolutePath}") }
        return outFile.absolutePath
    }

    private fun applyBackupBundle(bundle: BackupBundle, verb: String) {
        var lastIdx = _state.value.activeSourceIndex
        for (src in bundle.playlists) {
            lastIdx = upsertSource(src)
        }
        val mergedFavs = (_state.value.favorites + bundle.favorites).toSet()
        prefs.edit().putStringSet("favorites", mergedFavs).apply()

        val mergedResumes = _state.value.resumePositionsMs.toMutableMap()
        mergedResumes.putAll(bundle.resumePositionsMs)
        persistResumePositions(mergedResumes)

        val nextEpg = bundle.epgUrl.ifBlank { _state.value.epgUrl }
        if (nextEpg.isNotBlank()) {
            prefs.edit().putString("epg_url", nextEpg).apply()
        }

        _state.update {
            it.copy(
                favorites = mergedFavs,
                resumePositionsMs = mergedResumes,
                epgUrl = nextEpg,
                loading = false,
                status = "$verb · ${bundle.playlists.size} playlists, ${bundle.favorites.size} favorites",
            )
        }
        if (lastIdx in _state.value.sources.indices) {
            loadSource(lastIdx)
        } else if (nextEpg.isNotBlank()) {
            loadEpg(nextEpg)
        }
    }

    fun shiftGuideHours(delta: Int) {
        _state.update {
            val next = if (delta == 0) 0 else (it.guideOffsetHours + delta).coerceIn(-12, 24)
            it.copy(guideOffsetHours = next)
        }
    }

    fun toggleFavorite(url: String) {
        _state.update { s ->
            val next = s.favorites.toMutableSet()
            if (!next.add(url)) next.remove(url)
            prefs.edit().putStringSet("favorites", next).apply()
            s.copy(favorites = next)
        }
        recomputeFilter()
    }

    fun playChannel(ch: Channel) {
        _state.update { it.copy(activeChannel = ch) }
    }

    fun closePlayer() {
        _state.update { it.copy(activeChannel = null) }
    }

    fun zapChannel(delta: Int) {
        val s = _state.value
        val cur = s.activeChannel ?: return
        val pool = if (s.visibleIndices.isNotEmpty()) {
            s.visibleIndices.mapNotNull { s.channels.getOrNull(it) }
        } else {
            s.channels
        }
        if (pool.isEmpty()) return
        val idx = pool.indexOfFirst { it.url == cur.url }.let { if (it < 0) 0 else it }
        val nextIdx = (idx + delta + pool.size) % pool.size
        _state.update { it.copy(activeChannel = pool[nextIdx]) }
    }

    fun addM3uSource(name: String, url: String, epgUrl: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isEmpty()) return
        val label = name.trim().ifEmpty { cleanUrl.substringAfterLast('/').ifEmpty { "M3U Playlist" } }
        val src = SavedSource(name = label, location = cleanUrl, isXtream = false)
        val idx = upsertSource(src)
        if (epgUrl.trim().isNotEmpty()) {
            prefs.edit().putString("epg_url", epgUrl.trim()).apply()
            _state.update { it.copy(epgUrl = epgUrl.trim()) }
        }
        _state.update { it.copy(showAddDialog = false) }
        loadSource(idx)
    }

    fun addXtreamSource(name: String, server: String, username: String, password: String) {
        val cleanServer = server.trim().trimEnd('/')
        if (cleanServer.isEmpty() || username.trim().isEmpty()) return
        val label = name.trim().ifEmpty {
            runCatching { URL(cleanServer).host }.getOrDefault("Xtream Provider")
        }
        val src = SavedSource(
            name = label,
            location = cleanServer,
            isXtream = true,
            username = username.trim(),
            password = password.trim(),
        )
        val idx = upsertSource(src)
        _state.update { it.copy(showAddDialog = false) }
        loadSource(idx)
    }

    fun removeSource(index: Int) {
        val current = _state.value.sources.toMutableList()
        if (index !in current.indices) return
        current.removeAt(index)
        saveSources(current)
        val nextActive = when {
            current.isEmpty() -> -1
            _state.value.activeSourceIndex == index -> 0
            _state.value.activeSourceIndex > index -> _state.value.activeSourceIndex - 1
            else -> _state.value.activeSourceIndex
        }
        prefs.edit().putInt("active_source", nextActive).apply()
        _state.update { it.copy(sources = current, activeSourceIndex = nextActive) }
        if (nextActive in current.indices) {
            loadSource(nextActive)
        } else {
            val sample = NativeCore.sampleChannels()
            _state.update {
                it.copy(
                    channels = sample.channels,
                    groups = sample.groups,
                    visibleIndices = sample.channels.indices.toList(),
                    status = "Switched to sample streams",
                )
            }
        }
    }

    fun loadSource(index: Int) {
        val src = _state.value.sources.getOrNull(index) ?: return
        prefs.edit().putInt("active_source", index).apply()
        _state.update {
            it.copy(
                activeSourceIndex = index,
                loading = true,
                status = "Loading ${src.name}...",
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                if (src.isXtream) {
                    val base = src.location.trimEnd('/')
                    val auth = "username=${src.username}&password=${src.password}"
                    val liveCats = httpGetBytes("$base/player_api.php?$auth&action=get_live_categories")
                        .decodeToString()
                    val liveStreams = httpGetBytes("$base/player_api.php?$auth&action=get_live_streams")
                        .decodeToString()
                    val vodCats = runCatching {
                        httpGetBytes("$base/player_api.php?$auth&action=get_vod_categories").decodeToString()
                    }.getOrDefault("[]")
                    val vodStreams = runCatching {
                        httpGetBytes("$base/player_api.php?$auth&action=get_vod_streams").decodeToString()
                    }.getOrDefault("[]")
                    val seriesCats = runCatching {
                        httpGetBytes("$base/player_api.php?$auth&action=get_series_categories").decodeToString()
                    }.getOrDefault("[]")
                    val seriesRaw = runCatching {
                        httpGetBytes("$base/player_api.php?$auth&action=get_series").decodeToString()
                    }.getOrDefault("[]")
                    val payload = NativeCore.parseXtream(
                        server = base,
                        username = src.username,
                        password = src.password,
                        liveCatsJson = liveCats,
                        liveStreamsJson = liveStreams,
                        vodCatsJson = vodCats,
                        vodStreamsJson = vodStreams,
                    )
                    val seriesList = NativeCore.parseXtreamSeries(seriesCats, seriesRaw)
                    Pair(payload, seriesList)
                } else {
                    val raw = httpGetBytes(src.location)
                    Pair(NativeCore.parseM3u(raw), emptyList<SeriesItem>())
                }
            }
            result.onSuccess { (payload, seriesList) ->
                val resolvedEpg = payload.epgUrl.ifBlank { _state.value.epgUrl }
                _state.update {
                    it.copy(
                        channels = payload.channels,
                        groups = payload.groups,
                        series = seriesList,
                        activeSeries = null,
                        epgUrl = resolvedEpg,
                        loading = false,
                        status = if (seriesList.isNotEmpty()) {
                            "${src.name} · ${payload.channels.size} channels · ${seriesList.size} series"
                        } else {
                            "${src.name} · ${payload.channels.size} channels"
                        },
                    )
                }
                recomputeFilter()
                if (resolvedEpg.isNotBlank()) {
                    loadEpg(resolvedEpg)
                }
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        loading = false,
                        status = "Failed to load ${src.name}: ${err.message ?: "network error"}",
                    )
                }
            }
        }
    }

    fun loadEpg(url: String) {
        val clean = url.trim()
        if (clean.isEmpty()) return
        prefs.edit().putString("epg_url", clean).apply()
        _state.update { it.copy(epgUrl = clean, showEpgDialog = false, status = "Fetching EPG...") }
        viewModelScope.launch(Dispatchers.IO) {
            val res = runCatching {
                val bytes = httpGetBytes(clean)
                val ids = _state.value.channels.map { it.epgKey() }.filter { it.isNotEmpty() }.distinct()
                val nowUnix = System.currentTimeMillis() / 1000L
                NativeCore.parseXmltv(bytes, ids, nowUnix, 21_600L)
            }
            res.onSuccess { epg ->
                _state.update {
                    it.copy(
                        epg = epg,
                        status = "EPG loaded · ${epg.totalPrograms} programs",
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(status = "EPG error: ${err.message ?: "failed"}") }
            }
        }
    }

    private fun recomputeFilter() {
        val s = _state.value
        val channels = s.channels
        val section = s.section
        val group = if (section == NavSection.GROUP) s.selectedGroup else ""
        val onlyFavs = section == NavSection.FAVORITES
        val onlyVod = section == NavSection.VOD
        val query = s.query
        val favs = s.favorites

        viewModelScope.launch(Dispatchers.Default) {
            val idxs = if (query.isBlank() && !onlyFavs && !onlyVod && group.isEmpty()) {
                channels.indices.toList()
            } else {
                NativeCore.filterChannels(
                    channels = channels,
                    group = group,
                    onlyFavorites = onlyFavs,
                    onlyVod = onlyVod,
                    favorites = favs,
                    query = query,
                )
            }
            _state.update { it.copy(visibleIndices = idxs) }
        }
    }

    private fun upsertSource(src: SavedSource): Int {
        val list = _state.value.sources.toMutableList()
        val existing = list.indexOfFirst { it.location == src.location && it.username == src.username }
        val idx = if (existing >= 0) {
            list[existing] = src
            existing
        } else {
            list.add(src)
            list.lastIndex
        }
        saveSources(list)
        _state.update { it.copy(sources = list) }
        return idx
    }

    private fun loadSavedSources(): List<SavedSource> {
        val raw = prefs.getString("sources_json", null) ?: return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    SavedSource(
                        name = o.optString("name", "Playlist"),
                        location = o.optString("location", ""),
                        isXtream = o.optBoolean("is_xtream", false),
                        username = o.optString("username", ""),
                        password = o.optString("password", ""),
                    )
                )
            }
        }
    }

    private fun saveSources(sources: List<SavedSource>) {
        val arr = JSONArray()
        for (s in sources) {
            arr.put(JSONObject().apply {
                put("name", s.name)
                put("location", s.location)
                put("is_xtream", s.isXtream)
                put("username", s.username)
                put("password", s.password)
            })
        }
        prefs.edit().putString("sources_json", arr.toString()).apply()
    }

    private fun loadResumePositions(): Map<String, Long> {
        val raw = prefs.getString("resume_positions_json", null) ?: return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = LinkedHashMap<String, Long>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optLong(k, 0L)
            if (v >= 5_000L) out[k] = v
        }
        return out
    }

    private fun persistResumePositions(map: Map<String, Long>) {
        val obj = JSONObject()
        for ((k, v) in map.entries.take(200)) {
            obj.put(k, v)
        }
        prefs.edit().putString("resume_positions_json", obj.toString()).apply()
    }

    private fun httpGetBytes(urlStr: String): ByteArray {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "BloodTV/0.5.0 (Android TV)")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                return out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }
}
