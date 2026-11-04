package pl.caraudio.lektor

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Sideways-scrolling strip above Moja lista: "Wszystkie · Słucham · <playlists> · ✎".
 * [counts] gives the number of books per selection.
 */
@Composable
internal fun PlaylistStrip(
    selection: String,
    playlists: List<Playlist>,
    count: (String) -> Int,
    onSelect: (String) -> Unit,
    onEdit: () -> Unit,
) {
    // Chips scroll sideways; ✎ stays pinned on the right, always visible.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val choices = listOf(Playlists.ALL, Playlists.LISTENING) + playlists.map { it.id }
            choices.forEach { id ->
                PlaylistChip(Playlists.label(id), count(id), selected = id == selection) { onSelect(id) }
            }
        }
        Spacer(Modifier.width(6.dp))
        Surface(
            onClick = onEdit,
            shape = RoundedCornerShape(16.dp),
            color = Color.Transparent,
            border = BorderStroke(1.dp, LektorColors.SurfaceHigh),
        ) {
            Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (playlists.isEmpty()) Icons.Rounded.Add else Icons.Rounded.Edit,
                    "Playlisty",
                    tint = LektorColors.TextDim,
                    modifier = Modifier.size(16.dp),
                )
                if (playlists.isEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text("Nowa playlista", style = MaterialTheme.typography.labelMedium, color = LektorColors.TextDim)
                }
            }
        }
    }
}

