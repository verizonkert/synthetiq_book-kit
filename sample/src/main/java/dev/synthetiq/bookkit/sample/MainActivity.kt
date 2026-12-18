package dev.synthetiq.bookkit.sample

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.Coil
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.synthetiq.bookkit.BookKit
import okhttp3.Interceptor
import dev.synthetiq.bookkit.model.CatalogEntry
import dev.synthetiq.bookkit.model.ContentType
import dev.synthetiq.bookkit.model.MediaItem

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val imageClient = BookKit.defaultOkHttpClient().newBuilder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val builder = req.newBuilder()
                    if (req.header("User-Agent") == null) {
                        builder.header(
                            "User-Agent",
                            "Mozilla/5.0 (Linux; Android 15; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36",
                        )
                    }
                    chain.proceed(builder.build())
                },
            )
            .build()
        Coil.setImageLoader(
            ImageLoader.Builder(applicationContext)
                .okHttpClient(imageClient)
                .build(),
        )
        setContent {
            MaterialTheme {
                BookKitSampleApp()
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookKitSampleApp(vm: BookKitViewModel = viewModel()) {
    val state by vm.state.collectAsState()

    BackHandler(enabled = vm.canGoBack()) {
        vm.goBack()
    }

    val title = when (val s = state.screen) {
        SampleScreen.Catalog -> "Synthetiq BookKit"
        is SampleScreen.SourceBrowser -> s.entry.name
        is SampleScreen.Details -> s.item.title
        is SampleScreen.Reader -> s.title
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (vm.canGoBack()) {
                        IconButton(onClick = { vm.goBack() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                actions = {
                    if (state.screen is SampleScreen.Catalog) {
                        IconButton(onClick = { vm.loadCatalog() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (state.isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            state.error?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                        .clickable { vm.dismissError() },
                    shape = RoundedCornerShape(8.dp),
                ) {
                    Text(
                        text = "$err (tap to dismiss)",
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }

            when (val screen = state.screen) {
                SampleScreen.Catalog -> CatalogScreen(state, vm)
                is SampleScreen.SourceBrowser -> SourceBrowserScreen(screen.entry, state, vm)
                is SampleScreen.Details -> DetailsScreen(screen.entry, state, vm)
                is SampleScreen.Reader -> ReaderScreen(screen.entry, state)
            }
        }
    }
}

@Composable
private fun CatalogScreen(state: SampleUiState, vm: BookKitViewModel) {
    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                FilterChip(
                    selected = state.selectedFilter == null,
                    onClick = { vm.loadCatalog(null) },
                    label = { Text("All") },
                )
            }
            items(ContentType.entries) { type ->
                FilterChip(
                    selected = state.selectedFilter == type,
                    onClick = { vm.loadCatalog(type) },
                    label = { Text(type.name) },
                )
            }
        }

        if (!state.isLoading && state.catalog.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("No sources loaded.")
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(onClick = { vm.loadCatalog() }) {
                        Text("Retry")
                    }
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.catalog, key = { it.id }) { entry ->
                    CatalogCard(entry, vm.resolveIconUrl(entry)) {
                        vm.openSource(entry)
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogCard(entry: CatalogEntry, iconUrl: String?, onClick: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsyncImage(
                model = iconUrl,
                contentDescription = entry.name,
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(entry.name, fontWeight = FontWeight.SemiBold)
                Text(
                    "${entry.contentType.name} • ${entry.language} • v${entry.version}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SourceBrowserScreen(
    entry: CatalogEntry,
    state: SampleUiState,
    vm: BookKitViewModel,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { vm.updateSearchQuery(it) },
                placeholder = { Text("Search ${entry.name}...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.searchActiveSource() }),
                modifier = Modifier.weight(1f),
            )
            Spacer(modifier = Modifier.width(8.dp))
            IconButton(onClick = { vm.searchActiveSource() }) {
                Icon(Icons.Default.Search, contentDescription = "Search")
            }
        }

        if (state.searchResults.isNotEmpty()) {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.searchResults) { item ->
                    MediaItemRow(item, state.activeSource?.manifest?.baseURL) { vm.openItem(entry, item) }
                }
            }
        } else if (state.discoverySections.isNotEmpty()) {
            LazyColumn(
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.discoverySections.forEach { section ->
                    item(key = "hdr-${section.id}") {
                        Text(
                            section.title,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                    items(section.items) { item ->
                        MediaItemRow(item, state.activeSource?.manifest?.baseURL) { vm.openItem(entry, item) }
                    }
                }
            }
        } else if (!state.isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    "No items yet. Enter a query above and tap Search.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(24.dp),
                )
            }
        }
    }
}

@Composable
private fun MediaItemRow(item: MediaItem, referer: String?, onClick: () -> Unit) {
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (item.image != null) {
                val imgReq = ImageRequest.Builder(context)
                    .data(item.image)
                    .apply {
                        if (!referer.isNullOrBlank()) addHeader("Referer", referer)
                    }
                    .build()
                AsyncImage(
                    model = imgReq,
                    contentDescription = item.title,
                    modifier = Modifier
                        .size(width = 56.dp, height = 78.dp)
                        .clip(RoundedCornerShape(6.dp)),
                    contentScale = ContentScale.Crop,
                )
                Spacer(modifier = Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(item.title, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                item.subtitle?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun DetailsScreen(
    entry: CatalogEntry,
    state: SampleUiState,
    vm: BookKitViewModel,
) {
    val details = state.details ?: return
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.Top) {
                if (details.cover != null) {
                    val context = LocalContext.current
                    val referer = state.activeSource?.manifest?.baseURL
                    val coverReq = ImageRequest.Builder(context)
                        .data(details.cover)
                        .apply {
                            if (!referer.isNullOrBlank()) addHeader("Referer", referer)
                        }
                        .build()
                    AsyncImage(
                        model = coverReq,
                        contentDescription = details.title,
                        modifier = Modifier
                            .size(width = 100.dp, height = 140.dp)
                            .clip(RoundedCornerShape(8.dp)),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(details.title, style = MaterialTheme.typography.titleLarge)
                    if (details.authors.isNotEmpty()) {
                        Text(
                            details.authors.joinToString(", "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    details.status?.let {
                        Text("Status: $it", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }

        details.description?.let { desc ->
            item {
                Text(desc, style = MaterialTheme.typography.bodyMedium)
            }
        }

        if (entry.contentType == ContentType.PUBLICATION) {
            item {
                Button(
                    onClick = { vm.openPublicationResources(entry, details.id, details.title) },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("View Publication Downloads")
                }
            }
        } else {
            item {
                HorizontalDivider()
                Spacer(modifier = Modifier.height(4.dp))
                Text("Chapters (${state.chapters.size})", style = MaterialTheme.typography.titleMedium)
            }
            items(state.chapters) { chapter ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { vm.openChapter(entry, chapter) },
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(chapter.title, fontWeight = FontWeight.Medium)
                        chapter.releaseDate?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderScreen(entry: CatalogEntry, state: SampleUiState) {
    val context = LocalContext.current
    when (entry.contentType) {
        ContentType.PAGE_IMAGES -> {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(state.pageImages) { page ->
                    val request = ImageRequest.Builder(context)
                        .data(page.url)
                        .apply {
                            page.headers.forEach { (k, v) -> addHeader(k, v) }
                        }
                        .build()
                    AsyncImage(
                        model = request,
                        contentDescription = "Page ${page.index + 1}",
                        modifier = Modifier.fillMaxWidth(),
                        contentScale = ContentScale.FillWidth,
                    )
                }
            }
        }

        ContentType.TEXT -> {
            val text = state.textContent?.content ?: "No text content."
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
        }

        ContentType.PUBLICATION -> {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.resources) { res ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text("${res.format.uppercase()} • ${res.fileName ?: "Download"}", fontWeight = FontWeight.SemiBold)
                            Text(res.url, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        ContentType.AUDIO -> {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.audioTracks) { track ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(track.title ?: "Audio Track", fontWeight = FontWeight.SemiBold)
                            Text(track.url, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
