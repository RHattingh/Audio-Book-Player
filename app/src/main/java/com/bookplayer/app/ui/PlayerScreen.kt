package com.bookplayer.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BedtimeOff
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Locale
import kotlin.math.roundToInt

private val SPEEDS = listOf(0.75f, 1.0f, 1.1f, 1.25f, 1.5f, 1.75f, 2.0f, 2.5f, 3.0f)
private val SLEEP_PRESETS = listOf(5, 10, 15, 20, 30, 45, 60)

private class PendingBookmark(val fileIndex: Int, val positionMs: Long, val progressMs: Long)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(vm: PlayerViewModel, onClose: () -> Unit) {
    val book by vm.book.collectAsStateWithLifecycle()
    val files by vm.files.collectAsStateWithLifecycle()
    val chapters by vm.chapters.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val bookmarks by vm.bookmarks.collectAsStateWithLifecycle()
    val sleepRemaining by vm.sleepRemainingMs.collectAsStateWithLifecycle()
    val sleepEnabled by vm.sleepEnabled.collectAsStateWithLifecycle()
    val sleepMinutes by vm.sleepMinutes.collectAsStateWithLifecycle()
    val shakeToReset by vm.shakeToReset.collectAsStateWithLifecycle()
    val longSkip by vm.longSkipMinutes.collectAsStateWithLifecycle()
    val motionSensitivity by vm.motionSensitivity.collectAsStateWithLifecycle()

    var showBookmarks by remember { mutableStateOf(false) }
    var showChapters by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var pendingBookmark by remember { mutableStateOf<PendingBookmark?>(null) }

