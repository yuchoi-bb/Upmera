package com.upmera.camera.camera

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import androidx.camera.view.RotationProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * Works out how the phone is held, including when it lies almost flat
 * (e.g. shooting a document from above).
 *
 * CameraX's own rotation detection ignores the phone once it is tilted less than
 * ~26° from flat, and keeps its last value (often portrait). This tracker reacts
 * to much smaller tilts, and [extraRotationDegrees] says how much a saved photo
 * must be turned so that it matches how the phone was really held.
 */
class DeviceOrientation(context: Context) : DefaultLifecycleObserver, SensorEventListener {

    private val sensorManager = context.getSystemService(SensorManager::class.java)
    private val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    /** Mirror of what CameraX uses (same algorithm as its CameraController). */
    private val cameraXProvider = RotationProvider(context)
    private val cameraXListener = RotationProvider.Listener { cameraXRotation = it }
    private val mainExecutor = ContextCompat.getMainExecutor(context)

    @Volatile
    private var cameraXRotation = Surface.ROTATION_0

    /** Our estimate, as a Surface.ROTATION_* value. */
    @Volatile
    var rotation = Surface.ROTATION_0
        private set

    override fun onResume(owner: LifecycleOwner) {
        sensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        cameraXProvider.addListener(mainExecutor, cameraXListener)
    }

    override fun onPause(owner: LifecycleOwner) {
        sensorManager.unregisterListener(this)
        cameraXProvider.removeListener(cameraXListener)
    }

    override fun onSensorChanged(event: SensorEvent) {
        rotation = nextRotation(event.values[0], event.values[1], event.values[2], rotation)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    /**
     * Clockwise degrees to add to a photo CameraX just saved, so that it follows
     * [rotation] instead of the rotation CameraX used.
     */
    fun extraRotationDegrees(lensFacingFront: Boolean): Int {
        val ours = degreesOf(rotation)
        val cameraX = degreesOf(cameraXRotation)
        return if (lensFacingFront) (ours - cameraX + 360) % 360 else (cameraX - ours + 360) % 360
    }

    /** Clockwise degrees that turn a portrait screen image upright. */
    fun uprightRotationDegrees(): Int = (360 - degreesOf(rotation)) % 360

    private fun degreesOf(surfaceRotation: Int) = when (surfaceRotation) {
        Surface.ROTATION_90 -> 90
        Surface.ROTATION_180 -> 180
        Surface.ROTATION_270 -> 270
        else -> 0
    }

    companion object {
        private const val MIN_TILT = 1.2f // m/s², ~7°

        /**
         * New Surface.ROTATION_* from gravity (x, y, z in phone coordinates; z > 0 when
         * the screen faces up), given the [current] one.
         *
         * - Tilted clearly (the same ~26° rule as Android/CameraX): follow it.
         * - Nearly flat with the screen up (back camera looking down at a document):
         *   follow small tilts (~7°), but only between portrait and landscape — never
         *   flip upside down from such a small tilt.
         * - Nearly flat with the screen down (e.g. a selfie held overhead): keep
         *   [current]. Here a tilt just past horizontal flips the sign of y and would
         *   look like "upside down" although the user did not turn the phone.
         */
        fun nextRotation(x: Float, y: Float, z: Float, current: Int): Int {
            val tilt = hypot(x, y)
            val clearlyTilted = tilt * tilt * 4 >= z * z
            if (!clearlyTilted && (z <= 0f || tilt < MIN_TILT)) return current

            // Same as OrientationEventListener (which negates the accelerometer values):
            // 0 = upright, 90 = turned clockwise. Upright gravity is (0, +9.8, 0).
            val degrees = ((90 - Math.toDegrees(atan2(y.toDouble(), -x.toDouble())).roundToInt()) % 360 + 360) % 360
            val candidate = when (degrees) {
                in 45 until 135 -> Surface.ROTATION_270
                in 135 until 225 -> Surface.ROTATION_180
                in 225 until 315 -> Surface.ROTATION_90
                else -> Surface.ROTATION_0
            }
            if (candidate == current) return current
            if (!clearlyTilted && (candidate - current + 4) % 4 == 2) return current
            // Hysteresis: only switch once well inside the new quadrant.
            val center = ((4 - candidate) % 4) * 90
            val distance = abs(((degrees - center + 540) % 360) - 180)
            return if (distance <= 30) candidate else current
        }
    }
}
