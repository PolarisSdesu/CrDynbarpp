package com.polariss.dynbarpp

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

internal object IslandSwipe {
    const val THRESHOLD_DP = 50f

    // Expanded cards use their own width or height, not the screen half-width
    // used for the compact island's state changes.
    fun progress(offset: Float, extent: Float): Float {
        if (!offset.isFinite() || !extent.isFinite() || extent <= 0f) return 0f
        return (abs(offset) / extent).coerceIn(0f, 1f)
    }

    fun scale(progress: Float): Float = 1f - 0.14f * progress
    fun opacity(progress: Float): Float = (1f - 0.8f * progress).coerceAtLeast(0.2f)

    fun dragAlpha(progress: Float, vertical: Boolean) = if (vertical) opacity(progress) else 1f

    fun shouldCollapse(offset: Float, density: Float): Boolean =
        offset.isFinite() && density.isFinite() && density > 0f && abs(offset) > THRESHOLD_DP * density

    // crDroid owns the entire horizontal release, including fling velocity.
    fun handlesRelease(axis: Int) = axis == 2

    fun shouldCollapseUp(offset: Float, density: Float) =
        offset < 0f && shouldCollapse(offset, density)

    private class Drag(root: View, event: MotionEvent) {
        val view = WeakReference(root)
        val startY = event.rawY
        var dy = 0f
        var released = false
        var factor = 1f
        var vertical = false

        fun update(event: MotionEvent) {
            dy = event.rawY - startY
        }

        fun distance(offset: Float): Float {
            if (!vertical) return offset
            return if (released) offset * factor else dy.coerceAtMost(0f)
        }
    }

    private var contentProgress: ((Any) -> Float)? = null
    private var contentBlur: ((Any, Float) -> Unit)? = null

    private var verticalDrag: () -> Boolean = { false }

    fun blurAmount(alpha: Float, progress: Float, vertical: Boolean): Float {
        val transition = 4f * alpha * (1f - alpha)
        return maxOf(transition, if (vertical) 0f else 0.8f * progress)
    }

    fun applyContentMotion(layer: Any, alpha: Float): Float {
        val progress = contentProgress?.invoke(layer) ?: 0f
        val vertical = verticalDrag()
        val amount = blurAmount(alpha, progress, vertical)
        if (amount > 0f) contentBlur?.invoke(layer, amount)
        return alpha * dragAlpha(progress, vertical)
    }

