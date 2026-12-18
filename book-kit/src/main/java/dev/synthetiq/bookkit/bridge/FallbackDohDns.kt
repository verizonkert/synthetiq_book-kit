package dev.synthetiq.bookkit.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Tries [Dns.SYSTEM] with a fast timeout, caches results, and falls back to
 * DNS-over-HTTPS JSON endpoints (`8.8.8.8` / `1.1.1.1`) when system DNS fails
 * or stalls (common on Android emulators).
 */
internal object FallbackDohDns : Dns {
    private const val CACHE_TTL_MS = 5 * 60 * 1000L
    private const val SYSTEM_DNS_TIMEOUT_MS = 1500L

    private data class CacheEntry(val addresses: List<InetAddress>, val expiresAt: Long)

    private val cache = ConcurrentHashMap<String, CacheEntry>()
    private val json = Json { ignoreUnknownKeys = true }
    private val dnsExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "bookkit-dns").apply { isDaemon = true }
    }
    private val dohClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    override fun lookup(hostname: String): List<InetAddress> {
        val now = System.currentTimeMillis()
        cache[hostname]?.let { entry ->
            if (entry.expiresAt > now && entry.addresses.isNotEmpty()) {
                return entry.addresses
            }
        }

        val systemResult = trySystemDnsWithTimeout(hostname)
        if (!systemResult.isNullOrEmpty()) {
            cache[hostname] = CacheEntry(systemResult, now + CACHE_TTL_MS)
            return systemResult
        }

        val endpoints = listOf(
            "https://8.8.8.8/resolve?name=$hostname&type=A",
            "https://1.1.1.1/dns-query?name=$hostname&type=A",
        )

        for (endpoint in endpoints) {
            val resolved = resolveViaDoh(endpoint)
            if (resolved.isNotEmpty()) {
                cache[hostname] = CacheEntry(resolved, now + CACHE_TTL_MS)
                return resolved
            }
        }

        throw UnknownHostException("Unable to resolve host \"$hostname\" via system DNS or DoH")
    }

    private fun trySystemDnsWithTimeout(hostname: String): List<InetAddress>? {
        val future = dnsExecutor.submit(Callable { Dns.SYSTEM.lookup(hostname) })
        return try {
            future.get(SYSTEM_DNS_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            future.cancel(true)
            null
        }
    }

    private fun resolveViaDoh(url: String): List<InetAddress> {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("Accept", "application/dns-json")
                .get()
                .build()
            dohClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val body = resp.body?.string() ?: return emptyList()
                val obj = json.parseToJsonElement(body) as? JsonObject ?: return emptyList()
                val answers = obj["Answer"] as? JsonArray ?: return emptyList()
                answers.mapNotNull { el ->
                    val ans = el as? JsonObject ?: return@mapNotNull null
                    val type = (ans["type"] as? JsonPrimitive)?.intOrNull
                    val data = (ans["data"] as? JsonPrimitive)?.content
                    if (type == 1 && !data.isNullOrBlank()) {
                        InetAddress.getByName(data)
                    } else {
                        null
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
