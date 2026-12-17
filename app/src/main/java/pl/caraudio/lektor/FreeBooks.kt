package pl.caraudio.lektor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import pl.caraudio.lektor.books.Gutenberg
import pl.caraudio.lektor.books.OwnBooks
import pl.caraudio.lektor.books.WolneLektury
import pl.caraudio.lektor.books.WolneLektury.Book
import pl.caraudio.lektor.books.WolneLektury.Kind

/** The free libraries the search in "Dodaj książkę" looks in, any mix of them. */
enum class BookSource(val label: String) {
    WOLNE_LEKTURY("Wolne Lektury"),
    GUTENBERG("Gutenberg"),
}

/**
 * "Dodaj książkę": a file from the phone ([onPickFile]), or a search in the free libraries ticked on
 * top. With an empty query: Wolne Lektury shelves (school readings first), Gutenberg's most
 * downloaded, the whole Wolne Lektury catalogue. A cover opens a card; "Dodaj" downloads the book
 * into "Książki".
 */
@Composable
fun AddBookDialog(onPickFile: () -> Unit, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var sources by remember {
        mutableStateOf(BookSource.entries.filter { it.name in Settings.bookSources }.toSet().ifEmpty { BookSource.entries.toSet() })
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier.fillMaxSize().background(LektorColors.Background).safeDrawingPadding()
                .padding(bottom = dialogBottomOverlap()).padding(horizontal = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Wróć", tint = LektorColors.Text) }
                Text("Dodaj książkę", color = LektorColors.Text, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            Row(
                Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                    .background(LektorColors.Surface).clickable(onClick = onPickFile).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Add, null, tint = LektorColors.Books)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Plik z telefonu", color = LektorColors.Text)
                    Text("EPUB, DOCX, TXT lub PDF", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Szukaj darmowej: tytuł lub autor", color = LektorColors.TextDim) },
                leadingIcon = { Icon(Icons.Rounded.Search, null, tint = LektorColors.TextDim) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Wyczyść", tint = LektorColors.TextDim) }
                },
                shape = RoundedCornerShape(28.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = LektorColors.Text,
                    unfocusedTextColor = LektorColors.Text,
                    focusedContainerColor = LektorColors.Surface,
                    unfocusedContainerColor = LektorColors.Surface,
                    focusedBorderColor = LektorColors.Books,
                    unfocusedBorderColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BookSource.entries.forEach { s ->
                    val on = s in sources
                    FilterChip(
                        selected = on,
                        onClick = {
                            // At least one place stays ticked.
                            val next = if (on) sources - s else sources + s
                            if (next.isNotEmpty()) {
                                sources = next
                                Settings.bookSources = next.map { it.name }.toSet()
                            }
                        },
                        label = { Text(s.label, maxLines = 1) },
                        leadingIcon = if (on) {
                            { Icon(Icons.Rounded.Check, null, modifier = Modifier.size(16.dp)) }
                        } else null,
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = LektorColors.Surface,
                            labelColor = LektorColors.TextDim,
                            selectedContainerColor = LektorColors.Books,
                            selectedLabelColor = LektorColors.Surface,
                            selectedLeadingIconColor = LektorColors.Surface,
                        ),
                        border = null,
                    )
                }
            }
            FreeBooks(query.trim(), sources)
        }
    }
}

/** The covers under the search: shelves to browse, or what each ticked library finds for [q]. */
@Composable
private fun FreeBooks(q: String, sources: Set<BookSource>) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val own by OwnBooks.entries.collectAsState()
    var all by remember { mutableStateOf<List<Book>?>(null) }
    val shelves = remember { mutableStateMapOf<String, List<Book>>() }
    var error by remember { mutableStateOf<String?>(null) }
    var kind by remember { mutableStateOf(Kind.PROSE) }
    var open by remember { mutableStateOf<Book?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(done) { if (done != null) { delay(4000); done = null } }
    val wl = BookSource.WOLNE_LEKTURY in sources
    val pg = BookSource.GUTENBERG in sources

    // Gutenberg: most downloaded (no query) or found, one page at a time.
    var language by remember { mutableStateOf(Gutenberg.Language.POLISH) }
    var gutenberg by remember { mutableStateOf<List<Book>?>(null) }
    var gutenbergError by remember { mutableStateOf<String?>(null) }
    var gutenbergMore by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }
    LaunchedEffect(pg, q, language) {
        gutenberg = null
        gutenbergError = null
        gutenbergMore = false
        if (!pg) return@LaunchedEffect
        delay(450) // typing: search once the user pauses
        withContext(Dispatchers.IO) { runCatching { Gutenberg.search(q, language) } }
            .onSuccess { gutenberg = it; gutenbergMore = it.size >= Gutenberg.PAGE }
            .onFailure { gutenbergError = "Nie mogę połączyć się z Gutenbergiem." }
    }
    val loadMore: () -> Unit = {
        val shown = gutenberg
        if (shown != null && gutenbergMore && !loadingMore) {
            loadingMore = true
            val (qq, l) = q to language
            scope.launch {
                val next = withContext(Dispatchers.IO) { runCatching { Gutenberg.search(qq, l, shown.size) }.getOrNull() }
                if (gutenberg === shown) {
                    val fresh = next.orEmpty().filter { b -> shown.none { it.slug == b.slug } }
                    gutenberg = shown + fresh
                    gutenbergMore = fresh.isNotEmpty() && next!!.size >= Gutenberg.PAGE
                }
                loadingMore = false
            }
        }
    }

    val ownTitles = remember(own) { own.map { WolneLektury.fold(it.title) }.toSet() }
    val isAdded = { b: Book -> WolneLektury.fold(b.title) in ownTitles }

    LaunchedEffect(wl) {
        if (!wl || all != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { WolneLektury.catalogue(context.cacheDir) }
                .onSuccess { all = it; error = null }
                .onFailure { error = "Nie mogę pobrać katalogu Wolnych Lektur. Sprawdź internet." }
        }
    }
    LaunchedEffect(wl) {
        if (!wl) return@LaunchedEffect
        // Fetched in parallel, stored on the main thread (snapshot state written from many threads loses updates).
        for (shelf in WolneLektury.SHELVES) {
            if (shelf.slug in shelves) continue
            launch {
                val books = withContext(Dispatchers.IO) { runCatching { WolneLektury.shelf(context.cacheDir, shelf.slug) }.getOrNull() }
                if (books != null) shelves[shelf.slug] = books
            }
        }
    }
    val wlResults = remember(all, q, kind) { all?.let { WolneLektury.filter(it, q, kind) } }

    val add = { book: Book ->
        adding = book.slug
        problem = null
        scope.launch {
            withContext(Dispatchers.IO) {
                runCatching {
                    when {
                        book.slug.startsWith(Gutenberg.PREFIX) -> book.slug.removePrefix(Gutenberg.PREFIX)
                            .let { OwnBooks.add("pg$it.epub", Gutenberg.download(it)) }
                        else -> OwnBooks.add("${book.slug}.epub", WolneLektury.download(book.slug))
                    }
                }
            }.onSuccess { entry ->
                // Done: the card closes and a short note says where the book is.
                if (open?.slug == book.slug) open = null
                done = "Pobrano „${entry.title}” – jest w Twoich książkach"
            }.onFailure { problem = "Nie udało się dodać „${book.title}”: ${it.message ?: it}" }
            adding = null
        }
        Unit
    }
    val cover: @Composable (Book, Modifier) -> Unit = { b, m -> Cover(b, isAdded(b), adding == b.slug, m) { open = b } }
    val full: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

    // Above the grid: seen wherever it is scrolled.
    done?.let { note ->
        Text(
            "✓ $note",
            color = LektorColors.Surface,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(vertical = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(12.dp)).background(LektorColors.Books).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
    CoverGrid(resetKey = q to sources) {
        if (wl) {
            item(key = "wl-kind", span = full) {
                Column {
                    Header(if (q.isEmpty()) "Wolne Lektury" else "Wolne Lektury" + (wlResults?.let { ": ${it.size}" } ?: ""))
                    Chips(Kind.entries, kind, { it.label }) { kind = it }
                }
            }
            when {
                error != null -> item(key = "wl-error", span = full) { Message(error!!) }
                q.isNotEmpty() -> when {
                    wlResults == null -> item(key = "wl-loading", span = full) { Loading(Modifier.padding(24.dp)) }
                    wlResults.isEmpty() -> item(key = "wl-none", span = full) {
                        Message("Nic nie znalazłem" + if (kind != Kind.ALL) " w kategorii ${kind.label}." else ".")
                    }
                    else -> items(wlResults.take(300), key = { "wl-" + it.slug }) { b -> cover(b, Modifier.fillMaxWidth()) }
                }
                else -> for (shelf in WolneLektury.SHELVES) {
                    val books = shelves[shelf.slug]?.let { WolneLektury.filter(it, "", kind) }
                    if (books.isNullOrEmpty()) continue
                    item(key = "shelf-" + shelf.slug, span = full) {
                        Column {
                            SubHeader(shelf.title)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(books, key = { it.slug }) { b -> cover(b, Modifier.width(108.dp)) }
                            }
                        }
                    }
                }
            }
        }

        if (pg) {
            val list = gutenberg
            item(key = "pg-header", span = full) {
                Column {
                    Header(if (q.isEmpty()) "Gutenberg – najczęściej pobierane" else "Gutenberg" + (list?.let { ": ${it.size}" + if (gutenbergMore) "+" else "" } ?: ""))
                    Chips(Gutenberg.Language.entries, language, { it.label }) { language = it }
                }
            }
            when {
                gutenbergError != null -> item(key = "pg-error", span = full) { Message(gutenbergError!!) }
                list == null -> item(key = "pg-loading", span = full) { Loading(Modifier.padding(24.dp)) }
                list.isEmpty() -> item(key = "pg-none", span = full) { Message("Nic nie znalazłem.") }
                // No query: one shelf, so the Wolne Lektury catalogue below stays in reach.
                q.isEmpty() -> item(key = "pg-shelf", span = full) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(list, key = { it.slug }) { b -> cover(b, Modifier.width(108.dp)) }
                    }
                }
                else -> {
                    items(list, key = { "pg-" + it.slug }) { b -> cover(b, Modifier.fillMaxWidth()) }
                    if (gutenbergMore) {
                        // Composed only when scrolled into view: asks for the next page.
                        item(key = "pg-more-${list.size}", span = full) {
                            LaunchedEffect(Unit) { loadMore() }
                            Loading(Modifier.padding(24.dp))
                        }
                    }
                }
            }
        }

        // Last, as it is long: the whole Wolne Lektury catalogue to browse.
        if (wl && q.isEmpty() && error == null) {
            val everything = wlResults
            item(key = "all-header", span = full) {
                Header(if (everything == null) "Cały katalog Wolnych Lektur" else "Cały katalog Wolnych Lektur: ${everything.size}")
            }
            if (everything == null) {
                item(key = "all-loading", span = full) { Loading(Modifier.padding(24.dp)) }
            } else {
                items(everything, key = { "all-" + it.slug }) { b -> cover(b, Modifier.fillMaxWidth()) }
            }
        }
    }

    open?.let { book ->
        BookCard(
            book = book,
            added = isAdded(book),
            busy = adding == book.slug,
            problem = problem,
            onAdd = { add(book) },
            onClose = { open = null; problem = null },
        )
    }
}

