package com.bookplayer.app.ui

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.bookplayer.app.BookPlayerApp
import com.bookplayer.app.data.Book
import com.bookplayer.app.data.BookFile
import com.bookplayer.app.data.Bookmark
import com.bookplayer.app.data.Chapter
import com.bookplayer.app.playback.PlaybackService
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class LibraryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as BookPlayerApp

    val books: StateFlow<List<Book>> = app.database.bookDao().observeBooks()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val libraryUri: StateFlow<String?> = app.settings.libraryUri

    private val _scanStatus = MutableStateFlow<String?>(null)
    /** Progress text while scanning, null when idle. */
    val scanStatus: StateFlow<String?> = _scanStatus.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    init {
        if (libraryUri.value != null) rescan()
    }

    fun setLibrary(uri: Uri) {
        val resolver = app.contentResolver
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // Let go of the previous folder's permission so they don't pile up.
        libraryUri.value?.toUri()?.takeIf { it != uri }?.let { old ->
            runCatching { resolver.releasePersistableUriPermission(old, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        app.settings.setLibraryUri(uri.toString())
        rescan()
    }

    fun rescan() {
        val uri = libraryUri.value?.toUri() ?: return
        if (_scanStatus.value != null) return
        viewModelScope.launch {
            _scanStatus.value = "Looking for audiobooks…"
            _error.value = null
            try {
                app.scanner.scan(uri) { _scanStatus.value = it }
            } catch (e: SecurityException) {
                _error.value = "Lost access to the audiobook folder. Please choose it again."
            } catch (e: Exception) {
                _error.value = "Scan failed: ${e.message}"
            } finally {
                _scanStatus.value = null
            }
        }
    }
}

/** Index in [chapters] of the chapter playing at ([fileIndex], [positionMs]), or -1 if there are none. */
fun currentChapterIndex(chapters: List<Chapter>, fileIndex: Int, positionMs: Long): Int =
    chapters.indexOfLast { it.fileIndex < fileIndex || (it.fileIndex == fileIndex && it.startMs <= positionMs) }
        .let { if (it < 0 && chapters.isNotEmpty()) 0 else it }

data class PlaybackUi(
    val connected: Boolean = false,
    val hasMedia: Boolean = false,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val fileIndex: Int = 0,
    val speed: Float = 1f,
)

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as BookPlayerApp
    private val dao = app.database.bookDao()

    private val controllerFuture = MediaController.Builder(
        app, SessionToken(app, ComponentName(app, PlaybackService::class.java))
    ).buildAsync()
    private var controller: MediaController? = null

    private val _state = MutableStateFlow(PlaybackUi())
    val state: StateFlow<PlaybackUi> = _state.asStateFlow()

    val book: StateFlow<Book?> = app.nowPlayingBookId
        .flatMapLatest { id -> if (id == null) flowOf(null) else dao.observeBook(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val files: StateFlow<List<BookFile>> = app.nowPlayingBookId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.observeFiles(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val bookmarks: StateFlow<List<Bookmark>> = app.nowPlayingBookId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.observeBookmarks(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val chapters: StateFlow<List<Chapter>> = app.nowPlayingBookId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else dao.observeChapters(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val longSkipMinutes = app.settings.longSkipMinutes

    val sleepRemainingMs = app.sleepTimer.remainingMs
    val sleepEnabled = app.settings.sleepEnabled
    val sleepMinutes = app.settings.sleepMinutes
    val shakeToReset = app.settings.shakeToReset
    val motionSensitivity = app.settings.motionSensitivity
    fun setMotionSensitivity(value: Int) = app.settings.setMotionSensitivity(value)

    init {
        controllerFuture.addListener({
            val c = controllerFuture.get()
            controller = c
            c.addListener(object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) = refresh()
            })
            refresh()
        }, ContextCompat.getMainExecutor(app))

        // The position moves continuously, so poll it while the screen is alive.
        viewModelScope.launch {
            while (true) {
                delay(500)
                refresh()
            }
        }
    }

    private fun refresh() {
        val c = controller ?: return
        _state.value = PlaybackUi(
            connected = true,
            hasMedia = c.mediaItemCount > 0,
            isPlaying = c.isPlaying,
            playWhenReady = c.playWhenReady,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0,
            fileIndex = c.currentMediaItemIndex,
            speed = c.playbackParameters.speed,
        )
    }

    /** Starts [book] where it was left off, or just resumes it if it's already loaded. */
    fun playBook(book: Book) {
        if (app.nowPlayingBookId.value == book.id && _state.value.hasMedia && !book.finished) {
            controller?.play()
        } else {
            sendPlay(book.id)
        }
    }

    private fun sendPlay(bookId: String, fileIndex: Int = -1, positionMs: Long = -1) {
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_PLAY_BOOK, android.os.Bundle.EMPTY),
            bundleOf(
                PlaybackService.ARG_BOOK_ID to bookId,
                PlaybackService.ARG_FILE_INDEX to fileIndex,
                PlaybackService.ARG_POSITION_MS to positionMs,
                PlaybackService.ARG_PLAY to true,
            ),
        )
    }

    fun togglePlay() {
        val c = controller ?: return
        if (c.playWhenReady && c.playbackState != Player.STATE_ENDED) {
            c.pause()
            return
        }
        if (c.playbackState == Player.STATE_ENDED) {
            // Listening again after the end: start over and clear the finished mark.
            c.seekTo(0, 0)
            book.value?.let { b -> viewModelScope.launch { dao.setFinished(b.id, false) } }
        }
        c.play()
    }

    fun seekBack() = seekBy(-PlaybackService.SKIP_MS)
    fun seekForward() = seekBy(PlaybackService.SKIP_MS)
    fun longSeekBack() = seekBy(-longSkipMinutes.value * 60_000L)
    fun longSeekForward() = seekBy(longSkipMinutes.value * 60_000L)
    fun seekTo(positionMs: Long) = controller?.seekTo(positionMs)
    fun seekTo(fileIndex: Int, positionMs: Long) = controller?.seekTo(fileIndex, positionMs)
    fun setSpeed(speed: Float) = controller?.setPlaybackSpeed(speed)
    fun setLongSkipMinutes(minutes: Int) = app.settings.setLongSkipMinutes(minutes)

    /** Moves by [deltaMs] through the whole book, crossing into the previous/next file when needed. */
    private fun seekBy(deltaMs: Long) {
        val c = controller ?: return
        val fs = files.value
        if (fs.size <= 1 || fs.any { it.durationMs <= 0 }) {
            val duration = c.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
            c.seekTo((c.currentPosition + deltaMs).coerceIn(0, duration))
            return
        }
        val total = fs.sumOf { it.durationMs }
        val now = fs.take(c.currentMediaItemIndex).sumOf { it.durationMs } + c.currentPosition
        var remaining = (now + deltaMs).coerceIn(0, total - 1)
        for (file in fs) {
            if (remaining < file.durationMs || file.fileIndex == fs.last().fileIndex) {
                c.seekTo(file.fileIndex, remaining)
                return
            }
            remaining -= file.durationMs
        }
    }

    /** Back to the start of this chapter, or to the previous one when already near the start. */
    fun previousChapter() {
        val c = controller ?: return
        val list = chapters.value
        val i = currentChapterIndex(list, c.currentMediaItemIndex, c.currentPosition)
        if (i < 0) return
        val current = list[i]
        val intoChapter = if (current.fileIndex == c.currentMediaItemIndex) c.currentPosition - current.startMs else 0
        val target = if (intoChapter > 3_000 || i == 0) current else list[i - 1]
        c.seekTo(target.fileIndex, target.startMs)
    }

    fun nextChapter() {
        val c = controller ?: return
        val list = chapters.value
        val i = currentChapterIndex(list, c.currentMediaItemIndex, c.currentPosition)
        list.getOrNull(i + 1)?.let { c.seekTo(it.fileIndex, it.startMs) }
    }

    fun goToChapter(chapter: Chapter) {
        controller?.seekTo(chapter.fileIndex, chapter.startMs)
    }

    /** Marks a book finished (pausing it if it's playing), or not finished (back to the start). */
    fun setFinished(book: Book, finished: Boolean) {
        val playingThis = app.nowPlayingBookId.value == book.id
        viewModelScope.launch {
            dao.setFinished(book.id, finished)
            if (finished) {
                if (playingThis) controller?.pause()
            } else {
                if (playingThis) controller?.seekTo(0, 0)
                dao.saveProgress(book.id, 0, 0, 0, book.lastPlayedAt)
            }
        }
    }

    /** Position across the whole book for the current playback state. */
    fun bookPositionMs(): Long {
        val s = _state.value
        return files.value.take(s.fileIndex).sumOf { it.durationMs } + s.positionMs
    }

    fun addBookmark(label: String, fileIndex: Int, positionMs: Long, progressMs: Long) {
        val bookId = book.value?.id ?: return
        viewModelScope.launch {
            dao.insertBookmark(
                Bookmark(
                    bookId = bookId,
                    fileIndex = fileIndex,
                    positionMs = positionMs,
                    progressMs = progressMs,
                    label = label.ifBlank { "Bookmark at ${formatTime(progressMs)}" },
                )
            )
        }
    }

    fun goToBookmark(bookmark: Bookmark) {
        val c = controller ?: return
        if (app.nowPlayingBookId.value == bookmark.bookId && c.mediaItemCount > bookmark.fileIndex) {
            c.seekTo(bookmark.fileIndex, bookmark.positionMs)
            c.play()
        } else {
            sendPlay(bookmark.bookId, bookmark.fileIndex, bookmark.positionMs)
        }
    }

    fun deleteBookmark(bookmark: Bookmark) {
        viewModelScope.launch { dao.deleteBookmark(bookmark.id) }
    }

    fun setSleepEnabled(value: Boolean) = app.settings.setSleepEnabled(value)
    fun setSleepMinutes(value: Int) {
        app.settings.setSleepMinutes(value)
        app.sleepTimer.onUserActivity() // apply the new length right away
    }
    fun setShakeToReset(value: Boolean) = app.settings.setShakeToReset(value)

    override fun onCleared() {
        MediaController.releaseFuture(controllerFuture)
    }
}
