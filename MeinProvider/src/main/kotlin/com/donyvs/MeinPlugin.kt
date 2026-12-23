package com.donyvs

import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.CloudstreamPlugin

@CloudstreamPlugin
class MeinPlugin : BasePlugin() {
    override fun load() {
        registerMainAPI(MeinProvider())
        // Eigene Hoster-Extraktoren später hier ergänzen:
        // registerExtractorAPI(MeinExtractor())
    }
}