/** The cover grid, with a "to the top" button once it is scrolled past the first rows. */
@Composable
private fun CoverGrid(resetKey: Any, content: LazyGridScope.() -> Unit) {
    val state = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val scrolled by remember { derivedStateOf { state.firstVisibleItemIndex > 6 } }
    // Shelves load one by one and land above what is shown: until the user scrolls, stay at the top.
    // A new search (or other sources) starts at the top again.
    LaunchedEffect(state, resetKey) {
        var touched = false
        if (state.firstVisibleItemIndex > 0) state.scrollToItem(0)
        launch { snapshotFlow { state.isScrollInProgress }.collect { if (it) touched = true } }
        snapshotFlow { state.layoutInfo.totalItemsCount }.collect { if (!touched && state.firstVisibleItemIndex > 0) state.scrollToItem(0) }
    }
    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            state = state,
            columns = GridCells.Adaptive(104.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxSize(),
            content = content,
        )
        if (scrolled) {
            SmallFloatingActionButton(
                onClick = { scope.launch { state.scrollToItem(0) } },
                containerColor = LektorColors.Books,
                contentColor = LektorColors.Surface,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 20.dp, bottom = 28.dp).size(52.dp),
            ) { Icon(Icons.Rounded.KeyboardArrowUp, "Do góry", modifier = Modifier.size(30.dp)) }
        }
    }
}

