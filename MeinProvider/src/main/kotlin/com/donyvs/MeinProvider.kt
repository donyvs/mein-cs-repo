package com.donyvs

import com.lagradost.cloudstream3.*
import com.lagradost.cloudstream3.utils.ExtractorLink

class MeinProvider : MainAPI() {
    override var mainUrl = "https://example.com"
    override var name = "MeinProvider"
    override var lang = "de"
    override val hasMainPage = false
    override val supportedTypes = setOf(TvType.Anime)

    override suspend fun load(url: String): LoadResponse? {
        return null
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        return false
    }
}