    val hasChapters = chapters.size > 1
    val chapterIndex = currentChapterIndex(chapters, state.fileIndex, state.positionMs)
    /** Start of a file inside the whole book. */
    fun fileOffset(fileIndex: Int) = files.take(fileIndex).sumOf { it.durationMs }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Now playing") },
                navigationIcon = {
                    IconButton(onClick = onClose) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Back to library") }
                },
                actions = {
                    if (hasChapters) {
                        IconButton(onClick = { showChapters = true }) {
                            Icon(Icons.AutoMirrored.Filled.List, contentDescription = "Chapters")
                        }
                    }
                    IconButton(onClick = { showBookmarks = true }) { Icon(Icons.Default.Bookmarks, contentDescription = "Bookmarks") }
                    Box {
                        IconButton(onClick = { showMenu = true }) { Icon(Icons.Default.MoreVert, contentDescription = "More") }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            val b = book
                            if (b != null) {
                                DropdownMenuItem(
                                    text = { Text(if (b.finished) "Mark as not finished" else "Mark as finished") },
                                    leadingIcon = { Icon(Icons.Default.CheckCircle, contentDescription = null) },
                                    onClick = {
                                        vm.setFinished(b, !b.finished)
                                        showMenu = false
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        val current = book
        if (current == null || !state.hasMedia) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val bookPosition = fileOffset(state.fileIndex) + state.positionMs

        // The seek bar covers the current chapter when there are chapters, otherwise the current file.
        val chapter = chapters.getOrNull(chapterIndex)
        val next = chapters.getOrNull(chapterIndex + 1)
        val rangeStart = if (hasChapters && chapter != null && chapter.fileIndex == state.fileIndex) chapter.startMs else 0L
        val rangeEnd = if (hasChapters && next != null && next.fileIndex == state.fileIndex) next.startMs else state.durationMs

        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(8.dp))
            Cover(current.coverPath, current.title, Modifier.fillMaxWidth(0.8f).aspectRatio(1f).clip(RoundedCornerShape(12.dp)))
            Spacer(Modifier.height(16.dp))
            Text(current.title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
            current.author?.let {
                Text(it, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (current.finished) {
                Text("Finished", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }

            if (hasChapters && chapter != null) {
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::previousChapter) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous chapter")
                    }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { showChapters = true }.padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(chapter.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Chapter ${chapterIndex + 1} of ${chapters.size}",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = vm::nextChapter, enabled = chapterIndex < chapters.size - 1) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Next chapter")
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            SeekBar(
                positionMs = state.positionMs - rangeStart,
                durationMs = (rangeEnd - rangeStart).coerceAtLeast(0),
                onSeek = { vm.seekTo(rangeStart + it) },
            )
            Text(
                "${formatDuration(current.durationMs - bookPosition)} left in book",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                LongSkipButton(Icons.Default.FastRewind, "-${longSkip}m", "Back $longSkip minutes", vm::longSeekBack)
                IconButton(onClick = vm::seekBack, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Default.Replay30, contentDescription = "Back 30 seconds", modifier = Modifier.size(36.dp))
                }
                FilledIconButton(onClick = vm::togglePlay, modifier = Modifier.size(76.dp)) {
                    Icon(
                        if (state.playWhenReady) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (state.playWhenReady) "Pause" else "Play",
                        modifier = Modifier.size(44.dp),
                    )
                }
                IconButton(onClick = vm::seekForward, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Default.Forward30, contentDescription = "Forward 30 seconds", modifier = Modifier.size(36.dp))
                }
                LongSkipButton(Icons.Default.FastForward, "+${longSkip}m", "Forward $longSkip minutes", vm::longSeekForward)
            }

            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                SpeedButton(state.speed, onSpeed = { vm.setSpeed(it) })
                TextButton(onClick = { showSleep = true }) {
                    Icon(if (sleepEnabled) Icons.Default.Bedtime else Icons.Default.BedtimeOff, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        when {
                            !sleepEnabled -> "Sleep off"
                            sleepRemaining != null -> formatTime(sleepRemaining!!)
                            else -> "$sleepMinutes min"
                        }
                    )
                }
                TextButton(onClick = {
                    pendingBookmark = PendingBookmark(state.fileIndex, state.positionMs, bookPosition)
                }) {
                    Icon(Icons.Default.BookmarkAdd, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Bookmark")
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showSleep) {
        SleepTimerDialog(
            enabled = sleepEnabled, minutes = sleepMinutes, shake = shakeToReset, sensitivity = motionSensitivity,
            onEnabled = vm::setSleepEnabled, onMinutes = vm::setSleepMinutes, onShake = vm::setShakeToReset,
            onSensitivity = vm::setMotionSensitivity,
            onDismiss = { showSleep = false },
        )
    }

    pendingBookmark?.let { mark ->
        AddBookmarkDialog(
            atText = formatTime(mark.progressMs),
            onSave = { label ->
                vm.addBookmark(label, mark.fileIndex, mark.positionMs, mark.progressMs)
                pendingBookmark = null
            },
            onDismiss = { pendingBookmark = null },
        )
    }

    if (showChapters) {
        ModalBottomSheet(onDismissRequest = { showChapters = false }) {
            Text("Chapters", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (chapterIndex - 2).coerceAtLeast(0))
            LazyColumn(state = listState) {
                itemsIndexed(chapters, key = { _, c -> c.chapterIndex }) { i, ch ->
                    val isCurrent = i == chapterIndex
                    ListItem(
                        headlineContent = {
                            Text(ch.title, fontWeight = if (isCurrent) FontWeight.Bold else null, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        },
                        leadingContent = { Text("${i + 1}", style = MaterialTheme.typography.labelLarge) },
                        trailingContent = { Text(formatTime(fileOffset(ch.fileIndex) + ch.startMs)) },
                        colors = if (isCurrent) {
                            ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                        } else {
                            ListItemDefaults.colors()
                        },
                        modifier = Modifier.clickable {
                            vm.goToChapter(ch)
                            showChapters = false
                        },
                    )
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }

    if (showBookmarks) {
        ModalBottomSheet(onDismissRequest = { showBookmarks = false }) {
            Text("Bookmarks", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            if (bookmarks.isEmpty()) {
                Text(
                    "No bookmarks yet. Tap Bookmark on the player to add one.",
                    modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            LazyColumn {
                items(bookmarks, key = { it.id }) { bm ->
                    val bmChapter = chapters.getOrNull(currentChapterIndex(chapters, bm.fileIndex, bm.positionMs))
                    ListItem(
                        headlineContent = { Text(bm.label) },
                        supportingContent = {
                            Text(formatTime(bm.progressMs) + if (hasChapters && bmChapter != null) " · ${bmChapter.title}" else "")
                        },
                        trailingContent = {
                            IconButton(onClick = { vm.deleteBookmark(bm) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete bookmark")
                            }
                        },
                        modifier = Modifier.clickable {
                            vm.goToBookmark(bm)
                            showBookmarks = false
                        },
                    )
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(16.dp))
        }
    }
}

@Composable
private fun LongSkipButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    description: String,
    onClick: () -> Unit,
) {
    Column(
        Modifier.clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = description, modifier = Modifier.size(28.dp))
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun SeekBar(positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val max = durationMs.coerceAtLeast(1).toFloat()
    val shown = dragging ?: positionMs.toFloat().coerceIn(0f, max)
    Slider(
        value = shown,
        onValueChange = { dragging = it },
        onValueChangeFinished = {
            dragging?.let { onSeek(it.toLong()) }
            dragging = null
        },
        valueRange = 0f..max,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime(shown.toLong()), style = MaterialTheme.typography.labelMedium)
        Text("-" + formatTime(durationMs - shown.toLong()), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun SpeedButton(speed: Float, onSpeed: (Float) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) {
            Icon(Icons.Default.Speed, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text(formatSpeed(speed))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            SPEEDS.forEach { s ->
                DropdownMenuItem(text = { Text(formatSpeed(s)) }, onClick = {
                    onSpeed(s)
                    open = false
                })
            }
        }
    }
}

private fun formatSpeed(speed: Float) = String.format(Locale.US, "%.2f", speed).trimEnd('0').trimEnd('.') + "×"

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SleepTimerDialog(
    enabled: Boolean,
    minutes: Int,
    shake: Boolean,
    sensitivity: Int,
    onEnabled: (Boolean) -> Unit,
    onMinutes: (Int) -> Unit,
    onShake: (Boolean) -> Unit,
    onSensitivity: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SwitchRow("Stop playback when I'm inactive", enabled, onEnabled)
                Spacer(Modifier.height(12.dp))
                Text("Stop after $minutes minutes with no activity", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SLEEP_PRESETS.forEach { m ->
                        FilterChip(selected = m == minutes, onClick = { onMinutes(m) }, label = { Text("$m") }, enabled = enabled)
                    }
                }
                Spacer(Modifier.height(8.dp))
                SwitchRow("Moving the phone resets the timer", shake, onShake)
                Text(
                    "Movement sensitivity: $sensitivity",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (shake) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Slider(
                    value = sensitivity.toFloat(),
                    onValueChange = { onSensitivity(it.roundToInt()) },
                    valueRange = 1f..9f,
                    steps = 7, // 7 stops between 1 and 9 → whole numbers only
                    enabled = shake,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("1 · firm shake", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("9 · light nudge", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "Touching the app, play/pause, seeking and headset buttons also reset it. " +
                        "The volume fades out over the last 30 seconds.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun AddBookmarkDialog(atText: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add bookmark") },
        text = {
            Column {
                Text("At $atText")
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(value = label, onValueChange = { label = it }, label = { Text("Note (optional)") }, singleLine = true)
            }
        },
        confirmButton = { TextButton(onClick = { onSave(label) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
