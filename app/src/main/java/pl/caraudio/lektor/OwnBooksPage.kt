package pl.caraudio.lektor

import android.net.Uri
import androidx.compose.runtime.produceState
import pl.caraudio.lektor.books.BookLanguage
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.clickable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import pl.caraudio.lektor.books.BookAudio
import pl.caraudio.lektor.books.BookParser
import pl.caraudio.lektor.books.OwnBooks
import pl.caraudio.lektor.books.OwnChapter
import pl.caraudio.lektor.books.SystemVoice
import pl.caraudio.lektor.books.GoogleTts
import pl.caraudio.lektor.books.SystemVoicePreview
import pl.caraudio.lektor.books.VoiceStore

/**
 * "Książki": the user's own EPUB/TXT books from the phone, read aloud by the Piper voice.
 * Adding copies the picked file into the app (the original may move or vanish later).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OwnBooksPage(
    playingId: String?,
    isPlaying: Boolean,
    onPlay: (Entry) -> Unit,
    onPlayAt: (Entry, Long) -> Unit,
    positionMs: Long? = null,
    onTogglePlay: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var readerOf by remember { mutableStateOf<Entry?>(null) }
    readerOf?.let { e ->
        BookReader(
            entry = e,
            playing = playingId == e.id,
            isPlaying = isPlaying,
            positionMs = positionMs,
            onPlayAt = { ms -> onPlayAt(e, ms) },
            onTogglePlay = onTogglePlay,
            onClose = { readerOf = null },
        )
    }
    val books by OwnBooks.entries.collectAsStateWithLifecycle()
    val voiceStates by VoiceStore.states.collectAsStateWithLifecycle()
    val voice = voiceStates[VoiceStore.current.id] ?: VoiceStore.State.Missing
    var importing by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var refused by remember { mutableStateOf<String?>(null) }
    var toRemove by remember { mutableStateOf<Entry?>(null) }
    var askVoice by remember { mutableStateOf(false) }
    var chaptersOf by remember { mutableStateOf<Entry?>(null) }
    val positionsVersion by Positions.changes.collectAsStateWithLifecycle()
    // Google reader: how much of each book is fetched (kept on the phone), and which are being fetched.
    val googleOn = VoiceStore.current.id == GoogleTts.ID
    val googleReady by GoogleTts.ready.collectAsStateWithLifecycle()
    val googleBusy by GoogleTts.downloading.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<Entry?>(null) }
    LaunchedEffect(googleOn, books.size) {
        if (googleOn) withContext(Dispatchers.IO) { GoogleTts.refreshAll() }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importing = true
        message = null
        scope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val entry = OwnBooks.import(context, uri)
                    message = "Dodano: ${entry.title}"
                } catch (e: BookParser.UnsupportedBook) {
                    // Not a book Lektor can read (a scanned PDF, an unknown format): explained in a popup.
                    refused = e.message ?: "Nie umiem przeczytać tego pliku."
                } catch (e: Exception) {
                    refused = "Nie udało się dodać pliku: ${e.message ?: e}"
                }
            }
            importing = false
        }
    }
    val openPicker = {
        picker.launch(
            arrayOf(
                "application/epub+zip", "text/plain", "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "application/msword",
                "application/octet-stream",
            ),
        )
    }
    if (showAdd) {
        AddBookDialog(
            onPickFile = { showAdd = false; openPicker() },
            onClose = { showAdd = false },
        )
    }
    // English books with a (Polish) Piper voice chosen: said plainly, with the English voice to download.
    val languages by produceState(emptyMap<String, String>(), books) {
        value = withContext(Dispatchers.IO) { books.associate { it.id to BookLanguage.of(OwnBooks.bookId(it.id)) } }
    }
    val play = { e: Entry ->
        if (voice is VoiceStore.State.Ready) onPlay(e) else askVoice = true
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { message = null; showAdd = true },
                enabled = !importing,
                colors = ButtonDefaults.buttonColors(containerColor = LektorColors.Books, contentColor = LektorColors.Surface),
            ) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Dodaj książkę")
            }
            Spacer(Modifier.width(10.dp))
            if (importing) {
                CircularProgressIndicator(Modifier.size(20.dp), color = LektorColors.Books, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
                Text("Wczytuję…", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
            } else {
                Text("plik z telefonu albo darmowa z internetu", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
            }
        }
        val englishVoice = VoiceStore.englishPiper()
        val englishState = voiceStates[englishVoice.id] ?: VoiceStore.State.Missing
        if (languages.values.any { VoiceStore.needsEnglishPiper(it) } || englishState is VoiceStore.State.Downloading) {
            Spacer(Modifier.height(10.dp))
            EnglishVoiceCard(englishVoice, englishState) { VoiceStore.download(context, englishVoice.id) }
        }
        message?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (voice !is VoiceStore.State.Ready) {
            Spacer(Modifier.height(10.dp))
            VoiceCard(voice) { VoiceStore.download(context) }
        }
        Spacer(Modifier.height(10.dp))
        if (books.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.AutoStories, null, tint = LektorColors.Books.copy(alpha = 0.6f), modifier = Modifier.size(48.dp))
                Spacer(Modifier.height(10.dp))
                Text("Nie masz jeszcze własnych książek", color = LektorColors.Text)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Dodaj plik z telefonu albo wybierz darmową książkę – lektor przeczyta ją bez internetu.",
                    color = LektorColors.TextDim,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(books, key = { it.id }) { e ->
                    val current = playingId == e.id
                    val progress = remember(e.id, positionsVersion / 12) { Positions.progress(e) }
                    val chapters = remember(e.id) { OwnBooks.info(e.id)?.first }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (current) LektorColors.Books.copy(alpha = 0.18f) else LektorColors.Surface)
                            .combinedClickable(onClick = { play(e) }, onLongClick = { if (googleOn) menuFor = e else toRemove = e })
                            .heightIn(min = 64.dp)
                            .padding(start = 14.dp, top = 10.dp, bottom = 10.dp, end = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(start = 4.dp)) {
                            Text(
                                e.title,
                                color = LektorColors.Text,
                                fontWeight = if (current) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val lang = languages[e.id]
                            val details = listOfNotNull(
                                e.subtitle.removeSuffix("czyta Piper").removeSuffix(" · ").ifBlank { null },
                                if (lang == BookLanguage.ENGLISH) "po angielsku" else null,
                                if (lang == BookLanguage.ENGLISH && VoiceStore.needsEnglishPiper(lang)) "czyta głos telefonu" else null,
                                chapters?.let { "rozdz.: $it" },
                                progress?.let { "${(it * 100).toInt()}%" },
                            ).joinToString(" · ")
                            if (details.isNotEmpty()) {
                                Text(details, color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            if (progress != null && progress > 0f) {
                                Spacer(Modifier.height(4.dp))
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier.fillMaxWidth().height(3.dp),
                                    color = LektorColors.Books,
                                    trackColor = LektorColors.Books.copy(alpha = 0.15f),
                                )
                            }
                            if (googleOn) GoogleReadiness(googleReady[OwnBooks.bookId(e.id)], OwnBooks.bookId(e.id) in googleBusy)
                        }
                        IconButton(onClick = { readerOf = e }) {
                            Icon(Icons.Rounded.AutoStories, "Czytaj tekst", tint = LektorColors.Books)
                        }
                        IconButton(onClick = { if (voice is VoiceStore.State.Ready) chaptersOf = e else askVoice = true }) {
                            Icon(Icons.Rounded.FormatListBulleted, "Rozdziały", tint = LektorColors.TextDim)
                        }
                        IconButton(onClick = { toRemove = e }) {
                            Icon(Icons.Rounded.DeleteOutline, "Usuń", tint = LektorColors.TextDim)
                        }
                    }
                }
            }
        }
    }

    menuFor?.let { e ->
        val id = OwnBooks.bookId(e.id)
        val ready = googleReady[id] ?: 0f
        var size by remember(e.id) { mutableStateOf<Long?>(null) }
        LaunchedEffect(e.id) { size = withContext(Dispatchers.IO) { GoogleTts.sizeBytes(id) } }
        AlertDialog(
            onDismissRequest = { menuFor = null },
            containerColor = LektorColors.Surface,
            title = { Text(e.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Text(
                        "Nagranie Google: ${(ready * 100).toInt()}%" + (size?.let { " · ${it / 1_000_000} MB" } ?: ""),
                        color = LektorColors.TextDim,
                    )
                    Spacer(Modifier.height(8.dp))
                    if (id in googleBusy) {
                        TextButton(onClick = { GoogleTts.stop(id); menuFor = null }) { Text("Zatrzymaj pobieranie", color = LektorColors.Books) }
                    } else if (ready < 0.999f) {
                        // Goes on over mobile data too: the user asked for it.
                        TextButton(onClick = { GoogleTts.download(id, wifiOnly = false); menuFor = null }) {
                            Text("Pobierz całą (Google)", color = LektorColors.Books)
                        }
                    }
                    if (ready > 0f) {
                        TextButton(onClick = {
                            scope.launch(Dispatchers.IO) { GoogleTts.delete(id) }
                            menuFor = null
                        }) { Text("Usuń nagranie Google", color = LektorColors.Books) }
                    }
                    TextButton(onClick = { menuFor = null; toRemove = e }) { Text("Usuń książkę", color = LektorColors.TextDim) }
                }
            },
            confirmButton = { TextButton(onClick = { menuFor = null }) { Text("Zamknij") } },
        )
    }

    refused?.let { text ->
        AlertDialog(
            onDismissRequest = { refused = null },
            containerColor = LektorColors.Surface,
            title = { Text("Nieobsługiwana zawartość pliku") },
            text = { Text(text) },
            confirmButton = { TextButton(onClick = { refused = null }) { Text("OK", color = LektorColors.Books) } },
        )
    }

    toRemove?.let { e ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            containerColor = LektorColors.Surface,
            title = { Text("Usunąć książkę?") },
            text = { Text("${e.title}\n\nZniknie z aplikacji (plik na telefonie zostaje).") },
            confirmButton = {
                TextButton(onClick = {
                    OwnBooks.remove(e.id)
                    Bookmarks.removeAll(e.id)
                    toRemove = null
                }) { Text("Usuń", color = LektorColors.Error) }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text("Anuluj") } },
        )
    }

    if (askVoice) {
        val metered = remember { Offline.onMeteredNetwork(context) }
        AlertDialog(
            onDismissRequest = { askVoice = false },
            containerColor = LektorColors.Surface,
            title = { Text("Najpierw głos lektora") },
            text = {
                Column {
                    Text("Do czytania potrzebny jest głos (ok. ${VoiceStore.current.sizeMb} MB, raz). Potem czyta bez internetu.")
                    if (metered) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Uwaga: jesteś na danych komórkowych – lepiej pobrać przez Wi-Fi.",
                            color = LektorColors.Error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    VoiceStore.download(context)
                    askVoice = false
                }) { Text("Pobierz", color = LektorColors.Books) }
            },
            dismissButton = { TextButton(onClick = { askVoice = false }) { Text("Anuluj") } },
        )
    }

    chaptersOf?.let { e ->
        var chapters by remember(e.id) { mutableStateOf<List<Pair<OwnChapter, Long>>?>(null) }
        LaunchedEffect(e.id) {
            chapters = withContext(Dispatchers.IO) {
                runCatching { BookAudio.chapterStartsMs(OwnBooks.bookId(e.id)) }.getOrDefault(emptyList())
            }
        }
        val position = Positions.get(e.id)
        val allMarks by Bookmarks.all.collectAsStateWithLifecycle()
        val marks = allMarks.filter { it.bookId == e.id }.sortedBy { it.positionMs }
        AlertDialog(
            onDismissRequest = { chaptersOf = null },
            containerColor = LektorColors.Surface,
            title = { Text(if (marks.isEmpty()) "Rozdziały" else "Zakładki i rozdziały", maxLines = 1) },
            text = {
                val list = chapters
                if (list == null) {
                    CircularProgressIndicator(color = LektorColors.Books)
                } else {
                    val currentIndex = list.indexOfLast { it.second <= position }
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        // Bookmarks (added with the player's bookmark button or "zakładka" by voice) come first.
                        items(marks.size) { m ->
                            val mark = marks[m]
                            val chapterTitle = list.lastOrNull { it.second <= mark.positionMs }?.first?.title
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .combinedClickable(onClick = {
                                        chaptersOf = null
                                        onPlayAt(e, mark.positionMs)
                                    })
                                    .padding(start = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.Bookmark, null, tint = LektorColors.Books, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    listOfNotNull(clockExact(mark.positionMs), chapterTitle).joinToString(" · "),
                                    color = LektorColors.Text,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { Bookmarks.remove(mark) }) {
                                    Icon(Icons.Rounded.Close, "Usuń zakładkę", tint = LektorColors.TextDim, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                        items(list.size) { i ->
                            val (chapter, startMs) = list[i]
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .combinedClickable(onClick = {
                                        chaptersOf = null
                                        // The timeline sharpens while the book plays: take the start as it is now.
                                        scope.launch {
                                            val now = withContext(Dispatchers.IO) {
                                                runCatching { BookAudio.chapterStartsMs(OwnBooks.bookId(e.id))[i].second }.getOrDefault(startMs)
                                            }
                                            onPlayAt(e, now)
                                        }
                                    })
                                    .padding(vertical = 10.dp, horizontal = 6.dp),
                            ) {
                                Text(
                                    chapter.title,
                                    color = if (i == currentIndex) LektorColors.Books else LektorColors.Text,
                                    fontWeight = if (i == currentIndex) FontWeight.SemiBold else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(clock(startMs), color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chaptersOf = null }) { Text("Zamknij") } },
        )
    }
}

/** An English book and a Polish Piper voice: who reads it now, and the English Piper voice to download. */
@Composable
private fun EnglishVoiceCard(voice: VoiceStore.Voice, state: VoiceStore.State, onDownload: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(LektorColors.Books.copy(alpha = 0.12f))
            .padding(12.dp)
    ) {
        if (state is VoiceStore.State.Downloading) {
            Text("Pobieram angielskiego lektora… ${(state.fraction * 100).toInt()}%", color = LektorColors.Text)
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { state.fraction },
                modifier = Modifier.fillMaxWidth(),
                color = LektorColors.Books,
                trackColor = LektorColors.Books.copy(alpha = 0.15f),
            )
        } else {
            Text(
                if (state is VoiceStore.State.Failed) "Nie udało się pobrać angielskiego lektora: ${state.message}"
                else "Masz książkę po angielsku. Polski lektor nie czyta po angielsku – do czasu pobrania " +
                    "angielskiego lektora czyta ją głos telefonu.",
                color = if (state is VoiceStore.State.Failed) LektorColors.Error else LektorColors.Text,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onDownload) {
                Icon(Icons.Rounded.Download, null, tint = LektorColors.Books, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    if (state is VoiceStore.State.Failed) "Spróbuj ponownie" else "Pobierz angielskiego lektora (${voice.sizeMb} MB)",
                    color = LektorColors.Books,
                )
            }
        }
    }
}

