package com.bookplayer.app.playback

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import com.bookplayer.app.data.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Inactivity sleep timer. While it runs, any user activity (touching the app, play/pause, seeking,
 * headset buttons, moving the phone) puts it back to the full configured time. When it reaches
 * zero, playback stops. The volume fades out over the last [FADE_MS].
 */
class SleepTimer(private val settings: AppSettings) {
    private val _remainingMs = MutableStateFlow<Long?>(null)

    /** Time left before playback stops, or null when the timer isn't running. */
    val remainingMs: StateFlow<Long?> = _remainingMs.asStateFlow()

    private val fullMs get() = settings.sleepMinutes.value * 60_000L

    fun start() {
        _remainingMs.value = fullMs
    }

    fun cancel() {
        _remainingMs.value = null
    }

    /** Restarts the countdown if it is running. */
    fun onUserActivity() {
        if (_remainingMs.value != null) start()
    }

    /** Counts down by [elapsedMs]. Returns true when time ran out (the timer is then stopped). */
    fun tick(elapsedMs: Long): Boolean {
        val left = (_remainingMs.value ?: return false) - elapsedMs
        return if (left <= 0) {
            _remainingMs.value = null
            true
        } else {
            _remainingMs.value = left
            false
        }
    }

    fun volumeFactor(): Float {
        val left = _remainingMs.value ?: return 1f
        return if (left < FADE_MS) left.toFloat() / FADE_MS else 1f
    }

    companion object {
        const val FADE_MS = 30_000L
    }
}

/**
 * Calls [onMotion] when the phone is moved, e.g. picked up, turned over or nudged.
 * Gravity is filtered out so a phone lying still (at any angle) doesn't trigger it.
 */
class MotionDetector(
    context: Context,
    /** Current sensitivity level, 1 (least) to 9 (most). Read on every sensor event so changes apply at once. */
    private val sensitivity: () -> Int,
    private val onMotion: () -> Unit,
) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gravity = FloatArray(3)
    private var hasGravity = false
    private var lastMotion = 0L
    private var listening = false

    fun start() {
        if (listening) return
        val accel = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        hasGravity = false
        listening = sensorManager.registerListener(this, accel, SensorManager.SENSOR_DELAY_UI)
    }

    fun stop() {
        if (!listening) return
        sensorManager.unregisterListener(this)
        listening = false
    }

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        if (!hasGravity) {
            v.copyInto(gravity, endIndex = 3)
            hasGravity = true
            return
        }
        // Low-pass filter tracks gravity; what's left over is the phone actually moving.
        var sum = 0f
        for (i in 0..2) {
            gravity[i] = GRAVITY_SMOOTHING * gravity[i] + (1 - GRAVITY_SMOOTHING) * v[i]
            val linear = v[i] - gravity[i]
            sum += linear * linear
        }
        val now = SystemClock.elapsedRealtime()
        if (sqrt(sum) > thresholdFor(sensitivity()) && now - lastMotion > 1000) {
            lastMotion = now
            onMotion()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        private const val GRAVITY_SMOOTHING = 0.8f

        /**
         * m/s² of movement needed for sensitivity [level] 1..9. Each step is 30% more sensitive:
         * 1 ≈ 6.0 (a firm shake), 5 ≈ 1.4 (picking the phone up), 9 ≈ 0.35 (a light nudge).
         * Sensor noise on a still phone is around 0.05–0.1, so even 9 doesn't fire on its own.
         */
        fun thresholdFor(level: Int): Float = 6.0f * 0.7f.pow(level.coerceIn(1, 9) - 1)
    }
}