@Composable
private fun Header(text: String) {
    Text(
        text,
        color = LektorColors.Text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
    )
}

@Composable
private fun SubHeader(text: String) {
    Text(
        text,
        color = LektorColors.TextDim,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 10.dp, bottom = 6.dp),
    )
}

@Composable
private fun Message(text: String) {
    Text(text, color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 8.dp))
}

@Composable
private fun Loading(modifier: Modifier = Modifier.fillMaxSize()) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = LektorColors.Books) }
}

private fun Book.tint(): Color =
    runCatching { color?.let { Color(android.graphics.Color.parseColor(it)) } }.getOrNull() ?: Color(0xFF3A4A6B)

/** The cover: the colored title card shows until (or instead of) the picture. */
@Composable
private fun CoverArt(book: Book, modifier: Modifier) {
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(book.tint())) {
        Text(
            book.title,
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.Center,
            maxLines = 4,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.Center).padding(8.dp),
        )
        if (book.thumb != null) {
            AsyncImage(book.thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
        }
    }
}

@Composable
private fun Cover(book: Book, added: Boolean, busy: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick)) {
        Box {
            CoverArt(book, Modifier.fillMaxWidth().aspectRatio(0.7f))
            if (added || busy) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp).clip(CircleShape).background(LektorColors.Books),
                    contentAlignment = Alignment.Center,
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = LektorColors.Surface, strokeWidth = 2.dp)
                    else Icon(Icons.Rounded.Check, "Dodano", tint = LektorColors.Surface, modifier = Modifier.size(18.dp))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(book.title, color = LektorColors.Text, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(book.author, color = LektorColors.TextDim, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun <T> Chips(values: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(values) { v ->
            FilterChip(
                selected = v == selected,
                onClick = { onSelect(v) },
                label = { Text(label(v)) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = LektorColors.Surface,
                    labelColor = LektorColors.TextDim,
                    selectedContainerColor = LektorColors.Books,
                    selectedLabelColor = LektorColors.Surface,
                ),
                border = null,
            )
        }
    }
}

@Composable
private fun BookCard(book: Book, added: Boolean, busy: Boolean, problem: String?, onAdd: () -> Unit, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose) {
        Column(
            Modifier.clip(RoundedCornerShape(20.dp)).background(LektorColors.Surface).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CoverArt(book, Modifier.width(150.dp).aspectRatio(0.7f))
            Spacer(Modifier.height(14.dp))
            Text(book.title, color = LektorColors.Text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            Text(book.author, color = LektorColors.TextDim, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            val details = listOf(book.genre, book.epoch).filter { it.isNotBlank() && it != "nie dotyczy" }.joinToString(" · ")
            if (details.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(details, color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            problem?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, color = LektorColors.Error, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(18.dp))
            if (added && !busy) {
                Text("✓ Jest już w Książkach", color = LektorColors.Books, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onClose) { Text("Zamknij", color = LektorColors.TextDim) }
                return@Column
            }
            Button(
                onClick = onAdd,
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = LektorColors.Books, contentColor = LektorColors.Surface),
                modifier = Modifier.fillMaxWidth(),
            ) {
                when {
                    busy -> {
                        CircularProgressIndicator(Modifier.size(18.dp), color = LektorColors.Surface, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Pobieram…")
                    }
                    else -> Text("Dodaj do Książek")
                }
            }
            TextButton(onClick = onClose) { Text("Anuluj", color = LektorColors.TextDim) }
        }
    }
}
