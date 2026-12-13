package pl.caraudio.lektor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.TextDecrease
import androidx.compose.material.icons.rounded.TextIncrease
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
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
    class Heading(val title: String) : ReaderRow()
    class Paragraph(val sentences: IntRange) : ReaderRow()
}

/**
 * Full-screen text of an own book, following the voice: the sentence being read is highlighted and kept
 * in view; tapping a sentence reads from there. Scrolling by hand stops the following until "Wróć".
 */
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
    var fontSp by remember { mutableStateOf(Settings.readerFontSp) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            Modifier
                .fillMaxSize()
                .background(LektorColors.Background)
                .safeDrawingPadding(),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Wróć", tint = LektorColors.Text) }
                Text(
                    entry.title,
                    modifier = Modifier.weight(1f),
                    color = LektorColors.Text,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = { fontSp = (fontSp - 2).coerceAtLeast(14); Settings.readerFontSp = fontSp }) {
                    Icon(Icons.Rounded.TextDecrease, "Mniejsze litery", tint = LektorColors.TextDim)
                }
                IconButton(onClick = { fontSp = (fontSp + 2).coerceAtMost(34); Settings.readerFontSp = fontSp }) {
                    Icon(Icons.Rounded.TextIncrease, "Większe litery", tint = LektorColors.TextDim)
                }
                IconButton(onClick = { if (playing) onTogglePlay() else view?.let { onPlayAt(it.startMs(it.sentenceAtMs(Positions.get(entry.id)))) } }) {
                    Icon(
                        if (playing && isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (playing && isPlaying) "Pauza" else "Czytaj",
                        tint = LektorColors.Books,
                    )
                }
            }
            val v = view
            when {
                error != null -> Text("Nie da się otworzyć tekstu: $error", color = LektorColors.TextDim, modifier = Modifier.padding(24.dp))
                v == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = LektorColors.Books)
                }
                else -> ReaderText(entry, v, playing, positionMs, fontSp, onPlayAt)
            }
        }
    }
}

@Composable
private fun ReaderText(
    entry: Entry,
    view: BookAudio.ReaderView,
    playing: Boolean,
    positionMs: Long?,
    fontSp: Int,
    onPlayAt: (Long) -> Unit,
) {
    val sentences = view.data.sentences
    // Rows: chapter titles before their first sentence, paragraphs between them.
    val rows = remember(view) {
        val out = mutableListOf<ReaderRow>()
        val starts = view.data.chapters.associateBy { it.firstSentence }
        var from = 0
        for (i in sentences.indices) {
            starts[i]?.let {
                if (from < i) out += ReaderRow.Paragraph(from until i)
                out += ReaderRow.Heading(it.title)
                from = i
            }
            if (sentences[i].paragraphEnd) {
                out += ReaderRow.Paragraph(from..i)
                from = i + 1
            }
        }
        if (from < sentences.size) out += ReaderRow.Paragraph(from until sentences.size)
        out
    }
    val rowOf = remember(rows) {
        IntArray(sentences.size).also { map ->
            rows.forEachIndexed { r, row -> if (row is ReaderRow.Paragraph) for (i in row.sentences) map[i] = r }
        }
    }

    // The sentence being read: from the player for the book playing, else where it was left.
    var current by remember { mutableStateOf(-1) }
    LaunchedEffect(view, playing, positionMs?.div(250)) {
        val ms = if (playing) positionMs ?: return@LaunchedEffect else Positions.get(entry.id)
        current = withContext(Dispatchers.Default) { view.sentenceAtMs(ms) }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var follow by remember { mutableStateOf(true) }
    val stopFollowing = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput) follow = false
                return Offset.Zero
            }
        }
    }
    // Keep the paragraph being read in the upper part of the screen (scrolls only when it changes).
    val targetRow = if (current in rowOf.indices) rowOf[current] else -1
    LaunchedEffect(targetRow, follow) {
        if (follow && targetRow >= 0) {
            val visible = listState.layoutInfo.visibleItemsInfo.any { it.index == targetRow && it.offset >= 0 }
            if (!visible || listState.firstVisibleItemIndex != targetRow) listState.animateScrollToItem(targetRow, -120)
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().nestedScroll(stopFollowing),
            // The dialog reaches under the navigation bar: room at the bottom for the last lines.
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy((fontSp * 0.6).dp),
        ) {
            itemsIndexed(rows) { _, row ->
                when (row) {
                    is ReaderRow.Heading -> Text(
                        row.title,
                        color = LektorColors.Books,
                        fontSize = (fontSp + 4).sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                    )
                    is ReaderRow.Paragraph -> {
                        val highlight = LektorColors.Books.copy(alpha = 0.28f)
                        val text = buildAnnotatedString {
                            for (i in row.sentences) {
                                withLink(LinkAnnotation.Clickable("s$i") {
                                    follow = true
                                    current = i
                                    onPlayAt(view.startMs(i))
                                }) {
                                    if (i == current) withStyle(SpanStyle(background = highlight)) { append(sentences[i].text) }
                                    else append(sentences[i].text)
                                }
                                if (i != row.sentences.last) append(' ')
                            }
                        }
                        Text(text, color = LektorColors.Text, fontSize = fontSp.sp, lineHeight = (fontSp * 1.45).sp)
                    }
                }
            }
        }
        if (!follow && targetRow >= 0) {
            ExtendedFloatingActionButton(
                onClick = { follow = true; scope.launch { listState.animateScrollToItem(targetRow, -120) } },
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 16.dp, bottom = 72.dp),
                containerColor = LektorColors.Books,
                contentColor = LektorColors.OnMode,
            ) { Text("Wróć do czytanego") }
        }
    }
}
