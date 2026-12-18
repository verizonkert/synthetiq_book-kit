package dev.synthetiq.bookkit.runtime

import dev.synthetiq.bookkit.BookKitException
import dev.synthetiq.bookkit.ErrorCode
import dev.synthetiq.bookkit.model.AudioTrack
import dev.synthetiq.bookkit.model.Chapter
import dev.synthetiq.bookkit.model.DiscoveryHome
import dev.synthetiq.bookkit.model.DiscoverySection
import dev.synthetiq.bookkit.model.MediaDetails
import dev.synthetiq.bookkit.model.MediaItem
import dev.synthetiq.bookkit.model.PageImage
import dev.synthetiq.bookkit.model.PublicationResource
import dev.synthetiq.bookkit.model.SearchResult
import dev.synthetiq.bookkit.model.TextContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

internal object ResultNormalizers {

    private fun JsonElement?.asNonBlankString(): String? {
        val prim = this as? JsonPrimitive ?: return null
        if (prim is JsonNull) return null
        val content = if (prim.isString) prim.content else prim.toString()
        val trimmed = content.trim()
        return trimmed.ifEmpty { null }
    }

    private fun JsonElement?.asDouble(): Double? = (this as? JsonPrimitive)?.doubleOrNull
    private fun JsonElement?.asLong(): Long? = (this as? JsonPrimitive)?.longOrNull
    private fun JsonElement?.asBoolean(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull

    private fun JsonElement?.asStringList(): List<String> {
        return when (this) {
            is JsonArray -> mapNotNull { it.asNonBlankString() }
            is JsonPrimitive -> listOfNotNull(asNonBlankString())
            else -> emptyList()
        }
    }

    private fun JsonElement?.asStringMap(): Map<String, String> {
        val obj = this as? JsonObject ?: return emptyMap()
        return buildMap {
            for ((k, v) in obj) {
                v.asNonBlankString()?.let { put(k, it) }
            }
        }
    }

    fun normalizeMediaItem(raw: JsonElement): MediaItem {
        val obj = raw as? JsonObject
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "Media item must be an object")
        val id = obj["id"].asNonBlankString()
            ?: obj["href"].asNonBlankString()
            ?: obj["url"].asNonBlankString()
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "Media item is missing id")
        val title = obj["title"].asNonBlankString()
            ?: obj["name"].asNonBlankString()
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "Media item is missing title")

        return MediaItem(
            id = id,
            title = title,
            url = obj["url"].asNonBlankString() ?: obj["href"].asNonBlankString(),
            image = obj["image"].asNonBlankString()
                ?: obj["cover"].asNonBlankString()
                ?: obj["poster"].asNonBlankString()
                ?: obj["imageUrl"].asNonBlankString()
                ?: obj["thumbnail"].asNonBlankString(),
            subtitle = obj["subtitle"].asNonBlankString(),
            language = obj["language"].asNonBlankString(),
            raw = obj,
        )
    }

    fun normalizeSearchResult(raw: JsonElement): SearchResult {
        return when (raw) {
            is JsonArray -> SearchResult(items = raw.map(::normalizeMediaItem), hasMore = false)
            is JsonObject -> {
                val list = (raw["items"] as? JsonArray)
                    ?: (raw["results"] as? JsonArray)
                    ?: throw BookKitException(ErrorCode.BAD_RESULT, "searchResults object missing items array")
                SearchResult(
                    items = list.map(::normalizeMediaItem),
                    hasMore = raw["hasMore"].asBoolean() ?: false,
                )
            }
            else -> throw BookKitException(ErrorCode.BAD_RESULT, "searchResults must return an array or object")
        }
    }

    fun normalizeDetails(raw: JsonElement, fallbackId: String): MediaDetails {
        val obj = raw as? JsonObject
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractDetails must return an object")
        val title = obj["title"].asNonBlankString()
            ?: obj["name"].asNonBlankString()
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractDetails result is missing title")
        val id = obj["id"].asNonBlankString()
            ?: obj["href"].asNonBlankString()
            ?: obj["url"].asNonBlankString()
            ?: fallbackId

        return MediaDetails(
            id = id,
            title = title,
            altTitles = (obj["altTitles"] ?: obj["alternativeTitles"]).asStringList(),
            description = obj["description"].asNonBlankString()
                ?: obj["synopsis"].asNonBlankString()
                ?: obj["summary"].asNonBlankString(),
            cover = obj["cover"].asNonBlankString()
                ?: obj["image"].asNonBlankString()
                ?: obj["poster"].asNonBlankString()
                ?: obj["imageUrl"].asNonBlankString(),
            status = obj["status"].asNonBlankString(),
            authors = (obj["authors"] ?: obj["author"]).asStringList(),
            artists = (obj["artists"] ?: obj["artist"]).asStringList(),
            genres = obj["genres"].asStringList(),
            tags = obj["tags"].asStringList(),
            language = obj["language"].asNonBlankString(),
            url = obj["url"].asNonBlankString() ?: obj["href"].asNonBlankString(),
            raw = obj,
        )
    }

    fun normalizeChapters(raw: JsonElement): List<Chapter> {
        val list = when (raw) {
            is JsonArray -> raw
            is JsonObject -> (raw["chapters"] as? JsonArray) ?: (raw["items"] as? JsonArray)
            else -> null
        } ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractChapters must return an array")

        return list.mapIndexed { idx, entry ->
            val obj = entry as? JsonObject
                ?: throw BookKitException(ErrorCode.BAD_RESULT, "Chapter at index $idx must be an object")
            val id = obj["id"].asNonBlankString()
                ?: obj["href"].asNonBlankString()
                ?: obj["url"].asNonBlankString()
                ?: throw BookKitException(ErrorCode.BAD_RESULT, "Chapter at index $idx is missing id")
            val number = obj["number"].asDouble() ?: obj["chapter"].asDouble()
            val title = obj["title"].asNonBlankString()
                ?: obj["name"].asNonBlankString()
                ?: if (number != null) "Chapter $number" else "Chapter ${idx + 1}"

            Chapter(
                id = id,
                title = title,
                number = number,
                volume = obj["volume"].asDouble(),
                releaseDate = obj["releaseDate"].asNonBlankString() ?: obj["date"].asNonBlankString(),
                language = obj["language"].asNonBlankString(),
                url = obj["url"].asNonBlankString() ?: obj["href"].asNonBlankString(),
                locked = obj["locked"].asBoolean(),
                raw = obj,
            )
        }
    }

    fun normalizeImages(raw: JsonElement): List<PageImage> {
        val list = when (raw) {
            is JsonArray -> raw
            is JsonObject -> (raw["images"] as? JsonArray) ?: (raw["pages"] as? JsonArray)
            else -> null
        } ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractImages must return an array")

        val scrambleRegex = Regex("#scrambled_(\\d+)$")
        return list.mapIndexed { index, entry ->
            when (entry) {
                is JsonPrimitive -> {
                    val url = entry.asNonBlankString()
                        ?: throw BookKitException(ErrorCode.BAD_RESULT, "Image at index $index is empty")
                    val scramble = scrambleRegex.find(url)?.groupValues?.get(1)?.toIntOrNull()
                    PageImage(url = url, index = index, scrambleOffset = scramble)
                }
                is JsonObject -> {
                    val url = entry["url"].asNonBlankString()
                        ?: entry["image"].asNonBlankString()
                        ?: entry["src"].asNonBlankString()
                        ?: throw BookKitException(ErrorCode.BAD_RESULT, "Image at index $index is missing url")
                    val scramble = entry["scrambleOffset"].asDouble()?.toInt()
                        ?: scrambleRegex.find(url)?.groupValues?.get(1)?.toIntOrNull()
                    PageImage(
                        url = url,
                        index = entry["index"].asDouble()?.toInt() ?: index,
                        headers = entry["headers"].asStringMap(),
                        scrambleOffset = scramble,
                    )
                }
                else -> throw BookKitException(ErrorCode.BAD_RESULT, "Image at index $index must be string or object")
            }
        }
    }

    fun normalizeText(raw: JsonElement): TextContent {
        if (raw is JsonPrimitive) {
            val content = raw.asNonBlankString() ?: ""
            return TextContent(content = content)
        }
        val obj = raw as? JsonObject
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractText must return string or object")
        val html = obj["html"].asNonBlankString()
        val content = obj["content"].asNonBlankString()
            ?: obj["text"].asNonBlankString()
            ?: html
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractText object is missing content/text/html")
        return TextContent(
            content = content,
            html = html,
            title = obj["title"].asNonBlankString(),
        )
    }

    fun normalizeResources(raw: JsonElement): List<PublicationResource> {
        val list = when (raw) {
            is JsonArray -> raw
            is JsonObject -> (raw["resources"] as? JsonArray) ?: (raw["items"] as? JsonArray)
            else -> null
        } ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractResources must return an array")

        return list.mapIndexed { idx, entry ->
            val obj = entry as? JsonObject
                ?: throw BookKitException(ErrorCode.BAD_RESULT, "Resource at index $idx must be an object")
            val url = obj["url"].asNonBlankString()
                ?: throw BookKitException(ErrorCode.BAD_RESULT, "Resource at index $idx is missing url")
            val format = obj["format"].asNonBlankString()
                ?: throw BookKitException(ErrorCode.BAD_RESULT, "Resource at index $idx is missing format")
            PublicationResource(
                format = format,
                url = url,
                fileName = obj["fileName"].asNonBlankString() ?: obj["filename"].asNonBlankString(),
                size = obj["size"].asLong(),
                headers = obj["headers"].asStringMap(),
                raw = obj,
            )
        }
    }

    fun normalizeAudio(raw: JsonElement): List<AudioTrack> {
        val list = when (raw) {
            is JsonArray -> raw
            is JsonObject -> (raw["tracks"] as? JsonArray)
                ?: (raw["audio"] as? JsonArray)
                ?: if (raw["url"] != null) JsonArray(listOf(raw)) else null
            else -> null
        } ?: throw BookKitException(ErrorCode.BAD_RESULT, "extractAudio must return an array or track object")

        return list.mapIndexed { idx, entry ->
            when (entry) {
                is JsonPrimitive -> {
                    val url = entry.asNonBlankString()
                        ?: throw BookKitException(ErrorCode.BAD_RESULT, "Audio track at index $idx is empty")
                    AudioTrack(url = url)
                }
                is JsonObject -> {
                    val url = entry["url"].asNonBlankString()
                        ?: entry["src"].asNonBlankString()
                        ?: entry["streamUrl"].asNonBlankString()
                        ?: throw BookKitException(ErrorCode.BAD_RESULT, "Audio track at index $idx is missing url")
                    AudioTrack(
                        url = url,
                        title = entry["title"].asNonBlankString() ?: entry["name"].asNonBlankString(),
                        duration = entry["duration"].asDouble(),
                        format = entry["format"].asNonBlankString(),
                        headers = entry["headers"].asStringMap(),
                    )
                }
                else -> throw BookKitException(ErrorCode.BAD_RESULT, "Audio track at index $idx must be string or object")
            }
        }
    }

    fun normalizeDiscoveryHome(raw: JsonElement): DiscoveryHome {
        val rawSections = when (raw) {
            is JsonArray -> raw
            is JsonObject -> raw["sections"] as? JsonArray
            else -> null
        } ?: throw BookKitException(ErrorCode.BAD_RESULT, "discoveryHome must return { sections: [...] }")

        val sections = rawSections.mapIndexed { idx, sec ->
            val obj = sec as? JsonObject
                ?: throw BookKitException(ErrorCode.BAD_RESULT, "Discovery section at index $idx must be an object")
            val id = obj["id"].asNonBlankString() ?: "section-$idx"
            val title = obj["title"].asNonBlankString() ?: id
            val items = (obj["items"] as? JsonArray)?.map(::normalizeMediaItem) ?: emptyList()
            DiscoverySection(id = id, title = title, items = items)
        }
        return DiscoveryHome(sections = sections)
    }
}
