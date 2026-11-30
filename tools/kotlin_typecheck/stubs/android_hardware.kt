package android.hardware

class Sensor(val type: Int) {
    companion object {
        const val TYPE_GYROSCOPE: Int = 4
        const val TYPE_ACCELEROMETER: Int = 1
    }
}

class SensorEvent {
    val values: FloatArray = FloatArray(3)
    val sensor: Sensor = Sensor(0)
    val timestamp: Long = 0
}

interface SensorEventListener {
    fun onSensorChanged(event: SensorEvent)
    fun onAccuracyChanged(sensor: Sensor?, accuracy: Int)
}

class SensorManager {
    fun getDefaultSensor(type: Int): Sensor? = null
    fun registerListener(l: SensorEventListener, s: Sensor, rate: Int, handler: Int): Boolean = true
    fun unregisterListener(l: SensorEventListener) {}
    companion object { const val SENSOR_DELAY_GAME: Int = 1 }
}
