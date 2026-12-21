package pl.caraudio.lektor

import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Bundle
import android.content.Intent
import android.view.KeyEvent
import androidx.core.content.IntentCompat
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import pl.caraudio.lektor.books.BookAudio
import pl.caraudio.lektor.books.OwnBooks
import pl.caraudio.lektor.books.RoutingDataSource
import pl.caraudio.lektor.books.SystemVoice
import pl.caraudio.lektor.books.GoogleTts
import pl.caraudio.lektor.books.VoiceStore
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Serves the browse tree (Moja lista / Wyniki), search and the player to Android Auto,
 * the phone UI, the notification and the lock screen.
 */
class PlaybackService : MediaLibraryService() {

    companion object {
        const val ROOT = "root"
        const val MY_LIST = "my_list"
        const val RESULTS = "results"

        /** Fourth car tab: own books ("Książki"), read by Piper. */
        const val OWN_BOOKS = "own_books"

        /** Folder with one folder per playlist, reached from a tile on Moja lista (no tab of its own). */
        const val PLAYLISTS = "playlists"
        const val PLAYLIST_PREFIX = "playlist:"

        /** "Zakładki" tile on Moja lista: books with bookmarks, each a folder of its bookmarks. */
        const val BOOKMARKS = "bookmarks"
        const val BOOKMARK_BOOK_PREFIX = "bookmarks:"

        /** Player button (car and phone): bookmark the place being listened to; the label comes back in [EXTRA_TEXT]. */
        const val ACTION_BOOKMARK = "pl.caraudio.lektor.BOOKMARK"
        val CMD_BOOKMARK = SessionCommand(ACTION_BOOKMARK, Bundle.EMPTY)

        /** Phone: play book [EXTRA_ID] from bookmark [EXTRA_POSITION]. */
        const val ACTION_PLAY_BOOKMARK = "pl.caraudio.lektor.PLAY_BOOKMARK"
        const val EXTRA_POSITION = "position"
        val CMD_PLAY_BOOKMARK = SessionCommand(ACTION_PLAY_BOOKMARK, Bundle.EMPTY)

        /** Car chat player button: switch the chat model (basic / better); only its label changes. */
        const val ACTION_CHAT_MODEL = "pl.caraudio.lektor.CHAT_MODEL"
        val CMD_CHAT_MODEL = SessionCommand(ACTION_CHAT_MODEL, Bundle.EMPTY)

        /** Settings: reading voice for own books ([EXTRA_VOICE] = VoiceStore id). */
        const val ACTION_BOOK_VOICE = "pl.caraudio.lektor.BOOK_VOICE"
        val CMD_BOOK_VOICE = SessionCommand(ACTION_BOOK_VOICE, Bundle.EMPTY)
        const val EXTRA_VOICE = "voice"
        /** With [ACTION_BOOK_VOICE]: engine voice ("" = default) and pace of the system reader. */
        const val EXTRA_SYSTEM_VOICE = "system_voice"
        const val EXTRA_SYSTEM_RATE = "system_rate"
        const val EXTRA_GOOGLE_VOICE = "google_voice"
        const val EXTRA_GOOGLE_RATE = "google_rate"
        const val EXTRA_PIPER_RATE = "piper_rate"

        /** Short phrases that end a chat conversation. */
        private val CHAT_END = Regex("^\\s*((ok|okej|okay|dobra|dobrze|super|no)[,.!]?\\s+)?(dzięki|dziękuję|dzieki|dziekuje|koniec|wystarczy|to wszystko|zakończ|zakoncz|na razie)\\b", RegexOption.IGNORE_CASE)

        /** Session extra with the voice phase (IDLE / LISTEN / THINK / SPEAK), read by the phone UI. */
        /** Car player buttons: jump back / forward by 5 or 15 minutes (one action each, Android Auto keys them by action). */
        val JUMP_COMMANDS = listOf(-5, 5, -15, 15).associateWith { minutes ->
            SessionCommand("pl.caraudio.lektor.JUMP_${if (minutes < 0) "BACK" else "FWD"}_${kotlin.math.abs(minutes)}", Bundle.EMPTY)
        }

        const val EXTRA_PHASE = "phase"
        const val EXTRA_RECAP_ID = "recap_id"

        /** Silent item on the car's player screen during a voice turn ("Słucham…", "Myślę…"). */
        const val VOICE_STATUS_ID = "voice:status"

        /** Heading over "Mów" and "Playlisty" at the top of Moja lista in the car. */
        const val SHORTCUTS_GROUP = "Skróty"

        /**
         * Playable pseudo-item on top of "Wyniki": our own Polish voice search.
         * Android Auto's magnifier goes through Google Assistant with its own language,
         * which garbles Polish queries.
         */
        const val TALK_ID = "action:talk"

        /** "Czat" tab: free conversation with the AI, without searching or playing. */
        const val CHAT = "chat"
        const val CHAT_ID = "action:chat"
        const val CHAT_THINK_ID = "action:chat-think"

        /** Folder ids of chat "rooms" (see enterRoom). */
        const val ROOM_PREFIX = "chatroom:"

        /**
         * Off: tested 2026-10-20, opening a folder gives no "while in use" mic access (SecurityException on
         * the mic service), only playback commands and media buttons do. Kept for a later try.
         */
        const val CHAT_ROOMS = false
        const val CHAT_SPEAK_ID = "action:chat-speak"
        const val CHAT_PREFIX = "chat:"

        /** Voice item on top of Moja lista: play / filter / remove by voice, numbers = visible list. */
        const val MY_LIST_TALK_ID = "action:mylist"

        /** Phone: which list is on screen ("my_list" / "results"); reply extra: did Wyniki change. */
        const val EXTRA_LIST = "list"
        const val EXTRA_SHOWN = "shown"
        const val ACTION_CHAT = "pl.caraudio.lektor.CHAT"
        val CMD_CHAT = SessionCommand(ACTION_CHAT, Bundle.EMPTY)

        const val ACTION_TALK = "pl.caraudio.lektor.TALK"
        const val ACTION_MIC_TEST = "pl.caraudio.lektor.MIC_TEST"

        /** Phone: send a typed/spoken request to the assistant; text in [EXTRA_TEXT], reply comes back in it. */
        const val ACTION_ASK = "pl.caraudio.lektor.ASK"
        const val EXTRA_TEXT = "text"

        /** Phone paused playback to listen; resume it when the request did not start something else. */
        const val EXTRA_WAS_PLAYING = "was_playing"

        /** Chat question spoken on the phone: after the answer the service listens on, as in the car. */
        const val EXTRA_FROM_VOICE = "from_voice"
        val CMD_ASK = SessionCommand(ACTION_ASK, Bundle.EMPTY)

        /** Media ids of spoken AI replies. */
        const val REPLY_PREFIX = "ai:"
        const val ACTION_SAVE = "pl.caraudio.lektor.SAVE"
        const val ACTION_SPEED = "pl.caraudio.lektor.SPEED"
        val CMD_TALK = SessionCommand(ACTION_TALK, Bundle.EMPTY)
        val CMD_MIC_TEST = SessionCommand(ACTION_MIC_TEST, Bundle.EMPTY)
        val CMD_SAVE = SessionCommand(ACTION_SAVE, Bundle.EMPTY)
        val CMD_SPEED = SessionCommand(ACTION_SPEED, Bundle.EMPTY)

        /** "Przypomnij": spoiler-free reminder of the current book, or of book [EXTRA_ID]. */
        const val ACTION_RECAP = "pl.caraudio.lektor.RECAP"
        const val EXTRA_ID = "id"
        val CMD_RECAP = SessionCommand(ACTION_RECAP, Bundle.EMPTY)

        /** Phone ⬇ on a card: download the whole book [EXTRA_ID], or with [EXTRA_REMOVE] delete it. */
        const val ACTION_DOWNLOAD = "pl.caraudio.lektor.DOWNLOAD"
        const val EXTRA_REMOVE = "remove"
        val CMD_DOWNLOAD = SessionCommand(ACTION_DOWNLOAD, Bundle.EMPTY)

        private const val TAG = "Lektor"
        private const val ANDROID_AUTO_PACKAGE = "com.google.android.projection.gearhead"
        private const val RECAP_OFFER_AFTER_DAYS = 3
        private val SPEEDS = floatArrayOf(1.0f, 1.25f, 1.5f, 1.75f)
        private const val SAVE_POSITION_EVERY_MS = 5_000L
    }

    private lateinit var player: ExoPlayer
    private lateinit var session: MediaLibrarySession
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val recordingThread = Executors.newSingleThreadExecutor()

    private lateinit var voice: VoiceInput
    private var voiceStatus = "Po sygnale powiedz, czego szukasz"
    private var pendingVoice: SettableFuture<MutableList<MediaItem>>? = null
    private var followUpAfterReply = false

    /**
     * What was playing before a voice request interrupted it; it comes back (at its saved position)
     * when the request ends without starting something else.
     */
    private var previousId: String? = null

    /** What the next spoken words are for: the search assistant or the free chat. */
    private enum class VoiceMode { ASSISTANT, CHAT, MY_LIST }
    private var myListStatus = "Po sygnale: „graj dwójkę”, „filtruj kryminały”, „pokaż wszystko”"

    /** Whether the last request replaced Wyniki (the phone then switches to that tab). */
    private var lastShown = false

    /** Book for which "Przypomnieć, co było?" was just asked (after a long break, in the car). */
    private var pendingRecapOffer: String? = null
    private val YES = Regex("(?i)\\b(tak|przypomnij|dobra|poproszę|proszę|chętnie|jasne|okej|ok)\\b")

    /** Item waiting for "tak" after "Czy na pewno skasować …?" (and which list it is on). */
    private var pendingRemove: Pair<String, Assistant.ListContext>? = null

    /** Book whose bookmarks all go after "tak" to "Usunąć wszystkie zakładki…?". */
    private var pendingBookmarkClear: String? = null
    private val CONFIRM = Regex("(?i)^\\s*(tak|tak tak|tak usuń|tak skasuj|potwierdzam)\\b")

    /** First few words of a long YouTube title, enough to recognise it when spoken. */
    private fun shortTitle(title: String): String =
        title.split(Regex("[|\\-–—]")).first().trim().split(" ").take(6).joinToString(" ")
    private var tagging = false
    private var voiceMode = VoiceMode.ASSISTANT
    private var chatStatus = "Po sygnale zadaj pytanie"
    private lateinit var speech: Speech