@Composable
private fun PlaylistChip(label: String, count: Int, selected: Boolean, onClick: () -> Unit) {
    val color = if (selected) LektorColors.MyList else LektorColors.TextDim
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) LektorColors.MyList.copy(alpha = 0.18f) else Color.Transparent,
        border = BorderStroke(1.dp, if (selected) LektorColors.MyList else LektorColors.SurfaceHigh),
    ) {
        Text(
            "$label $count",
            color = color,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/**
 * "Na których playlistach?" with checkboxes, for a long press on a book or "dodaj" in Szukaj.
 * Nothing changes until "Gotowe"; [onDone] gets the chosen playlist ids.
 */
@Composable
internal fun PlaylistPickerDialog(
    entry: Entry,
    adding: Boolean,
    onDismiss: () -> Unit,
    onDone: (Set<String>) -> Unit,
) {
    val playlists by Playlists.all.collectAsStateWithLifecycle()
    var checked by remember { mutableStateOf(Playlists.of(entry.id)) }
    var newName by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LektorColors.Surface,
        title = { Text(if (adding) "Dodaj do Mojej listy" else "Playlisty") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(entry.title, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (adding) "Możesz od razu wybrać playlisty (albo żadnej)." else "Na których playlistach?",
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                )
                Spacer(Modifier.height(8.dp))
                playlists.forEach { p ->
                    val on = p.id in checked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { checked = if (on) checked - p.id else checked + p.id }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (on) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                            null,
                            tint = if (on) LektorColors.MyList else LektorColors.TextDim,
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
                val name = newName
                if (name == null) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { newName = "" }
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Add, null, tint = LektorColors.Accent)
                        Spacer(Modifier.width(12.dp))
                        Text("Nowa playlista", color = LektorColors.Accent, style = MaterialTheme.typography.bodyLarge)
                    }
                } else {
                    NewPlaylistField(name, onChange = { newName = it }) { created ->
                        checked = checked + created.id
                        newName = null
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDone(checked) }) { Text("Gotowe", color = LektorColors.Accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Anuluj") } },
    )
}

/**
 * Text field + ✓ that creates a playlist (or picks the existing one with that name). Focused with the
 * keyboard up at once; Enter creates too. No example text inside: it looked like an entered name.
 */
@Composable
private fun NewPlaylistField(value: String, onChange: (String) -> Unit, onCreated: (Playlist) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val create = { if (value.isNotBlank()) onCreated(Playlists.create(value)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            label = { Text("Nazwa playlisty") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { create() }),
            modifier = Modifier
                .weight(1f)
                .focusRequester(focus),
        )
        IconButton(onClick = create, enabled = value.isNotBlank()) {
            Icon(
                Icons.Rounded.Check,
                "Utwórz playlistę",
                tint = if (value.isNotBlank()) LektorColors.MyList else LektorColors.TextDim.copy(alpha = 0.4f),
            )
        }
    }
}

/** Playlists screen (✎ at the end of the strip): new, rename, delete, order. */
@Composable
internal fun PlaylistEditorDialog(count: (String) -> Int, onDismiss: () -> Unit) {
    val playlists by Playlists.all.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<String?>(null) }
    var editName by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf<String?>(null) }
    var toDelete by remember { mutableStateOf<Playlist?>(null) }

    toDelete?.let { p ->
        AlertDialog(
            onDismissRequest = { toDelete = null },
            containerColor = LektorColors.Surface,
            title = { Text("Usunąć playlistę „${p.name}”?") },
            text = { Text("Książki zostają na Mojej liście.", style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(onClick = {
                    Playlists.delete(p.id)
                    toDelete = null
                }) { Text("Usuń playlistę", color = LektorColors.Error) }
            },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text("Anuluj") } },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LektorColors.Surface,
        title = { Text("Playlisty") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text("Stałe", style = MaterialTheme.typography.labelMedium, color = LektorColors.TextDim)
                listOf(Playlists.ALL, Playlists.LISTENING).forEach { id ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(Playlists.label(id), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text("${count(id)}", color = LektorColors.TextDim)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Twoje", style = MaterialTheme.typography.labelMedium, color = LektorColors.TextDim)
                if (playlists.isEmpty()) {
                    Text(
                        "Nie masz jeszcze playlist. Załóż pierwszą poniżej albo przytrzymaj książkę na liście.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LektorColors.TextDim,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                playlists.forEachIndexed { i, p ->
                    if (editing == p.id) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            OutlinedTextField(
                                value = editName,
                                onValueChange = { editName = it },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(onClick = {
                                Playlists.rename(p.id, editName)
                                editing = null
                            }) { Icon(Icons.Rounded.Check, "Zapisz nazwę", tint = LektorColors.MyList) }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(booksLabel(count(p.id)), style = MaterialTheme.typography.labelSmall, color = LektorColors.TextDim)
                            }
                            IconButton(onClick = { Playlists.move(p.id, -1) }, enabled = i > 0, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.KeyboardArrowUp, "Wyżej", tint = LektorColors.TextDim.copy(alpha = if (i > 0) 1f else 0.3f))
                            }
                            IconButton(
                                onClick = { Playlists.move(p.id, 1) },
                                enabled = i < playlists.lastIndex,
                                modifier = Modifier.size(36.dp),
                            ) {
                                Icon(
                                    Icons.Rounded.KeyboardArrowDown,
                                    "Niżej",
                                    tint = LektorColors.TextDim.copy(alpha = if (i < playlists.lastIndex) 1f else 0.3f),
                                )
                            }
                            IconButton(onClick = {
                                editing = p.id
                                editName = p.name
                            }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.Edit, "Zmień nazwę", tint = LektorColors.TextDim, modifier = Modifier.size(20.dp))
                            }
                            IconButton(onClick = { toDelete = p }, modifier = Modifier.size(36.dp)) {
                                Icon(Icons.Rounded.DeleteOutline, "Usuń playlistę", tint = LektorColors.TextDim, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                val name = newName
                if (name == null) {
                    Surface(
                        onClick = { newName = "" },
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, LektorColors.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Add, null, tint = LektorColors.Accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Nowa playlista", color = LektorColors.Accent)
                        }
                    }
                } else {
                    NewPlaylistField(name, onChange = { newName = it }) { newName = null }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Usunięcie playlisty nie kasuje książek.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Zamknij", color = LektorColors.Accent) } },
    )
}

/** "1 książka", "3 książki", "5 książek", "22 książki". */
internal fun booksLabel(n: Int): String {
    val word = when {
        n == 1 -> "książka"
        n % 10 in 2..4 && n % 100 !in 12..14 -> "książki"
        else -> "książek"
    }
    return "$n $word"
}

/**
 * "Zakładki (n)" in the book's panel: each bookmark with ▶ (play from there) and ✕ (remove, with
 * "Cofnij" for the last one removed), plus "Usuń wszystkie" after a confirmation.
 */
@Composable
private fun BookmarkSection(entry: Entry, onPlay: (Bookmark) -> Unit) {
    val all by Bookmarks.all.collectAsStateWithLifecycle()
    val marks = all.filter { it.bookId == entry.id }.sortedBy { it.positionMs }
    var lastRemoved by remember { mutableStateOf<Bookmark?>(null) }
    var confirmAll by remember { mutableStateOf(false) }

    Spacer(Modifier.height(12.dp))
    Text(
        if (marks.isEmpty()) "Zakładki" else "Zakładki (${marks.size})",
        style = MaterialTheme.typography.labelMedium,
        color = LektorColors.TextDim,
    )
    if (marks.isEmpty() && lastRemoved == null) {
        Text(
            "Brak. Dodasz je przyciskiem z zakładką w odtwarzaczu albo mówiąc „zakładka”.",
            style = MaterialTheme.typography.bodySmall,
            color = LektorColors.TextDim,
            modifier = Modifier.padding(vertical = 6.dp),
        )
    }
    marks.forEach { mark ->
        Row(
            Modifier
                .fillMaxWidth()
                .clickable { onPlay(mark) }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Bookmark, null, tint = LektorColors.Chat, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(12.dp))
            Text(clockLabel(mark.positionMs), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(10.dp))
            Text(
                bookmarkDate(mark.createdAt),
                style = MaterialTheme.typography.bodySmall,
                color = LektorColors.TextDim,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { onPlay(mark) }) {
                Icon(Icons.Rounded.PlayArrow, "Graj od zakładki", tint = LektorColors.Accent)
            }
            IconButton(onClick = {
                Bookmarks.remove(mark)
                lastRemoved = mark
            }) {
                Icon(Icons.Rounded.Close, "Usuń zakładkę", tint = LektorColors.TextDim)
            }
        }
    }
    val removed = lastRemoved
    if (removed != null) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Usunięto ${clockLabel(removed.positionMs)}",
                style = MaterialTheme.typography.bodySmall,
                color = LektorColors.TextDim,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = {
                Bookmarks.restore(removed)
                lastRemoved = null
            }) { Text("Cofnij", color = LektorColors.Accent) }
        }
    }
    if (marks.size > 1) {
        TextButton(onClick = { confirmAll = true }) {
            Text("Usuń wszystkie zakładki", color = LektorColors.Error)
        }
    }
    if (confirmAll) {
        AlertDialog(
            onDismissRequest = { confirmAll = false },
            title = { Text("Usunąć wszystkie zakładki?") },
            text = { Text("${marks.size} zakładek w „${entry.title}”. Tego nie da się cofnąć.") },
            confirmButton = {
                TextButton(onClick = {
                    Bookmarks.removeAll(entry.id)
                    lastRemoved = null
                    confirmAll = false
                }) { Text("Usuń", color = LektorColors.Error) }
            },
            dismissButton = { TextButton(onClick = { confirmAll = false }) { Text("Anuluj") } },
        )
    }
}

/**
 * Long press on a book: one panel for everything about it. The top part is about this book
 * (playlists, download, remove); the bottom part, set apart, is about the whole list shown
 * ("Ułóż kolejność książek" enters the arrange mode for all of them).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookMenuSheet(
    entry: Entry,
    listName: String,
    canArrange: Boolean,
    onDismiss: () -> Unit,
    onDownload: (remove: Boolean) -> Unit,
    onRemove: () -> Unit,
    onArrange: () -> Unit,
    onPlayBookmark: (Bookmark) -> Unit,
) {
    val playlists by Playlists.all.collectAsStateWithLifecycle()
    val running by Offline.progress.collectAsStateWithLifecycle()
    Offline.changes.collectAsStateWithLifecycle().value
    var newName by remember { mutableStateOf<String?>(null) }

    // Opens fully at once, so the "whole list" part is not hidden below the edge.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, containerColor = LektorColors.Surface) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 24.dp)
        ) {
            Text(
                entry.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(12.dp))
            Text("Na playlistach", style = MaterialTheme.typography.labelMedium, color = LektorColors.TextDim)
            // Every tick is saved at once; closing the panel is all that is left to do.
            playlists.forEach { p ->
                val on = entry.id in p.items
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { if (on) Playlists.remove(entry.id, p.id) else Playlists.add(entry.id, p.id) }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (on) Icons.Rounded.CheckBox else Icons.Rounded.CheckBoxOutlineBlank,
                        null,
                        tint = if (on) LektorColors.MyList else LektorColors.TextDim,
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(p.name, style = MaterialTheme.typography.bodyLarge)
                }
            }
            val name = newName
            if (name == null) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { newName = "" }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Add, null, tint = LektorColors.Accent)
                    Spacer(Modifier.width(12.dp))
                    Text("Nowa playlista", color = LektorColors.Accent, style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                NewPlaylistField(name, onChange = { newName = it }) { created ->
                    Playlists.add(entry.id, created.id)
                    newName = null
                }
            }

            BookmarkSection(entry, onPlayBookmark)

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (YouTube.isYouTube(entry)) {
                    val downloading = running.containsKey(entry.id)
                    val complete = Offline.isComplete(entry.id)
                    TextButton(onClick = { onDownload(complete) }, enabled = !downloading) {
                        Icon(
                            if (complete) Icons.Rounded.DownloadDone else Icons.Rounded.Download,
                            null,
                            tint = LektorColors.Chat,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            when {
                                downloading -> "Pobieranie…"
                                complete -> "Usuń pobrane"
                                else -> "Pobierz całą"
                            },
                            color = LektorColors.Chat,
                        )
                    }
                }
                TextButton(onClick = onRemove) {
                    Icon(Icons.Rounded.DeleteOutline, null, tint = LektorColors.Error, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Usuń z listy", color = LektorColors.Error)
                }
            }

            // The whole list, set apart: a thicker line, its own heading with the list's name.
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(thickness = 2.dp, color = LektorColors.SurfaceHigh)
            Spacer(Modifier.height(14.dp))
            Text("Cała lista „$listName”", style = MaterialTheme.typography.labelMedium, color = LektorColors.TextDim)
            Spacer(Modifier.height(8.dp))
            if (canArrange) {
                Surface(
                    onClick = onArrange,
                    shape = RoundedCornerShape(14.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, LektorColors.MyList),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.SwapVert, null, tint = LektorColors.MyList, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Ułóż kolejność książek", color = LektorColors.MyList, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Przeciągasz wszystkie książki z kolejki; „Słuchane teraz” układają się same.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                )
            } else {
                Text(
                    "Ta lista układa się sama – ostatnio słuchane na górze.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LektorColors.TextDim,
                )
            }
        }
    }
}
