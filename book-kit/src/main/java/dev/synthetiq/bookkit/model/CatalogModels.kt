package dev.synthetiq.bookkit.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Content types supported by `synthetiq-manga-sources` modules.
 */
@Serializable
enum class ContentType {
    @SerialName("pageImages")
    PAGE_IMAGES,

    @SerialName("text")
    TEXT,

    @SerialName("publication")
    PUBLICATION,

    @SerialName("audio")
    AUDIO,
}

@Serializable
data class AssetDescriptor(
    val path: String,
    val sha256: String = "",
)

@Serializable
data class CatalogEntry(
    val id: String,
    val familyID: String? = null,
    val name: String,
    val version: String,
    val language: String,
    val contentType: ContentType,
    val contentRating: String? = null,
    val releaseTrack: String? = null,
    val status: String? = null,
    val sortPriority: Int? = null,
    val manifest: AssetDescriptor,
    val icon: AssetDescriptor? = null,
)

@Serializable
data class CatalogIndex(
    val schemaVersion: Int? = null,
    val generatedAt: String? = null,
    val modules: List<CatalogEntry> = emptyList(),
)

@Serializable
data class ModuleLimits(
    val cacheTTLSeconds: Int? = null,
    val maxConcurrentRequests: Int = 4,
    val maxResponseBytes: Long = 16L * 1024L * 1024L,
    val maxScriptBytes: Int = 512 * 1024,
    val timeoutMilliseconds: Long = 30_000L,
)

@Serializable
data class ModuleAttribution(
    val author: String? = null,
    val website: String? = null,
)

@Serializable
data class ModuleManifest(
    val contractVersion: Int,
    val id: String,
    val familyID: String? = null,
    val name: String,
    val version: String,
    val minimumAppVersion: String? = null,
    val language: String,
    val contentType: ContentType,
    val contentRating: String? = null,
    val releaseTrack: String? = null,
    val status: String? = null,
    val isFlagship: Boolean = false,
    val legacyIDs: List<String> = emptyList(),
    val baseURL: String? = null,
    val universalLink: String? = null,
    val capabilities: List<String> = emptyList(),
    val allowedHosts: List<String> = emptyList(),
    val entry: AssetDescriptor,
    val icon: AssetDescriptor? = null,
    val limits: ModuleLimits = ModuleLimits(),
    val attribution: ModuleAttribution? = null,
)

/**
 * Filter criteria for [dev.synthetiq.bookkit.BookKit.getCatalog].
 */
data class CatalogFilter(
    val contentTypes: Set<ContentType>? = null,
    val language: String? = null,
    val status: String? = null,
    val releaseTrack: String? = null,
    val contentRating: String? = null,
)
