package com.bookplayer.app

import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewmodel.compose.viewModel
import com.bookplayer.app.ui.BookPlayerTheme
import com.bookplayer.app.ui.LibraryScreen
import com.bookplayer.app.ui.LibraryViewModel
import com.bookplayer.app.ui.PlayerScreen
import com.bookplayer.app.ui.PlayerViewModel
import com.bookplayer.app.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            BookPlayerTheme { BookPlayerRoot() }
        }
    }

    // Any touch or key press in the app counts as activity for the sleep timer.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        app.sleepTimer.onUserActivity()
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        app.sleepTimer.onUserActivity()
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun BookPlayerRoot() {
    val library: LibraryViewModel = viewModel()
    val player: PlayerViewModel = viewModel()
    var screen by rememberSaveable { mutableStateOf(Screen.Library) }

    when (screen) {
        Screen.Player -> {
            BackHandler { screen = Screen.Library }
            PlayerScreen(player, onClose = { screen = Screen.Library })
        }
        Screen.Settings -> {
            BackHandler { screen = Screen.Library }
            SettingsScreen(player, onBack = { screen = Screen.Library })
        }
        Screen.Library -> LibraryScreen(
            library, player,
            onBookClick = { book ->
                player.playBook(book)
                screen = Screen.Player
            },
            onOpenPlayer = { screen = Screen.Player },
            onOpenSettings = { screen = Screen.Settings },
        )
    }
}

private enum class Screen { Library, Player, Settings }
