package dev.synthetiq.bookkit.runtime

import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import dev.synthetiq.bookkit.BookKitException
import dev.synthetiq.bookkit.ErrorCode
import dev.synthetiq.bookkit.model.AudioTrack
import dev.synthetiq.bookkit.model.Chapter
import dev.synthetiq.bookkit.model.ContentType
import dev.synthetiq.bookkit.model.DiscoveryHome
import dev.synthetiq.bookkit.model.FetchBridge
import dev.synthetiq.bookkit.model.FetchV2Options
import dev.synthetiq.bookkit.model.MediaDetails
import dev.synthetiq.bookkit.model.ModuleManifest
import dev.synthetiq.bookkit.model.PageBridge
import dev.synthetiq.bookkit.model.PageImage
import dev.synthetiq.bookkit.model.PageV2Task
import dev.synthetiq.bookkit.model.ProgressCallback
import dev.synthetiq.bookkit.model.PublicationResource
import dev.synthetiq.bookkit.model.SearchResult
import dev.synthetiq.bookkit.model.TextContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.Closeable
import kotlin.math.max

/**
 * A loaded, sandboxed Synthetiq module running on QuickJS.
 * Call [close] when the source is no longer needed.
 */
class BookSource private constructor(
    val manifest: ModuleManifest,
    private val quickJs: QuickJs,
    private val json: Json,
) : Closeable {

    @Volatile
    private var lastBridgeError: BookKitException? = null
    private val callMutex = Mutex()
    private val timeoutMs = max(1_000L, manifest.limits.timeoutMilliseconds)

    val id: String get() = manifest.id
    val name: String get() = manifest.name
    val contentType: ContentType get() = manifest.contentType
    val language: String get() = manifest.language
    val capabilities: List<String> get() = manifest.capabilities

    suspend fun search(query: String, page: Int = 1): SearchResult {
        val raw = callRaw(
            "searchResults",
            listOf(JsonPrimitive(query), JsonPrimitive(page)),
        )
        return ResultNormalizers.normalizeSearchResult(raw)
    }

    suspend fun getDetails(id: String): MediaDetails {
        val raw = callRaw("extractDetails", listOf(JsonPrimitive(id)))
        return ResultNormalizers.normalizeDetails(raw, id)
    }

    suspend fun getChapters(id: String): List<Chapter> {
        val raw = callRaw("extractChapters", listOf(JsonPrimitive(id)))
        return ResultNormalizers.normalizeChapters(raw)
    }

    suspend fun getImages(chapterId: String): List<PageImage> {
        val raw = callRaw("extractImages", listOf(JsonPrimitive(chapterId)))
        return ResultNormalizers.normalizeImages(raw)
    }

    suspend fun getText(sectionId: String): TextContent {
        val raw = callRaw("extractText", listOf(JsonPrimitive(sectionId)))
        return ResultNormalizers.normalizeText(raw)
    }

    suspend fun getResources(itemId: String): List<PublicationResource> {
        val raw = callRaw("extractResources", listOf(JsonPrimitive(itemId)))
        return ResultNormalizers.normalizeResources(raw)
    }

    suspend fun getAudio(chapterId: String): List<AudioTrack> {
        val raw = callRaw("extractAudio", listOf(JsonPrimitive(chapterId)))
        return ResultNormalizers.normalizeAudio(raw)
    }

    suspend fun getDiscoveryHome(): DiscoveryHome {
        val raw = callRaw("discoveryHome", emptyList())
        return ResultNormalizers.normalizeDiscoveryHome(raw)
    }

    suspend fun getDiscoveryFeed(feedId: String, page: Int = 1): SearchResult {
        val raw = callRaw(
            "discoveryFeed",
            listOf(JsonPrimitive(feedId), JsonPrimitive(page)),
        )
        return ResultNormalizers.normalizeSearchResult(raw)
    }

    suspend fun getFilters(): JsonElement {
        return callRaw("getFilters", emptyList())
    }

    /**
     * Calls any exported handler on the module by name and returns its raw [JsonElement].
     */
    suspend fun callRaw(
        handlerName: String,
        args: List<JsonElement> = emptyList(),
    ): JsonElement = callMutex.withLock {
        val argsLiteral = JsonArray(args).toString()
        val handlerLiteral = json.encodeToString(handlerName)
        lastBridgeError = null
        val script = """
            globalThis.__bookkit_out = null;
            (async () => {
              try {
                const root = (globalThis.SynthetiqModule && typeof globalThis.SynthetiqModule === "object")
                  ? globalThis.SynthetiqModule
                  : globalThis;
                const fn = root[$handlerLiteral] || globalThis[$handlerLiteral];
                if (typeof fn !== "function") {
                  globalThis.__bookkit_out = JSON.stringify({ __bookkit_missing__: true });
                  return;
                }
                const value = await fn.apply(root, $argsLiteral);
                const encoded = JSON.stringify({ __bookkit_ok__: true, value: value === undefined ? null : value });
                globalThis.__bookkit_out = encoded.replace(/[^\x00-\x7F]/g, function(c) {
                  return "\\u" + c.charCodeAt(0).toString(16).padStart(4, "0");
                });
              } catch (e) {
                globalThis.__bookkit_out = JSON.stringify({
                  __bookkit_error__: true,
                  message: e && e.message ? String(e.message) : String(e)
                });
              }
            })();
        """.trimIndent()

        val rawResponse = try {
            withTimeout(timeoutMs) {
                quickJs.evaluate<Any?>(script)
                quickJs.evaluate<String>("globalThis.__bookkit_out")
            }
        } catch (err: BookKitException) {
            throw err
        } catch (err: kotlinx.coroutines.TimeoutCancellationException) {
            throw BookKitException(
                ErrorCode.TIMEOUT,
                "$id.$handlerName exceeded ${timeoutMs}ms timeout",
                err,
            )
        } catch (err: Exception) {
            lastBridgeError?.let { throw it }
            throw BookKitException(
                ErrorCode.MODULE_ERROR,
                "$id.$handlerName failed: ${err.message}",
                err,
            )
        }

        val envelope = json.parseToJsonElement(rawResponse) as? JsonObject
            ?: throw BookKitException(ErrorCode.BAD_RESULT, "$id.$handlerName returned invalid envelope")

        if ((envelope["__bookkit_missing__"] as? JsonPrimitive)?.booleanOrNull == true) {
            throw BookKitException(
                ErrorCode.UNSUPPORTED_HANDLER,
                "Module \"$id\" does not export handler \"$handlerName\"",
            )
        }

        if ((envelope["__bookkit_error__"] as? JsonPrimitive)?.booleanOrNull == true) {
            lastBridgeError?.let { throw it }
            val msg = (envelope["message"] as? JsonPrimitive)?.content ?: "Unknown module error"
            throw BookKitException(ErrorCode.MODULE_ERROR, "$id.$handlerName failed: $msg")
        }

        return@withLock envelope["value"] ?: JsonNull
    }

    override fun close() {
        quickJs.close()
    }

    companion object {
        private val defaultJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }

        suspend fun create(
            manifest: ModuleManifest,
            scriptSource: String,
            fetchBridge: FetchBridge,
            pageBridge: PageBridge,
            progressCallback: ProgressCallback? = null,
        ): BookSource {
            val maxScriptBytes = manifest.limits.maxScriptBytes.takeIf { it > 0 } ?: (512 * 1024)
            val scriptBytes = scriptSource.toByteArray(Charsets.UTF_8).size
            if (scriptBytes > maxScriptBytes) {
                throw BookKitException(
                    ErrorCode.SCRIPT_TOO_LARGE,
                    "Module \"${manifest.id}\" script ($scriptBytes bytes) exceeds limit ($maxScriptBytes bytes)",
                )
            }

            val sourceHolder = arrayOfNulls<BookSource>(1)
            val qjs = QuickJs.create(Dispatchers.Default)
            try {
                qjs.asyncFunction("__nativeFetchV2") { args ->
                    val url = args.getOrNull(0)?.toString() ?: ""
                    val headersJson = args.getOrNull(1)?.toString() ?: "{}"
                    val method = args.getOrNull(2)?.toString() ?: "GET"
                    val body = args.getOrNull(3)?.toString()
                    val optionsJson = args.getOrNull(4)?.toString() ?: "{}"

                    val headersObj = defaultJson.parseToJsonElement(headersJson) as? JsonObject ?: JsonObject(emptyMap())
                    val headers = headersObj.mapValues { (_, v) ->
                        (v as? JsonPrimitive)?.content ?: v.toString()
                    }

                    val optObj = defaultJson.parseToJsonElement(optionsJson) as? JsonObject ?: JsonObject(emptyMap())
                    val options = FetchV2Options(
                        followRedirects = (optObj["followRedirects"] as? JsonPrimitive)?.booleanOrNull ?: true,
                        maxBytesHint = (optObj["maxBytesHint"] as? JsonPrimitive)?.longOrNull,
                        responseClass = (optObj["responseClass"] as? JsonPrimitive)?.content,
                        timeoutMilliseconds = (optObj["timeoutMilliseconds"] as? JsonPrimitive)?.longOrNull,
                        implicitCookies = (optObj["implicitCookies"] as? JsonPrimitive)?.booleanOrNull ?: true,
                    )

                    val resp = try {
                        fetchBridge.fetch(url, headers, method, body, options)
                    } catch (err: BookKitException) {
                        sourceHolder[0]?.lastBridgeError = err
                        throw err
                    }
                    val respObj = JsonObject(
                        mapOf(
                            "status" to JsonPrimitive(resp.status),
                            "ok" to JsonPrimitive(resp.ok),
                            "headers" to JsonObject(resp.headers.mapValues { JsonPrimitive(it.value) }),
                            "finalUrl" to JsonPrimitive(resp.finalUrl),
                            "body" to JsonPrimitive(resp.body),
                            "bodyDropped" to JsonPrimitive(resp.bodyDropped),
                            "dropReason" to (resp.dropReason?.let(::JsonPrimitive) ?: JsonNull),
                            "bodyBytes" to JsonPrimitive(resp.bodyBytes),
                            "bodyMagicHex" to JsonPrimitive(resp.bodyMagicHex),
                            "contentType" to JsonPrimitive(resp.contentType),
                            "error" to (resp.error?.let(::JsonPrimitive) ?: JsonNull),
                            "durationMs" to JsonPrimitive(resp.durationMs),
                        ),
                    )
                    respObj.toString()
                }

                qjs.asyncFunction("__nativePageV2") { args ->
                    val taskJson = args.getOrNull(0)?.toString() ?: "{}"
                    val taskObj = defaultJson.parseToJsonElement(taskJson) as? JsonObject ?: JsonObject(emptyMap())
                    val headersObj = taskObj["headers"] as? JsonObject ?: JsonObject(emptyMap())
                    val task = PageV2Task(
                        url = (taskObj["url"] as? JsonPrimitive)?.content ?: "",
                        headers = headersObj.mapValues { (_, v) ->
                            (v as? JsonPrimitive)?.content ?: v.toString()
                        },
                        timeoutMilliseconds = (taskObj["timeoutMilliseconds"] as? JsonPrimitive)?.longOrNull,
                        settleMilliseconds = (taskObj["settleMilliseconds"] as? JsonPrimitive)?.longOrNull,
                        includeHTML = (taskObj["includeHTML"] as? JsonPrimitive)?.booleanOrNull ?: false,
                        captureResponseBodies = (taskObj["captureResponseBodies"] as? JsonPrimitive)?.booleanOrNull ?: false,
                        maxEntries = (taskObj["maxEntries"] as? JsonPrimitive)?.intOrNull,
                        maxResponseCharacters = (taskObj["maxResponseCharacters"] as? JsonPrimitive)?.intOrNull,
                        actionScript = (taskObj["actionScript"] as? JsonPrimitive)?.content,
                        returnScript = (taskObj["returnScript"] as? JsonPrimitive)?.content,
                        waitForSelector = (taskObj["waitForSelector"] as? JsonPrimitive)?.content,
                        waitForURLIncludes = (taskObj["waitForURLIncludes"] as? JsonPrimitive)?.content,
                        waitForRequestURLIncludes = (taskObj["waitForRequestURLIncludes"] as? JsonPrimitive)?.content,
                        waitForResponseURLIncludes = (taskObj["waitForResponseURLIncludes"] as? JsonPrimitive)?.content,
                        waitForResponseBodyIncludes = (taskObj["waitForResponseBodyIncludes"] as? JsonPrimitive)?.content,
                    )

                    val result = try {
                        pageBridge.execute(task)
                    } catch (err: BookKitException) {
                        sourceHolder[0]?.lastBridgeError = err
                        throw err
                    }
                    val resultObj = JsonObject(
                        mapOf(
                            "finalURL" to JsonPrimitive(result.finalURL),
                            "title" to (result.title?.let(::JsonPrimitive) ?: JsonNull),
                            "html" to (result.html?.let(::JsonPrimitive) ?: JsonNull),
                            "cookies" to JsonObject(result.cookies.mapValues { JsonPrimitive(it.value) }),
                            "events" to JsonArray(
                                result.events.map { ev ->
                                    JsonObject(
                                        mapOf(
                                            "phase" to (ev.phase?.let(::JsonPrimitive) ?: JsonNull),
                                            "url" to (ev.url?.let(::JsonPrimitive) ?: JsonNull),
                                            "status" to (ev.status?.let(::JsonPrimitive) ?: JsonNull),
                                            "body" to (ev.body?.let(::JsonPrimitive) ?: JsonNull),
                                        ),
                                    )
                                },
                            ),
                            "evaluatedData" to (result.evaluatedData ?: JsonNull),
                        ),
                    )
                    resultObj.toString()
                }

                qjs.asyncFunction("__nativeReportProgress") { args ->
                    val payloadRaw = args.getOrNull(0)?.toString()
                    val payload = payloadRaw?.let { defaultJson.parseToJsonElement(it) }
                    progressCallback?.onProgress(payload)
                    "{\"ok\":true}"
                }

                qjs.evaluate<Any?>(JsPolyfills.SCRIPT)
                qjs.evaluate<Any?>(scriptSource)
            } catch (err: Exception) {
                qjs.close()
                if (err is BookKitException) throw err
                throw BookKitException(
                    ErrorCode.MODULE_ERROR,
                    "Failed to initialize module \"${manifest.id}\": ${err.message}",
                    err,
                )
            }

            val instance = BookSource(manifest, qjs, defaultJson)
            sourceHolder[0] = instance
            return instance
        }
    }
}
