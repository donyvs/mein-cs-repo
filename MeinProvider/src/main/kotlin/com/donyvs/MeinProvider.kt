package com.donyvs

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.LoadResponse.Companion.addActors
import com.lagradost.cloudstream3.utils.*
import com.lagradost.cloudstream3.utils.AppUtils.parseJson
import com.lagradost.cloudstream3.utils.AppUtils.toJson
import org.jsoup.nodes.Element

class MeinProvider : MainAPI() {
    // Platzhalter: Basis-URL deiner Free-TV-Seite (ohne Slash am Ende)
    override var mainUrl = "https://aniworld.com"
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
        "$mainUrl/beliebt" to "Beliebt",
        "$mainUrl/neu" to "Neu hinzugefügt",
        "$mainUrl/action" to "Action",
    )

    // Gemeinsames Mapping für Startseiten-Kacheln und Suchergebnisse
    private fun Element.toSearchResult(): SearchResponse? {
        val linkEl = selectFirst("a") ?: return null
        val title = linkEl.text().trim().ifEmpty { return null }
        val href = fixUrlNull(linkEl.attr("href")) ?: return null
        val poster = fixUrlNull(
            selectFirst("img")?.attr("data-src")?.ifBlank { null }
                ?: selectFirst("img")?.attr("src")
        )

        return newAnimeSearchResponse(title, href, TvType.Anime) {
            this.posterUrl = poster
        }
    }

    // 1. Startseite: mehrere Reihen oder paginierte Kategorie-Reihen
    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse? {
        val doc = app.get("${request.data}?page=$page").document
        val homeLists = mutableListOf<HomePageList>()

        // Variante A: Mehrere benannte Sektionen auf einer einzigen Seite (z. B. section.row)
        val sections = doc.select("section.row")
        if (sections.isNotEmpty() && page == 1) {
            sections.forEach { section ->
                val sectionTitle = section.selectFirst("h2")?.text()?.trim() ?: return@forEach
                val items = section.select("div.card").mapNotNull { it.toSearchResult() }
                if (items.isNotEmpty()) {
                    homeLists.add(
                        HomePageList(sectionTitle, items, isHorizontalImages = false)
                    )
                }
            }
        } else {
            // Variante B: Eine Liste pro mainPage-Eintrag (inkl. Seiten-Pagination)
            val items = doc.select("div.card").mapNotNull { it.toSearchResult() }
            homeLists.add(
                HomePageList(request.name, items, isHorizontalImages = false)
            )
        }

        val hasNext = homeLists.any { it.list.isNotEmpty() }
        return newHomePageResponse(homeLists, hasNext = hasNext)
    }

    // 2. Suche
    override suspend fun search(query: String): List<SearchResponse> {
        val doc = app.get("$mainUrl/search?q=$query").document
        return doc.select("div.card").mapNotNull { it.toSearchResult() }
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

                val payload = toJson(
                    EpisodePayload(
                        url = epUrl,
                        language = languageLabel,
                        mirrorUrls = mirrors,
                    )
                )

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
