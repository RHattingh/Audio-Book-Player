package com.bookplayer.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bookplayer.app.data.Book

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    library: LibraryViewModel,
    player: PlayerViewModel,
    onBookClick: (Book) -> Unit,
    onOpenPlayer: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val books by library.books.collectAsStateWithLifecycle()
    val libraryUri by library.libraryUri.collectAsStateWithLifecycle()
    val scanStatus by library.scanStatus.collectAsStateWithLifecycle()
    val error by library.error.collectAsStateWithLifecycle()
    val nowPlaying by player.book.collectAsStateWithLifecycle()
    val playback by player.state.collectAsStateWithLifecycle()

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) library.setLibrary(uri)
    }

    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val shownBooks = remember(books, query) { books.filter { matchesSearch(it, query) } }
    val focusRequester = remember { FocusRequester() }
    fun closeSearch() {
        searching = false
        query = ""
    }
    if (searching) BackHandler { closeSearch() }

    Scaffold(
        topBar = {
            if (searching) {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { closeSearch() }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search")
                        }
                    },
                    title = {
                        TextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("Search title or author") },
                            singleLine = true,
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent,
                            ),
                            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                        )
                        LaunchedEffect(Unit) { focusRequester.requestFocus() }
                    },
                    actions = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                )
            } else TopAppBar(
                title = { Text("Library") },
                actions = {
                    if (books.isNotEmpty()) {
                        IconButton(onClick = { searching = true }) {
                            Icon(Icons.Default.Search, contentDescription = "Search")
                        }
                    }
                    if (libraryUri != null) {
                        IconButton(onClick = library::rescan, enabled = scanStatus == null) {
                            Icon(Icons.Default.Refresh, contentDescription = "Rescan library")
                        }
                    }
                    IconButton(onClick = { pickFolder.launch(null) }) {
                        Icon(Icons.Default.FolderOpen, contentDescription = "Choose audiobook folder")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = "Settings")
                    }
                },
            )
        },
        bottomBar = {
            nowPlaying?.let { book ->
                MiniPlayer(book, playback.playWhenReady, onClick = onOpenPlayer, onTogglePlay = player::togglePlay)
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            scanStatus?.let {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
            }
            when {
                libraryUri == null -> EmptyMessage(
                    "Choose the folder on your phone that holds your audiobooks (MP3 or M4B).",
                    buttonText = "Choose audiobook folder",
                    onButton = { pickFolder.launch(null) },
                )
                books.isEmpty() && scanStatus == null -> EmptyMessage(
                    "No MP3 or M4B audiobooks found in this folder.",
                    buttonText = "Choose another folder",
                    onButton = { pickFolder.launch(null) },
                )
                shownBooks.isEmpty() && query.isNotBlank() -> Text(
                    "No books match \"$query\".",
                    modifier = Modifier.padding(24.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(150.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    items(shownBooks, key = { it.id }) { book ->
                        BookCard(
                            book,
                            onClick = { onBookClick(book) },
                            onSetFinished = { player.setFinished(book, it) },
                        )
                    }
                }
            }
        }
    }
}

/**
 * Search: every word in [query] must appear in the title or the author (any order, any case).
 * A word may use wildcards: `*` for any run of characters, `?` for one character,
 * e.g. "moy* adr?ft" finds "Adrift" by Brian Moyer.
 */
private fun matchesSearch(book: Book, query: String): Boolean {
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val fields = listOfNotNull(book.title, book.author)
    return words.all { word ->
        val pattern = word.split('*').joinToString(".*") { part ->
            part.split('?').joinToString(".") { Regex.escape(it) }
        }
        val regex = Regex(pattern, RegexOption.IGNORE_CASE)
        fields.any { regex.containsMatchIn(it) }
    }
}

/** Tap to play; long-press for a menu to mark the book finished / not finished. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookCard(book: Book, onClick: () -> Unit, onSetFinished: (Boolean) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Column(
        Modifier.clip(RoundedCornerShape(8.dp)).combinedClickable(onClick = onClick, onLongClick = { menuOpen = true })
    ) {
        Box {
            Cover(
                book.coverPath, contentDescription = null,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(8.dp)),
            )
            if (book.finished) {
                Icon(
                    Icons.Default.CheckCircle, contentDescription = "Finished",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp)
                        .background(MaterialTheme.colorScheme.surface, CircleShape),
                )
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(
                    text = { Text(if (book.finished) "Mark as not finished" else "Mark as finished") },
                    leadingIcon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                    onClick = {
                        onSetFinished(!book.finished)
                        menuOpen = false
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        book.author?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (book.finished) {
            Text("Finished", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        } else if (book.durationMs > 0) {
            Spacer(Modifier.height(4.dp))
            if (book.progressMs > 0) {
                LinearProgressIndicator(
                    progress = { (book.progressMs.toFloat() / book.durationMs).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("${formatDuration(book.durationMs - book.progressMs)} left", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Text(formatDuration(book.durationMs), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun MiniPlayer(book: Book, playing: Boolean, onClick: () -> Unit, onTogglePlay: () -> Unit) {
    Surface(tonalElevation = 3.dp, shadowElevation = 3.dp) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onClick).navigationBarsPadding().padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(book.coverPath, null, Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                book.author?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 1) }
            }
            IconButton(onClick = onTogglePlay) {
                Icon(
                    if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (playing) "Pause" else "Play",
                )
            }
        }
    }
}

@Composable
private fun EmptyMessage(text: String, buttonText: String, onButton: () -> Unit) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(text, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(16.dp))
            Button(onClick = onButton) { Text(buttonText) }
        }
    }
}
