package com.donyvs

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*
import org.jsoup.nodes.Element

class MeinProvider : MainAPI() {
    // Platzhalter: Basis-URL ohne abschließenden Slash
    override var mainUrl = "https://aniworld.to"
    override var name = "aniworld"
    override var lang = "de"
    override val hasMainPage = true
    override val supportedTypes = setOf(
        TvType.TvSeries,
        TvType.Movie,
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.OVA,
    )

    // Startseiten-Reihen: URL links, Reihen-Überschrift rechts
    override val mainPage = mainPageOf(
        "$mainUrl/beliebt" to "Beliebt",
        "$mainUrl/neu" to "Neu hinzugefügt",
    )

    // Gemeinsames Mapping für Startseite und Suche
    private fun Element.toSearchResult(): SearchResponse? {
        val linkEl = selectFirst("a") ?: return null
        val title = linkEl.text().trim().ifEmpty { return null }
        val href = fixUrlNull(linkEl.attr("href")) ?: return null
        val poster = fixUrlNull(selectFirst("img")?.attr("src"))

        return newTvSeriesSearchResponse(title, href, TvType.TvSeries) {
            this.posterUrl = poster
        }
    }

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse? {
        val doc = app.get("${request.data}?page=$page").document
        val items = doc.select("div.card").mapNotNull { it.toSearchResult() }
        return newHomePageResponse(request.name, items, hasNext = items.isNotEmpty())
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val doc = app.get("$mainUrl/search?q=$query").document
        return doc.select("div.card").mapNotNull { it.toSearchResult() }
    }

    override suspend fun load(url: String): LoadResponse? {
        val doc = app.get(url).document
        val title = doc.selectFirst("h1.title")?.text()?.trim()
            ?: throw ErrorLoadingException("Titel nicht gefunden")
        val poster = fixUrlNull(doc.selectFirst("img.poster")?.attr("src"))
        val plot = doc.selectFirst("p.plot")?.text()?.trim()

        val episodes = doc.select("a.episode").mapIndexedNotNull { index, epEl ->
            val epUrl = fixUrlNull(epEl.attr("href")) ?: return@mapIndexedNotNull null
            val epTitle = epEl.text().trim().ifEmpty { "Episode ${index + 1}" }
            newEpisode(epUrl) {
                this.name = epTitle
                this.season = 1
                this.episode = index + 1
                this.posterUrl = poster
            }
        }

        return newTvSeriesLoadResponse(title, url, TvType.TvSeries, episodes) {
            this.posterUrl = poster
            this.plot = plot
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val doc = app.get(data).document

        // Fall A: Eingebetteter Player (iframe) -> eingebauten Extraktor nutzen
        val iframeUrl = fixUrlNull(doc.selectFirst("iframe")?.attr("src"))
        if (iframeUrl != null) {
            return loadExtractor(iframeUrl, "$mainUrl/", subtitleCallback, callback)
        }

        // Fall B: Direkter Video-Link im HTML (<video><source src="..."></video>)
        val videoUrl = fixUrlNull(doc.selectFirst("video source")?.attr("src")) ?: return false
        val linkType = if (videoUrl.contains(".m3u8")) {
            ExtractorLinkType.M3U8
        } else {
            ExtractorLinkType.VIDEO
        }

        callback(
            newExtractorLink(
                name,
                name,
                videoUrl,
                linkType
            ) {
                this.referer = "$mainUrl/"
                this.quality = Qualities.P1080.value
            }
        )
        return true
    }
}
