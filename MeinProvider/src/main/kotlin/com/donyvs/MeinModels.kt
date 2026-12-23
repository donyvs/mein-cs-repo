package com.donyvs

data class EpisodePayload(
    val url: String = "",
    val language: String = "de",
    val mirrorUrls: List<String> = emptyList(),
)
