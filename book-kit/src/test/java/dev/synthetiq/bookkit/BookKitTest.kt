package dev.synthetiq.bookkit

import dev.synthetiq.bookkit.loader.LoadOptions
import dev.synthetiq.bookkit.loader.RepoLoader
import dev.synthetiq.bookkit.model.AssetDescriptor
import dev.synthetiq.bookkit.model.CatalogFilter
import dev.synthetiq.bookkit.model.ContentType
import dev.synthetiq.bookkit.model.FetchBridge
import dev.synthetiq.bookkit.model.FetchV2Response
import dev.synthetiq.bookkit.model.ModuleManifest
import dev.synthetiq.bookkit.model.PageBridge
import dev.synthetiq.bookkit.model.PageV2Result
import dev.synthetiq.bookkit.policy.SecurityPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class BookKitTest {

    private fun testManifest(
        id: String = "test-source",
        contentType: ContentType = ContentType.PAGE_IMAGES,
        capabilities: List<String> = listOf("search", "details", "chapters", "images", "discovery"),
    ) = ModuleManifest(
        contractVersion = 1,
        id = id,
        name = "Test Source",
        version = "1.0.0",
        language = "en",
        contentType = contentType,
        capabilities = capabilities,
        allowedHosts = listOf("api.example.com", "*.cdn.example.com"),
        entry = AssetDescriptor(path = "modules/$id/index.js", sha256 = ""),
    )

    private fun mockResponse(body: String, url: String = "https://api.example.com/data") = FetchV2Response(
        status = 200,
        ok = true,
        headers = mapOf("content-type" to "application/json"),
        finalUrl = url,
        body = body,
        bodyDropped = false,
        dropReason = null,
        bodyBytes = body.toByteArray().size,
        bodyMagicHex = "",
        contentType = "application/json",
        error = null,
        durationMs = 1L,
    )

    @Test
    fun `policy validates allowedHosts and sha256`() {
        val allowed = listOf("example.com", "*.cdn.example.com")
        assertTrue(SecurityPolicy.isAllowedHost("example.com", allowed))
        assertTrue(SecurityPolicy.isAllowedHost("img.cdn.example.com", allowed))
        assertFalse(SecurityPolicy.isAllowedHost("evil.com", allowed))
        assertFalse(SecurityPolicy.isAllowedHost("notexample.com", allowed))

        val hash = SecurityPolicy.sha256Hex("hello world")
        assertEquals(64, hash.length)
        SecurityPolicy.verifySha256("hello world".toByteArray(), hash, "test")
    }

    @Test
    fun `quickjs runtime runs pageImages module with URL polyfill and fetchv2`() = runBlocking {
        val script = """
            globalThis.SynthetiqModule = {
              async searchResults(query, page) {
                const u = new URL("https://api.example.com/search");
                u.searchParams.set("q", query);
                u.searchParams.set("page", String(page));
                const res = await fetchv2(u.href);
                const data = await res.json();
                return { items: data.items, hasMore: true };
              },
              async extractDetails(id) {
                return { id, title: "Sample Manga", author: "Author A", genres: ["Action"] };
              },
              async extractChapters(id) {
                return [{ id: id + "-ch1", number: 1, title: "First Chapter" }];
              },
              async extractImages(chapterId) {
                return [
                  "https://img.cdn.example.com/p1.jpg",
                  { url: "https://img.cdn.example.com/p2.jpg#scrambled_5", headers: { Referer: "https://api.example.com/" } }
                ];
              },
              async discoveryHome() {
                return { sections: [{ id: "popular", title: "Popular", items: [{ id: "m1", title: "Manga One" }] }] };
              }
            };
        """.trimIndent()

        val source = RepoLoader.loadModuleFromSource(
            manifestInput = testManifest(),
            scriptSource = script,
            options = LoadOptions(
                verifyHashes = false,
                fetchBridge = FetchBridge { url, _, _, _, _ ->
                    assertTrue(url.contains("q=chainsaw"))
                    mockResponse("""{"items":[{"id":"m1","title":"Manga One","cover":"https://img.cdn.example.com/c.jpg"}]}""", url)
                },
            ),
        )

        source.use { s ->
            val search = s.search("chainsaw", 2)
            assertTrue(search.hasMore)
            assertEquals(1, search.items.size)
            assertEquals("m1", search.items[0].id)

            val details = s.getDetails("m1")
            assertEquals("Sample Manga", details.title)
            assertEquals(listOf("Author A"), details.authors)

            val chapters = s.getChapters("m1")
            assertEquals(1, chapters.size)
            assertEquals(1.0, chapters[0].number)

            val images = s.getImages("m1-ch1")
            assertEquals(2, images.size)
            assertEquals(5, images[1].scrambleOffset)
            assertEquals("https://api.example.com/", images[1].headers["Referer"])

            val home = s.getDiscoveryHome()
            assertEquals("popular", home.sections[0].id)
        }
    }

    @Test
    fun `runtime supports text, publication, and audio handlers`() = runBlocking {
        val textSource = RepoLoader.loadModuleFromSource(
            testManifest(id = "novel", contentType = ContentType.TEXT),
            """globalThis.SynthetiqModule = { extractText: async () => ({ title: "Ch 1", text: "Once upon a time" }) };""",
            LoadOptions(verifyHashes = false),
        )
        textSource.use {
            val text = it.getText("ch1")
            assertEquals("Once upon a time", text.content)
            assertEquals("Ch 1", text.title)
        }

        val pubSource = RepoLoader.loadModuleFromSource(
            testManifest(id = "pub", contentType = ContentType.PUBLICATION),
            """globalThis.SynthetiqModule = { extractResources: async () => [{ format: "epub", url: "https://api.example.com/book.epub", fileName: "book.epub" }] };""",
            LoadOptions(verifyHashes = false),
        )
        pubSource.use {
            val resources = it.getResources("item1")
            assertEquals("epub", resources[0].format)
            assertEquals("book.epub", resources[0].fileName)
        }

        val audioSource = RepoLoader.loadModuleFromSource(
            testManifest(id = "aud", contentType = ContentType.AUDIO),
            """globalThis.SynthetiqModule = { extractAudio: async () => [{ url: "https://api.example.com/ch1.mp3", title: "Track 1", duration: 120 }] };""",
            LoadOptions(verifyHashes = false),
        )
        audioSource.use {
            val tracks = it.getAudio("ch1")
            assertEquals("https://api.example.com/ch1.mp3", tracks[0].url)
            assertEquals(120.0, tracks[0].duration)
        }
    }

    @Test
    fun `runtime enforces allowedHosts and interactivePage capability`() = runBlocking {
        val restricted = RepoLoader.loadModuleFromSource(
            testManifest(capabilities = listOf("search")),
            """
                globalThis.SynthetiqModule = {
                  async searchResults() { return fetchv2("https://evil.invalid/leak"); },
                  async extractDetails() { return pagev2({ url: "https://api.example.com/" }); }
                };
            """.trimIndent(),
            LoadOptions(verifyHashes = false),
        )

        restricted.use { s ->
            val hostErr = runCatching { s.search("test") }.exceptionOrNull() as? BookKitException
            assertEquals(ErrorCode.HOST_NOT_ALLOWED, hostErr?.code)

            val capErr = runCatching { s.getDetails("1") }.exceptionOrNull() as? BookKitException
            assertEquals(ErrorCode.CAPABILITY_REQUIRED, capErr?.code)
        }

        val interactive = RepoLoader.loadModuleFromSource(
            testManifest(capabilities = listOf("interactivePage")),
            """globalThis.SynthetiqModule = { extractDetails: async () => (await pagev2({ url: "https://api.example.com/" })).evaluatedData };""",
            LoadOptions(
                verifyHashes = false,
                pageBridge = PageBridge { task ->
                    PageV2Result(
                        finalURL = task.url,
                        evaluatedData = JsonObject(
                            mapOf(
                                "id" to JsonPrimitive("1"),
                                "title" to JsonPrimitive("From PageBridge"),
                            ),
                        ),
                    )
                },
            ),
        )
        interactive.use { s ->
            val details = s.getDetails("1")
            assertEquals("From PageBridge", details.title)
        }
    }

    @Test
    fun `integration loads real weebcentral-v2 module and runs fixture flow`() = runBlocking {
        val repoDir = File("C:/Users/ASUS/.gemini/antigravity/brain/5b7d5aca-2f92-4aff-bc10-ab98872bad81/scratch/synthetiq-manga-sources")
        assumeTrue("Local synthetiq-manga-sources clone not present", File(repoDir, "index.json").exists())

        val fixturesDir = File(repoDir, "modules/weebcentral/fixtures")
        val searchHtml = File(fixturesDir, "search.html").readText()
        val detailsHtml = File(fixturesDir, "details.html").readText()
        val chaptersHtml = File(fixturesDir, "chapters.html").readText()
        val imagesHtml = File(fixturesDir, "images.html").readText()

        val kit = BookKit(
            BookKitConfig(
                repoUrl = repoDir.absolutePath,
                verifyHashes = false, // Local git checkout on Windows uses CRLF
                fetchBridge = FetchBridge { url, _, _, _, _ ->
                    val body = when {
                        url.contains("full-chapter-list") -> chaptersHtml
                        url.contains("/images") -> imagesHtml
                        url.contains("/series/") -> detailsHtml
                        else -> searchHtml
                    }
                    mockResponse(body, url)
                },
            ),
        )

        kit.use { k ->
            val catalog = k.getCatalog(CatalogFilter(contentTypes = setOf(ContentType.PAGE_IMAGES), language = "en"))
            assertTrue(catalog.isNotEmpty())

            val wc = k.loadSource("weebcentral-v2")
            assertEquals("WeebCentral", wc.name)

            val search = wc.search("test")
            assertTrue(search.items.isNotEmpty())

            val details = wc.getDetails(search.items[0].id)
            assertTrue(details.title.isNotBlank())

            val chapters = wc.getChapters(details.id)
            assertTrue(chapters.isNotEmpty())

            val images = wc.getImages(chapters[0].id)
            assertTrue(images.isNotEmpty())
        }
    }
}
