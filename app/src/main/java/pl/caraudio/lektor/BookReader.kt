package pl.caraudio.lektor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.height
import kotlinx.coroutines.delay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.caraudio.lektor.books.BookAudio
import pl.caraudio.lektor.books.OwnBooks

/** One row of the reader: a chapter title or a paragraph (a run of sentences). */
private sealed class ReaderRow {
    /** [sentences]: the chapter's first paragraph when it only says the title (read out, not shown twice). */
    class Heading(val title: String, val sentences: IntRange? = null) : ReaderRow()
    object Break : ReaderRow() // scene break, "* * *"

    /** [indent]: book style indents every paragraph but the first after a title or a break. */
    /** [heading]: a heading inside the chapter ("Pierwszy dzień szkoły"), shown as one. */
    class Paragraph(val sentences: IntRange, val indent: Boolean, val heading: Boolean = false) : ReaderRow()
}

/** Page colours; the first follows the app's theme. */
private class PageColors(val label: String, val background: Color, val text: Color, val accent: Color)

private fun pageColors(i: Int): PageColors = when (i) {
    1 -> PageColors("biały", Color(0xFFFFFFFF), Color(0xFF1A1A1A), Color(0xFF9B3FC4))
    2 -> PageColors("sepia", Color(0xFFF4ECD8), Color(0xFF5B4636), Color(0xFF8A5A2B))
    3 -> PageColors("szary", Color(0xFF2B2B2B), Color(0xFFD6D6D6), Color(0xFFE38BFF))
    4 -> PageColors("czarny", Color(0xFF000000), Color(0xFFB8B8B8), Color(0xFFC77DFF))
    else -> PageColors("jak aplikacja", LektorColors.Background, LektorColors.Text, LektorColors.Books)
}

private const val PAGE_COLORS = 5
private const val GUIDE_AT = 0.17f // reading guide line: share of the text area from the top
private const val FOLLOW_AGAIN_MS = 10_000L
private val FONTS = listOf("Zwykła" to FontFamily.SansSerif, "Szeryfowa" to FontFamily.Serif, "Maszynowa" to FontFamily.Monospace)
private val WORD_SPACING = listOf("zwykłe", "szersze", "szerokie") // 0, 1, 2 thin spaces added
private val LINE_SPACING = listOf("ciasno" to 1.25f, "zwykle" to 1.45f, "luźno" to 1.75f)

/** How the reader looks; kept in Settings. */
private data class ReaderLook(
    val fontSp: Int = Settings.readerFontSp,
    val justify: Boolean = Settings.readerJustify,
    val indent: Boolean = Settings.readerIndent,
    val guide: Boolean = Settings.readerGuide,
    val wordSpacing: Int = Settings.readerWordSpacing,
    val lineSpacing: Int = Settings.readerLineSpacing,
    val font: Int = Settings.readerFont,
    val colors: Int = Settings.readerColors,
) {
    fun save() {
        Settings.readerFontSp = fontSp
        Settings.readerJustify = justify
        Settings.readerIndent = indent
        Settings.readerGuide = guide
        Settings.readerWordSpacing = wordSpacing
        Settings.readerLineSpacing = lineSpacing
        Settings.readerFont = font
        Settings.readerColors = colors
    }
}

