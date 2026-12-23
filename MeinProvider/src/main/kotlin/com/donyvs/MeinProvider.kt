package com.donyvs

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.utils.*
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import org.jsoup.nodes.Element

class MeinProvider : MainAPI() {
    // Platzhalter: Basis-URL deiner Free-TV-Seite (ohne Slash am Ende)
    override var mainUrl = "https://aniworld.to"
    override var name = "anime"
    override var lang = "de"
    override val hasMainPage = true
    override val supportedTypes = setOf(
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.OVA,
        TvType.TvSeries,
        TvType.Movie,
    )

    // Kategorien / Reihen wie auf deinen TV-Screenshots
    override val mainPage = mainPageOf(
        "$mainUrl/beliebte-animes" to "Beliebt",
        "$mainUrl/genre/action" to "Action",
        "$mainUrl/genre/abenteuer" to "Abenteuer",
        "$mainUrl/genre/drama" to "Drama"

    )

    // Gemeinsames Mapping für Poster-Kacheln (a.v2-poster) und Listen-Einträge (a.v2-row)


    private fun Element.toSearchResult(): SearchResponse? {
        val linkEl = if (tagName().equals("a", ignoreCase = true)) {
            this
        } else {
            selectFirst("a.show-cover, a.v2-poster, a.v2-row, a") ?: return null
        }
        val href = fixUrlNull(linkEl.attr("href")) ?: return null

        val titleEl = selectFirst("h6.show-title, span.v2-poster__title, span.v2-row__title")
        // Erst title-Attribut, dann ownText() (lässt <span class="visually-hidden">1. </span> weg)
        val title = titleEl?.attr("title")?.trim()?.ifEmpty { null }
            ?: titleEl?.ownText()?.trim()?.ifEmpty { null }
            ?: titleEl?.text()?.trim()?.ifEmpty { null }
            ?: linkEl.selectFirst("img")?.attr("alt")?.trim()?.ifEmpty { null }
            ?: return null

        val imgEl = selectFirst("img")
        val srcsetFirst = imgEl?.attr("srcset")
            ?.split(",")
            ?.firstOrNull()
            ?.trim()
            ?.substringBefore(" ")
            ?.ifBlank { null }
        val poster = fixUrlNull(
            imgEl?.attr("src")?.ifBlank { null }
                ?: imgEl?.attr("data-src")?.ifBlank { null }
                ?: srcsetFirst
        )

        return newAnimeSearchResponse(title, href, TvType.Anime) {
            this.posterUrl = poster
        }
    }

    // 1. Startseite (ohne zweite Seite / Pagination)
    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse? {
        if (page > 1) return null

        val doc = app.get(request.data).document
        throw ErrorLoadingException(
            "title=${doc.selectFirst("title")?.text()} | " +
            "poster=${doc.select("a.v2-poster").size} | " +
            "row=${doc.select("a.v2-row").size} | " +
            "pTitle=${doc.select("span.v2-poster__title").size} | " +
            "rTitle=${doc.select("span.v2-row__title").size} | " +
            "preview=${doc.text().take(120)}" 
          )
        val homeLists = mutableListOf<HomePageList>()

        // Große Poster-Kacheln (168x252) aus a.v2-poster
        val posterItems = doc.select("a.v2-poster")
            .distinctBy { it.attr("href").trim() }
            .mapNotNull { it.toSearchResult() }
        if (posterItems.isNotEmpty()) {
            homeLists.add(
                HomePageList(request.name, posterItems, isHorizontalImages = false)
            )
        }

        // Kompakte Listen-Einträge (a.v2-row, 44x64-Thumbnails)
        val rowItems = doc.select("a.v2-row")
            .distinctBy { it.attr("href").trim() }
            .mapNotNull { it.toSearchResult() }
        if (rowItems.isNotEmpty()) {
            homeLists.add(
                HomePageList("${request.name} (Liste)", rowItems, isHorizontalImages = false)
            )
        }

        return newHomePageResponse(homeLists, hasNext = false)
    }

    // 2. Suche

    override suspend fun search(query: String): List<SearchResponse> {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val doc = app.get("$mainUrl/suche?term=$encoded").document
        return doc.select("div.search-shelf__item, div.cover-card")
            .distinctBy { it.selectFirst("a.show-cover, a")?.attr("href")?.trim() ?: "" }
            .mapNotNull { it.toSearchResult() }
    }

    // Hilfsfunktion: Episoden einer Staffel/Sprache einsammeln
    private fun parseEpisodes(
        doc: Element,
        seasonSelector: String,
        defaultPoster: String?,
        languageLabel: String,
    ): List<Episode> {
        val episodes = mutableListOf<Episode>()
        doc.select(seasonSelector).forEachIndexed { seasonIdx, seasonBlock ->
            val seasonNum = seasonBlock.attr("data-season").toIntOrNull() ?: (seasonIdx + 1)

            seasonBlock.select("a.episode").forEachIndexed { epIdx, epEl ->
                val epUrl = fixUrlNull(epEl.attr("href")) ?: return@forEachIndexed
                val epNum = epEl.attr("data-episode").toIntOrNull() ?: (epIdx + 1)
                val epTitle = epEl.text().trim().ifEmpty { "Episode $epNum" }

                // Optional direkte Mirror-/Embed-URLs schon hier sammeln
                val mirrors = epEl.attr("data-mirrors")
                    .split(",")
                    .mapNotNull { fixUrlNull(it.trim()) }

                val payload = EpisodePayload(
                    url = epUrl,
                    language = languageLabel,
                    mirrorUrls = mirrors,
                ).toJson()


                episodes.add(
                    newEpisode(payload) {
                        this.name = epTitle
                        this.season = seasonNum
                        this.episode = epNum
                        this.posterUrl = defaultPoster
                    }
                )
            }
        }
        return episodes
    }

