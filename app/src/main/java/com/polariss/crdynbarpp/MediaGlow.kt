package com.polariss.crdynbarpp

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.Log
import android.view.View
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.score.Score
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal fun sampleCover(cover: Drawable, resources: android.content.res.Resources): IntArray? {
    return runCatching {
        val sample = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        val icon = cover.constantState?.newDrawable(resources)?.mutate() ?: cover
        val bounds = icon.copyBounds()
        try {
            icon.setBounds(0, 0, 64, 64)
            icon.draw(Canvas(sample))
            IntArray(64 * 64).also { sample.getPixels(it, 0, 64, 0, 0, 64, 64) }
        } finally {
            icon.bounds = bounds
            sample.recycle()
        }
    }.onFailure { Log.w("CrDynbarpp", "Cannot sample media artwork", it) }.getOrNull()
}

/** The card's existing Compose outline clips this background and the controls together. */
internal class MediaGlow(context: Context) : View(context) {
    private val paint = Paint()
    private var shader = runCatching { RuntimeShader(SHADER) }
        .onFailure { Log.w("CrDynbarpp", "Media gradient unavailable", it) }.getOrNull()
    private var generation = 0
    private var pending: Future<*>? = null
    private var playing = false
    private var visible = false
    private var lastTick = 0L
    private var elapsed = 0L
    private var color = Color.TRANSPARENT
    private var from = Color.TRANSPARENT
    private var target = Color.TRANSPARENT
    private val hsv = FloatArray(3)

    fun setPlaying(active: Boolean) {
        if (playing == active) return
        tick()
        playing = active
        invalidate()
    }

    fun prepareColor(pixels: IntArray?, ready: (Int) -> Unit) {
        val request = ++generation
        pending?.cancel(false)
        if (pixels == null || shader == null) {
            ready(Color.TRANSPARENT)
            return
        }
        pending = paletteWorker.submit {
            val result = runCatching {
                val colors = QuantizerCelebi.quantize(pixels, 32)
                val dominant = colors.maxByOrNull { it.value }?.key ?: Color.TRANSPARENT
                Score.score(colors, 1, dominant, false).firstOrNull() ?: dominant
            }.onFailure { Log.w("CrDynbarpp", "Cannot extract media color", it) }.getOrDefault(Color.TRANSPARENT)
            post { if (request == generation) ready(result) }
        }
    }

    fun beginTransition(next: Int) {
        // Fade the light's opacity without darkening its hue on the way in.
        from = if (color == Color.TRANSPARENT) next and 0x00ffffff else color
        target = next
    }

    fun setProgress(progress: Float) {
        color = androidx.core.graphics.ColorUtils.blendARGB(from, target, progress)
        invalidate()
    }

    private fun tick() {
        val now = SystemClock.elapsedRealtime()
        if (playing && visible) elapsed += now - lastTick
        lastTick = now
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        tick()
        visible = isVisible
        if (visible) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val effect = shader ?: return
        if (!canvas.isHardwareAccelerated || width == 0 || height == 0) return
        tick()
        if (color == Color.TRANSPARENT && target == Color.TRANSPARENT) return
        runCatching {
            Color.colorToHSV(color, hsv)
            effect.setFloatUniform("extent", width.toFloat(), height.toFloat())
            effect.setFloatUniform("clock", elapsed / 1000f)
            effect.setFloatUniform("tone", hsv[0] / 360f, hsv[2], Color.alpha(color) / 255f, hsv[1])
            paint.shader = effect
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        }.onFailure {
            shader = null
            Log.w("CrDynbarpp", "Disabled media gradient", it)
        }
        if (visible && shader != null && playing) postInvalidateOnAnimation()
    }

    private companion object {
        val paletteWorker = Executors.newSingleThreadExecutor()

        // Three moving light fields in width-normalized coordinates. The vertical
        // coordinate starts at the bottom, where the light is strongest.
        const val SHADER = """
            uniform float2 extent;
            uniform float clock;
            uniform float4 tone;

            float seed(float channel, float stepIndex) {
                return fract(sin(channel * 12.9898 + stepIndex * 78.233) * 43758.5453);
            }
            float drift(float channel, float phase) {
                float start = floor(phase);
                return mix(seed(channel, start), seed(channel, start + 1.0),
                    smoothstep(0.0, 1.0, fract(phase)));
            }
            float3 hueColor(float hue) {
                float3 wheel = abs(fract(hue + float3(0.0, 0.666667, 0.333333)) * 6.0 - 3.0);
                return mix(float3(1.0), clamp(wheel - 1.0, 0.0, 1.0), tone.w);
            }
            float4 light(float2 point, float bottom, float2 center, float channel) {
                center.x += drift(channel, clock * 0.3) - 0.5;
                center.y += 0.03 * drift(channel + 1.0, clock * 2.0);
                float intensity = 0.8 + 0.2 * drift(channel + 0.5, clock);
                float edge = 1.0 - smoothstep(0.0, 2.0, distance(point, center) * 1.2);
                float weight = smoothstep(0.1, 1.0, pow(edge, 2.5));
                weight += 0.2 * (1.0 - smoothstep(0.0, 0.8, bottom));
                float lift = 0.2 * weight * weight;
                float3 rgb = hueColor(tone.x + (channel - 3.0) * 0.04) * (tone.y + lift) * 0.8;
                rgb += lift + 0.1 * intensity * (1.0 - smoothstep(0.0, 0.3, bottom));
                return float4(pow(rgb, float3(1.5)), 1.0) * weight * intensity;
            }
            half4 main(float2 pixel) {
                float bottom = 1.0 - pixel.y / extent.y;
                float2 point = float2(pixel.x / extent.x, 0.5 + (bottom - 0.5) * extent.y / extent.x);
                float4 glow = light(point, bottom, float2(0.9, -0.21), 1.0)
                    + light(point, bottom, float2(0.1, -0.26), 3.0)
                    + light(point, bottom, float2(0.5, -0.28), 5.0);
                return half4(min(glow * tone.z, float4(1.0)));
            }
        """
    }
}
