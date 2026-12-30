package com.polariss.crdynbarpp

import android.content.Context
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.Visualizer
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ln
import kotlin.math.sqrt

// Visualizer reports interleaved signed real/imaginary bins, with DC and Nyquist first.
internal fun spectrumLevels(fft: ByteArray, sampleRate: Int, previous: FloatArray): FloatArray {
    val energy = FloatArray(4)
    for (bin in 1 until fft.size / 2) {
        val hz = bin * sampleRate / fft.size
        val band = when {
            hz < 250 -> 0
            hz < 1000 -> 1
            hz < 4000 -> 2
            else -> 3
        }
        val real = fft[bin * 2].toFloat()
        val imaginary = fft[bin * 2 + 1].toFloat()
        energy[band] += real * real + imaginary * imaginary
    }
    return FloatArray(4) { index ->
        val target = (ln(1f + sqrt(energy[index])) / 5f).coerceIn(0f, 1f)
        val speed = if (target > previous[index]) 0.75f else 0.32f
        previous[index] + (target - previous[index]) * speed
    }
}

internal class AudioSpectrum {
    private val disabled = AtomicBoolean()
    private val worker by lazy {
        Handler(HandlerThread("CrDynbarSpectrum").apply { start() }.looper)
    }
    private val context by lazy {
        Class.forName("android.app.ActivityThread").getMethod("currentApplication").invoke(null) as Context
    }
    private val audio by lazy { context.getSystemService(AudioManager::class.java) }
    private val sessionId by lazy { AudioPlaybackConfiguration::class.java.getMethod("getSessionId") }
    private val clientUid by lazy { AudioPlaybackConfiguration::class.java.getMethod("getClientUid") }

    @Volatile private var playing: String? = null
    @Volatile private var lastDraw = 0L
    @Volatile private var frame = FloatArray(4)
    private var effect: Visualizer? = null
    private var buffer = ByteArray(0)
    private var session = 0
    private var nextSessionCheck = 0L
    private val sampling = AtomicBoolean()

    fun update(packageName: String?, active: Boolean) {
        val next = if (active) packageName else null
        if (playing == next) return
        playing = next
        if (sampling.get()) worker.post {
            worker.removeCallbacks(sample)
            release()
            sample.run()
        }
    }

    fun frame(): FloatArray {
        if (playing != null && !disabled.get()) {
            lastDraw = SystemClock.uptimeMillis()
            if (sampling.compareAndSet(false, true)) worker.post(sample)
        }
        return frame
    }

    private val sample = object : Runnable {
        override fun run() {
            val app = playing
            val now = SystemClock.uptimeMillis()
            if (app == null || disabled.get() || now - lastDraw > 500) {
                release()
                sampling.set(false)
                return
            }
            runCatching {
                if (now >= nextSessionCheck) {
                    nextSessionCheck = now + 500
                    val uid = context.packageManager.getPackageUid(app, 0)
                    val config = audio.activePlaybackConfigurations.firstOrNull {
                        it.audioAttributes.usage == android.media.AudioAttributes.USAGE_MEDIA &&
                            clientUid.invoke(it) == uid
                    }
                    val id = config?.let { sessionId.invoke(it) as Int } ?: 0
                    if (id != session) {
                        release()
                        if (id > 0) attach(id)
                    }
                }
                val source = effect
                if (source != null) {
                    check(source.getFft(buffer) == Visualizer.SUCCESS)
                    val levels = spectrumLevels(buffer, source.samplingRate / 1000, frame)
                    if (playing == app) frame = levels
                }
            }.onFailure {
                if (disabled.getAndSet(true).not()) Log.w("CrDynbarpp", "Audio spectrum unavailable", it)
                release()
                sampling.set(false)
                return
            }
            worker.postDelayed(this, 30)
        }
    }

    private fun attach(id: Int) {
        val source = Visualizer(id)
        effect = source
        check(source.setCaptureSize(Visualizer.getCaptureSizeRange().last()) == Visualizer.SUCCESS)
        buffer = ByteArray(source.captureSize)
        check(source.setEnabled(true) == Visualizer.SUCCESS)
        session = id
        Log.i("CrDynbarpp", "Audio spectrum attached to session $id")
    }

    private fun release() {
        val source = effect ?: return
        effect = null
        session = 0
        nextSessionCheck = 0
        runCatching { source.release() }.onFailure { Log.w("CrDynbarpp", "Spectrum release failed", it) }
    }
}
