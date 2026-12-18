package dev.synthetiq.bookkit

import dev.synthetiq.bookkit.bridge.FallbackDohDns
import dev.synthetiq.bookkit.loader.LoadOptions
import dev.synthetiq.bookkit.loader.RepoLoader
import dev.synthetiq.bookkit.model.CatalogEntry
import dev.synthetiq.bookkit.model.CatalogFilter
import dev.synthetiq.bookkit.model.CatalogIndex
import dev.synthetiq.bookkit.model.FetchBridge
import dev.synthetiq.bookkit.model.ModuleManifest
import dev.synthetiq.bookkit.model.PageBridge
import dev.synthetiq.bookkit.model.ProgressCallback
import dev.synthetiq.bookkit.model.SourceSearchResult
import dev.synthetiq.bookkit.runtime.BookSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import okhttp3.OkHttpClient
import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap

data class BookKitConfig(
    val repoUrl: String = BookKit.DEFAULT_REPO_URL,
    val verifyHashes: Boolean = true,
    val enforceHostAllowlist: Boolean = true,
    val enableCookieJar: Boolean = true,
    val okHttpClient: OkHttpClient = BookKit.defaultOkHttpClient(),
    val fetchBridge: FetchBridge? = null,
    val pageBridge: PageBridge? = null,
    val progressCallback: ProgressCallback? = null,
)

/**
 * High-level Kotlin manager for discovering, loading, caching, and querying
 * `synthetiq-manga-sources` modules on Android.
 */
class BookKit(
    val config: BookKitConfig = BookKitConfig(),
) : Closeable {

    private var catalogCache: CatalogIndex? = null
    private val sources = ConcurrentHashMap<String, BookSource>()

    suspend fun refreshCatalog(): CatalogIndex {
        val index = RepoLoader.loadCatalogIndex(config.repoUrl, config.okHttpClient)
        catalogCache = index
        return index
    }

    suspend fun getCatalog(filter: CatalogFilter? = null): List<CatalogEntry> {
        val index = catalogCache ?: refreshCatalog()
        return RepoLoader.filterCatalog(index.modules, filter)
    }

    /**
     * Resolves the full URL or local path for a catalog entry's icon.
     */
    fun resolveIconLocation(entry: CatalogEntry): String? {
        val iconPath = entry.icon?.path ?: return null
        return RepoLoader.resolveAssetLocation(config.repoUrl, iconPath)
    }

    suspend fun loadSource(
        idOrSlug: String,
        overrides: LoadOptions? = null,
    ): BookSource {
        if (overrides == null) {
            sources[idOrSlug]?.let { return it }
        }
        val index = catalogCache ?: refreshCatalog()
        val options = overrides ?: LoadOptions(
            verifyHashes = config.verifyHashes,
            enforceHostAllowlist = config.enforceHostAllowlist,
            enableCookieJar = config.enableCookieJar,
            okHttpClient = config.okHttpClient,
            fetchBridge = config.fetchBridge,
            pageBridge = config.pageBridge,
            progressCallback = config.progressCallback,
        )
        val source = RepoLoader.loadModuleFromRepo(config.repoUrl, idOrSlug, options, index)
        sources[source.id] = source
        if (idOrSlug != source.id) {
            sources[idOrSlug] = source
        }
        return source
    }

    suspend fun loadFromSource(
        manifest: ModuleManifest,
        scriptSource: String,
        verifyHash: Boolean = false,
    ): BookSource {
        val source = RepoLoader.loadModuleFromSource(
            manifestInput = manifest,
            scriptSource = scriptSource,
            options = LoadOptions(
                verifyHashes = verifyHash,
                enforceHostAllowlist = config.enforceHostAllowlist,
                enableCookieJar = config.enableCookieJar,
                okHttpClient = config.okHttpClient,
                fetchBridge = config.fetchBridge,
                pageBridge = config.pageBridge,
                progressCallback = config.progressCallback,
            ),
        )
        sources[source.id] = source
        return source
    }

    fun getLoadedSource(idOrSlug: String): BookSource? = sources[idOrSlug]

    fun listLoadedSources(): List<BookSource> = sources.values.distinct()

    fun unloadSource(idOrSlug: String): Boolean {
        val target = sources[idOrSlug] ?: return false
        sources.entries.removeIf { it.value === target }
        target.close()
        return true
    }

    suspend fun searchAll(
        query: String,
        sourceIds: List<String>? = null,
        page: Int = 1,
    ): List<SourceSearchResult> = coroutineScope {
        val targets = sourceIds?.map { loadSource(it) } ?: listLoadedSources()
        targets.map { source ->
            async {
                try {
                    SourceSearchResult(
                        sourceId = source.id,
                        sourceName = source.name,
                        result = source.search(query, page),
                    )
                } catch (err: Throwable) {
                    SourceSearchResult(
                        sourceId = source.id,
                        sourceName = source.name,
                        error = err,
                    )
                }
            }
        }.awaitAll()
    }

    override fun close() {
        val unique = sources.values.distinct()
        sources.clear()
        unique.forEach { it.close() }
    }

    companion object {
        const val DEFAULT_REPO_URL =
            "https://raw.githubusercontent.com/Synthetiq-HQ/synthetiq-manga-sources/main"

        fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .dns(FallbackDohDns)
            .build()
    }
}
