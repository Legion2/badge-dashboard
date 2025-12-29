package io.github.legion2.badge_dashboard.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.PI

class OrientationSensorAndroid(context: Context) : OrientationSensor {
    private var sensorManager: SensorManager? = null
    private var rotationSensor: Sensor? = null

    private val rotationMatrix = FloatArray(9)
    private val orientationAngles = FloatArray(3)

    init {
        sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    }

    override val orientationFlow: Flow<Triple<Float, Float, Float>> = callbackFlow {
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
                    // Get rotation matrix
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    // Get orientation angles
                    SensorManager.getOrientation(rotationMatrix, orientationAngles)

                    // Convert radians to degrees
                    val azimuth = (orientationAngles[0] * 180f / PI).toFloat()
                    val pitch = (orientationAngles[1] * 180f / PI).toFloat()
                    val roll = (orientationAngles[2] * 180f / PI).toFloat()

                    trySend(Triple(azimuth, pitch, roll))
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
                // Not needed for this implementation
            }
        }

        sensorManager?.registerListener(
            listener,
            rotationSensor,
            SensorManager.SENSOR_DELAY_GAME
        )

        awaitClose {
            sensorManager?.unregisterListener(listener)
        }
    }

}