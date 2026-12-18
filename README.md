# Synthetiq BookKit (Android / Kotlin)

A lightweight Android Kotlin library—inspired by `mihon-kit`—to dynamically load and run [Synthetiq-HQ/synthetiq-manga-sources](https://github.com/Synthetiq-HQ/synthetiq-manga-sources) modules inside any Android app.

## Sources

- **Module Repository**: [Synthetiq-HQ/synthetiq-manga-sources](https://github.com/Synthetiq-HQ/synthetiq-manga-sources)
- **Get Sources / Invite Link**: [Invites — Synthetiq](https://synthetiq.uk/invite/books)

## Features

- **Dynamic Catalog & Module Loading**: Fetch and filter `index.json` directly from GitHub/HTTP(S) or a local directory.
- **QuickJS Embedded Runtime**: Runs `synthetiq-manga-sources` JavaScript modules on Android via `quickjs-kt` with built-in `URL`, `URLSearchParams`, `TextEncoder`/`TextDecoder`, `atob`/`btoa`, `fetchv2`, `pagev2`, and `reportProgress` bridges.
- **All 4 Content Types**: Strongly-typed Kotlin models for `pageImages` (manga/comics), `text` (novels), `publication` (EPUB/PDF), and `audio` (audiobooks).
- **Security & Integrity**: SHA-256 verification for `manifest.json` and `index.js`, `allowedHosts` wildcard enforcement, per-host cookie jar, concurrency limits, and timeouts.
- **Pluggable `PageBridge`**: Supply an offscreen `WebView` implementation for modules that declare `"interactivePage"` and call `pagev2`.

## Installation (Gradle Kotlin DSL)

Add JitPack (or your Maven repository) in `settings.gradle.kts`:

```kotlin
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://jitpack.io") }
    }
}
```

Add the dependency in your app's `build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.github.Synthetiq-HQ:synthetiq-book-kit:0.1.0")
}
```

## Quick Start

```kotlin
import dev.synthetiq.bookkit.BookKit
import dev.synthetiq.bookkit.BookKitConfig
import dev.synthetiq.bookkit.model.CatalogFilter
import dev.synthetiq.bookkit.model.ContentType

val kit = BookKit(
    BookKitConfig(
        // Defaults to https://raw.githubusercontent.com/Synthetiq-HQ/synthetiq-manga-sources/main
        verifyHashes = true,
    )
)

// 1. Browse & filter available sources
val sources = kit.getCatalog(
    CatalogFilter(
        contentTypes = setOf(ContentType.PAGE_IMAGES),
        language = "en",
        status = "active",
    )
)

// 2. Load a module by ID, familyID, or folder slug
val weebCentral = kit.loadSource("weebcentral-v2")

// 3. Search, get details, chapters, and pages
val results = weebCentral.search("chainsaw man")
val details = weebCentral.getDetails(results.items.first().id)
val chapters = weebCentral.getChapters(details.id)
val pages = weebCentral.getImages(chapters.first().id)
```

## Interactive `pagev2` Sources

Modules that require browser challenges or token signing declare `"interactivePage"` and call `pagev2`. Provide a `PageBridge` backed by an Android `WebView`:

```kotlin
val kit = BookKit(
    BookKitConfig(
        pageBridge = PageBridge { task ->
            // Load task.url in WebView, run task.actionScript / task.returnScript
            PageV2Result(finalURL = task.url, html = "...")
        }
    )
)
```

## Build & Test

```sh
./gradlew :book-kit:testDebugUnitTest :book-kit:assembleRelease
```
