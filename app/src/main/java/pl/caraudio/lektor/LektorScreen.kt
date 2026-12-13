package pl.caraudio.lektor

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import android.widget.Toast
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.BookmarkAdd
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.session.MediaController
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Three modes: Szukaj and Czat talk to the world, Moja lista is the user's shelf. */
private enum class Tab(val label: String) {
    RESULTS("Szukaj"),
    CHAT("Czat"),
    MY_LIST("Moja lista"),
    BOOKS("Książki");

    /** Read on every use, so it follows the light/dark switch. */
    val color: Color
        get() = when (this) {
            RESULTS -> LektorColors.Search
            CHAT -> LektorColors.Chat
            MY_LIST -> LektorColors.MyList
            BOOKS -> LektorColors.Books
        }
}

private enum class SearchState { IDLE, LISTENING, TYPING, SEARCHING }

/** What the mini player shows; polled from the controller twice a second. */
private data class PlayerUi(
    val mediaId: String,
    val title: String,
    val subtitle: String,
    val artwork: Uri?,
    val isPlaying: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val bufferedMs: Long,
    val speed: Float,
)

private val SPEEDS = listOf(1.0f, 1.25f, 1.5f, 1.75f)

/**
 * Main phone screen: voice-first search bar, "Moja lista" / "Wyniki" toggle,
 * the selected list, and a mini player.
 */