    fun install(module: XposedModule, loader: ClassLoader, releaseName: String, config: () -> DynbarConfig) {
        val release = loader.loadClass(releaseName)
        val ctor = release.declaredConstructors.single { it.parameterCount == 12 }
        val float = Float::class.javaPrimitiveType
        val spring = loader.loadClass("androidx.compose.animation.core.AnimationSpecKt")
            .getDeclaredMethod("spring\$default", float, float, Any::class.java, Int::class.javaPrimitiveType)
        val callback = loader.loadClass(releaseName.substringBefore("\$MagneticSwipeToDismiss") + "\$\$ExternalSyntheticLambda4")
        val scope = loader.loadClass("androidx.compose.ui.graphics.ReusableGraphicsLayerScope")
        fun field(name: String) = scope.getDeclaredField(name).apply { isAccessible = true }
        val size = field("size")
        val moveX = scope.getDeclaredMethod("setTranslationX", float)
        val moveY = scope.getDeclaredMethod("setTranslationY", float)
        val alpha = scope.getDeclaredMethod("setAlpha", float)
        val sx = scope.getDeclaredMethod("setScaleX", float)
        val sy = scope.getDeclaredMethod("setScaleY", float)
        val collapse = loader.loadClass("com.android.systemui.axdynamicbar.domain.AxDynamicBarInteractor")
            .getDeclaredMethod("collapseIsland").apply { isAccessible = true }
        val dispatch = ViewGroup::class.java.getDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java)
        val axis = release.getDeclaredField("\$releaseAxis").apply { isAccessible = true }
        val releasing = ThreadLocal<Boolean>()
        var drag: Drag? = null
        var layerBlock: WeakReference<Any>? = null
        var layerOwner: WeakReference<View>? = null
        val offsetX = callback.getDeclaredField("f\$2").apply { isAccessible = true }
        val offsetY = callback.getDeclaredField("f\$3").apply { isAccessible = true }
        val readOffset = offsetX.type.getDeclaredMethod("getFloatValue")
        fun extent(layer: Any, vertical: Boolean): Float {
            val packed = size.getLong(layer)
            return Float.fromBits(if (vertical) packed.toInt() else (packed ushr 32).toInt())
        }
        // Read the same Compose state in the inner layer, so it invalidates on
        // every drag and return frame, including interrupted spring reversals.
        fun readProgress(layer: Any, block: Any, gesture: Drag): Float {
            val horizontal = readOffset.invoke(offsetX.get(block)) as Float
            val vertical = readOffset.invoke(offsetY.get(block)) as Float
            if (!gesture.released) gesture.vertical = vertical < 0f
            val offset = if (gesture.vertical) vertical else horizontal
            if (offset == 0f) return 0f
            return progress(gesture.distance(offset), extent(layer, gesture.vertical))
        }
        verticalDrag = { drag?.vertical == true }
        contentProgress = read@{ layer ->
            val block = layerBlock?.get() ?: return@read 0f
            val root = CameraPanel.panelView ?: return@read 0f
            if (root !== layerOwner?.get() || !config().enableSwipePolish) return@read 0f
            val gesture = drag
            if (gesture == null || gesture.view.get() !== root) {
                // Subscribe while idle so the first drag invalidates the inner layer.
                readOffset.invoke(offsetX.get(block))
                readOffset.invoke(offsetY.get(block))
                return@read 0f
            }
            readProgress(layer, block, gesture)
        }
        try {
            val blur = loader.loadClass("androidx.compose.ui.draw.BlurKt\$blur\$1")
                .getDeclaredConstructor(
                    float, float, Int::class.javaPrimitiveType,
                    loader.loadClass("androidx.compose.ui.graphics.Shape"), Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true }
            val apply = blur.declaringClass.getDeclaredMethod("invoke", Any::class.java).apply { isAccessible = true }
            val effects = Array(12) { index ->
                val dp = (index + 1) * 0.25f
                blur.newInstance(dp, dp, 3, null, false)
            }
            contentBlur = { layer, amount ->
                val step = (amount * effects.size).roundToInt().coerceIn(0, effects.size)
                if (step > 0) apply.invoke(effects[step - 1], layer)
            }
        } catch (_: Throwable) {
        }
        module.hook(dispatch).intercept { chain ->
            val root = CameraPanel.panelView
            if (root != null && chain.thisObject === root) {
                val event = chain.getArg(0) as MotionEvent
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> drag = Drag(root, event)
                    MotionEvent.ACTION_MOVE -> drag?.update(event)
                    MotionEvent.ACTION_UP -> {
                        val gesture = drag ?: return@intercept chain.proceed()
                        gesture.update(event)
                        try {
                            return@intercept chain.proceed()
                        } finally {
                            gesture.released = true
                        }
                    }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> drag = null
                }
            }
            chain.proceed()
        }
        module.hook(ctor).intercept { chain ->
            val root = CameraPanel.panelView
            val gesture = drag
            if (root == null || gesture == null || gesture.view.get() !== root || !config().enableSwipePolish) {
                return@intercept chain.proceed()
            }
            val releaseAxis = chain.getArg(6) as Int
            if (!handlesRelease(releaseAxis) || gesture.released) return@intercept chain.proceed()
            gesture.vertical = true
            val distance = gesture.distance(0f)
            val offset = chain.getArg(3) as Float
            gesture.factor = if (offset != 0f) distance / offset else 1f
            gesture.released = true
            val args = chain.args.toTypedArray()
            args[0] = false
            args[4] = 0f
            val result = chain.proceed(args)
            if (shouldCollapseUp(distance, root.resources.displayMetrics.density)) {
                val interactor = CameraPanel.panelInteractor
                root.post {
                    if (CameraPanel.panelView === root && interactor != null) {
                        try {
                            collapse.invoke(interactor)
                        } catch (_: Throwable) {
                        }
                    }
                }
            }
            result
        }
        module.hook(release.getDeclaredMethod("invokeSuspend", Any::class.java)).intercept { chain ->
            val previous = releasing.get()
            releasing.set(config().enableSwipePolish && handlesRelease(axis.getInt(chain.thisObject)))
            try {
                chain.proceed()
            } finally {
                if (previous == null) releasing.remove() else releasing.set(previous)
            }
        }
        module.hook(spring).intercept { chain ->
            if (releasing.get() != true) return@intercept chain.proceed()
            val settings = config()
            val args = chain.args.toTypedArray()
            args[0] = if (settings.preset != MotionPreset.MIUI_STANDARD && args[1] == 300f) 0.9f else settings.swipeReturnDamping
            args[1] = settings.swipeStiffness
            chain.proceed(args)
        }
        module.hook(callback.getDeclaredMethod("invoke", Any::class.java)).intercept { chain ->
            val result = chain.proceed()
            val root = CameraPanel.panelView ?: return@intercept result
            val layer = chain.getArg(0)
            if (!config().enableSwipePolish || !scope.isInstance(layer)) return@intercept result
            val block = chain.thisObject ?: return@intercept result
            if (layerBlock?.get() !== block || layerOwner?.get() !== root) {
                layerBlock = WeakReference(block)
                layerOwner = WeakReference(root)
            }
            val gesture = drag ?: return@intercept result
            if (gesture.view.get() !== root) return@intercept result
            val t = readProgress(layer, block, gesture)
            if (!gesture.vertical) {
                // Leave the ROM's X/Y translation and scaling intact. Keep the
                // horizontal drag opaque while the inner layer follows its blur.
                if (t > 0f) alpha.invoke(layer, 1f)
                return@intercept result
            }
            moveX.invoke(layer, 0f)
            moveY.invoke(layer, -extent(layer, true) * 0.07f * t)
            alpha.invoke(layer, if (CameraPanel.splitFadeActive) 1f else opacity(t))
            sx.invoke(layer, 1f)
            sy.invoke(layer, scale(t))
            result
        }
    }
}
