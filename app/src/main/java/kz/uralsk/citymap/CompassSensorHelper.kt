package kz.uralsk.citymap

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.view.Surface
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

internal data class CompassState(
    val headingDegrees: Float? = null,
    val available: Boolean = false,
)

/**
 * Поставляет сглаженный азимут телефона (0° = север, 90° = восток, 180° = юг, 270° = запад)
 * через Sensor.TYPE_ROTATION_VECTOR с фоллбэком на акселерометр + магнитометр.
 * Использует экспоненциальное сглаживание по sin/cos, чтобы не было скачков при 359° <-> 0°.
 */
@Composable
internal fun rememberCompassState(enabled: Boolean = true): CompassState {
    val context = LocalContext.current
    var state by remember { mutableStateOf(CompassState()) }

    DisposableEffect(context, enabled) {
        if (!enabled) {
            onDispose {}
        } else {
            val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
            if (sensorManager == null) {
                state = CompassState(null, false)
                onDispose {}
            } else {
                val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
                val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
                val magnetSensor = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
                val hasSensor = rotationSensor != null || (accelSensor != null && magnetSensor != null)
                state = state.copy(available = hasSensor)
                if (!hasSensor) {
                    onDispose {}
                } else {
                    val rotationMatrix = FloatArray(9)
                    val remappedMatrix = FloatArray(9)
                    val orientation = FloatArray(3)
                    var gravity: FloatArray? = null
                    var geomagnetic: FloatArray? = null

                    var smoothSin = 0.0
                    var smoothCos = 1.0
                    var initialized = false
                    var lastEmitMs = 0L
                    var lastEmittedDeg = -999f

                    fun displayRotation(): Int {
                        return try {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                context.display?.rotation ?: Surface.ROTATION_0
                            } else {
                                @Suppress("DEPRECATION")
                                (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)
                                    ?.defaultDisplay?.rotation ?: Surface.ROTATION_0
                            }
                        } catch (_: Exception) {
                            Surface.ROTATION_0
                        }
                    }

                    fun emitFromMatrix(matrix: FloatArray) {
                        val axisX: Int
                        val axisY: Int
                        when (displayRotation()) {
                            Surface.ROTATION_90 -> {
                                axisX = SensorManager.AXIS_Y
                                axisY = SensorManager.AXIS_MINUS_X
                            }
                            Surface.ROTATION_180 -> {
                                axisX = SensorManager.AXIS_MINUS_X
                                axisY = SensorManager.AXIS_MINUS_Y
                            }
                            Surface.ROTATION_270 -> {
                                axisX = SensorManager.AXIS_MINUS_Y
                                axisY = SensorManager.AXIS_X
                            }
                            else -> {
                                axisX = SensorManager.AXIS_X
                                axisY = SensorManager.AXIS_Y
                            }
                        }
                        val ok = SensorManager.remapCoordinateSystem(matrix, axisX, axisY, remappedMatrix)
                        SensorManager.getOrientation(if (ok) remappedMatrix else matrix, orientation)
                        val rawRad = orientation[0].toDouble()
                        val alpha = 0.18
                        if (!initialized) {
                            smoothSin = sin(rawRad)
                            smoothCos = cos(rawRad)
                            initialized = true
                        } else {
                            smoothSin += alpha * (sin(rawRad) - smoothSin)
                            smoothCos += alpha * (cos(rawRad) - smoothCos)
                        }
                        val deg = ((Math.toDegrees(atan2(smoothSin, smoothCos)) + 360.0) % 360.0).toFloat()
                        val now = System.currentTimeMillis()
                        val diff = kotlin.math.abs(((deg - lastEmittedDeg + 540f) % 360f) - 180f)
                        if (now - lastEmitMs >= 70L && (diff >= 1.5f || lastEmittedDeg < 0f)) {
                            lastEmitMs = now
                            lastEmittedDeg = deg
                            state = CompassState(headingDegrees = deg, available = true)
                        }
                    }

                    val listener = object : SensorEventListener {
                        override fun onSensorChanged(event: SensorEvent) {
                            when (event.sensor.type) {
                                Sensor.TYPE_ROTATION_VECTOR -> {
                                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                                    emitFromMatrix(rotationMatrix)
                                }
                                Sensor.TYPE_ACCELEROMETER -> {
                                    gravity = event.values.clone()
                                    val g = gravity ?: return
                                    val m = geomagnetic ?: return
                                    if (SensorManager.getRotationMatrix(rotationMatrix, null, g, m)) {
                                        emitFromMatrix(rotationMatrix)
                                    }
                                }
                                Sensor.TYPE_MAGNETIC_FIELD -> {
                                    geomagnetic = event.values.clone()
                                    val g = gravity ?: return
                                    val m = geomagnetic ?: return
                                    if (SensorManager.getRotationMatrix(rotationMatrix, null, g, m)) {
                                        emitFromMatrix(rotationMatrix)
                                    }
                                }
                            }
                        }

                        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                    }

                    if (rotationSensor != null) {
                        sensorManager.registerListener(listener, rotationSensor, SensorManager.SENSOR_DELAY_UI)
                    } else {
                        accelSensor?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
                        magnetSensor?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_UI) }
                    }

                    onDispose {
                        sensorManager.unregisterListener(listener)
                    }
                }
            }
        }
    }

    return state
}
