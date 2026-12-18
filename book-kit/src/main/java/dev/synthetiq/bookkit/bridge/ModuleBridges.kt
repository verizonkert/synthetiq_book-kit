package dev.synthetiq.bookkit.bridge

import dev.synthetiq.bookkit.BookKitException
import dev.synthetiq.bookkit.ErrorCode
import dev.synthetiq.bookkit.model.FetchBridge
import dev.synthetiq.bookkit.model.FetchV2Options
import dev.synthetiq.bookkit.model.FetchV2Response
import dev.synthetiq.bookkit.model.ModuleManifest
import dev.synthetiq.bookkit.model.PageBridge
import dev.synthetiq.bookkit.model.PageV2Result
import dev.synthetiq.bookkit.model.PageV2Task
import dev.synthetiq.bookkit.policy.SecurityPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Headers.Companion.toHeaders
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

private const val DEFAULT_MAX_RESPONSE_BYTES = 16L * 1024L * 1024L
private const val DEFAULT_TIMEOUT_MS = 30_000L
private const val DEFAULT_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

/**
 * Policy-enforcing `fetchv2` bridge backed by [OkHttpClient] (or a custom [FetchBridge]).
 */
class OkHttpFetchBridge(
    private val manifest: ModuleManifest,
    private val okHttpClient: OkHttpClient,
    private val enforceHostAllowlist: Boolean = true,
    private val enableCookieJar: Boolean = true,
    private val customFetchBridge: FetchBridge? = null,
) : FetchBridge {

    private val cookieJar = ConcurrentHashMap<String, ConcurrentHashMap<String, String>>()
    private val semaphore = Semaphore(max(1, manifest.limits.maxConcurrentRequests))
    private val defaultTimeoutMs = max(1_000L, manifest.limits.timeoutMilliseconds)
    private val maxResponseBytes = max(1024L, manifest.limits.maxResponseBytes.takeIf { it > 0 } ?: DEFAULT_MAX_RESPONSE_BYTES)

    override suspend fun fetch(
        url: String,
        headers: Map<String, String>,
        method: String,
        body: String?,
        options: FetchV2Options,
    ): FetchV2Response {
        val uri = SecurityPolicy.assertAllowedUrl(url, manifest.allowedHosts, enforceHostAllowlist)

        if (customFetchBridge != null) {
            return semaphore.withPermit {
                customFetchBridge.fetch(uri.toString(), headers, method, body, options)
            }
        }

        return semaphore.withPermit {
            withContext(Dispatchers.IO) {
                val started = System.currentTimeMillis()
                val headerMap = headers.toMutableMap()

                if (headerMap.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                    headerMap["User-Agent"] = DEFAULT_USER_AGENT
                }

                if (
                    enableCookieJar &&
                    options.implicitCookies &&
                    headerMap.keys.none { it.equals("Cookie", ignoreCase = true) }
                ) {
                    val hostCookies = cookieJar[uri.host.lowercase()]
                    if (!hostCookies.isNullOrEmpty()) {
                        headerMap["Cookie"] = hostCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    }
                }

                val upperMethod = method.ifBlank { "GET" }.uppercase()
                val requestBody = if (upperMethod == "GET" || upperMethod == "HEAD") {
                    null
                } else {
                    val contentType = headerMap.entries
                        .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                        ?.value
                        ?.toMediaTypeOrNull()
                    (body ?: "").toRequestBody(contentType)
                }

                val timeoutMs = max(1_000L, options.timeoutMilliseconds ?: defaultTimeoutMs)
                val callClient = okHttpClient.newBuilder()
                    .followRedirects(options.followRedirects)
                    .followSslRedirects(options.followRedirects)
                    .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                    .build()

                val request = Request.Builder()
                    .url(uri.toString())
                    .headers(headerMap.toHeaders())
                    .method(upperMethod, requestBody)
                    .build()

                val response = try {
                    callClient.newCall(request).execute()
                } catch (err: Exception) {
                    throw BookKitException(
                        ErrorCode.NETWORK_ERROR,
                        "fetchv2 failed for ${uri}: ${err.message}",
                        err,
                    )
                }

                response.use { resp ->
                    val finalUrl = resp.request.url.toString()
                    if (enforceHostAllowlist) {
                        val finalHost = resp.request.url.host
                        if (!SecurityPolicy.isAllowedHost(finalHost, manifest.allowedHosts) &&
                            !SecurityPolicy.isSameBaseDomain(uri.host, finalHost)
                        ) {
                            SecurityPolicy.assertAllowedUrl(finalUrl, manifest.allowedHosts, true)
                        }
                    }

                    if (enableCookieJar) {
                        updateCookies(uri.host.lowercase(), resp.headers.values("Set-Cookie"))
                    }

                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    val hint = options.maxBytesHint
                    val limit = if (hint != null && hint > 0L) min(hint, maxResponseBytes) else maxResponseBytes
                    val dropped = bytes.size.toLong() > limit
                    val textBody = if (dropped) "" else bytes.toString(Charsets.UTF_8)
                    val magicHex = bytes.take(16).joinToString("") { "%02x".format(it) }

                    val flatHeaders = buildMap {
                        for (name in resp.headers.names()) {
                            put(name.lowercase(), resp.headers.values(name).joinToString(", "))
                        }
                    }

                    FetchV2Response(
                        status = resp.code,
                        ok = resp.isSuccessful,
                        headers = flatHeaders,
                        finalUrl = finalUrl,
                        body = textBody,
                        bodyDropped = dropped,
                        dropReason = if (dropped) "maxBytesHint" else null,
                        bodyBytes = bytes.size,
                        bodyMagicHex = magicHex,
                        contentType = resp.header("Content-Type") ?: "",
                        error = null,
                        durationMs = System.currentTimeMillis() - started,
                    )
                }
            }
        }
    }

    private fun updateCookies(host: String, setCookies: List<String>) {
        if (setCookies.isEmpty()) return
        val map = cookieJar.getOrPut(host) { ConcurrentHashMap() }
        for (raw in setCookies) {
            val pair = raw.substringBefore(';')
            val sep = pair.indexOf('=')
            if (sep <= 0) continue
            val name = pair.substring(0, sep).trim()
            val value = pair.substring(sep + 1).trim()
            if (name.isEmpty()) continue
            if (Regex("max-age\\s*=\\s*0", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
                map.remove(name)
            } else {
                map[name] = value
            }
        }
    }
}

/**
 * Policy-enforcing `pagev2` bridge wrapper.
 */
class GuardedPageBridge(
    private val manifest: ModuleManifest,
    private val enforceHostAllowlist: Boolean = true,
    private val delegate: PageBridge? = null,
) : PageBridge {

    override suspend fun execute(task: PageV2Task): PageV2Result {
        if (!manifest.capabilities.contains("interactivePage")) {
            throw BookKitException(
                ErrorCode.CAPABILITY_REQUIRED,
                "Module \"${manifest.id}\" called pagev2 without declaring \"interactivePage\" capability",
            )
        }
        SecurityPolicy.assertAllowedUrl(task.url, manifest.allowedHosts, enforceHostAllowlist)
        if (delegate == null) {
            throw BookKitException(
                ErrorCode.PAGE_BRIDGE_REQUIRED,
                "Module \"${manifest.id}\" requires an interactive pagev2 PageBridge (e.g. WebView)",
            )
        }
        return delegate.execute(task)
    }
}