/** Voice not on the phone yet: what it is, a download button, progress or the error. */
@Composable
private fun VoiceCard(state: VoiceStore.State, onDownload: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(LektorColors.Books.copy(alpha = 0.12f))
            .padding(12.dp)
    ) {
        when (state) {
            is VoiceStore.State.Downloading -> {
                Text("Pobieram głos lektora… ${(state.fraction * 100).toInt()}%", color = LektorColors.Text)
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { state.fraction },
                    modifier = Modifier.fillMaxWidth(),
                    color = LektorColors.Books,
                    trackColor = LektorColors.Books.copy(alpha = 0.15f),
                )
            }
            else -> {
                Text(
                    if (state is VoiceStore.State.Failed) "Nie udało się pobrać głosu: ${state.message}"
                    else "Głos lektora (ok. ${VoiceStore.current.sizeMb} MB) trzeba pobrać raz – potem czyta bez internetu.",
                    color = if (state is VoiceStore.State.Failed) LektorColors.Error else LektorColors.Text,
                    style = MaterialTheme.typography.bodySmall,
                )
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = onDownload) {
                    Icon(Icons.Rounded.Download, null, tint = LektorColors.Books, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (state is VoiceStore.State.Failed) "Spróbuj ponownie" else "Pobierz głos", color = LektorColors.Books)
                }
            }
        }
    }
}

