package dev.synthetiq.bookkit.sample

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.synthetiq.bookkit.BookKit
import dev.synthetiq.bookkit.BookKitConfig
import dev.synthetiq.bookkit.model.AudioTrack
import dev.synthetiq.bookkit.model.CatalogEntry
import dev.synthetiq.bookkit.model.CatalogFilter
import dev.synthetiq.bookkit.model.Chapter
import dev.synthetiq.bookkit.model.ContentType
import dev.synthetiq.bookkit.model.DiscoverySection
import dev.synthetiq.bookkit.model.MediaDetails
import dev.synthetiq.bookkit.model.MediaItem
import dev.synthetiq.bookkit.model.PageImage
import dev.synthetiq.bookkit.model.PublicationResource
import dev.synthetiq.bookkit.model.TextContent
import dev.synthetiq.bookkit.runtime.BookSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface SampleScreen {
    data object Catalog : SampleScreen
    data class SourceBrowser(val entry: CatalogEntry) : SampleScreen
    data class Details(val entry: CatalogEntry, val item: MediaItem) : SampleScreen
    data class Reader(
        val entry: CatalogEntry,
        val title: String,
        val chapter: Chapter?,
    ) : SampleScreen
}

data class SampleUiState(
    val screen: SampleScreen = SampleScreen.Catalog,
    val isLoading: Boolean = false,
    val error: String? = null,
    val selectedFilter: ContentType? = null,
    val catalog: List<CatalogEntry> = emptyList(),
    val activeSource: BookSource? = null,
    val searchQuery: String = "",
    val discoverySections: List<DiscoverySection> = emptyList(),
    val searchResults: List<MediaItem> = emptyList(),
    val details: MediaDetails? = null,
    val chapters: List<Chapter> = emptyList(),
    val pageImages: List<PageImage> = emptyList(),
    val textContent: TextContent? = null,
    val resources: List<PublicationResource> = emptyList(),
    val audioTracks: List<AudioTrack> = emptyList(),
)

class BookKitViewModel : ViewModel() {

    private val kit = BookKit(BookKitConfig(verifyHashes = true))
    private val backStack = ArrayDeque<SampleScreen>()

    private val _state = MutableStateFlow(SampleUiState())
    val state: StateFlow<SampleUiState> = _state.asStateFlow()

    init {
        loadCatalog()
    }

    fun resolveIconUrl(entry: CatalogEntry): String? = kit.resolveIconLocation(entry)

    fun loadCatalog(filterType: ContentType? = _state.value.selectedFilter) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null, selectedFilter = filterType) }
            runCatching {
                val filter = CatalogFilter(
                    contentTypes = filterType?.let { setOf(it) },
                    status = "active",
                )
                kit.getCatalog(filter)
            }.onSuccess { entries ->
                _state.update { it.copy(isLoading = false, catalog = entries) }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Failed to load catalog") }
            }
        }
    }

    fun openSource(entry: CatalogEntry) {
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            runCatching {
                val source = kit.loadSource(entry.id)
                var sections = runCatching { source.getDiscoveryHome().sections }
                    .getOrDefault(emptyList())
                    .filter { it.items.isNotEmpty() }

                if (sections.isEmpty()) {
                    val fallbackItems = runCatching { source.search("a", 1).items }
                        .getOrDefault(emptyList())
                    if (fallbackItems.isNotEmpty()) {
                        sections = listOf(DiscoverySection(id = "browse", title = "Browse", items = fallbackItems))
                    }
                }
                source to sections
            }.onSuccess { (source, sections) ->
                backStack.addLast(_state.value.screen)
                _state.update {
                    it.copy(
                        screen = SampleScreen.SourceBrowser(entry),
                        isLoading = false,
                        activeSource = source,
                        discoverySections = sections,
                        searchResults = emptyList(),
                        searchQuery = "",
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Failed to load source") }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _state.update { it.copy(searchQuery = query) }
    }

    fun searchActiveSource() {
        val source = _state.value.activeSource ?: return
        val query = _state.value.searchQuery.trim()
        if (query.isEmpty()) return

        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            runCatching {
                source.search(query, page = 1).items
            }.onSuccess { items ->
                _state.update { it.copy(isLoading = false, searchResults = items) }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Search failed") }
            }
        }
    }

    fun openItem(entry: CatalogEntry, item: MediaItem) {
        val source = _state.value.activeSource ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            runCatching {
                val details = source.getDetails(item.id)
                val chapters = if (entry.contentType == ContentType.PUBLICATION) {
                    emptyList()
                } else {
                    runCatching { source.getChapters(details.id) }.getOrDefault(emptyList())
                }
                details to chapters
            }.onSuccess { (details, chapters) ->
                backStack.addLast(_state.value.screen)
                _state.update {
                    it.copy(
                        screen = SampleScreen.Details(entry, item),
                        isLoading = false,
                        details = details,
                        chapters = chapters,
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Failed to load details") }
            }
        }
    }

    fun openChapter(entry: CatalogEntry, chapter: Chapter) {
        val source = _state.value.activeSource ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            runCatching {
                when (entry.contentType) {
                    ContentType.PAGE_IMAGES -> {
                        val images = source.getImages(chapter.id)
                        _state.update { it.copy(pageImages = images, textContent = null, resources = emptyList(), audioTracks = emptyList()) }
                    }
                    ContentType.TEXT -> {
                        val text = source.getText(chapter.id)
                        _state.update { it.copy(textContent = text, pageImages = emptyList(), resources = emptyList(), audioTracks = emptyList()) }
                    }
                    ContentType.PUBLICATION -> {
                        val res = source.getResources(chapter.id)
                        _state.update { it.copy(resources = res, pageImages = emptyList(), textContent = null, audioTracks = emptyList()) }
                    }
                    ContentType.AUDIO -> {
                        val tracks = source.getAudio(chapter.id)
                        _state.update { it.copy(audioTracks = tracks, pageImages = emptyList(), textContent = null, resources = emptyList()) }
                    }
                }
            }.onSuccess {
                backStack.addLast(_state.value.screen)
                _state.update {
                    it.copy(
                        screen = SampleScreen.Reader(entry, chapter.title, chapter),
                        isLoading = false,
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Failed to load content") }
            }
        }
    }

    fun openPublicationResources(entry: CatalogEntry, itemId: String, title: String) {
        val source = _state.value.activeSource ?: return
        viewModelScope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            runCatching {
                source.getResources(itemId)
            }.onSuccess { res ->
                backStack.addLast(_state.value.screen)
                _state.update {
                    it.copy(
                        screen = SampleScreen.Reader(entry, title, null),
                        isLoading = false,
                        resources = res,
                        pageImages = emptyList(),
                        textContent = null,
                        audioTracks = emptyList(),
                    )
                }
            }.onFailure { err ->
                _state.update { it.copy(isLoading = false, error = err.message ?: "Failed to load resources") }
            }
        }
    }

    fun canGoBack(): Boolean = backStack.isNotEmpty()

    fun goBack() {
        val previous = backStack.removeLastOrNull() ?: return
        _state.update { it.copy(screen = previous, error = null) }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    override fun onCleared() {
        super.onCleared()
        kit.close()
    }
}
