package com.donyvs

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.*

class MeinProvider : MainAPI() {
    override var mainUrl = "https://peach.blender.org"
    override var name = "MeinProvider"
    override var lang = "de"
    override val hasMainPage = true
    override val supportedTypes = setOf(
        TvType.Movie,
        TvType.Anime,
        TvType.AnimeMovie,
        TvType.OVA,
    )

    private val demoTitle = "Big Buck Bunny (Demo)"
    private val demoUrl = "$mainUrl/demo/big-buck-bunny"
    private val demoPoster = "https://peach.blender.org/wp-content/uploads/bbb-splash.png"
    private val demoVideo = "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/BigBuckBunny.mp4"

    override val mainPage = mainPageOf(
        "$mainUrl/demo" to "Demo-Test",
    )

    override suspend fun getMainPage(
        page: Int,
        request: MainPageRequest
    ): HomePageResponse? {
        val items = if (page == 1) {
            listOf(
                newMovieSearchResponse(demoTitle, demoUrl) {
                    this.posterUrl = demoPoster
                }
            )
        } else {
            emptyList()
        }
        return newHomePageResponse(request.name, items, hasNext = false)
    }

    override suspend fun search(query: String): List<SearchResponse> {
        if (demoTitle.contains(query, ignoreCase = true)) {
            return listOf(
                newMovieSearchResponse(demoTitle, demoUrl) {
                    this.posterUrl = demoPoster
                }
            )
        }
        return emptyList()
    }

    override suspend fun load(url: String): LoadResponse? {
        if (!url.contains("big-buck-bunny")) return null
        return newMovieLoadResponse(demoTitle, url, TvType.Movie, demoVideo) {
            this.posterUrl = demoPoster
            this.plot = "Test-Stream (Big Buck Bunny, Blender Foundation) zur Prüfung von Startseite, Suche, Detailseite und Player."
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        callback(
            newExtractorLink(
                name,
                name,
                data,
                ExtractorLinkType.VIDEO
            ) {
                this.referer = mainUrl
                this.quality = Qualities.P1080.value
            }
        )
        return true
    }
}
