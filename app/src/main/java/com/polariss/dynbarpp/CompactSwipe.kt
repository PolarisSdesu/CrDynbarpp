package com.polariss.dynbarpp

import android.animation.ValueAnimator
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import kotlin.math.abs

/** Observe crDroid's chip without consuming its pointer stream or moving its hit bounds. */
internal object CompactSwipe {
    var releaseDxDp: Float? = null
        private set
    var rtl = false
        private set

    private var progress: () -> Float = { 0f }
    private var transform: ((Any, Float) -> Unit)? = null

    fun blurProgress(): Float = abs(progress())

    private var renderedWidth = 0f
    private var sourceWidth = 0f
    private var releaseProgress = 0f

    fun beginSwitch() {
        sourceWidth = renderedWidth
        releaseProgress = abs(progress())
    }

    // Reuse the return spring so a reversal starts at the visible width.
    fun widthScale(width: Float, from: Float, remaining: Float): Float {
        if (width <= 0f || from <= 0f || !width.isFinite() || !from.isFinite()) return 1f
        return 1f + (from / width - 1f) * remaining.coerceIn(0f, 1f)
    }

    fun applyLayer(scope: Any) {
        val t = progress()
        transform?.invoke(scope, t)
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        val ui = "com.android.systemui.axdynamicbar.ui."
        val float = Float::class.javaPrimitiveType
        val state = loader.loadClass("androidx.compose.runtime.ParcelableSnapshotMutableFloatState")
        val value = state.getDeclaredConstructor(float).newInstance(0f)
        val read = state.getDeclaredMethod("getFloatValue")
        val write = state.getDeclaredMethod("setFloatValue", float)
        val layer = loader.loadClass("androidx.compose.ui.graphics.ReusableGraphicsLayerScope")
        val size = layer.getDeclaredField("size").apply { isAccessible = true }
        val scale = layer.getDeclaredMethod("setScaleX", float)
        val move = layer.getDeclaredMethod("setTranslationX", float)
        val alpha = layer.getDeclaredMethod("setAlpha", float)
        val gesture = loader.loadClass(ui + "compose.AxDynamicBarChipKt\$AxDynamicBarChip\$1\$1\$1")
        val resume = gesture.getDeclaredMethod("invokeSuspend", Any::class.java)
        val dispatch = loader.loadClass("androidx.compose.ui.platform.AndroidComposeView")
            .getDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java)

        // Keep Compose observing a single float, even at rest. Only the two graphics
        // layers invalidate on movement; the chip's measured width stays unchanged.
        progress = { read.invoke(value) as Float }
        transform = layerUpdate@{ scope, t ->
            val packed = size.getLong(scope)
            val width = Float.fromBits((packed ushr 32).toInt())
            if (!width.isFinite() || width <= 0f) return@layerUpdate
            if (t == 0f) {
                renderedWidth = width
                releaseProgress = 0f
                return@layerUpdate
            }
            val remaining = if (releaseProgress > 0f) abs(t) / releaseProgress else 0f
            val stretch = widthScale(width, sourceWidth, remaining)
            renderedWidth = width * stretch
            val height = Float.fromBits(packed.toInt())
            val ratio = 0.14f * abs(t)
            scale.invoke(scope, stretch * (1f - ratio))
            alpha.invoke(scope, 1f)
            // The small-island anchor is at the trailing end of the big capsule.
            if (if (rtl) t < 0f else t > 0f) {
                move.invoke(scope, (renderedWidth - height).coerceAtLeast(0f) * 0.07f * t)
            }
        }

        var dispatchingDown: View? = null
        var host = WeakReference<View>(null)
        var slop = 0f
        var startX = 0f
        var startY = 0f
        var tracking = false
        var horizontal = false
        var origin = 0f
        var spring: ValueAnimator? = null
        fun restore() {
            tracking = false
            val from = progress()
            if (from == 0f) return
            spring?.cancel()
            spring = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 350L
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val fraction = it.animatedFraction
                    write.invoke(value, from * (1f - PillMotion.restoreScale(fraction, 0.95f)))
                }
                start()
            }
        }

        // The chip gesture coroutine runs synchronously inside Compose dispatch.
        // Identify the actual receiver on DOWN instead of relying on an inlined
        // constructor or a cached bounds rectangle during layout transitions.
        module.hook(resume).intercept { chain ->
            dispatchingDown?.let { view ->
                host = WeakReference(view)
                slop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
                tracking = true
                rtl = view.layoutDirection == View.LAYOUT_DIRECTION_RTL
            }
            chain.proceed()
        }
        module.hook(dispatch).intercept { chain ->
            val view = chain.thisObject as View
            val event = chain.getArg(0) as MotionEvent
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                val outer = dispatchingDown
                dispatchingDown = view
                if (outer == null) {
                    tracking = false
                    horizontal = false
                    startX = event.rawX
                    startY = event.rawY
                }
                try {
                    return@intercept chain.proceed()
                } finally {
                    dispatchingDown = outer
                }
            }
            if (view !== host.get()) return@intercept chain.proceed()
            if (!tracking) return@intercept chain.proceed()
            when (action) {
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    if (!horizontal && maxOf(abs(dx), abs(dy)) > slop) {
                        if (abs(dx) <= abs(dy)) {
                            tracking = false
                            return@intercept chain.proceed()
                        }
                        horizontal = true
                        spring?.cancel()
                        origin = progress()
                    }
                    if (horizontal) {
                        val metrics = view.resources.displayMetrics
                        val halfWidth = (metrics.widthPixels / 2).coerceAtLeast(1)
                        val t = dx.toInt().toFloat() / halfWidth
                        write.invoke(value, (origin + t).coerceIn(-1f, 1f))
                        if (action == MotionEvent.ACTION_UP) releaseDxDp = dx / metrics.density
                    }
                    if (action == MotionEvent.ACTION_UP) {
                        try {
                            return@intercept chain.proceed()
                        } finally {
                            releaseDxDp = null
                            tracking = false
                            if (horizontal) restore()
                        }
                    }
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> restore()
            }
            chain.proceed()
        }
    }
}
