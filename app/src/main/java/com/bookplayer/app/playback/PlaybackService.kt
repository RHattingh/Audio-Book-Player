package com.bookplayer.app.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.bookplayer.app.MainActivity
import com.bookplayer.app.app
import com.bookplayer.app.data.Book
import com.bookplayer.app.data.BookFile
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

/**
 * Runs the player in the background, owns the media notification / lock-screen controls,
 * saves listening progress and drives the inactivity sleep timer.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val scope = MainScope()
    private lateinit var motionDetector: MotionDetector

    private val dao get() = app.database.bookDao()
    private val sleepTimer get() = app.sleepTimer

    private var bookId: String? = null
    private var files: List<BookFile> = emptyList()

    override fun onCreate() {
        super.onCreate()
        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(SKIP_MS)
            .setSeekForwardIncrementMs(SKIP_MS)
            .build()
        player.setPlaybackSpeed(app.settings.speed.value)
        player.addListener(playerListener)

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val back30 = CommandButton.Builder(CommandButton.ICON_SKIP_BACK_30)
            .setDisplayName("Back 30 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
            .setSlots(CommandButton.SLOT_BACK)
            .build()
        val forward30 = CommandButton.Builder(CommandButton.ICON_SKIP_FORWARD_30)
            .setDisplayName("Forward 30 seconds")
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
            .setSlots(CommandButton.SLOT_FORWARD)
            .build()
        session = MediaSession.Builder(this, player)
            .setCallback(sessionCallback)
            .setSessionActivity(openApp)
            .setMediaButtonPreferences(listOf(back30, forward30))
            .build()

        motionDetector = MotionDetector(this, sensitivity = { app.settings.motionSensitivity.value }) {
            sleepTimer.onUserActivity()
        }

        // Save progress every few seconds while playing.
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (player.isPlaying) saveProgress()
            }
        }
        // Sleep timer countdown and fade-out.
        scope.launch {
            var last = SystemClock.elapsedRealtime()
            while (isActive) {
                delay(250)
                val now = SystemClock.elapsedRealtime()
                val elapsed = now - last
                last = now
                if (player.isPlaying && sleepTimer.tick(elapsed)) {
                    player.pause()
                    player.volume = 1f
                    saveProgress()
                } else {
                    val volume = sleepTimer.volumeFactor()
                    if (player.volume != volume) player.volume = volume
                }
            }
        }
        // React to the sleep timer being switched on or off in the UI.
        scope.launch {
            app.settings.sleepEnabled.drop(1).collect { enabled ->
                if (enabled && player.playWhenReady) sleepTimer.start() else if (!enabled) sleepTimer.cancel()
            }
        }
        // Watch for phone movement only while the timer is running.
        scope.launch {
            combine(
                sleepTimer.remainingMs.map { it != null }.distinctUntilChanged(),
                app.settings.shakeToReset,
            ) { running, motion -> running && motion }
                .distinctUntilChanged()
                .collect { if (it) motionDetector.start() else motionDetector.stop() }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveProgress()
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        saveProgress()
        motionDetector.stop()
        sleepTimer.cancel()
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        app.nowPlayingBookId.value = null
        super.onDestroy()
    }

    private val playerListener = object : Player.Listener {
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady) {
                if (app.settings.sleepEnabled.value) sleepTimer.start()
            } else {
                sleepTimer.cancel()
                player.volume = 1f
                saveProgress()
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) sleepTimer.onUserActivity()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) = saveProgress()

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_ENDED) {
                saveProgress()
                val id = bookId ?: return
                val dao = dao
                app.ioScope.launch { dao.setFinished(id, true) }
            }
        }

        override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
            app.settings.setSpeed(playbackParameters.speed)
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_PLAY_BOOK, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction != CMD_PLAY_BOOK) {
                return super.onCustomCommand(session, controller, customCommand, args)
            }
            return scope.future {
                val ok = loadBook(
                    id = args.getString(ARG_BOOK_ID).orEmpty(),
                    fileIndex = args.getInt(ARG_FILE_INDEX, -1),
                    positionMs = args.getLong(ARG_POSITION_MS, -1),
                    play = args.getBoolean(ARG_PLAY, true),
                )
                if (ok) SessionResult(SessionResult.RESULT_SUCCESS) else SessionResult(SessionError.ERROR_BAD_VALUE)
            }
        }

        /** Lets Bluetooth/headset "play" or the system media controls resume the last book after the app was closed. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            val book = dao.getLastPlayed() ?: error("Nothing to resume")
            val bookFiles = dao.getFiles(book.id)
            bookId = book.id
            files = bookFiles
            app.nowPlayingBookId.value = book.id
            MediaSession.MediaItemsWithStartPosition(
                buildItems(book, bookFiles),
                book.currentFileIndex.coerceIn(0, (bookFiles.size - 1).coerceAtLeast(0)),
                book.positionMs,
            )
        }
    }

    private suspend fun loadBook(id: String, fileIndex: Int, positionMs: Long, play: Boolean): Boolean {
        val book = dao.getBook(id) ?: return false
        val bookFiles = dao.getFiles(id)
        if (bookFiles.isEmpty()) return false
        saveProgress()

        // A finished book starts again from the beginning (unless a bookmark/chapter asked for a spot).
        val restart = book.finished && fileIndex < 0
        if (book.finished) dao.setFinished(id, false)
        val index = (if (fileIndex >= 0) fileIndex else if (restart) 0 else book.currentFileIndex).coerceIn(0, bookFiles.size - 1)
        val position = if (positionMs >= 0) positionMs else if (restart) 0 else book.positionMs
        bookId = id
        files = bookFiles
        app.nowPlayingBookId.value = id

        player.setMediaItems(buildItems(book, bookFiles), index, position)
        player.prepare()
        if (play) player.play()
        dao.saveProgress(id, index, position, progressOf(index, position), System.currentTimeMillis())
        return true
    }

    private fun buildItems(book: Book, bookFiles: List<BookFile>): List<MediaItem> {
        val artwork = book.coverPath?.let { Uri.fromFile(File(it)) }
        return bookFiles.map { file ->
            val subtitle = if (bookFiles.size > 1) "Part ${file.fileIndex + 1} of ${bookFiles.size}" else null
            MediaItem.Builder()
                .setMediaId("${book.id}#${file.fileIndex}")
                .setUri(file.uri)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(book.title)
                        .setArtist(listOfNotNull(book.author, subtitle).joinToString(" · ").ifEmpty { null })
                        .setAlbumTitle(book.title)
                        .setArtworkUri(artwork)
                        .build()
                )
                .build()
        }
    }

    private fun progressOf(index: Int, positionMs: Long): Long =
        files.take(index).sumOf { it.durationMs } + positionMs

    private fun saveProgress() {
        val id = bookId ?: return
        if (player.mediaItemCount == 0) return
        val index = player.currentMediaItemIndex
        val position = player.currentPosition.coerceAtLeast(0)
        val progress = progressOf(index, position)
        val dao = dao
        app.ioScope.launch { dao.saveProgress(id, index, position, progress, System.currentTimeMillis()) }
    }

    companion object {
        const val CMD_PLAY_BOOK = "com.bookplayer.app.PLAY_BOOK"
        const val ARG_BOOK_ID = "bookId"
        const val ARG_FILE_INDEX = "fileIndex"
        const val ARG_POSITION_MS = "positionMs"
        const val ARG_PLAY = "play"
        const val SKIP_MS = 30_000L
    }
}
