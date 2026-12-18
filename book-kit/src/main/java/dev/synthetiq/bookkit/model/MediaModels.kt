package dev.synthetiq.bookkit.model

import kotlinx.serialization.json.JsonObject

data class MediaItem(
    val id: String,
    val title: String,
    val url: String? = null,
    val image: String? = null,
    val subtitle: String? = null,
    val language: String? = null,
    val raw: JsonObject,
)

data class SearchResult(
    val items: List<MediaItem>,
    val hasMore: Boolean = false,
)

data class MediaDetails(
    val id: String,
    val title: String,
    val altTitles: List<String> = emptyList(),
    val description: String? = null,
    val cover: String? = null,
    val status: String? = null,
    val authors: List<String> = emptyList(),
    val artists: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val language: String? = null,
    val url: String? = null,
    val raw: JsonObject,
)

data class Chapter(
    val id: String,
    val title: String,
    val number: Double? = null,
    val volume: Double? = null,
    val releaseDate: String? = null,
    val language: String? = null,
    val url: String? = null,
    val locked: Boolean? = null,
    val raw: JsonObject,
)

data class PageImage(
    val url: String,
    val index: Int,
    val headers: Map<String, String> = emptyMap(),
    val scrambleOffset: Int? = null,
)

data class TextContent(
    val content: String,
    val html: String? = null,
    val title: String? = null,
)

data class PublicationResource(
    val format: String,
    val url: String,
    val fileName: String? = null,
    val size: Long? = null,
    val headers: Map<String, String> = emptyMap(),
    val raw: JsonObject,
)

data class AudioTrack(
    val url: String,
    val title: String? = null,
    val duration: Double? = null,
    val format: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

data class DiscoverySection(
    val id: String,
    val title: String,
    val items: List<MediaItem>,
)

data class DiscoveryHome(
    val sections: List<DiscoverySection>,
)

data class SourceSearchResult(
    val sourceId: String,
    val sourceName: String,
    val result: SearchResult? = null,
    val error: Throwable? = null,
)