    // 3. Detailseite (Banner, Jahr, Beschreibung, Genres, Besetzung, Episoden)
    override suspend fun load(url: String): LoadResponse? {
        val doc = app.get(url).document
        val title = doc.selectFirst("h1.title")?.text()?.trim()
            ?: throw ErrorLoadingException("Titel nicht gefunden")

        val verticalPoster = fixUrlNull(doc.selectFirst("img.poster")?.attr("src"))
        val horizontalBackdrop = fixUrlNull(doc.selectFirst("img.backdrop")?.attr("src"))
            ?: verticalPoster
        val releaseYear = doc.selectFirst("span.year")?.text()?.trim()?.toIntOrNull()
        val description = doc.selectFirst("p.plot")?.text()?.trim()
        val genres = doc.select("a.genre").mapNotNull { it.text().trim().ifEmpty { null } }
        val cast = doc.select("a.actor").mapNotNull { it.text().trim().ifEmpty { null } }

        // Status optional aus dem HTML ableiten (ShowStatus.Ongoing / ShowStatus.Completed)
        val statusText = doc.selectFirst("span.status")?.text()?.lowercase() ?: ""
        val parsedStatus = when {
            statusText.contains("abgeschlossen") || statusText.contains("beendet") -> ShowStatus.Completed
            statusText.contains("laufend") || statusText.contains("ongoing") -> ShowStatus.Ongoing
            else -> null
        }

        // Fall 1: Einzelner Film (keine Episoden-Container gefunden)
        val isSingleMovie = doc.select("div.season").isEmpty()
        if (isSingleMovie) {
            return newMovieLoadResponse(title, url, TvType.Movie, url) {
                this.posterUrl = verticalPoster
                this.backgroundPosterUrl = horizontalBackdrop
                this.year = releaseYear
                this.plot = description
                this.tags = genres
                addActors(cast)
            }
        }

        // Fall 2: Serie / Anime (getrennt nach Dub/Sub — bei Free-TV meist nur „de“)
        val dubEpisodes = parseEpisodes(doc, "div.season[data-lang=dub]", verticalPoster, "de-dub")
        val subEpisodes = parseEpisodes(doc, "div.season[data-lang=sub]", verticalPoster, "de-sub")
        val fallbackEpisodes = if (dubEpisodes.isEmpty() && subEpisodes.isEmpty()) {
            parseEpisodes(doc, "div.season", verticalPoster, "de")
        } else {
            emptyList()
        }

        return newAnimeLoadResponse(title, url, TvType.Anime) {
            this.posterUrl = verticalPoster
            this.backgroundPosterUrl = horizontalBackdrop
            this.year = releaseYear
            this.plot = description
            this.tags = genres
            this.showStatus = parsedStatus
            addActors(cast)

            if (dubEpisodes.isNotEmpty()) addEpisodes(DubStatus.Dubbed, dubEpisodes)
            if (subEpisodes.isNotEmpty()) addEpisodes(DubStatus.Subbed, subEpisodes)
            if (fallbackEpisodes.isNotEmpty()) addEpisodes(DubStatus.Dubbed, fallbackEpisodes)
        }
    }

    // 4. Link-Auflösung (Payload -> Embeds/Hoster oder direkte HLS/MP4-URL)
    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val payload = if (data.trim().startsWith("{")) {
            parseJson<EpisodePayload>(data)
        } else {
            EpisodePayload(url = data)
        }

        var found = false

        // Falls Mirrors schon in EpisodePayload stecken: direkt auflösen
        if (payload.mirrorUrls.isNotEmpty()) {
            payload.mirrorUrls.forEach { targetUrl ->
                if (handleSourceUrl(targetUrl, subtitleCallback, callback)) {
                    found = true
                }
            }
            return found
        }

        // Sonst Episoden- bzw. Filmseite laden und iframe / <video><source> auslesen
        val doc = app.get(payload.url).document

        doc.select("iframe").forEach { iframe ->
            val src = fixUrlNull(iframe.attr("src")) ?: return@forEach
            if (handleSourceUrl(src, subtitleCallback, callback)) {
                found = true
            }
        }

        doc.select("video source").forEach { sourceEl ->
            val src = fixUrlNull(sourceEl.attr("src")) ?: return@forEach
            if (emitDirectStream(src, callback)) {
                found = true
            }
        }

        return found
    }

    private suspend fun handleSourceUrl(
        targetUrl: String,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        if (targetUrl.contains(".m3u8") || targetUrl.contains(".mp4")) {
            return emitDirectStream(targetUrl, callback)
        }
        return loadExtractor(targetUrl, referer = "$mainUrl/", subtitleCallback, callback)
    }

    private suspend fun emitDirectStream(
        videoUrl: String,
        callback: (ExtractorLink) -> Unit,
    ): Boolean {
        val linkType = if (videoUrl.contains(".m3u8")) {
            ExtractorLinkType.M3U8
        } else {
            ExtractorLinkType.VIDEO
        }

        callback(
            newExtractorLink(name, name, videoUrl, linkType) {
                this.referer = "$mainUrl/"
                this.quality = Qualities.P1080.value
            }
        )
        return true
    }
}