private fun clockExact(ms: Long): String {
    val s = ms / 1000
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

private fun clock(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes >= 60) "${minutes / 60} h ${minutes % 60} min" else "$minutes min"
}

/** Settings: which Piper voice reads own books; a voice not on the phone offers its download. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BookVoicePicker(
    selected: String,
    onSelect: (String) -> Unit,
    systemVoice: String?,
    systemRate: Float,
    onSystem: (String?, Float) -> Unit,
    googleKey: String,
    googleVoice: String,
    googleRate: Float,
    onGoogle: (String, String, Float) -> Unit,
    piperRate: Float,
    onPiper: (Float) -> Unit,
) {
    val context = LocalContext.current
    val states by VoiceStore.states.collectAsStateWithLifecycle()
    Column {
        Text("Głos lektora (Książki)", style = MaterialTheme.typography.bodyMedium)
        Text(
            "Można też powiedzieć: „głos kobiecy”, „głos męski”, „głos systemowy”, „głos Google”.",
            style = MaterialTheme.typography.bodySmall,
            color = LektorColors.TextDim,
        )
        // A voice tapped before it is on the phone: downloaded, then chosen once ready.
        var waitingFor by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
        LaunchedEffect(states, waitingFor) {
            val w = waitingFor ?: return@LaunchedEffect
            when (states[w]) {
                is VoiceStore.State.Ready -> { onSelect(w); waitingFor = null }
                is VoiceStore.State.Failed -> waitingFor = null
                else -> Unit
            }
        }
        VoiceStore.VOICES.forEach { v ->
            val state = states[v.id] ?: VoiceStore.State.Missing
            // The whole row: a voice not downloaded yet starts its download (Google needs only its key, below).
            val choose = {
                if (state is VoiceStore.State.Ready || v.id == GoogleTts.ID) onSelect(v.id)
                else { waitingFor = v.id; VoiceStore.download(context, v.id) }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = choose),
            ) {
                androidx.compose.material3.RadioButton(
                    selected = selected == v.id || waitingFor == v.id,
                    onClick = { choose() },
                )
                Text(v.label, modifier = Modifier.weight(1f), color = LektorColors.Text)
                when {
                    v.id == GoogleTts.ID -> Unit
                    state is VoiceStore.State.Ready -> Unit
                    state is VoiceStore.State.Downloading ->
                        Text("${(state.fraction * 100).toInt()}%", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
                    else -> TextButton(onClick = { choose() }) {
                        Text(if (state is VoiceStore.State.Failed) "Ponów" else "Pobierz ${v.sizeMb} MB", color = LektorColors.Books)
                    }
                }
            }
            if (v.id == SystemVoice.ID && selected == SystemVoice.ID) {
                SystemVoiceOptions(systemVoice, systemRate, onSystem)
            }
            if (v.id == GoogleTts.ID && selected == GoogleTts.ID) {
                GoogleVoiceOptions(googleKey, googleVoice, googleRate, onGoogle)
            }
        }
        // Pace of the Piper voices (the system and Google voices have theirs above).
        if (selected != SystemVoice.ID && selected != GoogleTts.ID) {
            Spacer(Modifier.height(6.dp))
            Text("Tempo lektora", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // Piper's own pace is brisk: even 0.8–0.9 sounded too fast (user, 2026-12-21).
                listOf(0.55f to "bardzo wolno", 0.65f to "wolno", 0.75f to "wolniej", 1.0f to "normalnie").forEach { (r, label) ->
                    androidx.compose.material3.FilterChip(
                        selected = piperRate == r,
                        onClick = { onPiper(r) },
                        label = { Text(label, style = MaterialTheme.typography.bodySmall) },
                    )
                }
            }
        }
        // Deeper reader: the player lowers the pitch of books only (any voice), keeping the pace.
        val pitch by Settings.bookPitchFlow.collectAsStateWithLifecycle()
        Spacer(Modifier.height(6.dp))
        Text("Ton lektora", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1f to "normalny", 0.93f to "niżej", 0.86f to "dużo niżej").forEach { (p, label) ->
                androidx.compose.material3.FilterChip(
                    selected = pitch == p,
                    onClick = { Settings.bookPitch = p },
                    label = { Text(label, style = MaterialTheme.typography.bodySmall) },
                )
            }
        }
    }
}

/** Under "Google": the key of the private project, the five chosen voices (with a sample) and the pace. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun GoogleVoiceOptions(key: String, voice: String, rate: Float, onChange: (String, String, Float) -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }

    fun sample(v: String, r: Float) {
        if (key.isBlank()) {
            status = "Najpierw wklej klucz."
            return
        }
        playing = v
        status = null
        scope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    playPcm(GoogleTts.preview(key, v, r), GoogleTts.SAMPLE_RATE)
                    null
                } catch (e: Exception) {
                    e.message ?: e.toString()
                }
            }
            playing = null
            status = error?.let { "Google: $it" }
        }
    }

    Column(Modifier.padding(start = 40.dp)) {
        androidx.compose.material3.OutlinedTextField(
            value = key,
            onValueChange = { onChange(it.trim(), voice, rate) },
            label = { Text("Klucz Google TTS (AIza…)") },
            singleLine = true,
            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "Z prywatnego projektu „Lektor” – instrukcja: DOCUMENTS/GOOGLE_TTS_KONTO.md",
            color = LektorColors.TextDim,
            style = MaterialTheme.typography.bodySmall,
        )
        GoogleTts.VOICES.forEach { name ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                androidx.compose.material3.RadioButton(selected = voice == name, onClick = { onChange(key, name, rate) })
                Text(
                    name + if (name in GoogleTts.FEMALE) " (kobiecy)" else " (męski)",
                    modifier = Modifier.weight(1f),
                    color = LektorColors.Text,
                )
                if (playing == name) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = LektorColors.Books)
                } else {
                    IconButton(onClick = { sample(name, rate) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Posłuchaj", tint = LektorColors.Books)
                    }
                }
            }
        }
        Text("Tempo", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0.85f to "wolniej", 0.95f to "trochę wolniej", 1.0f to "normalnie", 1.1f to "szybciej").forEach { (r, label) ->
                androidx.compose.material3.FilterChip(
                    selected = rate == r,
                    onClick = {
                        onChange(key, voice, r)
                        sample(voice, r)
                    },
                    label = { Text(label, style = MaterialTheme.typography.bodySmall) },
                )
            }
        }
        val used = remember { GoogleTts.usedThisMonth() }
        Text(
            "W tym miesiącu: %,d z %,d znaków darmowego limitu".format(used, GoogleTts.MONTHLY_LIMIT).replace(',', ' '),
            color = LektorColors.TextDim,
            style = MaterialTheme.typography.bodySmall,
        )
        status?.let { Text(it, color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall) }
    }
}

/** On a book's card with the Google reader: how much is fetched and kept on the phone. */
@Composable
private fun GoogleReadiness(ready: Float?, busy: Boolean) {
    val r = ready ?: return
    val done = r >= 0.999f
    Spacer(Modifier.height(4.dp))
    Text(
        when {
            done -> "✓ Google · gotowa offline"
            busy -> "Google · pobieram ${(r * 100).toInt()}%"
            r > 0f -> "Google · ${(r * 100).toInt()}% (przytrzymaj: pobierz całą)"
            else -> "Google · nie pobrana (przytrzymaj: pobierz całą)"
        },
        color = if (done) LektorColors.Chat else LektorColors.TextDim,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
    )
    if (!done && r > 0f) {
        Spacer(Modifier.height(2.dp))
        LinearProgressIndicator(
            progress = { r },
            modifier = Modifier.fillMaxWidth().height(2.dp),
            color = LektorColors.Chat,
            trackColor = LektorColors.Chat.copy(alpha = 0.15f),
        )
    }
}