@Composable
fun LektorScreen(controller: MediaController?) {
    val currentController by rememberUpdatedState(controller)
    val context = LocalContext.current
    val myList by Library.myList.collectAsStateWithLifecycle()
    val chatMessages by ChatLog.messages.collectAsStateWithLifecycle()
    val myListFilter by Library.myListFilter.collectAsStateWithLifecycle()
    val results by Library.results.collectAsStateWithLifecycle()
    val ownBooks by pl.caraudio.lektor.books.OwnBooks.entries.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    var tab by rememberSaveable { mutableStateOf(Tab.MY_LIST) }
    var state by remember { mutableStateOf(SearchState.IDLE) }
    var query by rememberSaveable { mutableStateOf("") }
    var level by remember { mutableFloatStateOf(0f) }
    var hint by remember { mutableStateOf<String?>(null) }
    var player by remember { mutableStateOf<PlayerUi?>(null) }
    var showSettings by remember { mutableStateOf(false) }
    var toRemove by remember { mutableStateOf<Entry?>(null) }
    var toUndownload by remember { mutableStateOf<Entry?>(null) }
    var toDownload by remember { mutableStateOf<Entry?>(null) }
    val playlists by Playlists.all.collectAsStateWithLifecycle()
    val selection by Library.playlist.collectAsStateWithLifecycle()
    // Popup with checkboxes: long press on a book, or "dodaj" in Szukaj (then it also saves the book).
    var toPlaylists by remember { mutableStateOf<Pair<Entry, Boolean>?>(null) }
    var showPlaylistEditor by remember { mutableStateOf(false) }
    // "Ułóż" mode (long press on a book): drag handles, wiggling cards, order saved on every drop.
    var arranging by remember { mutableStateOf(false) }
    var arrangeOrder by remember { mutableStateOf<List<Entry>>(emptyList()) }
    val startArranging = {
        arrangeOrder = Library.visible(Playlists.select(Library.myList.value, Library.playlist.value), Library.myListFilter.value)
        arranging = true
    }
    BackHandler(enabled = arranging) { arranging = false }
    // Long press on a book: its menu (playlists, download, remove; and "arrange the whole list").
    var menuFor by remember { mutableStateOf<Entry?>(null) }
    menuFor?.let { e ->
        BookMenuSheet(
            entry = e,
            listName = Playlists.label(selection),
            canArrange = selection != Playlists.LISTENING,
            onDismiss = { menuFor = null },
            onDownload = { remove ->
                menuFor = null
                if (remove) toUndownload = e else toDownload = e
            },
            onRemove = {
                menuFor = null
                toRemove = e
            },
            onArrange = {
                menuFor = null
                startArranging()
            },
            onPlayBookmark = { mark ->
                menuFor = null
                currentController?.sendCustomCommand(
                    PlaybackService.CMD_PLAY_BOOKMARK,
                    Bundle().apply {
                        putString(PlaybackService.EXTRA_ID, mark.bookId)
                        putLong(PlaybackService.EXTRA_POSITION, mark.positionMs)
                    },
                )
            },
        )
    }
    LaunchedEffect(selection) { arranging = false }
    val countIn = { id: String -> Playlists.select(myList, id).size }

    // A deleted playlist cannot stay selected.
    LaunchedEffect(playlists, selection) {
        if (selection != Playlists.ALL && selection != Playlists.LISTENING && Playlists.get(selection) == null) {
            Library.selectPlaylist(Playlists.ALL)
        }
    }

    toPlaylists?.let { (entry, adding) ->
        PlaylistPickerDialog(
            entry = entry,
            adding = adding,
            onDismiss = { toPlaylists = null },
            onDone = { ids ->
                if (adding) Library.addToMyList(entry)
                Playlists.setMembership(entry.id, ids)
                toPlaylists = null
            },
        )
    }

    if (showPlaylistEditor) PlaylistEditorDialog(count = countIn, onDismiss = { showPlaylistEditor = false })

    toDownload?.let { entry ->
        val mb = Offline.estimatedMb(entry)
        val metered = Offline.onMeteredNetwork(context)
        AlertDialog(
            onDismissRequest = { toDownload = null },
            containerColor = LektorColors.Surface,
            title = { Text("Pobrać całą książkę?") },
            text = {
                Column {
                    Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        (mb?.let { "Rozmiar: ok. $it MB. " } ?: "") + "Zagra potem bez zasięgu od dowolnego miejsca.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LektorColors.TextDim,
                    )
                    if (metered) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            "Uwaga: jesteś na danych komórkowych – pobranie zużyje Twój pakiet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LektorColors.Error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    currentController?.sendCustomCommand(
                        PlaybackService.CMD_DOWNLOAD,
                        Bundle().apply { putString(PlaybackService.EXTRA_ID, entry.id) },
                    )
                    toDownload = null
                }) { Text("Pobierz", color = LektorColors.MyList) }
            },
            dismissButton = { TextButton(onClick = { toDownload = null }) { Text("Anuluj") } },
        )
    }

    toUndownload?.let { entry ->
        AlertDialog(
            onDismissRequest = { toUndownload = null },
            containerColor = LektorColors.Surface,
            title = { Text("Usunąć pobraną książkę z telefonu?") },
            text = {
                Text(
                    "${entry.title}\n\nZostaje na Mojej liście i dalej gra online.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    currentController?.sendCustomCommand(
                        PlaybackService.CMD_DOWNLOAD,
                        Bundle().apply {
                            putString(PlaybackService.EXTRA_ID, entry.id)
                            putBoolean(PlaybackService.EXTRA_REMOVE, true)
                        },
                    )
                    toUndownload = null
                }) { Text("Usuń pobrane", color = LektorColors.Error) }
            },
            dismissButton = { TextButton(onClick = { toUndownload = null }) { Text("Anuluj") } },
        )
    }

    toRemove?.let { entry ->
        // On a playlist the trash also offers "only from this playlist"; elsewhere it deletes for good.
        val onPlaylist = Playlists.get(selection)?.takeIf { entry.id in it.items }
        AlertDialog(
            onDismissRequest = { toRemove = null },
            containerColor = LektorColors.Surface,
            title = { Text(if (onPlaylist != null) "Usunąć książkę?" else "Usunąć z Mojej listy?") },
            text = {
                Column {
                    Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (onPlaylist != null) {
                            "„Tylko z ${onPlaylist.name}” zostawia ją na Mojej liście. " +
                                "„Usuń całkiem” zdejmuje ją ze wszystkich playlist i kasuje pobrane pliki."
                        } else {
                            "Miejsce, w którym skończyłeś, zostaje zapamiętane – po ponownym dodaniu wznowisz od niego."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = LektorColors.TextDim,
                    )
                }
            },
            confirmButton = {
                Row {
                    if (onPlaylist != null) {
                        TextButton(onClick = {
                            Playlists.remove(entry.id, onPlaylist.id)
                            toRemove = null
                        }) { Text("Tylko z „${onPlaylist.name}”", color = LektorColors.Accent) }
                    }
                    TextButton(onClick = {
                        Library.removeFromMyList(entry.id)
                        toRemove = null
                    }) { Text(if (onPlaylist != null) "Usuń całkiem" else "Usuń", color = LektorColors.Error) }
                }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text("Anuluj") } },
        )
    }
    var pausedForVoice by remember { mutableStateOf(false) }
    var aiOn by remember { mutableStateOf(Settings.hasApiKey) }

    if (showSettings) {
        SettingsDialog(
            onDismiss = { showSettings = false },
            onSave = {
                aiOn = Settings.hasApiKey
                showSettings = false
            },
            onBookVoice = { id, systemVoice, systemRate, googleVoice, googleRate, piperClarity, piperRate ->
                // The service switches (and keeps the place of a book playing now).
                val c = currentController
                if (c != null) {
                    c.sendCustomCommand(
                        PlaybackService.CMD_BOOK_VOICE,
                        Bundle().apply {
                            putString(PlaybackService.EXTRA_VOICE, id)
                            putString(PlaybackService.EXTRA_SYSTEM_VOICE, systemVoice ?: "")
                            putFloat(PlaybackService.EXTRA_SYSTEM_RATE, systemRate)
                            putString(PlaybackService.EXTRA_GOOGLE_VOICE, googleVoice)
                            putFloat(PlaybackService.EXTRA_GOOGLE_RATE, googleRate)
                            putInt(PlaybackService.EXTRA_PIPER_CLARITY, piperClarity)
                            putFloat(PlaybackService.EXTRA_PIPER_RATE, piperRate)
                        },
                    )
                } else {
                    Settings.bookVoice = id
                    Settings.systemVoiceName = systemVoice
                    Settings.systemVoiceRate = systemRate
                    Settings.googleVoice = googleVoice
                    Settings.googleRate = googleRate
                    Settings.piperClarity = piperClarity
                    Settings.piperRate = piperRate
                }
            },
        )
    }

    LaunchedEffect(controller) {
        while (true) {
            player = controller?.toUi()
            val extras = controller?.sessionExtras
            ServicePhase.name = extras?.getString(PlaybackService.EXTRA_PHASE) ?: "IDLE"
            ServicePhase.recapId = extras?.getString(PlaybackService.EXTRA_RECAP_ID)
            delay(300)
        }
    }

    // Every finished search switches to "Wyniki"; the toggle can switch back anytime.
    fun search(text: String, fromVoice: Boolean = false) {
        val q = text.trim()
        if (q.isEmpty()) {
            state = SearchState.IDLE
            return
        }
        query = q
        hint = null
        state = SearchState.SEARCHING
        keyboard?.hide()

        // With an API key the request goes to the AI assistant in PlaybackService (same as in the car).
        // Read through State: the voice listener keeps the first composition's search(),
        // when the controller was still connecting (null).
        val activeController = currentController

        // Chat tab: the AI just answers (spoken by the service, shown in the conversation below).
        if (tab == Tab.CHAT) {
            if (activeController == null) {
                state = SearchState.IDLE
                return
            }
            val future = activeController.sendCustomCommand(
                PlaybackService.CMD_CHAT,
                Bundle().apply {
                    putString(PlaybackService.EXTRA_TEXT, q)
                    putBoolean(PlaybackService.EXTRA_WAS_PLAYING, pausedForVoice)
                    // Spoken question: the service listens for the next one after reading the answer.
                    putBoolean(PlaybackService.EXTRA_FROM_VOICE, fromVoice)
                },
            )
            pausedForVoice = false
            future.addListener({
                query = ""
                state = SearchState.IDLE
            }, ContextCompat.getMainExecutor(context))
            return
        }

        // Short commands ("stop", "graj dwójkę") and Moja lista filters are handled by the service even without a key.
        val onMyList = tab == Tab.MY_LIST
        if ((Settings.hasApiKey || onMyList || VoiceCommands.parse(q) != null) && activeController != null) {
            val future = activeController.sendCustomCommand(
                PlaybackService.CMD_ASK,
                Bundle().apply {
                    putString(PlaybackService.EXTRA_TEXT, q)
                    putBoolean(PlaybackService.EXTRA_WAS_PLAYING, pausedForVoice)
                    putString(PlaybackService.EXTRA_LIST, if (onMyList) PlaybackService.MY_LIST else PlaybackService.RESULTS)
                },
            )
            pausedForVoice = false
            future.addListener({
                val extras = runCatching { future.get().extras }.getOrNull()
                // Empty reply = the list was simply shown / filtered; nothing to display.
                hint = extras?.getString(PlaybackService.EXTRA_TEXT)?.ifBlank { null }
                // Only a new search switches to Wyniki; commands and filters keep the current tab.
                if (extras?.getBoolean(PlaybackService.EXTRA_SHOWN) == true) tab = Tab.RESULTS
                query = ""
                state = SearchState.IDLE
            }, ContextCompat.getMainExecutor(context))
            return
        }

        scope.launch {
            val found = withContext(Dispatchers.IO) { runCatching { YouTube.search(q) } }
            Library.setResults(
                found.getOrElse {
                    listOf(Entry("err:${System.currentTimeMillis()}", "Błąd wyszukiwania", it.message ?: it.toString(), ""))
                }
            )
            if (found.getOrNull()?.isEmpty() == true) hint = "Nic nie znalazłem dla „$q”"
            tab = Tab.RESULTS
            state = SearchState.IDLE
            if (pausedForVoice) currentController?.play()
            pausedForVoice = false
        }
    }

    // The recognizer ends on its own after a pause in speech; its final text starts the search.
    val voice = remember {
        VoiceInput(context, object : VoiceInput.Listener {
            override fun onLevel(level: Float) {
                // Shadowed name: write to the composable's state.
                setLevel(level)
            }

            override fun onPartial(text: String) {
                query = text
            }

            override fun onResult(text: String) {
                setLevel(0f)
                search(text, fromVoice = true)
            }

            override fun onError(message: String) {
                setLevel(0f)
                state = SearchState.IDLE
                hint = message
                // Nothing heard: let the interrupted book continue.
                if (pausedForVoice) currentController?.play()
                pausedForVoice = false
            }

            private fun setLevel(value: Float) {
                level = value
            }
        })
    }
    DisposableEffect(Unit) { onDispose { voice.destroy() } }

    fun listen() {
        hint = null
        if (!voice.isAvailable) {
            state = SearchState.TYPING
            hint = "Rozpoznawanie mowy niedostępne – wpisz tekst"
            return
        }
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            hint = "Zezwól Lektorowi na mikrofon w ustawieniach telefonu"
            return
        }
        // Pause so the speaker does not drown the voice; the service resumes it afterwards.
        pausedForVoice = controller?.isPlaying == true
        controller?.pause()
        query = ""
        state = SearchState.LISTENING
        voice.start()
    }

    // A paused player can be hidden; it comes back when playback starts or the current book is tapped.
    var playerHidden by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(player?.isPlaying) { if (player?.isPlaying == true) playerHidden = false }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopBar(
                aiOn = aiOn,
                onSettings = { showSettings = true },
            )
        },
        bottomBar = { player?.takeUnless { playerHidden }?.let { MiniPlayer(it, controller) { playerHidden = true } } },
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .padding(horizontal = 16.dp)
                .fillMaxSize()
        ) {
            SearchBar(
                // Listening started by ⏮ / headset (in the service) pulses here as well.
                state = if (state == SearchState.IDLE && ServicePhase.name == "LISTEN") SearchState.LISTENING else state,
                chat = tab == Tab.CHAT,
                myList = tab == Tab.MY_LIST,
                accent = tab.color,
                query = query,
                level = level,
                onQueryChange = { query = it },
                onTap = { listen() },
                onKeyboard = { state = SearchState.TYPING },
                onCancel = {
                    voice.cancel()
                    level = 0f
                    state = SearchState.IDLE
                },
                onSubmit = { search(query) },
            )
            hint?.let {
                Text(
                    it,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(start = 20.dp, top = 6.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            TabbedPage(
                tab = tab,
                myCount = myList.size,
                resultCount = results.size,
                chatCount = chatMessages.size,
                booksCount = ownBooks.size,
                onSelect = {
                    tab = it
                    arranging = false
                },
            ) {
                if (arranging) {
                    ArrangeBar(Playlists.label(selection)) { arranging = false }
                    Spacer(Modifier.height(10.dp))
                } else if (tab == Tab.MY_LIST && myList.isNotEmpty()) {
                    PlaylistStrip(
                        selection = selection,
                        playlists = playlists,
                        count = countIn,
                        onSelect = { Library.selectPlaylist(it) },
                        onEdit = { showPlaylistEditor = true },
                    )
                    Spacer(Modifier.height(10.dp))
                }

                // Order of Moja lista depends on listening progress (recently listened first).
                val positionsVersion by Positions.changes.collectAsStateWithLifecycle()
                val entries = if (tab == Tab.MY_LIST) {
                    remember(myList, myListFilter, positionsVersion / 12, selection, playlists) {
                        Library.visible(Playlists.select(myList, selection), myListFilter)
                    }
                } else {
                    results
                }
                if (tab == Tab.MY_LIST && !arranging) {
                    myListFilter?.let { filter ->
                        FilterChip(filter.label, entries.size, myList.size) { Library.setMyListFilter(null) }
                        Spacer(Modifier.height(8.dp))
                    }
                }

                // "Ułóż" mode works on its own copy; every drop is saved right away.
                val started = { e: Entry -> Positions.get(e.id) > 0 }
                val saveOrder = {
                    val ids = arrangeOrder.map { it.id }
                    if (selection == Playlists.ALL) Library.reorderMyList(ids) else Playlists.reorder(selection, ids)
                }
                // Each tab keeps its own scroll position, so switching does not make the list jump.
                val myListState = rememberLazyListState()
                val resultsState = rememberLazyListState()
                val listState = if (tab == Tab.MY_LIST) myListState else resultsState
                val reorderState = rememberReorderableLazyListState(listState) { from, to ->
                    val target = arrangeOrder.getOrNull(to.index) ?: return@rememberReorderableLazyListState
                    if (started(target)) return@rememberReorderableLazyListState
                    arrangeOrder = arrangeOrder.toMutableList().apply { add(to.index, removeAt(from.index)) }
                }

                if (tab == Tab.BOOKS) {
                    OwnBooksPage(
                        playingId = player?.mediaId,
                        isPlaying = player?.isPlaying == true,
                        onPlay = { e ->
                            if (player?.mediaId == e.id && playerHidden) playerHidden = false else controller?.playId(e.id)
                        },
                        onPlayAt = { e, positionMs ->
                            playerHidden = false
                            controller?.sendCustomCommand(
                                PlaybackService.CMD_PLAY_BOOKMARK,
                                Bundle().apply {
                                    putString(PlaybackService.EXTRA_ID, e.id)
                                    putLong(PlaybackService.EXTRA_POSITION, positionMs)
                                },
                            )
                        },
                    )
                } else if (tab == Tab.CHAT) {
                    ChatModelChip()
                    Spacer(Modifier.height(8.dp))
                    ChatView(
                        messages = chatMessages,
                        playingId = player?.mediaId,
                        onReplay = { controller?.playId(PlaybackService.CHAT_PREFIX + it.id) },
                    )
                } else if (entries.isEmpty() && !arranging) {
                    EmptyState(tab, emptyPlaylist = tab == Tab.MY_LIST && myList.isNotEmpty())
                } else {
                    val shown = if (arranging) arrangeOrder else entries
                    LazyColumn(
                        state = listState,
                        contentPadding = PaddingValues(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(shown, key = { _, e -> e.id }) { i, e ->
                            val current = player?.mediaId == e.id
                            ReorderableItem(reorderState, key = e.id, enabled = arranging && !started(e)) { dragging ->
                                EntryCard(
                                    entry = e,
                                    number = i + 1,
                                    isCurrent = current,
                                    isPlayingNow = current && player?.isPlaying == true,
                                    onMyList = tab == Tab.MY_LIST,
                                    // Tapping the current book brings a hidden player back without restarting anything.
                                    onClick = { if (current && playerHidden) playerHidden = false else controller?.playId(e.id) },
                                    onLongClick = { if (tab == Tab.MY_LIST) menuFor = e },
                                    onDownload = { remove -> if (remove) toUndownload = e else toDownload = e },
                                    onRecap = {
                                        controller?.sendCustomCommand(
                                            PlaybackService.CMD_RECAP,
                                            Bundle().apply { putString(PlaybackService.EXTRA_ID, e.id) },
                                        )
                                    },
                                    onAction = {
                                        // Removing asks first: a stray tap must not lose a book.
                                        // Saving from Szukaj asks for playlists at once (none = just Moja lista).
                                        if (tab == Tab.MY_LIST) toRemove = e else toPlaylists = e to true
                                    },
                                    arrange = if (!arranging) null else ArrangeState(
                                        handle = if (started(e)) null else Modifier.draggableHandle(onDragStopped = { saveOrder() }),
                                        dragging = dragging,
                                        seed = i,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** AI provider, API keys and OpenAI model. Keys are stored only on this phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsDialog(
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onBookVoice: (String, String?, Float, String, Float, Int, Float) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var bookVoice by remember { mutableStateOf(Settings.bookVoice) }
    var systemVoice by remember { mutableStateOf(Settings.systemVoiceName) }
    var systemRate by remember { mutableStateOf(Settings.systemVoiceRate) }
    var googleKey by remember { mutableStateOf(Settings.googleTtsKey) }
    var googleVoice by remember { mutableStateOf(Settings.googleVoice) }
    var googleRate by remember { mutableStateOf(Settings.googleRate) }
    var piperClarity by remember { mutableStateOf(Settings.piperClarity) }
    var piperRate by remember { mutableStateOf(Settings.piperRate) }
    var provider by remember { mutableStateOf(Settings.provider) }
    var openAiKey by remember { mutableStateOf(Settings.openAiKey) }
    var anthropicKey by remember { mutableStateOf(Settings.anthropicKey) }
    var openAiModel by remember { mutableStateOf(Settings.openAiModel) }
    var openAiPremiumModel by remember { mutableStateOf(Settings.openAiPremiumModel) }
    val providers = listOf(Settings.Provider.OPENAI to "OpenAI", Settings.Provider.ANTHROPIC to "Claude")
    val themeAtOpen = remember { LektorColors.light }
    var bufferMinutes by remember { mutableStateOf(Settings.bufferMinutes) }
    var aheadHours by remember { mutableStateOf(Settings.aheadHours) }
    var wifiOnly by remember { mutableStateOf(Settings.wifiOnly) }
    var cacheLimitGb by remember { mutableStateOf(Settings.cacheLimitGb) }
    var bargeIn by remember { mutableStateOf(Settings.bargeIn) }
    var usedMb by remember { mutableStateOf(MediaCache.totalBytes() / 1_000_000) }
    // Cancel restores the theme that was on when the dialog opened (it is previewed live).
    val cancel = {
        LektorColors.light = themeAtOpen
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = cancel,
        containerColor = LektorColors.Surface,
        title = { Text("Ustawienia") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Wygląd", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                val themes = listOf(false to "Ciemny", true to "Jasny")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    themes.forEachIndexed { index, (light, label) ->
                        SegmentedButton(
                            selected = LektorColors.light == light,
                            onClick = { LektorColors.light = light },
                            shape = SegmentedButtonDefaults.itemShape(index, themes.size),
                            icon = {},
                        ) { Text(label) }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text("Zapas w przód (minuty)", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Ile odtwarzacz pobiera do przodu – na tunele i brak zasięgu. Zmiana działa od następnego uruchomienia odtwarzania.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                )
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Settings.BUFFER_CHOICES.forEachIndexed { index, minutes ->
                        SegmentedButton(
                            selected = bufferMinutes == minutes,
                            onClick = { bufferMinutes = minutes },
                            shape = SegmentedButtonDefaults.itemShape(index, Settings.BUFFER_CHOICES.size),
                            icon = {},
                        ) { Text("$minutes") }
                    }
                }
                Spacer(Modifier.height(20.dp))
                Text("Pobieranie na zapas", style = MaterialTheme.typography.titleSmall)
                Text(
                    "Dla książek „Słuchane teraz” Lektor pobiera kolejne godziny od miejsca, w którym jesteś – żeby grały bez zasięgu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                )
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Settings.AHEAD_CHOICES.forEachIndexed { index, hours ->
                        SegmentedButton(
                            selected = aheadHours == hours,
                            onClick = { aheadHours = hours },
                            shape = SegmentedButtonDefaults.itemShape(index, Settings.AHEAD_CHOICES.size),
                            icon = {},
                        ) { Text(if (hours == 0) "Wył." else "$hours h") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text("Tylko przez Wi-Fi", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = wifiOnly, onCheckedChange = { wifiOnly = it })
                }
                Text("Limit miejsca (GB)", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(6.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    Settings.CACHE_CHOICES.forEachIndexed { index, gb ->
                        SegmentedButton(
                            selected = cacheLimitGb == gb,
                            onClick = { cacheLimitGb = gb },
                            shape = SegmentedButtonDefaults.itemShape(index, Settings.CACHE_CHOICES.size),
                            icon = {},
                        ) { Text("$gb") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    Text(
                        "Zajęte: ${usedMb} MB",
                        style = MaterialTheme.typography.bodySmall,
                        color = LektorColors.TextDim,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        Offline.forgetAll()
                        usedMb = 0
                    }) { Text("Wyczyść pobrane", color = LektorColors.Error) }
                }
                Spacer(Modifier.height(20.dp))
                Text("Asystent AI", style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.height(8.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    providers.forEachIndexed { index, (option, label) ->
                        SegmentedButton(
                            selected = provider == option,
                            onClick = { provider = option },
                            shape = SegmentedButtonDefaults.itemShape(index, providers.size),
                            icon = {},
                        ) { Text(label) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    if (provider == Settings.Provider.OPENAI) {
                        "Klucz z platform.openai.com → API keys."
                    } else {
                        "Klucz z console.anthropic.com → API Keys (abonament claude.ai go nie obejmuje)."
                    } + " Bez klucza Lektor działa jak zwykła wyszukiwarka.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = if (provider == Settings.Provider.OPENAI) openAiKey else anthropicKey,
                    onValueChange = {
                        if (provider == Settings.Provider.OPENAI) openAiKey = it else anthropicKey = it
                    },
                    label = { Text("Klucz API") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (provider == Settings.Provider.OPENAI) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = openAiModel,
                        onValueChange = { openAiModel = it },
                        label = { Text("Model podstawowy") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = openAiPremiumModel,
                        onValueChange = { openAiPremiumModel = it },
                        label = { Text("Lepszy model (Czat)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Przerywanie głosem (eksperyment)", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "W czacie zacznij mówić, gdy AI odpowiada – przerwie i posłucha.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LektorColors.TextDim,
                        )
                    }
                    Switch(checked = bargeIn, onCheckedChange = { bargeIn = it })
                }
                Spacer(Modifier.height(12.dp))
                BookVoicePicker(
                    selected = bookVoice,
                    onSelect = { bookVoice = it },
                    systemVoice = systemVoice,
                    systemRate = systemRate,
                    onSystem = { v, r -> systemVoice = v; systemRate = r },
                    googleKey = googleKey,
                    googleVoice = googleVoice,
                    googleRate = googleRate,
                    onGoogle = { k, v, r -> googleKey = k; googleVoice = v; googleRate = r },
                    piperClarity = piperClarity,
                    piperRate = piperRate,
                    onPiper = { c, r -> piperClarity = c; piperRate = r },
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                Settings.provider = provider
                Settings.openAiKey = openAiKey
                Settings.anthropicKey = anthropicKey
                Settings.openAiModel = openAiModel
                Settings.openAiPremiumModel = openAiPremiumModel
                Settings.lightTheme = LektorColors.light
                Settings.bufferMinutes = bufferMinutes
                Settings.aheadHours = aheadHours
                Settings.wifiOnly = wifiOnly
                Settings.cacheLimitGb = cacheLimitGb
                Settings.bargeIn = bargeIn
                Settings.googleTtsKey = googleKey
                pl.caraudio.lektor.books.VoiceStore.refresh(context)
                if (bookVoice != Settings.bookVoice || systemVoice != Settings.systemVoiceName || systemRate != Settings.systemVoiceRate ||
                    googleVoice != Settings.googleVoice || googleRate != Settings.googleRate ||
                    piperClarity != Settings.piperClarity || piperRate != Settings.piperRate
                ) {
                    onBookVoice(bookVoice, systemVoice, systemRate, googleVoice, googleRate, piperClarity, piperRate)
                }
                onSave()
            }) { Text("Zapisz") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("Anuluj") } },
    )
}

@Composable
private fun TopBar(aiOn: Boolean, onSettings: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Headphones, null, tint = LektorColors.Accent, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(10.dp))
        Text(
            "Lektor",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onSettings) {
            Icon(
                Icons.Rounded.Settings,
                if (aiOn) "Ustawienia (asystent AI włączony)" else "Ustawienia",
                tint = LektorColors.TextDim,
            )
        }
    }
}

/** Tap = listen; keyboard icon = type instead. */
@Composable
private fun SearchBar(
    state: SearchState,
    chat: Boolean,
    myList: Boolean,
    accent: Color,
    query: String,
    level: Float,
    onQueryChange: (String) -> Unit,
    onTap: () -> Unit,
    onKeyboard: () -> Unit,
    onCancel: () -> Unit,
    onSubmit: () -> Unit,
) {
    val listening = state == SearchState.LISTENING
    val shape = RoundedCornerShape(32.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(shape)
            .background(LektorColors.Surface)
            .border(2.dp, if (listening) accent else Color.Transparent, shape)
            .clickable(enabled = state == SearchState.IDLE, onClick = onTap)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MicBubble(listening, level, accent)
        Spacer(Modifier.width(12.dp))
        Box(Modifier.weight(1f)) {
            if (state == SearchState.TYPING) {
                val focus = remember { FocusRequester() }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = LektorColors.Text),
                    cursorBrush = SolidColor(accent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focus),
                )
                if (query.isEmpty()) {
                    Text(
                        if (chat) "Wpisz pytanie" else "Wpisz, czego szukasz",
                        color = LektorColors.TextDim,
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
                LaunchedEffect(Unit) { focus.requestFocus() }
            } else {
                Text(
                    text = when {
                        query.isNotEmpty() -> query
                        listening -> "Słucham…"
                        chat -> "Zapytaj o cokolwiek"
                        myList -> "„graj dwójkę”, „filtruj kryminały”"
                        else -> "Powiedz, czego szukasz"
                    },
                    color = if (query.isNotEmpty()) LektorColors.Text else LektorColors.TextDim,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        when (state) {
            SearchState.SEARCHING -> CircularProgressIndicator(
                Modifier
                    .padding(12.dp)
                    .size(24.dp),
                color = accent,
                strokeWidth = 2.dp,
            )
            SearchState.LISTENING -> IconButton(onClick = onCancel) {
                Icon(Icons.Rounded.Close, "Przerwij")
            }
            SearchState.TYPING -> IconButton(onClick = onSubmit) {
                Icon(Icons.Rounded.Search, "Szukaj", tint = accent)
            }
            SearchState.IDLE -> IconButton(onClick = onKeyboard) {
                Icon(Icons.Rounded.Keyboard, "Wpisz z klawiatury", tint = LektorColors.TextDim)
            }
        }
    }
}

/** Mic in a circle; while listening it fills with the mode color and pulses with the voice level. */
@Composable
private fun MicBubble(listening: Boolean, level: Float, accent: Color) {
    val pulse by animateFloatAsState(if (listening) 1f + level * 0.4f else 1f, label = "pulse")
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        if (listening) {
            Box(
                Modifier
                    .size(48.dp)
                    .scale(pulse)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.25f))
            )
        }
        Box(
            Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(if (listening) accent else LektorColors.SurfaceHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Mic,
                null,
                tint = if (listening) LektorColors.OnMode else accent,
            )
        }
    }
}

/** "Filtr: kryminały · 3 z 12  ✕" above Moja lista; tap clears the filter. */
@Composable
private fun FilterChip(label: String, shown: Int, total: Int, onClear: () -> Unit) {
    Surface(
        onClick = onClear,
        shape = RoundedCornerShape(20.dp),
        color = LektorColors.MyList.copy(alpha = 0.15f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.FilterList, null, tint = LektorColors.MyList, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                "Filtr: $label · $shown z $total",
                color = LektorColors.MyList,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(Icons.Rounded.Close, "Pokaż wszystko", tint = LektorColors.MyList, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * Folder-style tabs Moja lista / Szukaj / Czat: the selected tab and its page share one outline
 * (rounded on top, open towards the page), in the mode's color - the mic bar uses it too.
 */
@Composable
private fun TabbedPage(
    tab: Tab,
    myCount: Int,
    resultCount: Int,
    chatCount: Int,
    booksCount: Int,
    onSelect: (Tab) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    // Every tab's place is known up front, so a switch redraws the outline in the same frame
    // (no frame at the old position, no color fade).
    val color = tab.color
    val tabRects = remember { mutableStateMapOf<Tab, Rect>() }
    Box(
        Modifier
            .fillMaxSize()
            .drawBehind {
                val selectedRect = tabRects[tab] ?: return@drawBehind
                val r = 18.dp.toPx()
                val stroke = 1.dp.toPx()
                val inset = stroke / 2
                // Tab reaches a bit into the page, so the union has no line between them.
                val tabPath = Path().apply {
                    addRoundRect(
                        RoundRect(
                            Rect(selectedRect.left + inset, inset, selectedRect.right - inset, selectedRect.bottom + r),
                            topLeft = CornerRadius(r),
                            topRight = CornerRadius(r),
                        )
                    )
                }
                val pagePath = Path().apply {
                    addRoundRect(RoundRect(Rect(inset, selectedRect.bottom, size.width - inset, size.height - inset), CornerRadius(r)))
                }
                val outline = Path().apply { op(tabPath, pagePath, PathOperation.Union) }
                drawPath(outline, color.copy(alpha = 0.08f))
                drawPath(outline, color, style = Stroke(width = stroke))
            }
    ) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth()) {
                listOf(
                    Triple(Tab.MY_LIST, Icons.Rounded.Bookmarks, myCount),
                    Triple(Tab.RESULTS, Icons.Rounded.Search, resultCount),
                    Triple(Tab.BOOKS, Icons.Rounded.AutoStories, booksCount),
                    Triple(Tab.CHAT, Icons.Rounded.Forum, chatCount),
                ).forEach { (mode, icon, _) ->
                    val selected = mode == tab
                    val textColor = if (selected) mode.color else mode.color.copy(alpha = 0.65f)
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(if (mode == Tab.MY_LIST) 1.25f else 1f)
                            .height(46.dp)
                            .onGloballyPositioned { tabRects[mode] = it.boundsInParent() }
                            .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                            .clickable { onSelect(mode) }
                            .padding(horizontal = 6.dp),
                    ) {
                        Icon(icon, null, tint = textColor, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            mode.label,
                            color = textColor,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // Content stays inside the outline: inset from the frame and clipped, so a scrolled list
            // slides under the page's rounded bottom instead of over the line.
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 6.dp)
                    .clip(RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp)),
                content = content,
            )
        }
    }
}

/** Top of the list in the "Ułóż" mode: what is being arranged, and "Gotowe". */
@Composable
private fun ArrangeBar(name: String, onDone: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(LektorColors.MyList.copy(alpha = 0.15f))
            .padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.DragHandle, null, tint = LektorColors.MyList, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            "Układasz: $name · przeciągnij ≡",
            color = LektorColors.MyList,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onDone) { Text("Gotowe", color = LektorColors.MyList, fontWeight = FontWeight.SemiBold) }
    }
}

/**
 * Top of Czat: the model the chat runs on ("gpt-5-mini · podstawowy"); a tap switches between the
 * basic and the better model (same API key). By voice: "zmień model na lepszy" / "wróć do taniego".
 */
@Composable
private fun ChatModelChip() {
    var label by remember { mutableStateOf(Settings.chatModelLabel) }
    // A voice switch in the service changes it too: check now and then.
    LaunchedEffect(Unit) {
        while (true) {
            label = Settings.chatModelLabel
            delay(1_000)
        }
    }
    val premium = label.endsWith("lepszy")
    val color = if (premium) LektorColors.Accent else LektorColors.Chat
    Surface(
        onClick = {
            Settings.chatPremium = !Settings.chatPremium
            OpenAiBackend.resetChat()
            ClaudeBackend.resetChat()
            label = Settings.chatModelLabel
        },
        shape = RoundedCornerShape(16.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color),
        // Full width, text centered.
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Model: $label", style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
            Text(if (premium) "⇄ tańszy" else "⇄ lepszy", style = MaterialTheme.typography.labelSmall, color = LektorColors.TextDim)
        }
    }
}

/** Free-chat conversation, newest at the bottom; tapping an answer replays it. */
@Composable
private fun ChatView(messages: List<ChatMessage>, playingId: String?, onReplay: (ChatMessage) -> Unit) {
    if (messages.isEmpty()) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 56.dp, start = 24.dp, end = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(Icons.Rounded.Forum, null, tint = LektorColors.TextDim, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(12.dp))
            Text("Porozmawiaj z AI", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text(
                "Kliknij pole u góry i zadaj pytanie. Odpowiedź usłyszysz, a w aucie możesz od razu dopytać.",
                color = LektorColors.TextDim,
                textAlign = TextAlign.Center,
            )
        }
        return
    }
    LazyColumn(
        reverseLayout = true,
        contentPadding = PaddingValues(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        messages.forEach { m ->
            item(key = "a" + m.id) {
                val playing = playingId == PlaybackService.CHAT_PREFIX + m.id
                Row(Modifier.fillMaxWidth()) {
                    Surface(
                        onClick = { onReplay(m) },
                        enabled = m.audio != null,
                        shape = RoundedCornerShape(topStart = 4.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 18.dp),
                        color = LektorColors.Surface,
                        border = if (playing) BorderStroke(1.dp, LektorColors.Chat) else null,
                        modifier = Modifier.fillMaxWidth(0.88f),
                    ) {
                        Text(m.answer, Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            item(key = "q" + m.id) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Surface(
                        shape = RoundedCornerShape(topStart = 18.dp, topEnd = 4.dp, bottomEnd = 18.dp, bottomStart = 18.dp),
                        color = LektorColors.Chat.copy(alpha = 0.15f),
                        modifier = Modifier.fillMaxWidth(0.8f),
                    ) {
                        Text(
                            m.question,
                            Modifier.padding(12.dp),
                            color = LektorColors.Chat,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

/** ⬇ download the whole book, a progress ring while downloading, ✓ when it is all on the phone. */
@Composable
private fun DownloadButton(entry: Entry, onDownload: (remove: Boolean) -> Unit) {
    val running by Offline.progress.collectAsStateWithLifecycle()
    Offline.changes.collectAsStateWithLifecycle().value
    val progress = running[entry.id]
    when {
        progress != null -> Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress },
                color = LektorColors.MyList,
                trackColor = LektorColors.SurfaceHigh,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(24.dp),
            )
        }
        Offline.isComplete(entry.id) -> IconButton(onClick = { onDownload(true) }) {
            Icon(Icons.Rounded.DownloadDone, "Pobrane – usuń z telefonu", tint = LektorColors.MyList)
        }
        else -> IconButton(onClick = { onDownload(false) }) {
            Icon(Icons.Rounded.Download, "Pobierz całą", tint = LektorColors.TextDim)
        }
    }
}

/**
 * Track, then the part ready ahead without coverage (buffered / downloaded) in yellow,
 * then what was listened in green on top.
 */
@Composable
private fun LayeredProgress(listened: Float, ready: Float?, marks: List<Float> = emptyList()) {
    val markColor = LektorColors.Text
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(LektorColors.SurfaceHigh)
            // Bookmarks: thin bright ticks over the bar.
            .drawWithContent {
                drawContent()
                val w = 2.dp.toPx()
                marks.forEach { f ->
                    val x = (size.width * f.coerceIn(0f, 1f) - w / 2).coerceIn(0f, size.width - w)
                    drawRect(markColor, topLeft = Offset(x, 0f), size = Size(w, size.height))
                }
            }
    ) {
        if (ready != null && ready > listened) {
            Box(
                Modifier
                    .fillMaxWidth(ready.coerceIn(0f, 1f))
                    .fillMaxSize()
                    .background(LektorColors.Buffered)
            )
        }
        Box(
            Modifier
                .fillMaxWidth(listened.coerceIn(0f, 1f))
                .fillMaxSize()
                .background(LektorColors.Listened)
        )
    }
}

/** While a download runs: "Pobieranie 45% · 137 z 304 MB" with a bar. */
@Composable
private fun DownloadProgress(entry: Entry) {
    val running by Offline.progress.collectAsStateWithLifecycle()
    val progress = running[entry.id] ?: return
    val mb = Offline.estimatedMb(entry)
    Spacer(Modifier.height(6.dp))
    LinearProgressIndicator(
        progress = { progress },
        color = LektorColors.Chat,
        trackColor = LektorColors.SurfaceHigh,
        modifier = Modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp)),
    )
    Spacer(Modifier.height(3.dp))
    Text(
        "Pobieranie ${(progress * 100).toInt()}%" + (mb?.let { " · ${(it * progress).toLong()} z $it MB" } ?: ""),
        style = MaterialTheme.typography.labelSmall,
        color = LektorColors.Chat,
    )
}

/** "████░░ 45% · zostało 2:10:00" for started items, "✓ wysłuchane" for finished ones. */
@Composable
private fun ListenProgress(entry: Entry) {
    // Recompose when any position changes (saved every few seconds while playing).
    Positions.changes.collectAsStateWithLifecycle().value
    val finished = Positions.isFinished(entry.id)
    val progress = Positions.progress(entry) ?: return
    Spacer(Modifier.height(6.dp))
    if (finished) {
        Text("✓ wysłuchane", style = MaterialTheme.typography.labelMedium, color = LektorColors.MyList)
        return
    }
    Offline.changes.collectAsStateWithLifecycle().value
    val bookmarks by Bookmarks.all.collectAsStateWithLifecycle()
    val total = Positions.duration(entry.id).takeIf { it > 0 } ?: entry.durationMinutes()?.let { it * 60_000L } ?: 0L
    val marks = if (total > 0) bookmarks.filter { it.bookId == entry.id }.map { it.positionMs.toFloat() / total } else emptyList()
    LayeredProgress(progress, Offline.readyFraction(entry), marks)
    Spacer(Modifier.height(4.dp))
    val left = Positions.remaining(entry)?.let { "zostało: ${formatTime(it)}" }
    val offline = when {
        Offline.isComplete(entry.id) -> "⬇ cała"
        else -> Offline.aheadMinutes(entry)?.takeIf { it >= 5 }?.let { "⬇ zapas: ${formatTime(it * 60_000L)}" }
    }
    // The card column is narrow (download + trash buttons on the right), so the lines are stacked.
    Text(
        listOfNotNull("${(progress * 100).toInt()}%", left).joinToString(" · "),
        style = MaterialTheme.typography.labelSmall,
        color = LektorColors.TextDim,
        maxLines = 2,
    )
    if (offline != null) {
        Text(offline, style = MaterialTheme.typography.labelSmall, color = LektorColors.Buffered, maxLines = 1)
    }
}

/** Started, not finished: the card offers "Przypomnij" at its right edge, under the buttons. */
private fun canRecap(entry: Entry) = Positions.progress(entry) != null && !Positions.isFinished(entry.id)

/**
 * The service's voice phase (IDLE / LISTEN / THINK / SPEAK), polled with the player state: while it is
 * not IDLE, "Przypomnij" is greyed out with a spinner, and listening shows on the search bar too.
 */
private object ServicePhase {
    var name by mutableStateOf("IDLE")

    /** Book whose recap is running, if any. */
    var recapId by mutableStateOf<String?>(null)
    val busy get() = name != "IDLE"
}

/**
 * "Przypomnij" on a card. Only the pressed one changes: it shows the phase in place of its label
 * ("Czekam na odpowiedź…", "Mówię…") and comes back when the answer has been read out.
 * The other cards stay as they are (a press meanwhile is ignored by the service).
 */
@Composable
private fun RecapButton(entryId: String, onRecap: () -> Unit) {
    val mine = ServicePhase.busy && ServicePhase.recapId == entryId
    val label = when {
        !mine -> "Przypomnij"
        ServicePhase.name == "SPEAK" -> "Mówię…"
        else -> "Czekam na odpowiedź…"
    }
    val color = if (mine) LektorColors.Accent else LektorColors.MyList
    Surface(
        onClick = onRecap,
        enabled = !mine,
        shape = RoundedCornerShape(10.dp),
        color = if (mine) LektorColors.Accent.copy(alpha = 0.12f) else Color.Transparent,
        border = BorderStroke(1.dp, color),
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (mine) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = color)
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = color, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryCard(
    entry: Entry,
    number: Int,
    isCurrent: Boolean,
    isPlayingNow: Boolean,
    onMyList: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRecap: () -> Unit,
    onDownload: (remove: Boolean) -> Unit,
    onAction: () -> Unit,
    arrange: ArrangeState? = null,
) {
    val playable = entry.uri.isNotEmpty()
    // Tap plays (as in the car); long press opens the book menu ([BookMenuSheet]).
    val shape = RoundedCornerShape(16.dp)
    Surface(
        shape = shape,
        color = if (isCurrent) LektorColors.AccentDim else LektorColors.Surface,
        border = when {
            arrange?.dragging == true -> BorderStroke(1.dp, LektorColors.MyList)
            isCurrent -> BorderStroke(1.dp, LektorColors.Accent)
            else -> null
        },
        shadowElevation = if (arrange?.dragging == true) 8.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .then(if (arrange != null && arrange.handle != null && !arrange.dragging) Modifier.wiggle(arrange.seed) else Modifier)
            .clip(shape)
            .combinedClickable(enabled = playable && arrange == null, onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumbnail(entry, number, playable, isPlayingNow)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    entry.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (playable) LektorColors.Text else LektorColors.Error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    entry.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                ListenProgress(entry)
                DownloadProgress(entry)
            }
            if (arrange != null) {
                // "Ułóż" mode: only the drag handle (none for books being listened to).
                if (arrange.handle != null) {
                    Icon(
                        Icons.Rounded.DragHandle,
                        "Przeciągnij, żeby zmienić kolejność",
                        tint = LektorColors.Text,
                        modifier = arrange.handle.padding(8.dp).size(28.dp),
                    )
                } else {
                    Spacer(Modifier.width(44.dp))
                }
                return@Row
            }
            // Buttons on the right; "Przypomnij" right under them, so it costs no extra height.
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (playable && onMyList && YouTube.isYouTube(entry)) DownloadButton(entry, onDownload)
                    if (playable) {
                        IconButton(onClick = onAction) {
                            if (onMyList) {
                                Icon(Icons.Rounded.DeleteOutline, "Usuń z listy", tint = LektorColors.TextDim)
                            } else {
                                Icon(Icons.Rounded.BookmarkAdd, "Zapisz na stałe", tint = LektorColors.Accent)
                            }
                        }
                    }
                }
                Positions.changes.collectAsStateWithLifecycle().value
                if (canRecap(entry)) {
                    Spacer(Modifier.height(8.dp))
                    RecapButton(entry.id, onRecap)
                }
            }
        }
    }
}

/**
 * A card in the "Ułóż" mode: [handle] = drag-handle modifier, null for books that cannot move
 * (being listened to, they stay on top by themselves); [seed] staggers the wiggle between cards.
 */
private class ArrangeState(val handle: Modifier?, val dragging: Boolean, val seed: Int)

/** iPad-style wiggle of a card that can be moved. */
@Composable
private fun Modifier.wiggle(seed: Int): Modifier {
    val transition = rememberInfiniteTransition(label = "wiggle")
    val angle by transition.animateFloat(
        initialValue = -0.6f,
        targetValue = 0.6f,
        animationSpec = infiniteRepeatable(tween(150 + (seed % 3) * 25, easing = LinearEasing), RepeatMode.Reverse),
        label = "angle",
    )
    return graphicsLayer { rotationZ = if (seed % 2 == 0) angle else -angle }
}

@Composable
private fun Thumbnail(entry: Entry, number: Int, playable: Boolean, isPlayingNow: Boolean) {
    Box(
        Modifier
            .size(width = 104.dp, height = 60.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(LektorColors.SurfaceHigh)
    ) {
        if (entry.artwork != null) {
            AsyncImage(
                model = coverRequest(entry.artwork),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        } else {
            Icon(
                when {
                    !playable -> Icons.Rounded.ErrorOutline
                    entry.id.startsWith("rec:") -> Icons.Rounded.Mic
                    else -> Icons.Rounded.Headphones
                },
                null,
                tint = LektorColors.TextDim,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(4.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.7f))
                .padding(horizontal = 6.dp, vertical = 1.dp)
        ) {
            Text("$number", color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
        if (isPlayingNow) {
            Icon(
                Icons.Rounded.GraphicEq,
                null,
                tint = LektorColors.Accent,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(18.dp),
            )
        }
    }
}

@Composable
private fun EmptyState(tab: Tab, emptyPlaylist: Boolean = false) {
    if (emptyPlaylist) {
        Text(
            "Nic tu jeszcze nie ma. Przytrzymaj książkę na „Wszystkie”, żeby dodać ją do playlisty.",
            color = LektorColors.TextDim,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 40.dp, start = 24.dp, end = 24.dp),
        )
        return
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 56.dp, start = 24.dp, end = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            if (tab == Tab.MY_LIST) Icons.Rounded.BookmarkBorder else Icons.Rounded.Mic,
            null,
            tint = LektorColors.TextDim,
            modifier = Modifier.size(48.dp),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            if (tab == Tab.MY_LIST) "Twoja lista jest pusta" else "Brak wyników",
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(
            if (tab == Tab.MY_LIST) {
                "Znajdź coś w Szukaj i zapisz ikoną zakładki"
            } else {
                "Kliknij pole wyszukiwania i powiedz, czego szukasz"
            },
            color = LektorColors.TextDim,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun MiniPlayer(ui: PlayerUi, controller: MediaController?, onHide: () -> Unit) {
    val context = LocalContext.current
    // A floating card with a margin on every side, so its whole outline stays clear of the screen's rounded corners.
    Surface(
        color = LektorColors.Player,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, LektorColors.Accent.copy(alpha = 0.45f)),
        shadowElevation = 12.dp,
        modifier = Modifier
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(LektorColors.SurfaceHigh)
                ) {
                    ui.artwork?.let {
                        AsyncImage(coverRequest(it), null, contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        ui.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        ui.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = LektorColors.TextDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (!ui.isPlaying) {
                    IconButton(onClick = onHide) {
                        Icon(Icons.Rounded.ExpandMore, "Schowaj odtwarzacz", tint = LektorColors.TextDim)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            // Listened + ready ahead: the player's own buffer or what is downloaded, whichever reaches further.
            val listened = if (ui.durationMs > 0) ui.positionMs.toFloat() / ui.durationMs else 0f
            val buffered = if (ui.durationMs > 0) ui.bufferedMs.toFloat() / ui.durationMs else 0f
            val downloaded = Library.find(ui.mediaId)?.let { Offline.readyFraction(it) } ?: 0f
            val bookmarks by Bookmarks.all.collectAsStateWithLifecycle()
            val marks = if (ui.durationMs > 0) {
                bookmarks.filter { it.bookId == ui.mediaId }.map { it.positionMs.toFloat() / ui.durationMs }
            } else {
                emptyList()
            }
            LayeredProgress(listened, maxOf(buffered, downloaded), marks)
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(formatTime(ui.positionMs), style = MaterialTheme.typography.labelSmall, color = LektorColors.TextDim)
                Spacer(Modifier.weight(1f))
                Text(formatTime(ui.durationMs), style = MaterialTheme.typography.labelSmall, color = LektorColors.TextDim)
            }
            // Bigger jumps for audiobooks: −15 / −5 / +5 / +15 minutes.
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                listOf(-15, -5, 5, 15).forEach { minutes ->
                    JumpButton(minutes) { controller?.jumpMinutes(minutes) }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { controller?.setPlaybackSpeed(nextSpeed(ui.speed)) }) {
                    Text(speedLabel(ui.speed), color = LektorColors.Accent, style = MaterialTheme.typography.titleSmall)
                }
                IconButton(onClick = { controller?.seekBack() }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.Replay, "Cofnij 15 s", modifier = Modifier.size(32.dp))
                }
                FilledIconButton(
                    onClick = { controller?.run { if (isPlaying) pause() else play() } },
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = LektorColors.Accent,
                        contentColor = LektorColors.OnAccent,
                    ),
                    modifier = Modifier.size(64.dp),
                ) {
                    Icon(
                        if (ui.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (ui.isPlaying) "Pauza" else "Graj",
                        modifier = Modifier.size(36.dp),
                    )
                }
                IconButton(onClick = { controller?.seekForward() }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.Forward30, "Do przodu 30 s", modifier = Modifier.size(32.dp))
                }
                // The card's button shows the recap's progress; this one stays as it is (a press meanwhile only ticks).
                IconButton(onClick = { controller?.sendCustomCommand(PlaybackService.CMD_RECAP, Bundle.EMPTY) }) {
                    Icon(Icons.Rounded.History, "Przypomnij, co było", tint = LektorColors.TextDim)
                }
                // Bookmark here: the service answers with "Zakładka 1:23:45", shown as a short toast.
                IconButton(onClick = {
                    val c = controller ?: return@IconButton
                    val result = c.sendCustomCommand(PlaybackService.CMD_BOOKMARK, Bundle.EMPTY)
                    result.addListener({
                        val text = runCatching { result.get().extras.getString(PlaybackService.EXTRA_TEXT) }.getOrNull()
                        if (text != null) Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                    }, ContextCompat.getMainExecutor(context))
                }) {
                    Icon(Icons.Rounded.BookmarkAdd, "Dodaj zakładkę", tint = LektorColors.TextDim)
                }
            }
        }
    }
}

/** "−5 min" / "+15 min" pill. */
@Composable
private fun JumpButton(minutes: Int, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = LektorColors.SurfaceHigh,
    ) {
        Text(
            (if (minutes < 0) "−" else "+") + "${kotlin.math.abs(minutes)} min",
            style = MaterialTheme.typography.labelLarge,
            color = LektorColors.Text,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** Jumps by whole minutes, kept inside the recording. */
private fun MediaController.jumpMinutes(minutes: Int) {
    val target = currentPosition + minutes * 60_000L
    val end = if (duration == C.TIME_UNSET) Long.MAX_VALUE else (duration - 5_000L).coerceAtLeast(0)
    seekTo(target.coerceIn(0, end))
}

private fun MediaController.toUi(): PlayerUi? {
    val item = currentMediaItem ?: return null
    return PlayerUi(
        mediaId = item.mediaId,
        title = mediaMetadata.title?.toString().orEmpty(),
        subtitle = mediaMetadata.artist?.toString().orEmpty(),
        artwork = mediaMetadata.artworkUri,
        isPlaying = isPlaying,
        positionMs = currentPosition,
        durationMs = if (duration == C.TIME_UNSET) 0L else duration,
        bufferedMs = bufferedPosition,
        speed = playbackParameters.speed,
    )
}

/** The service resolves the id (YouTube stream URL, saved position). */
private fun MediaController.playId(id: String) {
    setMediaItem(MediaItem.Builder().setMediaId(id).build())
    prepare()
    play()
}

private fun nextSpeed(current: Float): Float {
    val index = SPEEDS.indices.minBy { kotlin.math.abs(SPEEDS[it] - current) }
    return SPEEDS[(index + 1) % SPEEDS.size]
}

private fun speedLabel(speed: Float): String =
    "%.2f".format(speed).trimEnd('0').trimEnd('.', ',') + "×"

private fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
/**
 * Cover image request with a fixed size: Coil can then read its memory cache on the very first frame.
 * Without it the size comes from layout, so every tab switch showed one frame of empty covers (a blink).
 */
@Composable
private fun coverRequest(data: Any?): ImageRequest {
    val context = LocalContext.current
    return remember(data) {
        ImageRequest.Builder(context)
            .data(data)
            .size(320, 180)
            .crossfade(false)
            .build()
    }
}