/**
 * Full-screen text of an own book, following the voice: the sentence being read is highlighted and kept
 * at a grey guide line; tapping a sentence marks it and the play button reads from there. Scrolling by
 * hand stops the following until play is pressed, or [FOLLOW_AGAIN_MS] without touching while it reads.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookReader(
    entry: Entry,
    playing: Boolean, // this book is the one in the player
    isPlaying: Boolean,
    positionMs: Long?,
    onPlayAt: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onClose: () -> Unit,
) {
    val bookId = OwnBooks.bookId(entry.id)
    var view by remember { mutableStateOf<BookAudio.ReaderView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    // Reloaded when the book starts playing: from then on the live timeline is used.
    LaunchedEffect(bookId, playing) {
        withContext(Dispatchers.IO) {
            runCatching { BookAudio.readerView(bookId) }
                .onSuccess { view = it }
                .onFailure { error = it.message ?: it.toString() }
        }
    }
    var look by remember { mutableStateOf(ReaderLook()) }
    fun change(new: ReaderLook) {
        look = new
        new.save()
    }
    var showLook by remember { mutableStateOf(false) }
    val page = pageColors(look.colors)
    var marked by remember { mutableStateOf<Int?>(null) } // sentence tapped: the play button starts there
    var followSignal by remember { mutableStateOf(0) }
    var bookmarks by remember(bookId) { mutableStateOf(OwnBooks.bookmarks(bookId)) }
    fun saveBookmarks(new: List<Int>) {
        bookmarks = new.distinct().sorted()
        OwnBooks.saveBookmarks(bookId, bookmarks)
    }
    var atGuide by remember { mutableStateOf(-1) } // first sentence of the paragraph at the guide line
    var jump by remember { mutableStateOf<Pair<Int, Int>?>(null) } // sentence to show, with a counter
    var showBookmarks by remember { mutableStateOf(false) }
    // Bookmark or contents entry opened: shown at the guide line and marked, so play reads from there.
    fun openAt(sentence: Int) {
        marked = sentence
        jump = sentence to ((jump?.second ?: 0) + 1)
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(page.background)
                .safeDrawingPadding()
                .padding(bottom = dialogBottomOverlap()),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Wróć", tint = page.text) }
                Text(
                    entry.title,
                    modifier = Modifier.weight(1f),
                    color = page.text,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { change(look.copy(fontSp = (look.fontSp - 2).coerceAtLeast(14))) }) {
                    Icon(Icons.Rounded.TextDecrease, "Mniejsze litery", tint = page.text.copy(alpha = 0.7f))
                }
                IconButton(onClick = { change(look.copy(fontSp = (look.fontSp + 2).coerceAtMost(34))) }) {
                    Icon(Icons.Rounded.TextIncrease, "Większe litery", tint = page.text.copy(alpha = 0.7f))
                }
                IconButton(onClick = { showBookmarks = true }) {
                    Icon(Icons.Rounded.Bookmarks, "Zakładki", tint = page.text.copy(alpha = 0.7f))
                }
                IconButton(onClick = { showLook = true }) {
                    Icon(Icons.Rounded.TextFields, "Wygląd tekstu", tint = page.text.copy(alpha = 0.7f))
                }
                // Pause while reading; otherwise read - from the marked sentence if one is marked (then also
                // while reading: jumps there), else where it stopped.
                val pauses = playing && isPlaying && marked == null
                IconButton(onClick = {
                    val v = view
                    val m = marked
                    when {
                        pauses -> onTogglePlay()
                        v != null && m != null -> onPlayAt(v.startMs(m))
                        playing -> onTogglePlay()
                        v != null -> onPlayAt(v.startMs(v.sentenceAtMs(Positions.get(entry.id))))
                    }
                    if (!pauses) {
                        marked = null
                        followSignal++
                    }
                }) {
                    Icon(
                        if (pauses) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (pauses) "Pauza" else if (marked != null) "Czytaj od zaznaczonego" else "Czytaj",
                        tint = page.accent,
                    )
                }
            }
            val v = view
            when {
                error != null -> Text("Nie da się otworzyć tekstu: $error", color = page.text, modifier = Modifier.padding(24.dp))
                v == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = page.accent)
                }
                else -> ReaderText(
                    entry, v, playing, playing && isPlaying, positionMs, look, page, marked, { marked = it }, followSignal,
                    bookmarks, jump, { atGuide = it }, ::openAt,
                )
            }
        }
        val v = view
        if (showBookmarks && v != null) {
            ModalBottomSheet(
                onDismissRequest = { showBookmarks = false },
                sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = LektorColors.Surface,
            ) {
                BookmarkList(
                    view = v,
                    bookmarks = bookmarks,
                    here = marked ?: atGuide,
                    onAdd = { saveBookmarks(bookmarks + it) },
                    onRemove = { saveBookmarks(bookmarks - it) },
                    onOpen = {
                        openAt(it)
                        showBookmarks = false
                    },
                )
            }
        }
        if (showLook) {
            ModalBottomSheet(
                onDismissRequest = { showLook = false },
                sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
                containerColor = LektorColors.Surface,
            ) {
                LookOptions(look, ::change)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookOptions(look: ReaderLook, onChange: (ReaderLook) -> Unit) {
    @Composable
    fun label(text: String) = Text(text, color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))

    @Composable
    fun chips(options: List<String>, selected: Int, onSelect: (Int) -> Unit) =
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEachIndexed { i, o ->
                FilterChip(selected = selected == i, onClick = { onSelect(i) }, label = { Text(o) })
            }
        }

    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
        Text("Wygląd tekstu", color = LektorColors.Text, style = MaterialTheme.typography.titleMedium)
        label("Wyrównanie")
        chips(listOf("do lewej", "do obu krawędzi"), if (look.justify) 1 else 0) { onChange(look.copy(justify = it == 1)) }
        label("Linia prowadząca")
        chips(listOf("włączona", "wyłączona"), if (look.guide) 0 else 1) { onChange(look.copy(guide = it == 0)) }
        label("Akapity")
        chips(listOf("wcięcia, jak w książce", "odstępy"), if (look.indent) 0 else 1) { onChange(look.copy(indent = it == 0)) }
        label("Odstęp między wyrazami")
        chips(WORD_SPACING, look.wordSpacing) { onChange(look.copy(wordSpacing = it)) }
        label("Odstęp między liniami")
        chips(LINE_SPACING.map { it.first }, look.lineSpacing) { onChange(look.copy(lineSpacing = it)) }
        label("Czcionka")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FONTS.forEachIndexed { i, (name, family) ->
                FilterChip(selected = look.font == i, onClick = { onChange(look.copy(font = i)) }, label = { Text(name, fontFamily = family) })
            }
        }
        label("Kolory")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 0 until PAGE_COLORS) {
                val c = pageColors(i)
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clickable { onChange(look.copy(colors = i)) }) {
                    Box(
                        Modifier
                            .size(44.dp)
                            .background(c.background, CircleShape)
                            .border(if (look.colors == i) 3.dp else 1.dp, if (look.colors == i) LektorColors.Books else LektorColors.TextDim, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Text("A", color = c.text, fontWeight = FontWeight.SemiBold) }
                    Text(c.label, color = LektorColors.TextDim, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

/** Bookmarks of the book: add one where the reader is (the marked sentence or the guide line), open, remove. */
@Composable
private fun BookmarkList(
    view: BookAudio.ReaderView,
    bookmarks: List<Int>,
    here: Int,
    onAdd: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onOpen: (Int) -> Unit,
) {
    val sentences = view.data.sentences
    val chapters = view.data.chapters
    fun chapterOf(s: Int) = chapters.lastOrNull { it.firstSentence <= s }?.title
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Zakładki", color = LektorColors.Text, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (here in sentences.indices && here !in bookmarks) {
                androidx.compose.material3.TextButton(onClick = { onAdd(here) }) {
                    Icon(Icons.Rounded.BookmarkAdd, null, tint = LektorColors.Books)
                    Text("  Dodaj tutaj", color = LektorColors.Books)
                }
            }
        }
        if (bookmarks.isEmpty()) {
            Text(
                "Brak zakładek. „Dodaj tutaj” zapamiętuje zaznaczone zdanie, a bez zaznaczenia akapit przy szarej linii.",
                color = LektorColors.TextDim,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp, end = 12.dp),
            )
        }
        LazyColumn(Modifier.fillMaxWidth()) {
            itemsIndexed(bookmarks.filter { it in sentences.indices }) { _, s ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(vertical = 8.dp),
                ) {
                    Icon(Icons.Rounded.Bookmark, null, tint = LektorColors.Books, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        val pct = if (sentences.size > 1) s * 100 / (sentences.size - 1) else 0
                        Text(
                            listOfNotNull(chapterOf(s), "$pct%").joinToString(" · "),
                            color = LektorColors.TextDim,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            sentences[s].text,
                            color = LektorColors.Text,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { onRemove(s) }) {
                        Icon(Icons.Rounded.Close, "Usuń zakładkę", tint = LektorColors.TextDim)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReaderText(
    entry: Entry,
    view: BookAudio.ReaderView,
    playing: Boolean,
    speaking: Boolean, // this book is playing right now (not paused)
    positionMs: Long?,
    look: ReaderLook,
    page: PageColors,
    marked: Int?,
    onMark: (Int?) -> Unit,
    followSignal: Int, // bumped by the play button: back to the sentence read
    bookmarks: List<Int>,
    jump: Pair<Int, Int>?, // show this sentence at the guide line (second: counter, to repeat)
    onGuideSentence: (Int) -> Unit,
    onOpen: (Int) -> Unit, // a contents entry tapped: its chapter's first sentence
) {
    val sentences = view.data.sentences
    // Rows: chapter titles before their first sentence, paragraphs between them.
    val rows = remember(view) {
        val out = mutableListOf<ReaderRow>()
        val starts = view.data.chapters.associateBy { it.firstSentence }
        fun norm(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
        fun paragraph(range: IntRange) {
            val heading = sentences[range.first].heading
            val last = out.lastOrNull()
            // The chapter's title as its first paragraph: part of the title row above.
            if (last is ReaderRow.Heading && last.sentences == null && starts.containsKey(range.first)) {
                val text = norm(range.joinToString(" ") { sentences[it].text })
                if (text.isNotEmpty() && text == norm(last.title)) {
                    out[out.lastIndex] = ReaderRow.Heading(last.title, range)
                    return
                }
            }
            out += ReaderRow.Paragraph(range, indent = !heading && last is ReaderRow.Paragraph && !last.heading, heading = heading)
        }
        var from = 0
        for (i in sentences.indices) {
            starts[i]?.let {
                if (from < i) paragraph(from until i)
                out += ReaderRow.Heading(it.title)
                from = i
            }
            if (sentences[i].breakBefore && from == i && out.lastOrNull() !is ReaderRow.Heading) out += ReaderRow.Break
            if (sentences[i].paragraphEnd) {
                paragraph(from..i)
                from = i + 1
            }
        }
        if (from < sentences.size) paragraph(from until sentences.size)
        out
    }
    // Contents entries: a short paragraph saying just the title of a later chapter -> that chapter's
    // first sentence. Worked out once per opening, from what is already loaded.
    val contentsTarget = remember(rows) {
        fun norm(s: String) = s.uppercase().filter { it.isLetterOrDigit() }
        val chapters = view.data.chapters.groupBy { norm(it.title) }
        val out = HashMap<Int, Int>()
        rows.forEachIndexed { r, row ->
            if (row !is ReaderRow.Paragraph || row.heading || row.sentences.count() > 3) return@forEachIndexed
            val text = row.sentences.joinToString(" ") { sentences[it].text }
            if (text.length > 80) return@forEachIndexed
            // Exact title first ("Rozdział 12"), then without a page number at the end ("Rozdział 1 ..... 12").
            val later = { key: String -> chapters[key]?.firstOrNull { it.firstSentence > row.sentences.last } }
            val chapter = norm(text).takeIf { it.isNotEmpty() }?.let(later)
                ?: norm(pl.caraudio.lektor.books.PdfText.withoutPageNumber(text)).takeIf { it.isNotEmpty() }?.let(later)
            chapter?.let { out[r] = it.firstSentence }
        }
        out
    }
    val rowOf = remember(rows) {
        IntArray(sentences.size).also { map ->
            rows.forEachIndexed { r, row ->
                if (row is ReaderRow.Paragraph) for (i in row.sentences) map[i] = r
                if (row is ReaderRow.Heading) row.sentences?.forEach { map[it] = r }
            }
        }
    }

    // The sentence being read: from the player for the book playing, else where it was left.
    var current by remember { mutableStateOf(-1) }
    LaunchedEffect(view, playing, positionMs?.div(250)) {
        val ms = if (playing) positionMs ?: return@LaunchedEffect else Positions.get(entry.id)
        current = withContext(Dispatchers.Default) { view.sentenceAtMs(ms) }
    }

    val listState = rememberLazyListState()
    var follow by remember { mutableStateOf(true) }
    var lastTouch by remember { mutableStateOf(0L) }
    val stopFollowing = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) {
                    follow = false
                    lastTouch = System.currentTimeMillis()
                }
                return Offset.Zero
            }
        }
    }
    // Starting or resuming the voice (here, in the car or the notification) goes back to the sentence read.
    LaunchedEffect(speaking, followSignal) { if (speaking) follow = true }
    // Scrolled away while the voice reads: back to it after a while without touching the text.
    LaunchedEffect(follow, speaking, lastTouch) {
        if (!follow && speaking) {
            delay(FOLLOW_AGAIN_MS)
            follow = true
        }
    }
    var boxHeight by remember { mutableStateOf(0) }
    val guideY = (boxHeight * GUIDE_AT).toInt()
    val lineHeightPx = with(LocalDensity.current) { (look.fontSp * 1.5f).sp.toPx() }.toInt()
    // Keep the paragraph being read just above the guide line, in the upper part of the screen
    // (scrolls only when the paragraph changes).
    val targetRow = if (current in rowOf.indices) rowOf[current] else -1
    LaunchedEffect(targetRow, follow) {
        if (follow && targetRow >= 0) listState.animateScrollToItem(targetRow, -(guideY - lineHeightPx).coerceAtLeast(0))
    }
    // A bookmark opened: its paragraph at the guide line, without following the voice.
    LaunchedEffect(jump) {
        val s = jump?.first ?: return@LaunchedEffect
        if (s !in rowOf.indices) return@LaunchedEffect
        follow = false
        lastTouch = System.currentTimeMillis()
        listState.scrollToItem(rowOf[s], -(guideY - lineHeightPx).coerceAtLeast(0))
    }
    // The paragraph at the guide line, for "add a bookmark here".
    LaunchedEffect(rows, guideY) {
        snapshotFlow {
            val info = listState.layoutInfo
            info.visibleItemsInfo.firstOrNull { it.offset - info.viewportStartOffset + it.size > guideY }?.index
        }.collect { r ->
            val first = r?.let { (it until rows.size).firstNotNullOfOrNull { i -> (rows[i] as? ReaderRow.Paragraph)?.sentences?.first } }
            onGuideSentence(first ?: -1)
        }
    }

    // Scroll bar: the book measured in characters, so the thumb is as long as the share of the book on screen.
    val rowStart = remember(rows) {
        val starts = FloatArray(rows.size + 1)
        rows.forEachIndexed { r, row ->
            val w = if (row is ReaderRow.Paragraph) row.sentences.sumOf { sentences[it].text.length + 1 }.toFloat() else 40f
            starts[r + 1] = starts[r] + w
        }
        starts
    }
    val total = rowStart.last()
    val thumb by remember(rows) {
        derivedStateOf {
            val info = listState.layoutInfo
            var top = -1f
            var shown = 0f
            for (item in info.visibleItemsInfo) {
                val a = maxOf(item.offset, info.viewportStartOffset)
                val b = minOf(item.offset + item.size, info.viewportEndOffset)
                if (b <= a || item.size <= 0 || item.index >= rows.size) continue
                val w = rowStart[item.index + 1] - rowStart[item.index]
                if (top < 0) top = rowStart[item.index] + w * (a - item.offset) / item.size
                shown += w * (b - a) / item.size
            }
            if (top < 0 || total <= 0f) null else (top / total) to (shown / total)
        }
    }
    val scope = rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    fun seek(y: Float, height: Int) {
        if (height <= 0 || rows.isEmpty()) return
        val at = (y / height).coerceIn(0f, 1f) * total
        var r = rowStart.binarySearch(at).let { if (it >= 0) it else -it - 2 }
        r = r.coerceIn(0, rows.size - 1)
        follow = false
        lastTouch = System.currentTimeMillis()
        scope.launch { listState.scrollToItem(r) }
    }

    val family = FONTS[look.font.coerceIn(FONTS.indices)].second
    val wordGap = look.wordSpacing.coerceIn(WORD_SPACING.indices)
    val lineHeight = LINE_SPACING[look.lineSpacing.coerceIn(LINE_SPACING.indices)].second
    val paragraphStyle = TextStyle(
        color = page.text,
        fontSize = look.fontSp.sp,
        fontFamily = family,
        lineHeight = (look.fontSp * lineHeight).sp,
        textAlign = if (look.justify) TextAlign.Justify else TextAlign.Start,
        // Justified lines without hyphenation leave holes; Polish hyphenation fills them.
        hyphens = if (look.justify) Hyphens.Auto else Hyphens.None,
        lineBreak = LineBreak.Paragraph,
    )
    val indentedStyle = paragraphStyle.copy(textIndent = TextIndent(firstLine = 1.6.em))
    val highlight = page.accent.copy(alpha = 0.28f)
    val markStyle = SpanStyle(background = page.accent.copy(alpha = 0.5f), textDecoration = TextDecoration.Underline)
    // Word spacing: thin spaces before each space (letter spacing on spaces broke justified lines).
    val gap = " ".repeat(wordGap)

    Box(Modifier.fillMaxSize().onSizeChanged { boxHeight = it.height }) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().nestedScroll(stopFollowing),
            // The dialog reaches under the navigation bar: room at the bottom for the last lines.
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
            // Book style: paragraphs indented and close together; otherwise a gap between them.
            verticalArrangement = Arrangement.spacedBy(if (look.indent) (look.fontSp * 0.2).dp else (look.fontSp * 0.6).dp),
        ) {
            itemsIndexed(rows) { r, row ->
                when (row) {
                    is ReaderRow.Heading -> Text(
                        row.title,
                        color = page.accent,
                        fontSize = (look.fontSp + 4).sp,
                        fontFamily = family,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 32.dp, bottom = 16.dp),
                    )
                    ReaderRow.Break -> Text(
                        "*   *   *",
                        color = page.text.copy(alpha = 0.7f),
                        fontSize = look.fontSp.sp,
                        fontFamily = family,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = (look.fontSp * 0.8).dp),
                    )
                    is ReaderRow.Paragraph -> {
                        val target = contentsTarget[r]
                        val text = if (target != null) buildAnnotatedString {
                            // A contents entry: in the accent colour, a tap opens its chapter.
                            withLink(LinkAnnotation.Clickable("toc$r") { onOpen(target) }) {
                                withStyle(SpanStyle(color = page.accent, background = if (current in row.sentences) highlight else Color.Unspecified)) {
                                    append(row.sentences.joinToString(" ") { sentences[it].text })
                                }
                            }
                        } else buildAnnotatedString {
                            for (i in row.sentences) {
                                val shown = if (gap.isEmpty()) sentences[i].text else sentences[i].text.replace(" ", "$gap ")
                                // A tap only marks where to start; the play button reads from there.
                                withLink(LinkAnnotation.Clickable("s$i") { onMark(if (marked == i) null else i) }) {
                                    when (i) {
                                        marked -> withStyle(markStyle) { append(shown) }
                                        current -> withStyle(SpanStyle(background = highlight)) { append(shown) }
                                        else -> append(shown)
                                    }
                                }
                                if (i != row.sentences.last) append("$gap ")
                            }
                        }
                        Box {
                            Text(
                                text,
                                style = when {
                                    row.heading -> paragraphStyle.copy(
                                        color = page.accent,
                                        fontWeight = FontWeight.SemiBold,
                                        textAlign = TextAlign.Center,
                                    )
                                    look.indent && row.indent -> indentedStyle
                                    else -> paragraphStyle
                                },
                                modifier = if (row.heading) Modifier.fillMaxWidth().padding(top = (look.fontSp * 0.9).dp, bottom = (look.fontSp * 0.3).dp) else Modifier,
                            )
                            // Bookmarked paragraph: a short accent bar in the left margin.
                            if (bookmarks.any { it in row.sentences }) {
                                Box(
                                    Modifier
                                        .offset(x = (-12).dp)
                                        .size(width = 3.dp, height = (look.fontSp * lineHeight).dp)
                                        .background(page.accent, RoundedCornerShape(2.dp)),
                                )
                            }
                        }
                    }
                }
            }
        }
        // Reading guide: a thin grey line a little above the middle, where the text being read is kept.
        if (look.guide) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
                    .offset { IntOffset(0, guideY) }
                    .height(2.dp)
                    .background(page.text.copy(alpha = 0.25f)),
            )
        }
        // Scroll bar on the right: where we are in the book; drag it to move fast. Bookmarks as ticks.
        Box(
            Modifier
                .align(Alignment.TopEnd)
                .fillMaxHeight()
                .width(22.dp)
                .pointerInput(rows) {
                    detectVerticalDragGestures(
                        onDragStart = { dragging = true; seek(it.y, size.height) },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, _ -> seek(change.position.y, size.height) }
                },
        ) {
            val barColor = page.text.copy(alpha = if (dragging) 0.6f else 0.3f)
            val tickColor = page.accent
            val marks = bookmarks.filter { it in rowOf.indices }.map { rowStart[rowOf[it]] / total }
            Canvas(Modifier.fillMaxSize()) {
                val w = 3.dp.toPx()
                val x = size.width - w - 3.dp.toPx()
                for (m in marks) {
                    drawRect(tickColor, Offset(size.width - 10.dp.toPx(), m * size.height), Size(10.dp.toPx(), 2.dp.toPx()))
                }
                val t = thumb ?: return@Canvas
                val h = (t.second * size.height).coerceAtLeast(24.dp.toPx()).coerceAtMost(size.height)
                val y = (t.first * size.height).coerceIn(0f, size.height - h)
                drawRoundRect(barColor, Offset(x, y), Size(w, h), CornerRadius(w / 2))
            }
        }
    }
}