/** Plays 16-bit mono PCM once and returns when it is done (for samples in Settings). */
private fun playPcm(pcm: ByteArray, sampleRate: Int) {
    val track = android.media.AudioTrack.Builder()
        .setAudioAttributes(
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .setAudioFormat(
            android.media.AudioFormat.Builder()
                .setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO)
                .build(),
        )
        .setTransferMode(android.media.AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(pcm.size)
        .build()
    try {
        track.write(pcm, 0, pcm.size)
        track.play()
        Thread.sleep(pcm.size * 1000L / (sampleRate * 2) + 200)
    } finally {
        track.release()
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
/** Under "Systemowy": which of the engine's Polish voices (each with a sample to hear) and how fast. */
@Composable
private fun SystemVoiceOptions(voice: String?, rate: Float, onChange: (String?, Float) -> Unit) {
    val context = LocalContext.current
    var preview by remember { mutableStateOf<SystemVoicePreview?>(null) }
    var voices by remember { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val p = SystemVoicePreview(context)
            voices = p.polishVoices()
            preview = p
        }
    }
    DisposableEffect(Unit) { onDispose { preview?.close() } }

    Column(Modifier.padding(start = 40.dp)) {
        when {
            voices == null -> Text("Sprawdzam głosy w telefonie…", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
            voices!!.isEmpty() -> Text("Brak polskich głosów offline w telefonie", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
            else -> {
                Text("Głos (posłuchaj ▶, Android nie podaje, który jest męski)", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
                (listOf<String?>(null) + voices!!).forEachIndexed { i, name ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.RadioButton(selected = voice == name, onClick = { onChange(name, rate) })
                        Text(
                            if (name == null) "Domyślny" else "Głos $i",
                            modifier = Modifier.weight(1f),
                            color = LektorColors.Text,
                        )
                        if (name != null) {
                            Text(voiceCode(name), color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { preview?.say(name, rate) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = "Posłuchaj", tint = LektorColors.Books)
                        }
                    }
                }
            }
        }
        Text("Tempo", color = LektorColors.TextDim, style = MaterialTheme.typography.bodySmall)
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0.8f to "wolno", 0.9f to "wolniej", 1.0f to "normalnie", 1.1f to "szybciej").forEach { (r, label) ->
                androidx.compose.material3.FilterChip(
                    selected = rate == r,
                    onClick = {
                        onChange(voice, r)
                        preview?.say(voice, r)
                    },
                    label = { Text(label, style = MaterialTheme.typography.bodySmall) },
                )
            }
        }
    }
}

/** "pl-pl-x-bmg-local" -> "bmg". */
private fun voiceCode(name: String): String =
    name.split("-").let { parts -> parts.getOrNull(parts.indexOf("x") + 1)?.takeIf { parts.contains("x") } ?: name }