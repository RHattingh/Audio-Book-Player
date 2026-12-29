package com.bookplayer.app

import android.app.Application
import android.content.Context
import com.bookplayer.app.data.AppDatabase
import com.bookplayer.app.data.AppSettings
import com.bookplayer.app.data.LibraryScanner
import com.bookplayer.app.playback.SleepTimer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow

/** Holds the app-wide singletons. The UI and the playback service run in the same process and share these. */
class BookPlayerApp : Application() {
    lateinit var database: AppDatabase
        private set
    lateinit var settings: AppSettings
        private set
    lateinit var scanner: LibraryScanner
        private set
    lateinit var sleepTimer: SleepTimer
        private set

    /** Scope for writes that must finish even if the screen or service that started them goes away. */
    val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Id of the book loaded in the player, or null. Set by the playback service. */
    val nowPlayingBookId = MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.create(this)
        settings = AppSettings(this)
        scanner = LibraryScanner(this, database.bookDao())
        sleepTimer = SleepTimer(settings)
    }
}

val Context.app: BookPlayerApp get() = applicationContext as BookPlayerApp
