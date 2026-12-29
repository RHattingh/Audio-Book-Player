package com.bookplayer.app.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Small settings store backed by SharedPreferences, exposed as StateFlows for the UI and the service. */
class AppSettings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    private val _libraryUri = MutableStateFlow(prefs.getString(KEY_LIBRARY, null))
    val libraryUri: StateFlow<String?> = _libraryUri.asStateFlow()

    private val _sleepEnabled = MutableStateFlow(prefs.getBoolean(KEY_SLEEP_ENABLED, false))
    val sleepEnabled: StateFlow<Boolean> = _sleepEnabled.asStateFlow()

    private val _sleepMinutes = MutableStateFlow(prefs.getInt(KEY_SLEEP_MINUTES, 15))
    val sleepMinutes: StateFlow<Int> = _sleepMinutes.asStateFlow()

    private val _shakeToReset = MutableStateFlow(prefs.getBoolean(KEY_SHAKE, true))
    val shakeToReset: StateFlow<Boolean> = _shakeToReset.asStateFlow()

    private val _speed = MutableStateFlow(prefs.getFloat(KEY_SPEED, 1.0f))
    val speed: StateFlow<Float> = _speed.asStateFlow()

    /** Length of the second (long) rewind / forward skip, in whole minutes. */
    private val _longSkipMinutes = MutableStateFlow(prefs.getInt(KEY_LONG_SKIP, 5))
    val longSkipMinutes: StateFlow<Int> = _longSkipMinutes.asStateFlow()

    fun setLongSkipMinutes(value: Int) {
        val clamped = value.coerceIn(1, 60)
        prefs.edit { putInt(KEY_LONG_SKIP, clamped) }
        _longSkipMinutes.value = clamped
    }

    /** How easily moving the phone resets the sleep timer: 1 = needs a lot of movement, 9 = the slightest nudge. */
    private val _motionSensitivity = MutableStateFlow(prefs.getInt(KEY_MOTION_SENSITIVITY, 5))
    val motionSensitivity: StateFlow<Int> = _motionSensitivity.asStateFlow()

    fun setMotionSensitivity(value: Int) {
        val clamped = value.coerceIn(1, 9)
        prefs.edit { putInt(KEY_MOTION_SENSITIVITY, clamped) }
        _motionSensitivity.value = clamped
    }

    fun setLibraryUri(value: String?) {
        prefs.edit { putString(KEY_LIBRARY, value) }
        _libraryUri.value = value
    }

    fun setSleepEnabled(value: Boolean) {
        prefs.edit { putBoolean(KEY_SLEEP_ENABLED, value) }
        _sleepEnabled.value = value
    }

    fun setSleepMinutes(value: Int) {
        prefs.edit { putInt(KEY_SLEEP_MINUTES, value) }
        _sleepMinutes.value = value
    }

    fun setShakeToReset(value: Boolean) {
        prefs.edit { putBoolean(KEY_SHAKE, value) }
        _shakeToReset.value = value
    }

    fun setSpeed(value: Float) {
        prefs.edit { putFloat(KEY_SPEED, value) }
        _speed.value = value
    }

    private companion object {
        const val KEY_LIBRARY = "library_uri"
        const val KEY_SLEEP_ENABLED = "sleep_enabled"
        const val KEY_SLEEP_MINUTES = "sleep_minutes"
        const val KEY_SHAKE = "shake_to_reset"
        const val KEY_SPEED = "speed"
        const val KEY_LONG_SKIP = "long_skip_minutes"
        const val KEY_MOTION_SENSITIVITY = "motion_sensitivity"
    }
}
