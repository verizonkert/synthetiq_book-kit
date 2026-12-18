package dev.synthetiq.bookkit.model

import kotlinx.serialization.json.JsonElement

data class FetchV2Options(
    val followRedirects: Boolean = true,
    val maxBytesHint: Long? = null,
    val responseClass: String? = null,
    val timeoutMilliseconds: Long? = null,
    val implicitCookies: Boolean = true,
)

data class FetchV2Response(
    val status: Int,
    val ok: Boolean,
    val headers: Map<String, String>,
    val finalUrl: String,
    val body: String,
    val bodyDropped: Boolean,
    val dropReason: String?,
    val bodyBytes: Int,
    val bodyMagicHex: String,
    val contentType: String,
    val error: String?,
    val durationMs: Long,
)

fun interface FetchBridge {
    suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        method: String,
        body: String?,
        options: FetchV2Options,
    ): FetchV2Response
}

data class PageV2Task(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val timeoutMilliseconds: Long? = null,
    val settleMilliseconds: Long? = null,
    val includeHTML: Boolean = false,
    val captureResponseBodies: Boolean = false,
    val maxEntries: Int? = null,
    val maxResponseCharacters: Int? = null,
    val actionScript: String? = null,
    val returnScript: String? = null,
    val waitForSelector: String? = null,
    val waitForURLIncludes: String? = null,
    val waitForRequestURLIncludes: String? = null,
    val waitForResponseURLIncludes: String? = null,
    val waitForResponseBodyIncludes: String? = null,
)

data class PageV2Event(
    val phase: String? = null,
    val url: String? = null,
    val status: Int? = null,
    val body: String? = null,
)

data class PageV2Result(
    val finalURL: String,
    val title: String? = null,
    val html: String? = null,
    val cookies: Map<String, String> = emptyMap(),
    val events: List<PageV2Event> = emptyList(),
    val evaluatedData: JsonElement? = null,
)

/**
 * Interactive browser bridge for modules that declare `interactivePage` and call `pagev2`.
 * Host Android apps can implement this with an offscreen `android.webkit.WebView`.
 */
fun interface PageBridge {
    suspend fun execute(task: PageV2Task): PageV2Result
}

fun interface ProgressCallback {
    suspend fun onProgress(payload: JsonElement?)
}
