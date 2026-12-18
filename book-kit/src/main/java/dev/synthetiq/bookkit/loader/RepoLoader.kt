package dev.synthetiq.bookkit.loader

import dev.synthetiq.bookkit.BookKit
import dev.synthetiq.bookkit.BookKitException
import dev.synthetiq.bookkit.ErrorCode
import dev.synthetiq.bookkit.bridge.GuardedPageBridge
import dev.synthetiq.bookkit.bridge.OkHttpFetchBridge
import dev.synthetiq.bookkit.model.CatalogEntry
import dev.synthetiq.bookkit.model.CatalogFilter
import dev.synthetiq.bookkit.model.CatalogIndex
import dev.synthetiq.bookkit.model.FetchBridge
import dev.synthetiq.bookkit.model.ModuleManifest
import dev.synthetiq.bookkit.model.PageBridge
import dev.synthetiq.bookkit.model.ProgressCallback
import dev.synthetiq.bookkit.policy.SecurityPolicy
import dev.synthetiq.bookkit.runtime.BookSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI

data class LoadOptions(
    val verifyHashes: Boolean = true,
    val enforceHostAllowlist: Boolean = true,
    val enableCookieJar: Boolean = true,
    val okHttpClient: OkHttpClient = BookKit.defaultOkHttpClient(),
    val fetchBridge: FetchBridge? = null,
    val pageBridge: PageBridge? = null,
    val progressCallback: ProgressCallback? = null,
    val expectedScriptSha256: String? = null,
)

object RepoLoader {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private fun isHttp(location: String): Boolean =
        location.trim().startsWith("http://", ignoreCase = true) ||
            location.trim().startsWith("https://", ignoreCase = true)

    fun resolveAssetLocation(repoLocation: String, relativePath: String): String {
        val cleanRel = relativePath.trimStart('/')
        return if (isHttp(repoLocation)) {
            val base = if (repoLocation.endsWith("/")) repoLocation else "$repoLocation/"
            URI(base).resolve(cleanRel).toString()
        } else {
            File(repoLocation, cleanRel).absolutePath
        }
    }