    override fun onCreate() {
        super.onCreate()
        Library.init(this)
        Positions.init(this)
        Tags.init(this)
        Playlists.init(this)
        Bookmarks.init(this)
        Settings.init(this)
        Diag.init(this)
        voice = VoiceInput(this, CarVoiceListener())
        speech = Speech(this)

        // Everything played or downloaded lands in one on-device cache, so books also play without coverage.
        MediaCache.init(this)
        Offline.init(this)
        // Own books ("lektorbook://") are read aloud live by Piper; everything else goes through the cache.
        OwnBooks.init(this)
        GoogleTts.init(this)
        scope.launch(Dispatchers.IO) { if (Settings.bookVoice == GoogleTts.ID) GoogleTts.refreshAll() }
        BookAudio.init(this)
        VoiceStore.refresh(this)
        val dataSource = RoutingDataSource.Factory(MediaCache.dataSourceFactory())

        // Download ahead as set in Settings ("Zapas w przód"); time wins over the default size cap.
        val bufferMs = Settings.bufferMinutes * 60_000
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(bufferMs, bufferMs, 2_500, 5_000)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSource))
            .setLoadControl(loadControl)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus= */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(15_000)
            .setSeekForwardIncrementMs(30_000)
            .build()
        // Audio only: some fairy tales come as MP4 with picture; never decode the video track.
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, true)
            .build()
        player.addListener(PositionKeeper())
        publishOwnBookPlayhead()
        // The reader's pitch (Settings, "Ton"): follows a change at once.
        scope.launch { Settings.bookPitchFlow.collect { applyBookPitch() } }

        session = MediaLibrarySession.Builder(this, WheelButtonsPlayer(player), Callback())
            .setCustomLayout(customLayout())
            .build()

        // Keep the car screen in sync with list changes made anywhere.
        scope.launch {
            var previousIds: Set<String>? = null
            Library.myList.collect { list ->
                session.notifyChildrenChanged(MY_LIST, list.size + 1, null)
                describeMissing()
                // Removed from Moja lista: everything downloaded for it goes (unless it is playing right now).
                val ids = list.map { it.id }.toSet()
                val removed = (previousIds.orEmpty() - ids) + Offline.wholeIds().filterNot { it in ids }
                removed.filter { it != player.currentMediaItem?.mediaId }.forEach { Offline.forget(it) }
                previousIds = ids
            }
        }
        scope.launch {
            Offline.changes.collect { session.notifyChildrenChanged(MY_LIST, Library.visibleMyList().size + 1, null) }
        }
        // Download ahead for the books being listened to (Wi-Fi), plus pending whole-book downloads.
        scope.launch {
            delay(30_000)
            while (isActive) {
                runCatching { Offline.autoTick(this@PlaybackService) }.onFailure { Log.w(TAG, "Auto download failed", it) }
                delay(10 * 60_000L)
            }
        }
        scope.launch {
            Library.myListFilter.collect {
                session.notifyChildrenChanged(MY_LIST, Library.visibleMyList().size + 1, null)
            }
        }
        scope.launch {
            Library.playlist.collect {
                session.notifyChildrenChanged(MY_LIST, Library.visibleMyList().size + 1, null)
            }
        }
        scope.launch {
            combine(Playlists.all, Library.myList) { _, _ -> }.collect {
                notifyPlaylists()
                session.notifyChildrenChanged(MY_LIST, Library.visibleMyList().size + 2, null)
            }
        }
        scope.launch {
            Bookmarks.all.collect { notifyBookmarks() }
        }
        scope.launch {
            // Progress counts only roughly (like the phone list), so the car list is not redrawn every few seconds.
            val progress = Positions.changes.map { it / 12 }.distinctUntilChanged()
            // Google readiness in whole tens of percent, for "Google 40%" / "gotowa offline".
            val google = GoogleTts.ready.map { m -> m.mapValues { (it.value * 10).toInt() } }.distinctUntilChanged()
            combine(OwnBooks.entries, VoiceStore.states, progress, google) { books, _, _, _ -> books.size }.collect {
                session.notifyChildrenChanged(OWN_BOOKS, it + 1, null)
            }
        }
        scope.launch {
            Library.results.collect { session.notifyChildrenChanged(RESULTS, it.size + 1, null) }
        }
        scope.launch {
            ChatLog.messages.collect { session.notifyChildrenChanged(CHAT, it.size + 1, null) }
        }
        scope.launch {
            while (isActive) {
                delay(SAVE_POSITION_EVERY_MS)
                if (player.isPlaying) savePosition()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession = session

    override fun onDestroy() {
        savePosition()
        bargeIn.stop()
        scope.cancel()
        BookAudio.release()
        voice.destroy()
        speech.shutdown()
        recordingThread.shutdown()
        session.release()
        player.release()
        super.onDestroy()
    }

    private inner class Callback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(CMD_TALK)
                .add(CMD_MIC_TEST)
                .add(CMD_ASK)
                .add(CMD_CHAT)
                .add(CMD_SAVE)
                .add(CMD_SPEED)
                .add(CMD_RECAP)
                .add(CMD_DOWNLOAD)
                .add(CMD_BOOKMARK)
                .add(CMD_PLAY_BOOKMARK)
                .add(CMD_CHAT_MODEL)
                .add(CMD_BOOK_VOICE)
                .apply { JUMP_COMMANDS.values.forEach { add(it) } }
                .build()
            Diag.log("Controller connected: ${controller.packageName}")
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        /**
         * Hardware media keys (steering wheel, headset) arrive here first. "Previous" and "rewind"
         * start listening right here, so it does not depend on how the car maps them to player calls.
         */
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                ?: return false
            Diag.log(
                "Media key ${KeyEvent.keyCodeToString(key.keyCode)} ${if (key.action == KeyEvent.ACTION_DOWN) "down" else "up"}" +
                    " repeat=${key.repeatCount} from ${controllerInfo.packageName}"
            )
            if (key.keyCode != KeyEvent.KEYCODE_MEDIA_PREVIOUS && key.keyCode != KeyEvent.KEYCODE_MEDIA_REWIND) return false
            if (key.action == KeyEvent.ACTION_DOWN && key.repeatCount == 0) listenFromButton()
            return true
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == ACTION_ASK || customCommand.customAction == ACTION_CHAT) {
                val result = SettableFuture.create<SessionResult>()
                val text = args.getString(EXTRA_TEXT).orEmpty()
                val chat = customCommand.customAction == ACTION_CHAT
                capturePrevious(args.getBoolean(EXTRA_WAS_PLAYING) || player.isPlaying)
                scope.launch {
                    val context = if (args.getString(EXTRA_LIST) == MY_LIST) {
                        Assistant.ListContext.MY_LIST
                    } else {
                        Assistant.ListContext.RESULTS
                    }
                    val (items, reply) = if (chat) {
                        chatRespond(text, fromVoice = args.getBoolean(EXTRA_FROM_VOICE))
                    } else {
                        respond(text, fromVoice = false, context)
                    }
                    finish(items)
                    result.set(
                        SessionResult(
                            SessionResult.RESULT_SUCCESS,
                            Bundle().apply {
                                putString(EXTRA_TEXT, reply)
                                putBoolean(EXTRA_SHOWN, lastShown)
                            },
                        )
                    )
                }
                return result
            }
            if (customCommand.customAction == ACTION_BOOKMARK) {
                val mark = bookmarkFromButton()
                return Futures.immediateFuture(
                    SessionResult(
                        SessionResult.RESULT_SUCCESS,
                        Bundle().apply {
                            putString(EXTRA_TEXT, mark?.let { "Zakładka ${clockLabel(it.positionMs)}" } ?: "Nic teraz nie gra")
                        },
                    )
                )
            }
            when (customCommand.customAction) {
                ACTION_PLAY_BOOKMARK -> args.getString(EXTRA_ID)?.let { id -> playFrom(id, args.getLong(EXTRA_POSITION)) }
                ACTION_CHAT_MODEL -> switchChatModel()
                ACTION_BOOK_VOICE -> args.getString(EXTRA_VOICE)?.let { v ->
                    val systemVoice = if (args.containsKey(EXTRA_SYSTEM_VOICE)) args.getString(EXTRA_SYSTEM_VOICE)?.ifEmpty { null } else Settings.systemVoiceName
                    val systemRate = args.getFloat(EXTRA_SYSTEM_RATE, Settings.systemVoiceRate)
                    val googleVoice = args.getString(EXTRA_GOOGLE_VOICE) ?: Settings.googleVoice
                    val googleRate = args.getFloat(EXTRA_GOOGLE_RATE, Settings.googleRate)
                    val piperRate = args.getFloat(EXTRA_PIPER_RATE, Settings.piperRate)
                    scope.launch { switchBookVoice(v, systemVoice, systemRate, googleVoice, googleRate, piperRate) }
                }
                // During a conversation the mic button continues it (interrupting the answer); otherwise a search.
                ACTION_TALK -> requestListen(if (voiceOnScreen()) voiceMode else VoiceMode.ASSISTANT, "Mic button")
                ACTION_MIC_TEST -> playWhenFound(record())
                ACTION_SAVE -> player.currentMediaItem?.mediaId?.let { Library.moveToMyList(it) }
                ACTION_SPEED -> nextSpeed()
                ACTION_RECAP -> recapFromButton(args.getString(EXTRA_ID))
                in JUMP_COMMANDS.values.map { it.customAction } -> {
                    val minutes = JUMP_COMMANDS.entries.first { it.value.customAction == customCommand.customAction }.key
                    jumpMinutes(minutes)
                }
                ACTION_DOWNLOAD -> args.getString(EXTRA_ID)?.let { id ->
                    if (args.getBoolean(EXTRA_REMOVE)) {
                        Offline.forget(id)
                    } else {
                        Offline.setWantsWhole(id, true)
                        Library.find(id)?.let { entry -> scope.launch { Offline.downloadWhole(entry) } }
                    }
                }
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(
                LibraryResult.ofItem(
                    folder(ROOT, getString(R.string.app_name)),
                    LibraryParams.Builder().setExtras(AutoHints.rootExtras()).build(),
                )
            )

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val entry = Library.find(mediaId)
                ?: return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
            return Futures.immediateFuture(LibraryResult.ofItem(playable(entry, null), null))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val children = when (parentId) {
                // Same tabs as the phone: Moja lista, Szukaj, Czat, Książki (Android Auto shows up to 4).
                ROOT -> listOf(
                    folder(MY_LIST, getString(R.string.tab_my_list), AutoHints.GRID),
                    folder(RESULTS, getString(R.string.tab_results)),
                    folder(OWN_BOOKS, getString(R.string.tab_own_books)),
                    folder(CHAT, getString(R.string.tab_chat), AutoHints.GRID),
                )
                OWN_BOOKS -> ownBookItems()
                MY_LIST -> listOf(myListTalkItem(), playlistsTile(), bookmarksTile()) + myListItems()
                PLAYLISTS -> playlistFolders()
                BOOKMARKS -> bookmarkBooks()
                RESULTS -> listOf(talkItem()) + numberedResults()
                CHAT -> phaseTiles(inRoom = false) + ChatLog.messages.value.mapNotNull { chatItem(it, inList = true) }
                else -> if (parentId.startsWith(PLAYLIST_PREFIX)) {
                    playlistItems(parentId.removePrefix(PLAYLIST_PREFIX))
                } else if (parentId.startsWith(BOOKMARK_BOOK_PREFIX)) {
                    bookmarkItems(parentId.removePrefix(BOOKMARK_BOOK_PREFIX))
                } else if (parentId.startsWith(ROOM_PREFIX)) {
                    enterRoom(parentId)
                    phaseTiles(inRoom = true)
                } else {
                    return Futures.immediateFuture(LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE))
                }
            }
            return Futures.immediateFuture(LibraryResult.ofItemList(children, params))
        }

        /** Search from the car's magnifier: results land in "Wyniki" as well. */
        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> {
            Log.i(TAG, "Android Auto search query: \"$query\"")
            scope.launch {
                val found = searchYouTube(query)
                session.notifySearchResultChanged(browser, query, found.size, params)
            }
            return Futures.immediateFuture(LibraryResult.ofVoid())
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            Futures.immediateFuture(LibraryResult.ofItemList(numberedResults(), params))

        /**
         * "Play" with nothing loaded (car started, phone rebooted, app killed): continue the book
         * listened to most recently, from where it was left.
         */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
            val id = Positions.lastUnfinished()
            if (id == null) {
                Diag.log("Resumption by ${controller.packageName}: nothing to continue")
                future.setException(UnsupportedOperationException("Nothing to resume"))
                return future
            }
            scope.launch {
                val item = runCatching { resolveOne(MediaItem.Builder().setMediaId(id).build()) }.getOrNull()
                if (item == null) {
                    Diag.log("Resumption of $id failed: not resolved")
                    future.setException(IllegalStateException("Cannot resolve $id"))
                } else {
                    val position = Positions.get(id)
                    Diag.log("Resumption: play $id from ${position / 1000}s by ${controller.packageName}")
                    future.set(MediaSession.MediaItemsWithStartPosition(listOf(item), 0, position))
                }
            }
            return future
        }

        /** Controllers (Android Auto too) send only media ids or a voice query; resolve them to playable items. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            voiceModeFor(mediaItems)?.let { return Futures.immediateFuture(mutableListOf(startVoiceTurn(it))) }
            return resolve(mediaItems)
        }

        /** Same as adding, plus: start where the listener stopped last time. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val mode = voiceModeFor(mediaItems)
            // A lamp ("Myślę" / "Odpowiadam") tapped during a conversation: keep what is going on.
            val lamp = mediaItems.any { it.mediaId == CHAT_THINK_ID || it.mediaId == CHAT_SPEAK_ID }
            val current = player.currentMediaItem
            if (lamp && chatPhase != Phase.IDLE && current != null) {
                return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(listOf(current), 0, player.currentPosition))
            }
            if (mode != null) {
                // Answer the car at once with a "Słucham…" screen: holding the request until the AI is done
                // left Android Auto showing "Getting your selection" for 15 s, and drivers tapped again.
                return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(listOf(startVoiceTurn(mode)), 0, 0))
            }
            // A bookmark tapped in the car: its book, from that place.
            mediaItems.singleOrNull()?.mediaId?.let(Bookmarks::parseMediaId)?.let { (bookId, position) ->
                Diag.log("Bookmark: play $bookId from ${position / 1000}s by ${controller.packageName}")
                moveSavedPosition(bookId, position)
                return Futures.transform(
                    resolve(listOf(MediaItem.Builder().setMediaId(bookId).build())),
                    { items -> MediaSession.MediaItemsWithStartPosition(items!!, 0, position) },
                    MoreExecutors.directExecutor(),
                )
            }
            recapOfferAfterBreak(mediaItems, controller)?.let { return it }
            return Futures.transform(
                resolve(mediaItems),
                { items ->
                    val list = items!!
                    val index = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, maxOf(0, list.size - 1))
                    val position = if (startPositionMs == C.TIME_UNSET && list.isNotEmpty()) {
                        Positions.get(list[index].mediaId)
                    } else {
                        startPositionMs
                    }
                    list.getOrNull(index)?.let {
                        Diag.log("Play ${it.mediaId} from ${position / 1000}s (asked ${if (startPositionMs == C.TIME_UNSET) "-" else "${startPositionMs / 1000}s"}) by ${controller.packageName}")
                    }
                    MediaSession.MediaItemsWithStartPosition(list, index, position)
                },
                MoreExecutors.directExecutor(),
            )
        }
    }

    /**
     * "Previous track" on the steering wheel (or Bluetooth headset) starts listening instead:
     * one press, then speak. For audiobooks "previous" has no use; rewinding is "cofnij" by voice.
     * The wheel's voice button always opens Google Assistant and cannot be taken over.
     */
    private inner class WheelButtonsPlayer(player: Player) : ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()

        override fun isCommandAvailable(command: Int): Boolean =
            command == Player.COMMAND_SEEK_TO_PREVIOUS ||
                command == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM ||
                super.isCommandAvailable(command)

        override fun seekToPrevious() {
            Diag.log("Player: seekToPrevious")
            listenFromButton()
        }

        override fun seekToPreviousMediaItem() {
            Diag.log("Player: seekToPreviousMediaItem")
            listenFromButton()
        }

        /**
         * ⏸ while an AI answer (recap, chat, reply) is being read: cut it short and go straight back to
         * the book it interrupted, at its place. Pausing a book stays a plain pause.
         */
        override fun pause() {
            val id = currentMediaItem?.mediaId
            // (Not while still listening / thinking: that turn finishes on its own.)
            if (id != null && !voiceTurnActive && (id.startsWith(REPLY_PREFIX) || id.startsWith(CHAT_PREFIX) || id == VOICE_STATUS_ID)) {
                Diag.log("Pause during an answer: back to the book")
                stopAnswer()
                return
            }
            super.pause()
        }

        // Logged only, to see what a car sends for its buttons.
        override fun seekBack() {
            Diag.log("Player: seekBack")
            super.seekBack()
        }

        override fun seekToNext() {
            Diag.log("Player: seekToNext")
            super.seekToNext()
        }
    }

    /**
     * A tap on "Zapytaj AI" / "Szukaj głosem" / "Mów" in the car: starts the turn in the background and
     * returns the status item the car shows meanwhile. A second tap during a turn starts nothing new.
     */
    private fun startVoiceTurn(mode: VoiceMode): MediaItem {
        if (aiBusy()) {
            busyPress("Voice tap")
            return statusItem(lastStatusTitle, lastStatusSubtitle, chatPhase)
        }
        playWhenFound(listenTurn(mode))
        return statusItem("Słucham… mów teraz", modeLabel(mode), Phase.LISTEN)
    }

    /** Name of the item to tap in the car for this mode. */
    private fun modeAction(mode: VoiceMode) = when (mode) {
        VoiceMode.CHAT -> "Zapytaj AI"
        VoiceMode.MY_LIST -> "Mów"
        VoiceMode.ASSISTANT -> "Szukaj głosem"
    }

    private fun modeLabel(mode: VoiceMode) = when (mode) {
        // The car shows the ⇄ model button as an icon only, so the model's name goes under the status.
        VoiceMode.CHAT -> "Czat z AI · ${Settings.chatModel}"
        VoiceMode.MY_LIST -> "Moja lista"
        VoiceMode.ASSISTANT -> "Szukaj"
    }

    private var voiceTurnActive = false

    /** Book whose recap is running (null otherwise). */
    private var recapTarget: String? = null
    private var recapJob: kotlinx.coroutines.Job? = null

    /** This turn listens on after an answer (not started by a press): silence just ends the dialog. */
    private var followUpTurn = false
    private var lastStatusTitle = ""
    private var lastStatusSubtitle = ""

    /** Phase of a voice turn / chat conversation, lit on the Czat tiles and on the player's cover. */
    private enum class Phase(val cover: String) {
        // The player screen changes with the phase: one big picture each (green mic, orange hourglass, blue speaker).
        IDLE("tile_listen_off"), LISTEN("tile_listen_on"), THINK("tile_think_on"), SPEAK("tile_speak_on")
    }

    private var chatPhase = Phase.IDLE

    /**
     * The one "AI is busy" state for every voice entry point (Słucham, ⏮, Szukaj głosem, Przypomnij):
     * LISTEN and THINK block new requests, SPEAK can be interrupted by Słucham / ⏮. Published to the
     * phone (session extras), the car (buttons) and a heads-up notification.
     */
    private fun setPhase(phase: Phase) {
        if (chatPhase == phase) return
        chatPhase = phase
        if (phase != Phase.SPEAK) bargeIn.stop()
        notifyRoom()
        publishPhase()
    }

    private var phaseWatchdog: kotlinx.coroutines.Job? = null

    private fun publishPhase() {
        if (!::session.isInitialized) return
        if (chatPhase == Phase.IDLE) recapTarget = null
        session.setSessionExtras(Bundle().apply {
            putString(EXTRA_PHASE, chatPhase.name)
            // Which book's "Przypomnij" was pressed: only that button shows the phase on the phone.
            recapTarget?.let { putString(EXTRA_RECAP_ID, it) }
        })
        session.setCustomLayout(customLayout())
        // Safety net: an AI that never answers must not leave the buttons blocked.
        phaseWatchdog?.cancel()
        val limit = when (chatPhase) {
            Phase.LISTEN, Phase.THINK -> 45_000L
            Phase.SPEAK -> 10 * 60_000L
            Phase.IDLE -> return
        }
        phaseWatchdog = scope.launch {
            delay(limit)
            Diag.log("Voice phase ${chatPhase.name} timed out")
            voiceTurnActive = false
            endConversation()
        }
    }

    /** A press while the AI is busy: a short tick, nothing new starts. */
    private fun busyPress(what: String) {
        Diag.log("$what ignored: busy (${chatPhase.name})")
        VoiceFeedback.play(VoiceFeedback.Sound.BUSY)
    }

    /** Listening or thinking: no new request may start (an answer being read can be interrupted). */
    private fun aiBusy() = voiceTurnActive || pendingVoice != null || chatPhase == Phase.LISTEN || chatPhase == Phase.THINK

    private fun notifyRoom() {
        if (!::session.isInitialized) return
        session.notifyChildrenChanged(CHAT, ChatLog.messages.value.size + 3, null)
        activeRoom?.let { session.notifyChildrenChanged(it, 3, null) }
    }

    /** Experiment: talking over a chat answer cuts it off (see [BargeIn]). */
    private val bargeIn = BargeIn { scope.launch { onBargeIn() } }

    /** A chat answer starts and the conversation goes on after it: listen for the driver talking over it. */
    private fun startBargeIn() {
        if (!Settings.bargeIn || voiceMode != VoiceMode.CHAT || !followUpAfterReply || bargeIn.isRunning) return
        scope.launch {
            // The mic from the background needs the microphone service (it stays up in a car chat).
            val fgs = if (MicService.running) "OK" else withContext(Dispatchers.IO) { MicService.startAndWait(this@PlaybackService) }
            if (fgs != "OK") {
                Diag.log("Barge-in: no mic service ($fgs)")
                return@launch
            }
            if (chatPhase == Phase.SPEAK && followUpAfterReply) bargeIn.start()
        }
    }

    private fun onBargeIn() {
        if (chatPhase != Phase.SPEAK || voiceMode != VoiceMode.CHAT) return
        bargeIn.stop()
        Diag.log("Barge-in: answer cut off, listening")
        followUpAfterReply = false
        listenWithStatus(VoiceMode.CHAT, quick = true)
        // Silence after a false alarm just ends the dialog, as after a normal answer.
        followUpTurn = true
    }

    /** The conversation is over: mic service off, all lamps off. */
    private fun endConversation() {
        followUpAfterReply = false
        roomMode = false
        if (MicService.running) MicService.stop(this)
        setPhase(Phase.IDLE)
    }

    /**
     * "Conversation room": the three tiles are folders, so tapping them keeps the car on this grid
     * (a playable tap always jumps to the player screen). Opening a room with a new id starts a turn;
     * Android Auto reloading the same room (phase changes) only redraws it. Answers play in the
     * background, under the grid.
     */
    private var roomCounter = 0
    private var activeRoom: String? = null
    private var roomMode = false
    private var roomHeard = ""
    private var roomAnswer = ""

    private fun nextRoomId() = "$ROOM_PREFIX$roomCounter"

    /** Android Auto opened room [id]: the first time, start listening (or interrupt the answer). */
    private fun enterRoom(id: String) {
        if (id == activeRoom) return
        activeRoom = id
        roomCounter++
        Diag.log("Chat room $id opened: listen")
        if (voiceTurnActive) return
        roomMode = true
        roomHeard = ""
        roomAnswer = ""
        playWhenFound(listenTurn(VoiceMode.CHAT))
    }

    /** Czat tab and the room: Słucham / Myślę / Odpowiadam, the active one lit, details as subtitles. */
    private fun phaseTiles(inRoom: Boolean): List<MediaItem> {
        fun tile(id: String, title: String, phase: Phase, art: String, subtitle: String?) =
            MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setSubtitle(subtitle)
                        .setArtworkUri(ArtworkProvider.forIcon("tile_${art}_${if (chatPhase == phase || !CHAT_ROOMS) "on" else "off"}"))
                        .setIsBrowsable(CHAT_ROOMS)
                        .setIsPlayable(!CHAT_ROOMS)
                        .apply { if (CHAT_ROOMS) setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED) }
                        .setExtras(Bundle().apply {
                            putString(AutoHints.GROUP_TITLE, "Rozmowa z AI")
                            putInt(AutoHints.BROWSABLE_STYLE, AutoHints.GRID)
                            putInt(AutoHints.PLAYABLE_STYLE, AutoHints.GRID)
                        })
                        .build()
                )
                .build()
        // Rooms (folders) keep the grid on screen, but Android gives no mic from a folder tap, so for now the
        // tiles are playable (player screen). "Słucham" opens a new room / listens; the lamps keep the current state.
        val listenId = if (CHAT_ROOMS) nextRoomId() else CHAT_ID
        val lampId = if (!CHAT_ROOMS) CHAT_THINK_ID else if (inRoom) activeRoom ?: listenId else listenId
        val lamp2Id = if (CHAT_ROOMS) lampId else CHAT_SPEAK_ID
        return listOf(
            // Subtitle: the chat model now in use ("gpt-5-mini · podstawowy"); "mów teraz" while listening.
            tile(listenId, "Słucham", Phase.LISTEN, "listen", if (chatPhase == Phase.LISTEN) "mów teraz" else Settings.chatModelLabel),
        ) + if (!CHAT_ROOMS) {
            // Tiles cannot stay on screen (a tap opens the player), so the Czat tab has just "Słucham";
            // the phases show on the player screen instead.
            emptyList()
        } else {
            listOf(
                tile(lampId, "Myślę", Phase.THINK, "think", roomHeard.takeIf { it.isNotEmpty() }?.let { "„$it”" }),
                tile(lamp2Id, "Odpowiadam", Phase.SPEAK, "speak", roomAnswer.takeIf { it.isNotEmpty() }),
            )
        }
    }

    /** Status shown on the car's player screen during a turn: a silent item whose title says what happens. */
    private fun statusItem(title: String, subtitle: String, phase: Phase): MediaItem {
        lastStatusTitle = title
        lastStatusSubtitle = subtitle
        setPhase(phase)
        return MediaItem.Builder()
            .setMediaId(VOICE_STATUS_ID)
            .setUri(Uri.fromFile(silenceFile()))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(subtitle)
                    .setArtworkUri(ArtworkProvider.forIcon(phase.cover))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    /** Updates the status screen in place (same silent file, so nothing restarts). */
    private fun showStatus(title: String, subtitle: String, phase: Phase) {
        setPhase(phase)
        val index = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == VOICE_STATUS_ID } ?: return
        player.replaceMediaItem(index, statusItem(title, subtitle, phase))
    }

    /** One minute of silence (8 kHz mono WAV), made once: the status item needs something to "play". */
    private fun silenceFile(): java.io.File {
        val file = java.io.File(cacheDir, "silence.wav")
        if (file.length() > 0) return file
        val rate = 8000
        val dataBytes = rate * 2 * 60
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1); putInt(rate); putInt(rate * 2)
            putShort(2); putShort(16)
            put("data".toByteArray()); putInt(dataBytes)
        }
        file.outputStream().use {
            it.write(header.array())
            it.write(ByteArray(dataBytes))
        }
        return file
    }

    /**
     * Ends an answer at once: the dialog is over, and the book queued after the answer (or the one it
     * interrupted) plays on from its saved place; with no book, playback just stops.
     */
    private fun stopAnswer() {
        // ⏸ while a recap is still being prepared: drop it, its answer must not play later.
        recapJob?.cancel()
        recapJob = null
        endConversation()
        voiceTurnActive = false
        val next = (player.currentMediaItemIndex + 1 until player.mediaItemCount)
            .firstOrNull { !isTransient(player.getMediaItemAt(it).mediaId) }
        if (next != null) {
            val id = player.getMediaItemAt(next).mediaId
            player.seekTo(next, Positions.get(id))
            player.play()
            previousId = null
            return
        }
        val book = previousId?.let { Library.find(it) }
        previousId = null
        if (book == null) {
            player.pause()
            return
        }
        scope.launch {
            val item = runCatching { resolveOne(MediaItem.Builder().setMediaId(book.id).build()) }.getOrNull() ?: return@launch
            player.setMediaItems(listOf(item), 0, Positions.get(book.id))
            player.prepare()
            player.play()
        }
    }

    /** Uses the mode last spoken to in the car (search by default); ignored while already listening. */
    private fun listenFromButton() = requestListen(voiceMode, "Wheel button")

    /** ⏮ / mic button: listen now, unless already listening or thinking (then only a tick). */
    private fun requestListen(mode: VoiceMode, what: String) {
        if (aiBusy()) {
            busyPress(what)
            return
        }
        Diag.log("$what: listen ($mode)")
        listenWithStatus(mode)
    }

    /** A turn started by us (wheel button, listening on after a reply): the status screen goes up too. */
    private fun listenWithStatus(mode: VoiceMode, quick: Boolean = false) {
        playWhenFound(listenTurn(mode, quick))
        // In a chat room the grid stays on screen; no status item needed.
        if (roomMode) return
        player.setMediaItems(listOf(statusItem("Słucham… mów teraz", modeLabel(mode), Phase.LISTEN)))
        player.prepare()
        player.play()
    }

    /** Remembers positions; finished items start from the beginning next time. */
    private inner class PositionKeeper : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) savePosition()
        }

        /** A book queued after a spoken reply starts at 0; jump to where it was left. */
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            applyBookPitch()
            publishPlayheadNow()
            session.setCustomLayout(customLayout())
            val id = mediaItem?.mediaId ?: return
            when {
                id.startsWith(CHAT_PREFIX) || id.startsWith(REPLY_PREFIX) -> {
                    setPhase(Phase.SPEAK)
                    if (id.startsWith(CHAT_PREFIX)) startBargeIn()
                }
                // A book started (tapped, or the interrupted one came back): any conversation is over.
                !isTransient(id) && !voiceTurnActive && (MicService.running || chatPhase != Phase.IDLE) -> endConversation()
            }
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && !isTransient(id)) {
                val position = Positions.get(id)
                if (position > 0) player.seekTo(position)
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            publishPlayheadNow()
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                val id = oldPosition.mediaItem?.mediaId?.takeUnless { isTransient(it) } ?: return
                if (reallyAtEnd(id, oldPosition.positionMs, Positions.duration(id))) {
                    Diag.log("Finished $id at ${oldPosition.positionMs / 1000}s")
                    Positions.markFinished(id)
                } else {
                    Diag.log("Moved on from $id at ${oldPosition.positionMs / 1000}s before its end: position kept")
                    Positions.save(id, oldPosition.positionMs, 0)
                }
            }
            // The listener moved the position (seek bar, ±buttons): save the new place right away,
            // so a jump back is not taken for a glitch by the guard in savePosition().
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                lastSeekAt = System.currentTimeMillis()
                savePosition()
            }
        }

        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
            val id = player.currentMediaItem?.mediaId ?: return
            Diag.log("Playback error on $id at ${player.currentPosition / 1000}s: ${error.errorCodeName}")
            if (!isTransient(id)) resumeAfterBreak(id, player.currentPosition)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                val id = player.currentMediaItem?.mediaId
                if (id != null && !isTransient(id)) {
                    val position = player.currentPosition
                    val duration = if (player.duration == C.TIME_UNSET) 0L else player.duration
                    if (reallyAtEnd(id, position, duration)) {
                        Diag.log("Finished $id at ${position / 1000}s of ${duration / 1000}s")
                        Positions.markFinished(id)
                        // A book in parts ("cz. 3 z 8"): find and play the next part.
                        Library.find(id)?.let { playNextPart(it) }
                    } else {
                        // The stream broke off (coverage, expired address, gap in the download): not the
                        // end of the book. Keep the place and carry on from it.
                        Diag.log("Stream of $id ended early at ${position / 1000}s of ${duration / 1000}s: resuming")
                        resumeAfterBreak(id, position)
                    }
                }
                // The AI asked something / presented results / answered in chat: listen for the next words.
                val wasReply = id?.startsWith(REPLY_PREFIX) == true || id?.startsWith(CHAT_PREFIX) == true
                if (followUpAfterReply && wasReply) {
                    followUpAfterReply = false
                    listenWithStatus(voiceMode)
                    followUpTurn = true
                } else if (wasReply) {
                    // The answer has been read out: the buttons work again.
                    endConversation()
                }
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            session.setCustomLayout(customLayout())
        }
    }

    /**
     * Tells the own-book source where playback is, so it reads (and Piper generates) only about two
     * minutes ahead instead of filling the whole player buffer.
     */
    private fun publishOwnBookPlayhead() {
        scope.launch {
            while (true) {
                publishPlayheadNow()
                delay(500)
            }
        }
    }

    /** Also right after a new item or a seek, so the source knows the target before it reads. */
    private fun publishPlayheadNow() {
        val id = player.currentMediaItem?.mediaId
        if (id != null && OwnBooks.isOwn(id)) {
            BookAudio.playheadBook = OwnBooks.bookId(id)
            BookAudio.playheadMs = player.currentPosition
        } else {
            BookAudio.playheadMs = -1
        }
    }

    /** Last seek made by the listener (or by us to a saved place), see savePosition(). */
    private var lastSeekAt = 0L

    private fun savePosition() {
        val item = player.currentMediaItem ?: return
        val id = item.mediaId
        if (isTransient(id)) return
        val position = player.currentPosition
        val duration = if (player.duration == C.TIME_UNSET) 0L else player.duration
        // Guard: a book that was far in must not jump back near the start by itself (a moment at 0
        // while loading, a fresh start after a screen change). Only a real seek may move it back.
        val saved = Positions.get(id)
        val recentSeek = System.currentTimeMillis() - lastSeekAt < 3_000
        if (!recentSeek && saved > 5 * 60_000L && position < saved - 5 * 60_000L) {
            Diag.log("Position save of $id skipped: ${position / 1000}s would replace ${saved / 1000}s")
            return
        }
        Positions.save(id, position, duration)
    }

    /**
     * The end of the recording, not a stream that broke off: within a minute of the real length.
     * The real length is the longest one known (player, saved, from the title), so a short or partial
     * stream (offline cache, muxed MP4) never makes a book "wysłuchane" in the middle.
     */
    private fun reallyAtEnd(id: String, positionMs: Long, playerDurationMs: Long): Boolean {
        // An own book is made on the phone: its stream ends only where the text ends.
        if (OwnBooks.isOwn(id)) return true
        val fromTitle = Library.find(id)?.durationMinutes()?.let { it * 60_000L } ?: 0L
        val length = maxOf(playerDurationMs, Positions.duration(id), fromTitle)
        if (length <= 0) return false
        return positionMs >= length - 60_000L
    }

    /** Ends early twice within this time = give up (no coverage): stay paused at the kept place. */
    private val breakResumes = mutableMapOf<String, MutableList<Long>>()

    /** Re-resolves the stream (its address may have expired) and plays on from [positionMs]. */
    private fun resumeAfterBreak(id: String, positionMs: Long) {
        if (positionMs > 10_000) Positions.save(id, positionMs, 0)
        val now = System.currentTimeMillis()
        val recent = breakResumes.getOrPut(id) { mutableListOf() }.apply { removeAll { now - it > 10 * 60_000L } }
        if (recent.size >= 2) {
            Diag.log("Stream of $id keeps breaking: paused at ${positionMs / 1000}s")
            player.pause()
            return
        }
        recent += now
        YouTube.forget(Library.find(id)?.uri.orEmpty())
        scope.launch {
            delay(1_500)
            val item = runCatching { resolveOne(MediaItem.Builder().setMediaId(id).build()) }.getOrNull() ?: return@launch
            player.setMediaItems(listOf(item), 0, Positions.get(id).takeIf { it > 0 } ?: positionMs)
            player.prepare()
            player.play()
        }
    }

    /**
     * When a part of a multi-part book ends, looks for the next part (same channel, number + 1),
     * announces it briefly and plays it. Saved to Moja lista when the finished part was there.
     */
    private fun playNextPart(finished: Entry) {
        if (Parts.detect(finished.title) == null) return
        scope.launch {
            val next = runCatching { withContext(Dispatchers.IO) { Parts.findNext(finished) } }
                .onFailure { Log.w(TAG, "Next part search failed", it) }
                .getOrNull() ?: return@launch
            Log.i(TAG, "Next part of \"${finished.title}\": \"${next.title}\"")
            if (Library.myList.value.any { it.id == finished.id }) Library.addToMyList(next)
            else Library.addResult(next)
            val number = Parts.detect(next.title)?.number
            val items = mutableListOf<MediaItem>()
            number?.let { replyItem("Część $it")?.let { cue -> items += cue } }
            runCatching { items += resolveEntry(next) }.onFailure { Log.w(TAG, "Cannot resolve next part", it) }
            if (items.any { !isTransient(it.mediaId) }) {
                player.setMediaItems(items, 0, 0)
                player.prepare()
                player.play()
            }
        }
    }

    private suspend fun searchYouTube(query: String): List<Entry> {
        val found = try {
            withContext(Dispatchers.IO) { YouTube.search(query) }
        } catch (e: Exception) {
            listOf(Entry("err:${System.currentTimeMillis()}", "Błąd wyszukiwania: $query", e.toString(), ""))
        }
        Library.setResults(found)
        return found
    }

    /** Resolves ids (and voice queries like "puść X w Lektorze") to items with a playable stream URL. */
    private fun resolve(items: List<MediaItem>): ListenableFuture<MutableList<MediaItem>> {
        val future = SettableFuture.create<MutableList<MediaItem>>()
        scope.launch {
            var failure: Exception? = null
            val resolved = mutableListOf<MediaItem>()
            for (item in items) {
                try {
                    resolveOne(item)?.let { resolved += it }
                } catch (e: Exception) {
                    failure = e
                }
            }
            val error = failure
            if (resolved.isEmpty() && error != null) future.setException(error) else future.set(resolved)
        }
        return future
    }

    private suspend fun resolveOne(item: MediaItem): MediaItem? {
        val query = item.requestMetadata.searchQuery
        val entry = if (item.mediaId.isEmpty() && query != null) {
            searchYouTube(query).firstOrNull { it.uri.isNotEmpty() } ?: return null
        } else {
            if (item.mediaId.startsWith(CHAT_PREFIX)) {
                return ChatLog.find(item.mediaId.removePrefix(CHAT_PREFIX))?.let { chatItem(it) }
            }
            // A bookmark resolves to its book (the start position is set by the caller).
            Bookmarks.parseMediaId(item.mediaId)?.let { (bookId, _) -> return Library.find(bookId)?.let { resolveEntry(it) } }
            Library.find(item.mediaId) ?: return item.takeIf { it.localConfiguration != null }
        }
        return resolveEntry(entry)
    }

    /** Records in the background; the future yields the recording so it plays right away. */
    private fun record(): ListenableFuture<MutableList<MediaItem>> {
        val future = SettableFuture.create<MutableList<MediaItem>>()
        player.pause()
        recordingThread.execute {
            val entry = MicRecorder.record(this).toEntry()
            ContextCompat.getMainExecutor(this).execute { Library.addResult(entry) }
            future.set(
                if (entry.uri.isEmpty()) mutableListOf() else mutableListOf(playable(entry, null))
            )
        }
        return future
    }

    /**
     * One spoken turn in the car: beep, listen in Polish, then [respond].
     * The returned future yields what to play (the spoken AI reply, then possibly the chosen item).
     */
    private fun listenTurn(mode: VoiceMode, quick: Boolean = false): ListenableFuture<MutableList<MediaItem>> {
        pendingVoice?.set(mutableListOf())
        val future = SettableFuture.create<MutableList<MediaItem>>()
        pendingVoice = future
        voiceTurnActive = true
        followUpAfterReply = false
        voiceMode = mode
        capturePrevious(player.isPlaying)
        player.pause()
        setVoiceStatus("Słucham…")
        scope.launch {
            // Mic access from the background needs a microphone-type foreground service. In a chat
            // conversation it stays up between questions: started again without a tap, Android refuses it.
            val fgs = if (MicService.running) "OK" else withContext(Dispatchers.IO) { MicService.startAndWait(this@PlaybackService) }
            Log.i(TAG, "Voice turn, mic FGS: $fgs")
            if (fgs != "OK") {
                // Android refuses the mic when no tap started the turn (e.g. listening on after a reply):
                // say so and stop, instead of a beep and a silent wait.
                setVoiceStatus("Dotknij, żeby mówić dalej")
                showStatus("Dotknij „${modeAction(mode)}”, żeby mówić dalej", modeLabel(mode), Phase.IDLE)
                pendingRemove = null
                pendingBookmarkClear = null
                followUpAfterReply = false
                finish(mutableListOf())
                return@launch
            }
            // Rising "ding" (car speakers too) and a buzz on the phone: listening now.
            // Barge-in (quick): the driver is already talking, so no ding over their words.
            if (!quick) VoiceFeedback.play(VoiceFeedback.Sound.LISTEN)
            VoiceFeedback.vibrate(this@PlaybackService, twice = false)
            delay(if (quick) 50 else 400)
            voice.start()
        }
        return future
    }

    private inner class CarVoiceListener : VoiceInput.Listener {
        override fun onLevel(level: Float) {}
        override fun onPartial(text: String) {}

        override fun onResult(text: String) {
            // A chat conversation keeps the mic service for the next question; other modes end here.
            if (voiceMode != VoiceMode.CHAT) MicService.stop(this@PlaybackService)
            Log.i(TAG, "Voice heard: \"$text\"")
            followUpTurn = false
            VoiceFeedback.play(VoiceFeedback.Sound.HEARD)
            VoiceFeedback.vibrate(this@PlaybackService, twice = true)
            roomHeard = text
            roomAnswer = ""
            showStatus(if (voiceMode == VoiceMode.CHAT) "Myślę…" else "Szukam…", "„$text”", Phase.THINK)
            scope.launch {
                val (items, _) = when (voiceMode) {
                    VoiceMode.CHAT -> chatRespond(text, fromVoice = true)
                    VoiceMode.MY_LIST -> respond(text, fromVoice = true, Assistant.ListContext.MY_LIST)
                    VoiceMode.ASSISTANT -> respond(text, fromVoice = true)
                }
                finish(items)
            }
        }

        override fun onError(message: String) {
            MicService.stop(this@PlaybackService)
            Log.i(TAG, "Voice error: $message")
            setVoiceStatus(message)
            showStatus(message, modeLabel(voiceMode), Phase.IDLE)
            setPhase(Phase.IDLE)
            // Nothing (more) said: end the dialog, bring back what was playing; a pending delete is cancelled.
            pendingRemove = null
            pendingBookmarkClear = null
            followUpAfterReply = false
            val afterReply = followUpTurn
            followUpTurn = false
            scope.launch {
                // Listening on after an answer and silence: the dialog simply ends (falling tone).
                // A press and silence: say so, so the driver knows it was heard but nothing came.
                if (afterReply) {
                    VoiceFeedback.play(VoiceFeedback.Sound.END)
                    finish(mutableListOf())
                } else {
                    finish(listOfNotNull(replyItem("Nic nie usłyszałem.")).toMutableList())
                }
            }
        }
    }

    /**
     * Handles what the user said. With an API key: dialog with Claude, spoken reply first,
     * then the item the assistant chose to play. Without a key: plain search, best result plays.
     * Returns the items to play and the reply text.
     */
    private suspend fun respond(
        text: String,
        fromVoice: Boolean,
        context: Assistant.ListContext = Assistant.ListContext.RESULTS,
    ): Pair<MutableList<MediaItem>, String> {
        voiceMode = if (context == Assistant.ListContext.MY_LIST) VoiceMode.MY_LIST else VoiceMode.ASSISTANT
        lastShown = false

        // Answer to "Czy na pewno skasować …?": "tak" deletes, anything else just cancels.
        pendingRemove?.let { (id, listContext) ->
            pendingRemove = null
            followUpAfterReply = false
            if (CONFIRM.containsMatchIn(text)) {
                val title = Library.find(id)?.title.orEmpty()
                val playlist = Playlists.get(Library.playlist.value)
                when {
                    // On a playlist, voice only takes the book off it; deleting for good is on the phone.
                    listContext == Assistant.ListContext.MY_LIST && playlist != null -> Playlists.remove(id, playlist.id)
                    listContext == Assistant.ListContext.MY_LIST -> Library.removeFromMyList(id)
                    else -> Library.removeFromResults(id)
                }
                setVoiceStatus(if (playlist != null && listContext == Assistant.ListContext.MY_LIST) "Usunięto z playlisty: $title" else "Usunięto: $title")
            } else {
                setVoiceStatus("Nie usunięto")
            }
            return mutableListOf<MediaItem>() to ""
        }

        // Answer to "Usunąć wszystkie zakładki tej książki?": "tak" removes them, anything else keeps them.
        pendingBookmarkClear?.let { id ->
            pendingBookmarkClear = null
            followUpAfterReply = false
            if (CONFIRM.containsMatchIn(text)) {
                val count = Bookmarks.removeAll(id)
                setVoiceStatus("Usunięto zakładki: $count")
                return listOfNotNull(replyItem("Usunąłem zakładki.")).toMutableList() to "Usunąłem zakładki."
            }
            setVoiceStatus("Zakładki zostają")
            return mutableListOf<MediaItem>() to ""
        }

        // Answer to "Minęło 5 dni. Przypomnieć, co było?"
        pendingRecapOffer?.let { id ->
            pendingRecapOffer = null
            if (YES.containsMatchIn(text)) return recapItems(id, null)
        }

        // Short commands ("stop", "graj dwójkę"...) are instant and need no AI.
        // Questions like "kim jest X" count as commands only while a book is playing / interrupted.
        VoiceCommands.parse(text)?.takeUnless { it is VoiceCommands.Recap && currentBookId() == null }?.let { command ->
            Log.i(TAG, "Voice command: $command")
            followUpAfterReply = false
            val result = runCommand(command, text, context)
            // In the car the question is answered right away, without pressing anything.
            if ((pendingRemove != null || pendingBookmarkClear != null) && fromVoice) {
                followUpAfterReply = result.first.isNotEmpty()
            }
            return result
        }

        // "pokaż kryminały" / "playlista dla dzieci": a playlist by name wins over the tag filters.
        if (context == Assistant.ListContext.MY_LIST && text.split(Regex("\\s+")).size <= 5) {
            Playlists.findSpoken(text)?.let { playlist ->
                Library.setMyListFilter(null)
                Library.selectPlaylist(playlist.id)
                val count = Playlists.select(Library.myList.value, playlist.id).size
                Log.i(TAG, "Voice playlist \"${playlist.name}\": $count")
                setVoiceStatus("Playlista ${playlist.name} – ${booksLabel(count)}")
                followUpAfterReply = false
                return mutableListOf<MediaItem>() to ""
            }
        }

        // Moja lista filters by genre / author / reader / length / progress: instant, from the saved tags.
        if (context == Assistant.ListContext.MY_LIST) {
            ListFilters.parse(text, Library.myList.value, Tags.all.value)?.let { filter ->
                Log.i(TAG, "Local filter \"${filter.label}\": ${filter.ids.size}")
                Library.setMyListFilter(filter)
                setVoiceStatus("Filtr: ${filter.label} – ${filter.ids.size} pozycji")
                followUpAfterReply = false
                return mutableListOf<MediaItem>() to ""
            }
        }

        if (!Settings.hasApiKey) {
            setVoiceStatus("„$text” – szukam…")
            val found = searchYouTube(text)
            setVoiceStatus("„$text” – ${found.size} wyników")
            val best = found.firstOrNull { it.uri.isNotEmpty() } ?: return mutableListOf<MediaItem>() to ""
            val url = runCatching { withContext(Dispatchers.IO) { YouTube.audioUrl(best.uri) } }.getOrNull()
                ?: return mutableListOf<MediaItem>() to ""
            previousId = null
            return mutableListOf(playable(best, null, url)) to ""
        }

        val resultsBefore = Library.results.value
        setVoiceStatus("„$text” – myślę…")
        val outcome = try {
            withContext(Dispatchers.IO) { Assistant.turn(text, context) }
        } catch (e: Exception) {
            Log.w(TAG, "Assistant failed", e)
            // Spoken aloud, so short and human; details stay in the log.
            val message = (e as? Assistant.SpokenError)?.message
                ?: "Przepraszam, coś poszło nie tak. Spróbuj jeszcze raz."
            Assistant.Outcome(message, null)
        }
        Log.i(
            TAG,
            "Assistant reply: \"${outcome.reply}\", play=${outcome.play?.id}, acted=${outcome.acted}, control=${outcome.control}",
        )

        when (outcome.control) {
            Assistant.Control.PAUSE -> {
                previousId = null
                player.pause()
            }
            Assistant.Control.RESUME -> if (previousId == null) previousId = currentNonTransientId()
            null -> {}
        }

        val items = mutableListOf<MediaItem>()
        if (outcome.acted) {
            // Results shown / playback chosen: no narration. In the car only a two-word cue,
            // so the driver knows the list is ready without looking.
            val shown = Library.results.value !== resultsBefore
            lastShown = shown
            val count = Library.results.value.size
            val filter = Library.myListFilter.value
            setVoiceStatus(
                when {
                    shown -> "„$text” – $count wyników"
                    context == Assistant.ListContext.MY_LIST && filter != null ->
                        "Filtr: ${filter.label} – ${Library.visibleMyList().size} pozycji"
                    else -> "„$text”"
                }
            )
            if (fromVoice && shown && outcome.play == null) replyItem("$count wyników")?.let { items += it }
        } else {
            setVoiceStatus(outcome.reply)
            replyItem(outcome.reply)?.let { items += it }
        }
        outcome.play?.let { entry ->
            previousId = null
            runCatching { items += resolveEntry(entry) }.onFailure { Log.w(TAG, "Cannot resolve ${entry.id}", it) }
        }
        // Keep the dialog going until something plays.
        followUpAfterReply = fromVoice && outcome.play == null && outcome.control == null && items.isNotEmpty()
        return items to outcome.reply
    }

    /**
     * A playable item with a stream URL. Without network, an item that is (partly) in the cache
     * still plays: the cache key is the item id, so any URI works for the cached bytes.
     */
    private suspend fun resolveEntry(entry: Entry): MediaItem {
        val url = if (YouTube.isYouTube(entry)) {
            try {
                withContext(Dispatchers.IO) { YouTube.audioUrl(entry.uri) }
            } catch (e: Exception) {
                if (MediaCache.cachedBytes(entry.id) <= 0) throw e
                Log.i(TAG, "Offline: playing ${entry.id} from the cache")
                "https://offline.lektor/${entry.id}"
            }
        } else {
            entry.uri
        }
        return playable(entry, null, url)
    }

    /** Local commands; the interrupted book resumes afterwards unless the command was pause or play. */
    private suspend fun runCommand(
        command: VoiceCommands.Command,
        text: String,
        context: Assistant.ListContext,
    ): Pair<MutableList<MediaItem>, String> {
        val done = mutableListOf<MediaItem>()
        // Numbers refer to the list on screen.
        val visible = if (context == Assistant.ListContext.MY_LIST) Library.visibleMyList() else Library.results.value
        when (command) {
            is VoiceCommands.Recap -> {
                val id = currentBookId() ?: return done to ""
                return recapItems(id, command.question)
            }
            VoiceCommands.ShowAll -> {
                Library.setMyListFilter(null)
                Library.selectPlaylist(Playlists.ALL)
                setVoiceStatus("Cała Moja lista")
                if (previousId == null && player.isPlaying) previousId = currentNonTransientId()
            }
            is VoiceCommands.Remove -> {
                val entry = visible.getOrNull(command.number - 1)
                val msg = if (entry == null) {
                    "Nie ma pozycji ${command.number}."
                } else {
                    // Deleting by voice asks first; only "tak" confirms (see respond()).
                    pendingRemove = entry.id to context
                    val playlist = Playlists.get(Library.playlist.value)
                    if (context == Assistant.ListContext.MY_LIST && playlist != null) {
                        "Usunąć z playlisty ${playlist.name}: ${shortTitle(entry.title)}?"
                    } else {
                        "Czy na pewno skasować: ${shortTitle(entry.title)}?"
                    }
                }
                setVoiceStatus(msg)
                replyItem(msg)?.let { done += it }
                return done to msg
            }
            VoiceCommands.Pause -> {
                previousId = null
                player.pause()
                setVoiceStatus("Zatrzymano")
            }
            VoiceCommands.Resume -> {
                if (previousId == null) previousId = currentNonTransientId()
                setVoiceStatus("Wznawiam")
            }
            VoiceCommands.Forward, VoiceCommands.Back, is VoiceCommands.Skip -> {
                val delta = when (command) {
                    is VoiceCommands.Skip -> command.deltaMs
                    VoiceCommands.Forward -> 30_000L
                    else -> -15_000L
                }
                val id = previousId ?: currentNonTransientId()
                if (id != null) {
                    val length = maxOf(Positions.duration(id), Library.find(id)?.durationMinutes()?.let { it * 60_000L } ?: 0L)
                    val target = (Positions.get(id) + delta).coerceAtLeast(10_000L)
                        .let { if (length > 0) it.coerceAtMost(length - 61_000L) else it }
                    Positions.save(id, target, 0)
                    previousId = id
                }
            }
            is VoiceCommands.BookVoice -> {
                val target = when (command.kind) {
                    VoiceCommands.VoiceKind.MALE -> VoiceStore.voice("pl_PL-bass-high")
                    VoiceCommands.VoiceKind.FEMALE -> VoiceStore.voice("pl_PL-gosia-medium")
                    VoiceCommands.VoiceKind.SYSTEM -> VoiceStore.voice(SystemVoice.ID)
                    VoiceCommands.VoiceKind.GOOGLE -> VoiceStore.voice(GoogleTts.ID)
                    // "zmień głos": the next voice on the list that is on the phone.
                    null -> {
                        val ready = VoiceStore.VOICES.filter { VoiceStore.isReady(it.id) }
                        val at = ready.indexOfFirst { it.id == Settings.bookVoice }
                        ready.getOrElse((at + 1) % ready.size.coerceAtLeast(1)) { VoiceStore.current }
                    }
                }
                if (previousId == null) previousId = currentNonTransientId()
                val msg = switchBookVoice(target.id)
                setVoiceStatus(msg)
                replyItem(msg)?.let { done += it }
                return done to msg
            }
            VoiceCommands.Faster, VoiceCommands.Slower -> {
                val speed = player.playbackParameters.speed + if (command == VoiceCommands.Faster) 0.25f else -0.25f
                player.setPlaybackSpeed(speed.coerceIn(0.75f, 2.0f))
                if (previousId == null) previousId = currentNonTransientId()
            }
            is VoiceCommands.Play -> {
                val list = if (command.fromMyList) Library.visibleMyList() else visible
                val entry = list.getOrNull(command.number - 1)
                if (entry == null) {
                    val msg = "Nie ma pozycji ${command.number}."
                    setVoiceStatus(msg)
                    replyItem(msg)?.let { done += it }
                    return done to msg
                }
                previousId = null
                setVoiceStatus("„$text” – gram")
                runCatching { done += resolveEntry(entry) }.onFailure { Log.w(TAG, "Cannot resolve ${entry.id}", it) }
            }
            VoiceCommands.BookmarkAdd -> {
                val mark = bookmarkHere()
                val msg = if (mark == null) "Nic teraz nie gra." else "Zakładka: ${spokenPlace(mark.positionMs)}."
                setVoiceStatus(mark?.let { "Zakładka ${clockLabel(it.positionMs)}" } ?: msg)
                // The book plays on after the short confirmation.
                if (mark != null && previousId == null) previousId = mark.bookId
                replyItem(msg)?.let { done += it }
                return done to msg
            }
            VoiceCommands.BookmarkGo -> {
                val id = currentBookId()
                val mark = id?.let { Bookmarks.latest(it) }
                if (id == null || mark == null) {
                    val msg = if (id == null) "Nic teraz nie gra." else "Ta książka nie ma zakładek."
                    setVoiceStatus(msg)
                    replyItem(msg)?.let { done += it }
                    return done to msg
                }
                // The book comes back (finish) at its saved place, which is now the bookmark.
                Diag.log("Voice: back to bookmark of $id at ${mark.positionMs / 1000}s")
                moveSavedPosition(id, mark.positionMs)
                previousId = id
                setVoiceStatus("Od zakładki ${clockLabel(mark.positionMs)}")
            }
            is VoiceCommands.BookmarkRemove -> {
                val id = currentBookId()
                val marks = id?.let { Bookmarks.of(it) }.orEmpty()
                val msg = when {
                    id == null -> "Nic teraz nie gra."
                    marks.isEmpty() -> "Ta książka nie ma zakładek."
                    command.all -> {
                        pendingBookmarkClear = id
                        "Usunąć wszystkie zakładki tej książki? Jest ich ${marks.size}."
                    }
                    else -> {
                        val mark = Bookmarks.latest(id)!!
                        Bookmarks.remove(mark)
                        "Usunąłem zakładkę: ${spokenPlace(mark.positionMs)}."
                    }
                }
                if (id != null && previousId == null) previousId = id
                setVoiceStatus(msg)
                replyItem(msg)?.let { done += it }
                return done to msg
            }
            is VoiceCommands.Save -> {
                // Saving makes sense only from Wyniki.
                val entry = Library.results.value.getOrNull(command.number - 1)
                if (entry != null) Library.moveToMyList(entry.id)
                setVoiceStatus(if (entry != null) "Zapisano: ${entry.title}" else "Nie ma pozycji ${command.number}")
            }
        }
        return done to ""
    }

    /** The book being listened to, also while a voice request has paused it. */
    private fun currentBookId(): String? = previousId ?: currentNonTransientId()

    /**
     * Spoken, spoiler-free reminder (or answer to [question]) for book [id]; the book then resumes
     * a few seconds earlier than it stopped, so the thread is easy to pick up.
     */
    private suspend fun recapItems(id: String, question: String?): Pair<MutableList<MediaItem>, String> {
        val entry = Library.find(id)
        val items = mutableListOf<MediaItem>()
        if (entry == null) {
            val msg = "Nie wiem, co to za książka."
            replyItem(msg)?.let { items += it }
            return items to msg
        }
        val position = Positions.get(id).takeIf { it > 0 }
            ?: if (player.currentMediaItem?.mediaId == id) player.currentPosition else 0L
        val duration = Positions.duration(id).takeIf { it > 0 } ?: (entry.durationMinutes()?.let { it * 60_000L } ?: 0L)
        setVoiceStatus(if (question == null) "Przypominam…" else "„$question” – myślę…")
        val text = try {
            withContext(Dispatchers.IO) { Assistant.recap(entry, position, duration, question) }
        } catch (e: Exception) {
            Log.w(TAG, "Recap failed", e)
            (e as? Assistant.SpokenError)?.message ?: "Przepraszam, nie udało się przypomnieć."
        }
        Log.i(TAG, "Recap: \"$text\"")
        setVoiceStatus(text)
        if (question == null && position > 20_000) Positions.save(id, position - 10_000, duration)
        if (previousId == null) previousId = id
        followUpAfterReply = false
        replyItem(text)?.let { items += it }
        return items to text
    }

    /**
     * In the car, when a started book is resumed after a longer break, ask first:
     * "Minęło 5 dni. Przypomnieć, co było?" - "tak" gives the reminder, anything else / silence
     * just continues the book. Returns null when the offer does not apply.
     */
    private fun recapOfferAfterBreak(
        items: List<MediaItem>,
        controller: MediaSession.ControllerInfo,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition>? {
        if (controller.packageName != ANDROID_AUTO_PACKAGE || !Settings.hasApiKey) return null
        val id = items.singleOrNull()?.mediaId?.takeUnless { isTransient(it) } ?: return null
        val last = Positions.lastPlayed(id)
        if (Positions.get(id) <= 0 || last <= 0) return null
        val days = ((System.currentTimeMillis() - last) / TimeUnit.DAYS.toMillis(1)).toInt()
        if (days < RECAP_OFFER_AFTER_DAYS) return null

        val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        scope.launch {
            previousId = id
            pendingRecapOffer = id
            voiceMode = VoiceMode.ASSISTANT
            val offer = replyItem("Minęło $days dni. Przypomnieć, co było?")
            if (offer != null) {
                followUpAfterReply = true
                future.set(MediaSession.MediaItemsWithStartPosition(listOf(offer), 0, 0))
            } else {
                // No speech engine: just continue the book.
                pendingRecapOffer = null
                previousId = null
                val book = runCatching { resolveOne(items.single()) }.getOrNull()
                future.set(MediaSession.MediaItemsWithStartPosition(listOfNotNull(book), 0, Positions.get(id)))
            }
        }
        return future
    }

    /** Phone mini player / card / car button: recap the current book, or book [id] and then play it. */
    private fun recapFromButton(id: String?) {
        // One recap at a time: until its answer has been read out, more presses only tick.
        if (aiBusy() || chatPhase == Phase.SPEAK) {
            busyPress("Recap")
            return
        }
        val target = id ?: currentBookId() ?: return
        recapTarget = target
        // Feedback at once: a short tone and buzz, and the player screen (phone and car) turns into the
        // orange hourglass "Przypominam…" until the answer is read out; then the book comes back.
        VoiceFeedback.play(VoiceFeedback.Sound.HEARD)
        VoiceFeedback.vibrate(this, twice = false)
        savePosition()
        capturePrevious(player.isPlaying)
        previousId = target
        voiceMode = VoiceMode.ASSISTANT
        val title = Library.find(target)?.title?.take(60).orEmpty()
        player.setMediaItems(listOf(statusItem("Przypominam…", title, Phase.THINK)))
        player.prepare()
        player.pause()
        recapJob = scope.launch { finish(recapItems(target, null).first) }
    }

    private fun isTransient(id: String) =
        id.startsWith(REPLY_PREFIX) || id.startsWith(CHAT_PREFIX) || id.startsWith("rec:") || id == VOICE_STATUS_ID

    private fun currentNonTransientId(): String? =
        player.currentMediaItem?.mediaId?.takeUnless { isTransient(it) }

    /** Remembers the book/podcast a voice request interrupts (only if it was actually playing). */
    private fun capturePrevious(wasPlaying: Boolean) {
        val id = currentNonTransientId() ?: return
        if (!wasPlaying) return
        savePosition()
        previousId = id
    }

    /**
     * Ends a voice request: unless the dialog continues, the interrupted item is queued after
     * whatever was produced (spoken reply, cue) - or alone, at its saved position.
     */
    private suspend fun finish(items: MutableList<MediaItem>) {
        if (!followUpAfterReply) {
            previousId?.let { id ->
                previousId = null
                runCatching { resolveOne(MediaItem.Builder().setMediaId(id).build()) }.getOrNull()?.let { items += it }
            }
        }
        deliver(items)
    }

    /** The AI reply as a short audio item: plays through the car speakers, its text shows as the title. */
    private suspend fun replyItem(text: String): MediaItem? {
        if (text.isBlank()) return null
        cacheDir.listFiles { f -> f.name.startsWith("reply_") }?.forEach { it.delete() }
        val file = java.io.File(cacheDir, "reply_${System.currentTimeMillis()}.wav")
        if (!speech.toFile(text, file)) return null
        return MediaItem.Builder()
            .setMediaId(REPLY_PREFIX + file.name)
            .setUri(Uri.fromFile(file))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(text)
                    .setArtist("Lektor")
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    /** Hands the items to whoever waits (Android Auto's play request), or plays them directly. */
    private fun deliver(items: MutableList<MediaItem>) {
        val waiting = pendingVoice
        pendingVoice = null
        voiceTurnActive = false
        if (waiting != null) {
            waiting.set(items)
        } else if (items.isNotEmpty()) {
            val first = items.first().mediaId
            player.setMediaItems(items, 0, if (isTransient(first)) 0L else Positions.get(first))
            player.prepare()
            player.play()
        } else if (player.currentMediaItem?.mediaId == VOICE_STATUS_ID) {
            // Nothing to play: the status screen stays with its message, without a running timer.
            player.pause()
        }
        // Nothing came out of the turn: free the buttons at once.
        if (items.isEmpty()) setPhase(Phase.IDLE)
    }

    /** Shown as the subtitle of the voice item of the current mode, so the driver sees what was heard. */
    private fun setVoiceStatus(status: String) {
        when (voiceMode) {
            VoiceMode.CHAT -> {
                chatStatus = status
                session.notifyChildrenChanged(CHAT, ChatLog.messages.value.size + 1, null)
            }
            VoiceMode.MY_LIST -> {
                myListStatus = status
                session.notifyChildrenChanged(MY_LIST, Library.visibleMyList().size + 1, null)
            }
            VoiceMode.ASSISTANT -> {
                voiceStatus = status
                session.notifyChildrenChanged(RESULTS, Library.results.value.size + 1, null)
            }
        }
    }

    /** Asks the AI (in the background, once per item) for genre/author/reader of saved items. */
    private fun describeMissing() {
        if (tagging || !Settings.hasApiKey) return
        val missing = Library.myList.value.filter { Tags.get(it.id) == null && it.uri.isNotEmpty() }.take(20)
        if (missing.isEmpty()) return
        tagging = true
        scope.launch {
            try {
                val tags = withContext(Dispatchers.IO) { Assistant.describe(missing) }
                Tags.putAll(tags)
            } catch (e: Exception) {
                Log.w(TAG, "Describing items failed", e)
            } finally {
                tagging = false
            }
        }
    }

    private fun myListTalkItem(): MediaItem {
        val filter = Library.myListFilter.value
        val playlist = Playlists.get(Library.playlist.value)?.name
            ?: Library.playlist.value.takeIf { it == Playlists.LISTENING }?.let { Playlists.label(it) }
        val title = listOfNotNull(
            "Mów",
            playlist?.let { "playlista: $it" },
            filter?.let { "filtr: ${it.label}" },
        ).joinToString(" · ")
        return MediaItem.Builder()
            .setMediaId(MY_LIST_TALK_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(myListStatus)
                    .setArtworkUri(ArtworkProvider.forIcon("mic"))
                    .setExtras(Bundle().apply { putString(AutoHints.GROUP_TITLE, SHORTCUTS_GROUP) })
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    /**
     * Free chat: the AI just answers (spoken). The exchange is kept in [ChatLog] so the answer
     * can be replayed from the car's "Czat" tab; after a spoken question the dialog continues.
     */
    private suspend fun chatRespond(text: String, fromVoice: Boolean): Pair<MutableList<MediaItem>, String> {
        voiceMode = VoiceMode.CHAT
        // Bookmarks work in a chat too (⏮ continues the last mode): "zakładka", "wróć do zakładki"...
        VoiceCommands.parse(text)
            ?.takeIf {
                it is VoiceCommands.BookmarkAdd || it is VoiceCommands.BookmarkGo || it is VoiceCommands.BookmarkRemove ||
                    it is VoiceCommands.BookVoice
            }
            ?.let { command ->
                Log.i(TAG, "Voice command in chat: $command")
                followUpAfterReply = false
                val result = runCommand(command, text, Assistant.ListContext.RESULTS)
                if (pendingBookmarkClear != null && fromVoice) followUpAfterReply = result.first.isNotEmpty()
                return result
            }
        // Answer to "Usunąć wszystkie zakładki…?" asked in a chat.
        if (pendingBookmarkClear != null) return respond(text, fromVoice)
        // "zmień model na lepszy" / "wróć do taniego modelu": switch the chat's model (same API key).
        Assistant.modelSwitch(text)?.let { premium ->
            Settings.chatPremium = premium
            OpenAiBackend.resetChat()
            ClaudeBackend.resetChat()
            val msg = if (premium) "Przełączam na lepszy model: ${Settings.chatModel}." else "Wracam do podstawowego modelu: ${Settings.chatModel}."
            Log.i(TAG, "Chat model: ${Settings.chatModelLabel}")
            setVoiceStatus(msg)
            notifyRoom()
            ChatLog.add(ChatMessage(System.currentTimeMillis().toString(), text, msg, null))
            followUpAfterReply = fromVoice
            return listOfNotNull(replyItem(msg)).toMutableList() to msg
        }

        // "dzięki", "koniec"…: the conversation ends, whatever was playing comes back.
        if (text.trim().split(Regex("\\s+")).size <= 4 && CHAT_END.containsMatchIn(text)) {
            Log.i(TAG, "Chat ended by \"$text\"")
            endConversation()
            setVoiceStatus("Rozmowa zakończona")
            return mutableListOf<MediaItem>() to ""
        }
        val answer = if (!Settings.hasApiKey) {
            "Czat wymaga klucza API. Wpisz go w ustawieniach na telefonie."
        } else {
            setVoiceStatus("„$text” – myślę…")
            try {
                withContext(Dispatchers.IO) {
                    // Fresh place if it can be read now (phone screen on, or the mic service still running).
                    Where.refresh(this@PlaybackService, waitMs = 1_500)
                    Assistant.chat(text)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Chat failed", e)
                (e as? Assistant.SpokenError)?.message ?: "Przepraszam, coś poszło nie tak. Spróbuj jeszcze raz."
            }
        }
        Log.i(TAG, "Chat answer: \"$answer\"")
        roomAnswer = answer

        val id = System.currentTimeMillis().toString()
        val file = java.io.File(cacheDir, "chat_$id.wav")
        val spoken = speech.toFile(answer, file)
        val message = ChatMessage(id, text, answer, file.takeIf { spoken })
        ChatLog.add(message)
        setVoiceStatus("Ostatnio: „$text”")

        val item = chatItem(message)
        followUpAfterReply = fromVoice && item != null && Settings.hasApiKey
        if (!followUpAfterReply) endConversation()
        return listOfNotNull(item).toMutableList() to answer
    }

    /**
     * A chat answer as a playable item (question as title, answer as subtitle), with the "Odpowiadam"
     * cover. [inList]: shown in the Czat history under the tiles, as a list row.
     */
    private fun chatItem(message: ChatMessage, inList: Boolean = false): MediaItem? {
        val audio = message.audio ?: return null
        return MediaItem.Builder()
            .setMediaId(CHAT_PREFIX + message.id)
            .setUri(Uri.fromFile(audio))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(message.question)
                    .setSubtitle(message.answer)
                    .setArtist(message.answer)
                    .setArtworkUri(ArtworkProvider.forIcon(Phase.SPEAK.cover))
                    .apply {
                        if (inList) setExtras(Bundle().apply {
                            putString(AutoHints.GROUP_TITLE, "Historia")
                            putInt(AutoHints.SINGLE_ITEM_STYLE, AutoHints.LIST)
                        })
                    }
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()
    }

    private fun chatTalkItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(CHAT_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Zapytaj AI")
                    .setSubtitle(chatStatus)
                    .setArtworkUri(ArtworkProvider.forIcon("mic"))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()

    /** Which voice mode a tapped pseudo-item starts, or null for normal items. */
    private fun voiceModeFor(items: List<MediaItem>): VoiceMode? = when {
        items.any { it.mediaId == TALK_ID } -> VoiceMode.ASSISTANT
        items.any { it.mediaId == CHAT_ID || it.mediaId == CHAT_THINK_ID || it.mediaId == CHAT_SPEAK_ID } -> VoiceMode.CHAT
        items.any { it.mediaId == MY_LIST_TALK_ID } -> VoiceMode.MY_LIST
        else -> null
    }

    /** Custom buttons: play whatever the voice search or the mic test produced. */
    private fun playWhenFound(future: ListenableFuture<MutableList<MediaItem>>) {
        future.addListener({
            val items = future.get()
            if (items.isNotEmpty()) {
                // A book handed over first (no spoken reply before it: "przewiń 5 minut", "wznów", a book
                // the AI picked) must start where it was left, not at 0:00. A book queued after a reply
                // gets its position in onMediaItemTransition.
                val first = items.first().mediaId
                val start = if (isTransient(first)) 0L else Positions.get(first)
                if (!isTransient(first)) Diag.log("Voice: play $first from ${start / 1000}s")
                player.setMediaItems(items, 0, start)
                player.prepare()
                player.play()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    /** Bookmark just made with the player button: its button shows "Zakładka ✓ 1:23:45" for a few seconds. */
    private var bookmarkFlash: Bookmark? = null

    /** Bookmarks the current book here (or the book a voice request interrupted, where it stopped). */
    private fun bookmarkHere(): Bookmark? {
        val current = currentNonTransientId()
        val id = current ?: previousId ?: return null
        val position = if (current != null) player.currentPosition else Positions.get(id)
        return Bookmarks.add(id, position)
    }

    /** Player button "Zakładka": tone + buzz, and the button confirms with the place. */
    private fun bookmarkFromButton(): Bookmark? {
        val mark = bookmarkHere()
        if (mark == null) {
            VoiceFeedback.play(VoiceFeedback.Sound.BUSY)
            return null
        }
        VoiceFeedback.play(VoiceFeedback.Sound.HEARD)
        VoiceFeedback.vibrate(this, twice = false)
        bookmarkFlash = mark
        session.setCustomLayout(customLayout())
        scope.launch {
            delay(4_000)
            if (bookmarkFlash == mark) {
                bookmarkFlash = null
                session.setCustomLayout(customLayout())
            }
        }
        return mark
    }

    /**
     * Makes [positionMs] the saved place of [bookId] before it plays from there (bookmark, "wróć do zakładki").
     * Playback is paused first, so the periodic save cannot put the old place back meanwhile, and the
     * guard against big jumps back sees the new place as the saved one.
     */
    private fun moveSavedPosition(bookId: String, positionMs: Long) {
        if (player.isPlaying) {
            savePosition()
            player.pause()
        }
        Positions.save(bookId, positionMs, 0)
        lastSeekAt = System.currentTimeMillis()
    }

    /** Phone: play [bookId] from a bookmark. */
    private fun playFrom(bookId: String, positionMs: Long) {
        Diag.log("Bookmark: play $bookId from ${positionMs / 1000}s (phone)")
        moveSavedPosition(bookId, positionMs)
        scope.launch {
            val item = runCatching { resolveOne(MediaItem.Builder().setMediaId(bookId).build()) }.getOrNull() ?: return@launch
            player.setMediaItems(listOf(item), 0, positionMs)
            player.prepare()
            player.play()
        }
    }

    /**
     * Reading voice for own books (Settings or "głos kobiecy"). The place is kept by sentence, since
     * the voices speak at different paces; a book playing right now goes on in the new voice.
     */
    private suspend fun switchBookVoice(
        voiceId: String,
        systemVoice: String? = Settings.systemVoiceName,
        systemRate: Float = Settings.systemVoiceRate,
        googleVoice: String = Settings.googleVoice,
        googleRate: Float = Settings.googleRate,
        piperRate: Float = Settings.piperRate,
    ): String {
        val voice = VoiceStore.voice(voiceId)
        if (!VoiceStore.isReady(voice.id)) {
            if (Offline.onMeteredNetwork(this)) return "Głos ${voice.spoken} trzeba najpierw pobrać w ustawieniach, najlepiej przez Wi-Fi."
            VoiceStore.download(this, voice.id)
            return "Pobieram głos ${voice.spoken}, to potrwa chwilę. Potem przełącz jeszcze raz."
        }
        if (voice.id == GoogleTts.ID && !GoogleTts.hasKey) return "Głos Google wymaga klucza – wpisz go w ustawieniach."
        val optionsChanged = when (voice.id) {
            SystemVoice.ID -> systemVoice != Settings.systemVoiceName || systemRate != Settings.systemVoiceRate
            GoogleTts.ID -> googleVoice != Settings.googleVoice || googleRate != Settings.googleRate
            else -> piperRate != Settings.piperRate
        }
        if (Settings.bookVoice == voice.id && !optionsChanged) return "Już czyta głos ${voice.spoken}."
        val playingOwn = player.currentMediaItem?.mediaId?.takeIf { OwnBooks.isOwn(it) }
        val ownId = playingOwn ?: previousId?.takeIf { OwnBooks.isOwn(it) }
        val oldPosition = if (playingOwn != null) player.currentPosition else ownId?.let { Positions.get(it) } ?: 0L
        val wasPlaying = player.playWhenReady
        if (playingOwn != null) {
            savePosition()
            player.stop()
        }
        val newPosition = withContext(Dispatchers.IO) {
            val index = ownId?.let { runCatching { BookAudio.sentenceAtMs(OwnBooks.bookId(it), oldPosition) }.getOrNull() }
            // Bookmarks of own books stay on their sentence too.
            val markSentences = Bookmarks.all.value.filter { OwnBooks.isOwn(it.bookId) }.mapNotNull { m ->
                runCatching { m to BookAudio.sentenceAtMs(OwnBooks.bookId(m.bookId), m.positionMs) }.getOrNull()
            }
            Settings.bookVoice = voice.id
            Settings.systemVoiceName = systemVoice
            Settings.systemVoiceRate = systemRate
            Settings.googleVoice = googleVoice
            Settings.googleRate = googleRate
            Settings.piperRate = piperRate
            BookAudio.release()
            if (voice.id == GoogleTts.ID) GoogleTts.refreshAll()
            Bookmarks.move(
                markSentences.mapNotNull { (m, i) ->
                    runCatching { m to BookAudio.startMsOfSentence(OwnBooks.bookId(m.bookId), i) }.getOrNull()
                }.toMap()
            )
            if (ownId == null || index == null) null
            else runCatching { BookAudio.startMsOfSentence(OwnBooks.bookId(ownId), index) }.getOrNull()
        }
        Diag.log("Book voice: ${BookAudio.wantedKey()} (${ownId ?: "no own book"} ${oldPosition / 1000}s -> ${newPosition?.div(1000)}s)")
        if (ownId != null && newPosition != null) {
            Positions.save(ownId, newPosition, 0)
            lastSeekAt = System.currentTimeMillis()
        }
        if (playingOwn != null) {
            runCatching { resolveOne(MediaItem.Builder().setMediaId(playingOwn).build()) }.getOrNull()?.let { item ->
                player.setMediaItems(listOf(item), 0, newPosition ?: oldPosition)
                player.prepare()
                player.playWhenReady = wasPlaying
            }
        }
        return "Czyta teraz głos ${voice.spoken}."
    }

    /** Car chat button "Model: …": basic ⇄ better, silently; the button and the Słucham tile show the new one. */
    private fun switchChatModel() {
        // A late press after the question went out (button not yet gone from the car screen): ignore.
        if (chatPhase == Phase.THINK || chatPhase == Phase.SPEAK) {
            busyPress("Model button")
            return
        }
        val oldLabel = modeLabel(VoiceMode.CHAT)
        Settings.chatPremium = !Settings.chatPremium
        OpenAiBackend.resetChat()
        ClaudeBackend.resetChat()
        Diag.log("Chat model (car button): ${Settings.chatModelLabel}")
        session.setCustomLayout(customLayout())
        notifyRoom()
        // The status screen ("Słucham… mów teraz" / "Czat z AI · gpt-5-mini") shows the new model at once.
        if (player.currentMediaItem?.mediaId == VOICE_STATUS_ID && lastStatusSubtitle == oldLabel) {
            showStatus(lastStatusTitle, modeLabel(VoiceMode.CHAT), chatPhase)
        }
    }

    /** Car buttons ±5 / ±15 min: jump within the book playing now (ignored for AI answers). */
    private fun jumpMinutes(minutes: Int) {
        val id = player.currentMediaItem?.mediaId ?: return
        if (isTransient(id)) return
        val end = if (player.duration == C.TIME_UNSET) Long.MAX_VALUE else (player.duration - 5_000L).coerceAtLeast(0)
        player.seekTo((player.currentPosition + minutes * 60_000L).coerceIn(0, end))
        Diag.log("Jump ${if (minutes > 0) "+" else ""}$minutes min in $id")
    }

    /** Own books in the pitch chosen in Settings; everything else (podcasts, YouTube, replies) as it is. */
    private fun applyBookPitch() {
        val id = player.currentMediaItem?.mediaId.orEmpty()
        val pitch = if (OwnBooks.isOwn(id)) Settings.bookPitch else 1f
        val now = player.playbackParameters
        if (now.pitch != pitch) player.playbackParameters = PlaybackParameters(now.speed, pitch)
    }

    private fun nextSpeed() {
        val current = player.playbackParameters.speed
        val index = SPEEDS.indices.minBy { abs(SPEEDS[it] - current) }
        player.setPlaybackSpeed(SPEEDS[(index + 1) % SPEEDS.size])
    }

    /** A voice turn or an AI answer is on the player screen (not a book). */
    private fun voiceOnScreen(): Boolean {
        val id = if (::player.isInitialized) player.currentMediaItem?.mediaId else null
        return id == VOICE_STATUS_ID || id?.startsWith(CHAT_PREFIX) == true || id?.startsWith(REPLY_PREFIX) == true
    }

    /**
     * Player buttons: for a book all of them; during a conversation / AI answer only the mic
     * ("Słucham" - interrupt and ask again), so the car screen stays clear.
     */
    private fun customLayout(): ImmutableList<CommandButton> {
        val speed = if (::player.isInitialized) player.playbackParameters.speed else 1.0f
        // Listening or thinking: one "Czekaj…" button (pressing it only ticks), so nobody presses five times.
        // Chat model button (a press switches it, nothing else happens): only while listening and while
        // waiting for the next question, where the switch applies to what is said next. Not while the
        // AI thinks or answers: that question already went to the old model.
        val modelButton = CommandButton.Builder()
            .setDisplayName("Model: ${Settings.chatModel}")
            .setIconResId(R.drawable.ic_model)
            .setSessionCommand(CMD_CHAT_MODEL)
            .build()
        val inChat = voiceMode == VoiceMode.CHAT
        if (chatPhase == Phase.LISTEN || chatPhase == Phase.THINK) {
            val wait = CommandButton.Builder()
                .setDisplayName("Czekaj…")
                .setIconResId(R.drawable.ic_think)
                .setSessionCommand(CMD_TALK)
                .build()
            return if (inChat && chatPhase == Phase.LISTEN) ImmutableList.of(wait, modelButton) else ImmutableList.of(wait)
        }
        if (voiceOnScreen()) {
            val mic = CommandButton.Builder()
                .setDisplayName("Słucham")
                .setIconResId(R.drawable.ic_mic)
                .setSessionCommand(CMD_TALK)
                .build()
            return if (inChat && chatPhase != Phase.SPEAK) ImmutableList.of(mic, modelButton) else ImmutableList.of(mic)
        }
        fun jump(minutes: Int, icon: Int) = CommandButton.Builder()
            .setDisplayName((if (minutes < 0) "Cofnij " else "Do przodu ") + "${kotlin.math.abs(minutes)} min")
            .setIconResId(icon)
            .setSessionCommand(JUMP_COMMANDS.getValue(minutes))
            .build()
        // Order = what the car shows first (the rest goes under "⋯"): mic, ±5 min, Przypomnij, ±15 min, …
        return ImmutableList.of(
            CommandButton.Builder()
                .setDisplayName(getString(R.string.action_talk))
                .setIconResId(R.drawable.ic_mic)
                .setSessionCommand(CMD_TALK)
                .build(),
            jump(-5, R.drawable.ic_back5),
            jump(5, R.drawable.ic_fwd5),
            CommandButton.Builder()
                .setDisplayName("Przypomnij")
                .setIconResId(R.drawable.ic_history)
                .setSessionCommand(CMD_RECAP)
                .build(),
            jump(-15, R.drawable.ic_back15),
            jump(15, R.drawable.ic_fwd15),
            // "Zapisz" (to Moja lista) was here; books being listened to are on the list already.
            CommandButton.Builder()
                .setDisplayName(bookmarkFlash?.let { "Zakładka ✓ ${clockLabel(it.positionMs)}" } ?: "Zakładka")
                .setIconResId(R.drawable.ic_bookmark)
                .setSessionCommand(CMD_BOOKMARK)
                .build(),
            CommandButton.Builder()
                .setDisplayName("Szybkość ${"%.2f".format(speed).trimEnd('0').trimEnd('.', ',')}×")
                .setIconResId(R.drawable.ic_speed)
                .setSessionCommand(CMD_SPEED)
                .build(),
        )
    }

    private fun numberedResults(): List<MediaItem> =
        Library.results.value.mapIndexed { i, e -> playable(e, i + 1) }

    /** [childrenStyle]: how Android Auto lays out this folder's items (list or grid of tiles). */
    private fun folder(id: String, title: String, childrenStyle: Int = AutoHints.LIST): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setExtras(Bundle().apply {
                        putInt(AutoHints.PLAYABLE_STYLE, childrenStyle)
                        putInt(AutoHints.BROWSABLE_STYLE, childrenStyle)
                    })
                    .build()
            )
            .build()

    private fun talkItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(TALK_ID)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Szukaj głosem")
                    .setSubtitle(voiceStatus)
                    .setArtworkUri(ArtworkProvider.forIcon("mic"))
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build()
            )
            .build()

    /** Subtitle with how much is ready without coverage ("⬇ 2 h 10 min zapasu" / "⬇ cała"), as on the phone. */
    private fun carSubtitle(e: Entry): String = Offline.label(e)?.let { "${e.subtitle} · $it" } ?: e.subtitle

    /** Moja lista for the car: started items first under "Słuchane teraz", the rest under "Do posłuchania". */
    /** Tile next to "Mów" on Moja lista: opens the playlists (as on the phone, they are part of Moja lista). */
    private fun playlistsTile(): MediaItem =
        MediaItem.Builder()
            .setMediaId(PLAYLISTS)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("${getString(R.string.tab_playlists)} (${Playlists.all.value.size})")
                    .setArtworkUri(ArtworkProvider.forIcon("playlists"))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setExtras(Bundle().apply { putString(AutoHints.GROUP_TITLE, SHORTCUTS_GROUP) })
                    .build()
            )
            .build()

    /** "Słucham" first, then the user's playlists in their order; each opens as a grid of its books. */
    private fun playlistFolders(): List<MediaItem> {
        val list = Library.myList.value
        val ids = listOf(Playlists.LISTENING) + Playlists.all.value.map { it.id }
        val folders = ids.map { id ->
            folder(PLAYLIST_PREFIX + id, "${Playlists.label(id)} (${Playlists.select(list, id).size})", AutoHints.GRID)
        }
        return if (Playlists.all.value.isEmpty()) folders + playlistHint() else folders
    }

    /** Shown while there are no playlists yet: where to make them. */
    private fun playlistHint(): MediaItem =
        MediaItem.Builder()
            .setMediaId("info:playlists")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Playlisty zakładasz na telefonie")
                    .setSubtitle("Przytrzymaj książkę na Mojej liście")
                    .setIsBrowsable(false)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    /** Books of one playlist, ordered like Moja lista (listened recently first); no numbers here. */
    private fun playlistItems(id: String): List<MediaItem> =
        Library.visible(Playlists.select(Library.myList.value, id), null).map { e ->
            playable(e, null, group = if (Positions.get(e.id) > 0) "Słuchane teraz" else "Do posłuchania")
        }

    /** Tile next to "Playlisty" on Moja lista. */
    private fun bookmarksTile(): MediaItem =
        MediaItem.Builder()
            .setMediaId(BOOKMARKS)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Zakładki (${Bookmarks.all.value.count { Library.find(it.bookId) != null }})")
                    .setArtworkUri(ArtworkProvider.forIcon("bookmark"))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                    .setExtras(Bundle().apply {
                        putString(AutoHints.GROUP_TITLE, SHORTCUTS_GROUP)
                        putInt(AutoHints.BROWSABLE_STYLE, AutoHints.GRID)
                    })
                    .build()
            )
            .build()

    /** Books with bookmarks (marked most recently first), as cover tiles; each opens its bookmarks. */
    private fun bookmarkBooks(): List<MediaItem> {
        val books = Bookmarks.books().mapNotNull { Library.find(it) }
        if (books.isEmpty()) return listOf(bookmarkHint())
        return books.map { e ->
            val count = Bookmarks.of(e.id).size
            MediaItem.Builder()
                .setMediaId(BOOKMARK_BOOK_PREFIX + e.id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(e.title)
                        .setSubtitle(if (count == 1) "1 zakładka" else "$count zakładk${if (count % 10 in 2..4 && count % 100 !in 12..14) "i" else "ek"}")
                        .setArtworkUri(ArtworkProvider.forUrl(e.artwork))
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .setExtras(Bundle().apply { putInt(AutoHints.PLAYABLE_STYLE, AutoHints.LIST) })
                        .build()
                )
                .build()
        }
    }

    private fun bookmarkHint(): MediaItem =
        MediaItem.Builder()
            .setMediaId("info:bookmarks")
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle("Nie ma jeszcze zakładek")
                    .setSubtitle("Przycisk „Zakładka” w odtwarzaczu albo powiedz „zakładka”")
                    .setIsBrowsable(false)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    /** Bookmarks of one book in the order of the recording: "1:23:45", tap = play from there. */
    private fun bookmarkItems(bookId: String): List<MediaItem> {
        val e = Library.find(bookId) ?: return emptyList()
        return Bookmarks.of(bookId).map { mark ->
            MediaItem.Builder()
                .setMediaId(Bookmarks.mediaId(mark))
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(clockLabel(mark.positionMs))
                        .setSubtitle(listOf(bookmarkDate(mark.createdAt), shortTitle(e.title)).filter { it.isNotEmpty() }.joinToString(" · "))
                        .setArtworkUri(ArtworkProvider.forUrl(e.artwork))
                        .setIsBrowsable(false)
                        .setIsPlayable(true)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
                        .build()
                )
                .build()
        }
    }

    private fun notifyBookmarks() {
        session.notifyChildrenChanged(MY_LIST, Library.visibleMyList().size + 3, null)
        session.notifyChildrenChanged(BOOKMARKS, Bookmarks.books().size, null)
        Bookmarks.books().forEach { session.notifyChildrenChanged(BOOKMARK_BOOK_PREFIX + it, Bookmarks.of(it).size, null) }
    }

    private fun notifyPlaylists() {
        session.notifyChildrenChanged(PLAYLISTS, Playlists.all.value.size + 1, null)
        (listOf(Playlists.LISTENING) + Playlists.all.value.map { it.id }).forEach {
            session.notifyChildrenChanged(PLAYLIST_PREFIX + it, Playlists.select(Library.myList.value, it).size, null)
        }
    }

    /** Car "Książki": started books first (most recent on top), like Moja lista; a note while the voice is missing. */
    private fun ownBookItems(): List<MediaItem> {
        val books = Library.visible(OwnBooks.entries.value, null)
        if (books.isEmpty()) return listOf(infoItem("own:info", "Brak własnych książek", "Dodaj EPUB, DOCX, TXT lub PDF w telefonie (zakładka Książki)"))
        val google = Settings.bookVoice == GoogleTts.ID
        val items = books.mapIndexed { i, e ->
            // With the Google reader the driver sees whether the book plays without signal.
            val ready = if (google) GoogleTts.ready.value[OwnBooks.bookId(e.id)] else null
            val shown = when {
                ready == null -> e
                ready >= 0.999f -> e.copy(subtitle = "${e.subtitle} · gotowa offline")
                ready > 0f -> e.copy(subtitle = "${e.subtitle} · Google ${(ready * 100).toInt()}%")
                else -> e
            }
            playable(shown, i + 1, group = if (Positions.get(e.id) > 0) "Słuchane teraz" else "Do posłuchania")
        }
        if (!VoiceStore.isReady()) {
            return listOf(infoItem("own:info", "Głos lektora nie jest pobrany", "Pobierz go w telefonie: Ustawienia, Głos lektora")) + items
        }
        return items
    }

    private fun infoItem(id: String, title: String, subtitle: String): MediaItem =
        MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setSubtitle(subtitle)
                    .setIsBrowsable(false)
                    .setIsPlayable(false)
                    .build()
            )
            .build()

    private fun myListItems(): List<MediaItem> =
        Library.visibleMyList().mapIndexed { i, e ->
            playable(e, i + 1, group = if (Positions.get(e.id) > 0) "Słuchane teraz" else "Do posłuchania")
        }

    /**
     * [number] prefixes the title on lists so "graj pozycję 5" maps to what the driver sees.
     * [streamUrl] is set only when actually playing; browse items of YouTube entries carry no URI.
     * [group] puts the item under a heading in Android Auto. Progress is shown as a bar on the tile.
     */
    private fun playable(entry: Entry, number: Int?, streamUrl: String? = null, group: String? = null): MediaItem {
        val e = if (OwnBooks.isOwn(entry.id)) entry.copy(subtitle = entry.subtitle.replace("czyta Piper", VoiceStore.readerLabel(pl.caraudio.lektor.books.BookLanguage.of(OwnBooks.bookId(entry.id))))) else entry
        val youTube = YouTube.isYouTube(e)
        val uri = streamUrl ?: if (youTube) null else e.uri.ifEmpty { null }
        val extras = Bundle().apply {
            group?.let { putString(AutoHints.GROUP_TITLE, it) }
            when {
                Offline.progress.value.containsKey(e.id) -> putLong(AutoHints.DOWNLOAD_STATUS, AutoHints.DOWNLOADING)
                Offline.isComplete(e.id) -> putLong(AutoHints.DOWNLOAD_STATUS, AutoHints.DOWNLOADED)
            }
            when {
                Positions.isFinished(e.id) -> putInt(AutoHints.COMPLETION_STATUS, AutoHints.FULLY_PLAYED)
                Positions.get(e.id) > 0 -> {
                    putInt(AutoHints.COMPLETION_STATUS, AutoHints.PARTIALLY_PLAYED)
                    Positions.progress(e)?.let { putDouble(AutoHints.COMPLETION_PERCENTAGE, it.toDouble()) }
                }
            }
        }
        return MediaItem.Builder()
            .setMediaId(e.id)
            .setUri(uri)
            // YouTube URLs change on every resolve; the cache is keyed by the item instead.
            .setCustomCacheKey(e.id)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(if (number != null) "$number. ${e.title}" else e.title)
                    .setArtist(carSubtitle(e))
                    .setSubtitle(carSubtitle(e))
                    .setArtworkUri(ArtworkProvider.forUrl(e.artwork))
                    .setIsBrowsable(false)
                    .setIsPlayable(youTube || e.uri.isNotEmpty())
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
                    .setExtras(extras)
                    .build()
            )
            .build()
    }
}

/** Android Auto browse hints (MediaDescription extras understood by the car's media UI). */
private object AutoHints {
    const val BROWSABLE_STYLE = "android.media.browse.CONTENT_STYLE_BROWSABLE_HINT"
    const val PLAYABLE_STYLE = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
    const val GROUP_TITLE = "android.media.browse.CONTENT_STYLE_GROUP_TITLE_HINT"
    const val LIST = 1
    const val SINGLE_ITEM_STYLE = "android.media.browse.CONTENT_STYLE_SINGLE_ITEM_HINT"
    const val GRID = 2

    const val COMPLETION_STATUS = "android.media.extra.PLAYBACK_STATUS"
    const val PARTIALLY_PLAYED = 1
    const val FULLY_PLAYED = 2

    const val DOWNLOAD_STATUS = "android.media.extra.DOWNLOAD_STATUS"
    const val DOWNLOADING = 1L
    const val DOWNLOADED = 2L
    const val COMPLETION_PERCENTAGE = "androidx.media.MediaItem.Extras.COMPLETION_PERCENTAGE"

    /** Root defaults: tabs as tabs, items as lists (Moja lista overrides with a grid). */
    fun rootExtras() = Bundle().apply {
        putInt(BROWSABLE_STYLE, LIST)
        putInt(PLAYABLE_STYLE, LIST)
    }
}
