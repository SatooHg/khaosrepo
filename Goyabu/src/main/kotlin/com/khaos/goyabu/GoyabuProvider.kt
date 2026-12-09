package com.khaos.goyabu

import android.net.Uri
import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

class GoyabuProvider : MainAPI() {
    override var mainUrl = "https://goyabu.io"
    override var name = "Goyabu"
    override var lang = "pt"
    override val hasMainPage = false
    override val supportedTypes = setOf(TvType.Anime)

    private val apiBase = "https://anime-api-kappa-one.vercel.app"

    override suspend fun search(query: String): List<SearchResponse> {
        if (query.isBlank()) return emptyList()

        val response = app.get(apiBase + "/api/search?keyword=" + encode(query)).text
        return searchItems(response).mapNotNull { entry ->
            val item = entry.first
            val fallbackId = entry.second
            val id = field(item, "id", "anime_id").ifBlank { fallbackId }
            val title = field(item, "title", "name", "nome", "titulo", "anime_title")
            if (id.isBlank() || title.isBlank()) return@mapNotNull null

            val poster = field(
                item,
                "poster", "poster_url", "image", "image_url",
                "thumbnail", "thumb", "imagem", "cover", "capa"
            )
            val dubbed = item.optBoolean("dublado", false)

            val itemUrl = Uri.parse(mainUrl).buildUpon()
                .appendQueryParameter("khaos_id", id)
                .appendQueryParameter("title", title)
                .appendQueryParameter("poster", poster)
                .appendQueryParameter("dub", dubbed.toString())
                .build()
                .toString()

            newAnimeSearchResponse(title, itemUrl, TvType.Anime) {
                this.posterUrl = poster.ifBlank { null }
                addDubStatus(dubExist = dubbed, subExist = !dubbed)
            }
        }
    }

    override suspend fun load(url: String): LoadResponse? {
        val uri = Uri.parse(url)
        val animeId = uri.getQueryParameter("khaos_id")
            ?: uri.lastPathSegment?.takeIf { it.matches(Regex("\\d+")) }
            ?: return null

        val title = uri.getQueryParameter("title")?.takeIf { it.isNotBlank() }
            ?: "Anime " + animeId
        val poster = uri.getQueryParameter("poster").orEmpty()
        val dubbedHint = uri.getQueryParameter("dub") == "true"

        val episodesJson = JSONObject(
            app.get(apiBase + "/api/episodes?anime_id=" + encode(animeId)).text
        )
        val episodeArray = episodesJson.optJSONArray("data")
            ?: episodesJson.optJSONArray("episodes")
            ?: JSONArray()

        val subbedEpisodes = mutableListOf<Episode>()
        val dubbedEpisodes = mutableListOf<Episode>()

        for (index in 0 until episodeArray.length()) {
            val episodeItem = episodeArray.optJSONObject(index) ?: continue
            val episodeId = field(episodeItem, "id", "episode_id")
            if (episodeId.isBlank()) continue

            val numberText = field(episodeItem, "episodio", "episode", "number")
            val episodeNumber = Regex("\\d+").find(numberText)
                ?.value?.toIntOrNull() ?: (index + 1)
            val episodeName = field(episodeItem, "episode_name", "title", "nome")
                .ifBlank { "Episódio " + episodeNumber }
            val episodePoster = field(episodeItem, "imagem", "poster", "image", "thumbnail")
                .ifBlank { poster }
            val audio = field(episodeItem, "audio", "type")

            val episode = newEpisode(episodeId) {
                name = episodeName
                season = 1
                episode = episodeNumber
                posterUrl = episodePoster.ifBlank { null }
            }

            val isDubbed = if (audio.isNotBlank()) {
                audio.contains("dub", ignoreCase = true) ||
                    audio.contains("dublado", ignoreCase = true)
            } else {
                dubbedHint
            }

            if (isDubbed) dubbedEpisodes.add(episode) else subbedEpisodes.add(episode)
        }

        val synopsis = try {
            val synopsisJson = JSONObject(
                app.get(apiBase + "/api/sinopse?nome=" + encode(title)).text
            )
            synopsisJson.optString("sinopse").takeIf { it.isNotBlank() && it != "null" }
        } catch (_: Exception) {
            null
        }

        return newAnimeLoadResponse(title, url, TvType.Anime, false) {
            this.posterUrl = poster.ifBlank { null }
            this.plot = synopsis
            addEpisodes(DubStatus.Subbed, subbedEpisodes)
            addEpisodes(DubStatus.Dubbed, dubbedEpisodes)
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val episodeId = data.trim()
        if (episodeId.isBlank()) return false

        val videoJson = JSONObject(
            app.get(apiBase + "/api/episode-video?episode_id=" + encode(episodeId)).text
        )
        if (!videoJson.optBoolean("success", false)) return false

        val videoUrl = videoJson.optString("video_url").takeIf {
            it.isNotBlank() && it != "null"
        } ?: return false

        return loadExtractor(videoUrl, mainUrl, subtitleCallback, callback)
    }

    private fun searchItems(raw: String): List<Pair<JSONObject, String>> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()

        if (trimmed.startsWith("[")) {
            val array = JSONArray(trimmed)
            return (0 until array.length()).mapNotNull { index ->
                array.optJSONObject(index)?.let { it to "" }
            }
        }

        val root = JSONObject(trimmed)
        val container: Any = when {
            root.has("data") && !root.isNull("data") -> root.opt("data")
            root.has("results") && !root.isNull("results") -> root.opt("results")
            root.has("items") && !root.isNull("items") -> root.opt("items")
            else -> root
        }

        return when (container) {
            is JSONArray -> (0 until container.length()).mapNotNull { index ->
                container.optJSONObject(index)?.let { it to "" }
            }
            is JSONObject -> {
                if (container.has("title") || container.has("name") ||
                    container.has("nome") || container.has("titulo")
                ) {
                    listOf(container to "")
                } else {
                    val keys = container.keys()
                    buildList {
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val item = container.optJSONObject(key) ?: continue
                            add(item to key)
                        }
                    }
                }
            }
            else -> emptyList()
        }
    }

    private fun field(item: JSONObject, vararg names: String): String {
        for (name in names) {
            if (!item.has(name) || item.isNull(name)) continue
            val value = item.opt(name)?.toString()?.trim().orEmpty()
            if (value.isNotBlank() && value != "null") return value
        }
        return ""
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