    suspend fun readBytes(
        repoLocation: String,
        relativePath: String,
        okHttpClient: OkHttpClient,
    ): ByteArray = withContext(Dispatchers.IO) {
        if (isHttp(repoLocation)) {
            val url = resolveAssetLocation(repoLocation, relativePath)
            val request = Request.Builder().url(url).get().build()
            val response = try {
                okHttpClient.newCall(request).execute()
            } catch (err: Exception) {
                throw BookKitException(ErrorCode.NETWORK_ERROR, "Failed to fetch $url: ${err.message}", err)
            }
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val code = if (resp.code == 404) ErrorCode.NOT_FOUND else ErrorCode.NETWORK_ERROR
                    throw BookKitException(code, "HTTP ${resp.code} fetching $url")
                }
                resp.body?.bytes() ?: ByteArray(0)
            }
        } else {
            val file = File(repoLocation, relativePath)
            if (!file.exists()) {
                throw BookKitException(ErrorCode.NOT_FOUND, "Local asset not found: ${file.absolutePath}")
            }
            file.readBytes()
        }
    }

    suspend fun loadCatalogIndex(
        repoLocation: String,
        okHttpClient: OkHttpClient = OkHttpClient(),
    ): CatalogIndex {
        val bytes = readBytes(repoLocation, "index.json", okHttpClient)
        val parsed = try {
            json.decodeFromString<CatalogIndex>(bytes.toString(Charsets.UTF_8))
        } catch (err: Exception) {
            throw BookKitException(ErrorCode.INVALID_INDEX, "index.json is not valid JSON", err)
        }
        return SecurityPolicy.validateCatalogIndex(parsed)
    }

    fun filterCatalog(
        entries: List<CatalogEntry>,
        filter: CatalogFilter?,
    ): List<CatalogEntry> {
        if (filter == null) return entries
        return entries.filter { entry ->
            (filter.contentTypes == null || entry.contentType in filter.contentTypes) &&
                (filter.language == null || entry.language.equals(filter.language, ignoreCase = true)) &&
                (filter.status == null || entry.status == filter.status) &&
                (filter.releaseTrack == null || entry.releaseTrack == filter.releaseTrack) &&
                (filter.contentRating == null || entry.contentRating == filter.contentRating)
        }
    }

    private fun findCatalogEntry(entries: List<CatalogEntry>, idOrSlug: String): CatalogEntry? {
        val needle = idOrSlug.trim().lowercase()
        val slugRegex = Regex("^modules/([^/]+)/", RegexOption.IGNORE_CASE)
        return entries.firstOrNull { entry ->
            entry.id.lowercase() == needle ||
                entry.familyID?.lowercase() == needle ||
                slugRegex.find(entry.manifest.path)?.groupValues?.getOrNull(1)?.lowercase() == needle
        }
    }

    suspend fun loadModuleFromSource(
        manifestInput: ModuleManifest,
        scriptSource: String,
        options: LoadOptions = LoadOptions(verifyHashes = false),
    ): BookSource {
        val manifest = SecurityPolicy.validateManifest(manifestInput)
        if (options.verifyHashes) {
            val expected = options.expectedScriptSha256 ?: manifest.entry.sha256
            SecurityPolicy.verifySha256(
                scriptSource.toByteArray(Charsets.UTF_8),
                expected,
                "${manifest.id} entry script",
            )
        }

        val fetchBridge = OkHttpFetchBridge(
            manifest = manifest,
            okHttpClient = options.okHttpClient,
            enforceHostAllowlist = options.enforceHostAllowlist,
            enableCookieJar = options.enableCookieJar,
            customFetchBridge = options.fetchBridge,
        )
        val pageBridge = GuardedPageBridge(
            manifest = manifest,
            enforceHostAllowlist = options.enforceHostAllowlist,
            delegate = options.pageBridge,
        )

        return BookSource.create(
            manifest = manifest,
            scriptSource = scriptSource,
            fetchBridge = fetchBridge,
            pageBridge = pageBridge,
            progressCallback = options.progressCallback,
        )
    }

    suspend fun loadModuleFromRepo(
        repoLocation: String,
        idOrSlug: String,
        options: LoadOptions = LoadOptions(),
        preloadedIndex: CatalogIndex? = null,
    ): BookSource {
        val index = preloadedIndex ?: loadCatalogIndex(repoLocation, options.okHttpClient)
        val entry = findCatalogEntry(index.modules, idOrSlug)
            ?: throw BookKitException(ErrorCode.NOT_FOUND, "Module \"$idOrSlug\" not found in catalog")

        val manifestBytes = readBytes(repoLocation, entry.manifest.path, options.okHttpClient)
        if (options.verifyHashes && entry.manifest.sha256.isNotBlank()) {
            SecurityPolicy.verifySha256(manifestBytes, entry.manifest.sha256, "${entry.id} manifest.json")
        }

        val manifest = try {
            SecurityPolicy.validateManifest(
                json.decodeFromString<ModuleManifest>(manifestBytes.toString(Charsets.UTF_8)),
            )
        } catch (err: BookKitException) {
            throw err
        } catch (err: Exception) {
            throw BookKitException(ErrorCode.INVALID_MANIFEST, "Invalid manifest for \"${entry.id}\"", err)
        }

        val scriptBytes = readBytes(repoLocation, manifest.entry.path, options.okHttpClient)
        if (options.verifyHashes) {
            val expected = options.expectedScriptSha256 ?: manifest.entry.sha256
            SecurityPolicy.verifySha256(scriptBytes, expected, "${manifest.id} entry script")
        }

        return loadModuleFromSource(
            manifestInput = manifest,
            scriptSource = scriptBytes.toString(Charsets.UTF_8),
            options = options.copy(verifyHashes = false),
        )
    }
}
