package com.polariss.crdynbarpp

import android.animation.ValueAnimator
import android.view.ViewConfiguration
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import kotlin.math.abs

/** Observe crDroid's chip without consuming its pointer stream or moving its hit bounds. */
internal object CompactSwipe {
    private const val WIDTH_DURATION_MS = 160f
    private const val BLUR_DURATION_MS = 350L

    var releaseDxDp: Float? = null
        private set
    var rtl = false
        private set

    private var progress: () -> Float = { 0f }
    fun blurProgress(): Float = abs(progress())

    private var resize: ((Any) -> Unit)? = null

    fun applyLayer(scope: Any) {
        resize?.invoke(scope)
    }

    fun dragWidth(start: Float, fraction: Float): Float =
        start * IslandSwipe.scale(abs(fraction).coerceAtMost(1f))

    fun settleWidth(start: Float, target: Float, fraction: Float): Float =
        start + (target - start) * fraction.coerceIn(0f, 1f)

    fun install(module: XposedModule, loader: ClassLoader) {
        val ui = "com.android.systemui.axdynamicbar.ui."
        val float = Float::class.javaPrimitiveType
        val state = loader.loadClass("androidx.compose.runtime.ParcelableSnapshotMutableFloatState")
        val value = state.getDeclaredConstructor(float).newInstance(0f)
        val read = state.getDeclaredMethod("getFloatValue")
        val write = state.getDeclaredMethod("setFloatValue", float)
        val gesture = loader.loadClass(ui + "compose.AxDynamicBarChipKt\$AxDynamicBarChip\$1\$1\$1")
        val resume = gesture.getDeclaredMethod("invokeSuspend", Any::class.java)
        val dispatch = loader.loadClass("androidx.compose.ui.platform.AndroidComposeView")
            .getDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java)

        // Width and blur share frame timing, but only blur uses the spring curve.
        progress = { read.invoke(value) as Float }
        val widthState = state.getDeclaredConstructor(float).newInstance(0f)
        val widthEasing = PathInterpolator(0.2f, 0f, 0.2f, 1f)
        val layer = loader.loadClass("androidx.compose.ui.graphics.ReusableGraphicsLayerScope")
        val size = layer.getDeclaredField("size").apply { isAccessible = true }
        val scale = layer.getDeclaredMethod("setScaleX", float)
        val move = layer.getDeclaredMethod("setTranslationX", float)
        var renderedWidth = 0f
        var startWidth = 0f
        var releaseWidth = 0f
        var settling = false
        resize = resize@{ scope ->
            val fraction = read.invoke(widthState) as Float
            val target = Float.fromBits((size.getLong(scope) ushr 32).toInt())
            if (!target.isFinite() || target <= 0f) return@resize
            if (fraction == 0f) {
                renderedWidth = target
                return@resize
            }
            renderedWidth = if (settling) {
                settleWidth(releaseWidth, target, 1f - fraction)
            } else {
                dragWidth(if (startWidth > 0f) startWidth else target, fraction)
            }
            move.invoke(scope, 0f)
            scale.invoke(scope, renderedWidth / target)
        }

        var dispatchingDown: View? = null
        var host = WeakReference<View>(null)
        var slop = 0f
        var startX = 0f
        var startY = 0f
        var tracking = false
        var horizontal = false
        var origin = 0f
        var animator: ValueAnimator? = null
        fun restore() {
            tracking = false
            val from = progress()
            val drag = read.invoke(widthState) as Float
            if (from == 0f && drag == 0f) return
            animator?.cancel()
            releaseWidth = if (startWidth > 0f) dragWidth(startWidth, drag) else renderedWidth
            settling = releaseWidth > 0f
            write.invoke(widthState, if (settling) 1f else 0f)
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = BLUR_DURATION_MS
                interpolator = LinearInterpolator()
                addUpdateListener {
                    val fraction = it.animatedFraction
                    write.invoke(value, from * (1f - PillMotion.restoreScale(fraction, 0.95f)))
                    if (settling) {
                        val elapsed = fraction * BLUR_DURATION_MS
                        val widthTime = (elapsed / WIDTH_DURATION_MS).coerceAtMost(1f)
                        write.invoke(widthState, 1f - widthEasing.getInterpolation(widthTime))
                    }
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
                        animator?.cancel()
                        startWidth = renderedWidth
                        settling = false
                        origin = progress()
                    }
                    if (horizontal) {
                        val metrics = view.resources.displayMetrics
                        val halfWidth = (metrics.widthPixels / 2).coerceAtLeast(1)
                        val t = dx.toInt().toFloat() / halfWidth
                        write.invoke(widthState, abs(t).coerceAtMost(1f))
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
