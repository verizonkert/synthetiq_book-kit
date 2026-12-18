package dev.synthetiq.bookkit

import dev.synthetiq.bookkit.model.ContentType
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

class LiveKitCompatTest {

    @Test
    fun `verify all 22 passing manga sources work in BookKit QuickJS runtime`() = runBlocking {
        assumeTrue("Set RUN_LIVE_TESTS=1 to run live kit compatibility check", System.getenv("RUN_LIVE_TESTS") == "1")

        val repoDir = File("C:/Users/ASUS/.gemini/antigravity/brain/5b7d5aca-2f92-4aff-bc10-ab98872bad81/scratch/synthetiq-manga-sources")
        assumeTrue("Local repo not found", File(repoDir, "index.json").exists())

        val passingIds = listOf(
            "synthetiq-manga-v1",
            "weebcentral-v2",
            "internet-archive",
            "mangakatana",
            "black-clover",
            "beginning-after-the-end",
            "solo-leveling",
            "haikyuu",
            "snafu",
            "grabber-zone",
            "xkcd",
            "dbmultiverse",
            "comicfury",
            "yskcomics",
            "attack-on-titan",
            "asura-scans",
            "ichi-the-witch",
            "one-punch-man",
            "kingdom",
            "colorizedmanga",
            "mangadex-es",
            "inkora",
        )

        val defaultQueries = mapOf(
            "attack-on-titan" to "attack on titan",
            "dbmultiverse" to "dragon ball",
            "yskcomics" to "one piece",
            "mangadex-es" to "berserk",
            "inkora" to "solo leveling",
        )

        val kit = BookKit(
            BookKitConfig(
                repoUrl = repoDir.absolutePath,
                verifyHashes = false,
            ),
        )

        val failures = mutableListOf<String>()
        var passed = 0

        kit.use { k ->
            for (id in passingIds) {
                val query = defaultQueries[id] ?: "a"
                val outcome = runCatching {
                    val source = k.loadSource(id)
                    require(source.contentType == ContentType.PAGE_IMAGES)

                    val discoveryRes = runCatching { source.getDiscoveryHome() }
                    val firstFromDiscovery = discoveryRes.getOrNull()?.sections?.firstOrNull { it.items.isNotEmpty() }?.items?.firstOrNull()

                    val searchRes = runCatching { source.search(query, 1) }
                    val item = firstFromDiscovery ?: searchRes.getOrNull()?.items?.firstOrNull()
                        ?: error("discoveryErr=${discoveryRes.exceptionOrNull()?.message}; searchErr=${searchRes.exceptionOrNull()?.message}")

                    val details = source.getDetails(item.id)
                    val chapters = source.getChapters(details.id)
                    require(chapters.isNotEmpty()) { "0 chapters returned for ${details.id}" }

                    val images = source.getImages(chapters.first().id)
                    require(images.isNotEmpty()) { "0 images returned for ${chapters.first().id}" }
                    "OK (${chapters.size} ch, ${images.size} imgs)"
                }

                if (outcome.isSuccess) {
                    passed++
                    println("KIT PASS [$id]: ${outcome.getOrNull()}")
                } else {
                    val err = outcome.exceptionOrNull()
                    val msg = "${err?.javaClass?.simpleName}: ${err?.message}"
                    failures += "$id -> $msg"
                    println("KIT FAIL [$id]: $msg")
                }
            }
        }

        println("SUMMARY: $passed/${passingIds.size} passed, ${failures.size} failed")
        if (failures.isNotEmpty()) {
            println("FAILURES:\n" + failures.joinToString("\n"))
        }
        assert(failures.isEmpty()) { "Kit failures:\n" + failures.joinToString("\n") }
    }
}
