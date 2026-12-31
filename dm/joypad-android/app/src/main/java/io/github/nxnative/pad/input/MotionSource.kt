package io.github.nxnative.pad.input

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import io.github.nxnative.pad.link.MotionFeed
import io.github.nxnative.pad.link.MotionSample
import io.github.nxnative.pad.model.PadMode
import io.github.nxnative.pad.model.Vec3
import kotlin.math.abs

/**
 * The phone's gyro and accelerometer at 100 Hz, turned into the upright frame of the Joy-Con(s) the screen stands for, buffered until
 * the link takes them. No permission is needed at this rate.
 */
class MotionSource(context: Context) : MotionFeed, SensorEventListener {
    /**
     * The newest sample in the picture's frame, for the motion test and a stick the phone moves, and how many came in. [gravity] is
     * the part of [acc] that is gravity: a jolt does not turn a steering wheel.
     */
    data class Reading(val acc: Vec3 = Vec3(0f, 0f, -1f), val rot: Vec3 = Vec3(), val count: Int = 0, val gravity: Vec3 = Vec3(0f, 0f, -1f))

    private val sensors: SensorManager? = context.getSystemService(SensorManager::class.java)
    private val accelerometer = sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val gyroscope = sensors?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravitySensor = sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)
    private val compass = if (gyroscope == null) sensors?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) else null
    private var thread: HandlerThread? = null

    private val lock = Any()
    // Guarded by `lock`
    private val pending = ArrayDeque<MotionSample>()
    private var rotation = 1
    private var mode = PadMode.PAIR
    private val shaker = Shaker()
    private var wings: Wings? = null
    private var latest = Reading()
    private var lastNs = 0L
    private var sending = true
    // The sensors' thread only
    private var acc = Vec3(0f, 0f, -1f)
    private var gravity = Vec3(0f, 0f, -1f)
    private val tilt = TiltRate()
    private val heading = CompassRate()
    private val rest = GyroRest()

    val isAvailable get() = accelerometer != null
    /** Without a gyroscope (some cheap phones) the game gets the tilt (TiltRate) and the shakes; the turn to the sides takes a compass. */
    val hasGyro get() = gyroscope != null
    /** The turn to the sides of a phone without a gyroscope comes from its compass (CompassRate). */
    val hasCompass get() = compass != null

    fun start() {
        if (thread != null || accelerometer == null) return
        val t = HandlerThread("nxpad.motion", android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY).apply { start() }
        thread = t
        val handler = Handler(t.looper)
        sensors?.registerListener(this, accelerometer, PERIOD_US, 0, handler)
        gyroscope?.let { sensors?.registerListener(this, it, PERIOD_US, 0, handler) }
        gravitySensor?.let { sensors?.registerListener(this, it, PERIOD_US, 0, handler) }
        compass?.let { sensors?.registerListener(this, it, PERIOD_US, 0, handler) }
    }

    fun stop() {
        val t = thread ?: return
        thread = null
        sensors?.unregisterListener(this)
        t.quitSafely()
        synchronized(lock) {
            pending.clear()
            lastNs = 0
        }
    }

    /** The display's rotation (Surface.ROTATION_*): quarter turns. */
    fun setRotation(quarters: Int) = synchronized(lock) { rotation = quarters }

    fun setMode(m: PadMode) = synchronized(lock) { mode = m }

    /** The Shake key went down or up. */
    fun setShake(on: Boolean) = synchronized(lock) { shaker.set(on, SystemClock.elapsedRealtimeNanos() / 1e9) }

    /** The phone is a pair of wings, level as it is held now, or a controller. */
    fun setFlying(on: Boolean) = synchronized(lock) { if (on != (wings != null)) wings = if (on) Wings() else null }

    /** The keys that flap a wing went down or up. */
    fun setWings(left: Boolean, right: Boolean) = synchronized(lock) { wings?.set(left, right, SystemClock.elapsedRealtimeNanos() / 1e9) }

    /** Whether the game gets the phone's motion; without it only a shake goes out (the motion test runs the sensors either way). */
    fun setSending(on: Boolean) = synchronized(lock) { sending = on }

    fun reading(): Reading = synchronized(lock) { latest }

    /** A shake or a wing's flap goes on without a sensor too (motion off, or none). */
    override fun drain(max: Int): List<MotionSample> = synchronized(lock) {
        val now = SystemClock.elapsedRealtimeNanos()
        if (shaker.active(now / 1e9) && (!sending || now > lastNs + 50_000_000)) return listOf(sample(Vec3(0f, 0f, -1f), Vec3(), now))
        wings?.let { if (!sending || now > lastNs + 50_000_000) return listOf(MotionSample(now, Vec3(0f, 0f, -1f), it.rotation(now / 1e9))) }
        val out = if (sending) pending.takeLast(max) else emptyList()
        pending.clear()
        out
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(event: SensorEvent) {
        val v = event.values
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                // Android reads +9.81 m/s² along whatever points up; the host wants G along gravity: (0, 0, -1) face up
                acc = Vec3(-v[0] / G, -v[1] / G, -v[2] / G)
                // A phone that does not tell gravity apart: what the accelerometer reads, smoothed over a tenth of a second
                if (gravitySensor == null) gravity = Vec3(gravity.x + (acc.x - gravity.x) * 0.1f, gravity.y + (acc.y - gravity.y) * 0.1f, gravity.z + (acc.z - gravity.z) * 0.1f)
                if (gyroscope == null) add(acc, tilt.next(acc, event.timestamp) + heading.about(tilt.down, event.timestamp), event.timestamp)
            }
            Sensor.TYPE_GRAVITY -> gravity = Vec3(-v[0] / G, -v[1] / G, -v[2] / G)
            Sensor.TYPE_MAGNETIC_FIELD -> heading.next(Vec3(v[0], v[1], v[2]), tilt.down, event.timestamp)
            Sensor.TYPE_GYROSCOPE -> add(acc, rest.next(acc, Vec3(v[0], v[1], v[2]), event.timestamp), event.timestamp)
        }
    }

    /** One sample in the phone's own frame. */
    fun add(acc: Vec3, rot: Vec3, stamp: Long) = synchronized(lock) {
        // Nearly every phone stamps its sensors with this clock; one that does not has its samples dated as they come
        val now = SystemClock.elapsedRealtimeNanos()
        val time = if (abs(now - stamp) < 500_000_000) stamp else now
        val a = MotionFrame.phoneToPicture(acc, rotation)
        val r = MotionFrame.phoneToPicture(rot, rotation)
        val g = MotionFrame.phoneToPicture(gravity, rotation)
        latest = Reading(a, r, latest.count + 1, g)
        lastNs = time
        pending.addLast(wings?.next(a, g, time / 1e9)?.let { (acc, rot) -> MotionSample(time, acc, rot) } ?: sample(a, r, time))
        while (pending.size > 16) pending.removeFirst()
    }

    /** In the picture's frame in, the shake added, in the Joy-Con's out. */
    private fun sample(acc: Vec3, rot: Vec3, time: Long): MotionSample {
        val (shakeAcc, shakeRot) = shaker.offset(time / 1e9)
        return MotionSample(time, MotionFrame.pictureToJoyCon(acc + Vec3(shakeAcc, 0f, 0f), mode), MotionFrame.pictureToJoyCon(rot + Vec3(0f, 0f, shakeRot), mode))
    }

    private companion object {
        const val PERIOD_US = 10_000   // 100 Hz
        const val G = SensorManager.GRAVITY_EARTH
    }
}
