package com.polariss.crdynbarpp

import android.animation.ValueAnimator
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.animation.LinearInterpolator
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.exp

internal object IslandSwipe {
    const val THRESHOLD_DP = 50f

    fun progress(offset: Float, extent: Float): Float {
        if (!offset.isFinite() || !extent.isFinite() || extent <= 0f) return 0f
        return (abs(offset) / extent).coerceIn(0f, 1f)
    }

    fun scale(progress: Float): Float = 1f - 0.14f * progress

    fun shouldCollapse(offset: Float, density: Float): Boolean =
        offset.isFinite() && density.isFinite() && density > 0f && abs(offset) > THRESHOLD_DP * density

    // crDroid handles horizontal release, including fling velocity.
    fun handlesRelease(axis: Int) = axis == 2

    fun fastDismiss(axis: Int, shouldDismiss: Boolean) = axis == 1 && shouldDismiss

    fun shouldCollapseUp(offset: Float, density: Float) =
        offset < 0f && shouldCollapse(offset, density)

    fun shouldCollapseCard(dx: Float, dy: Float, density: Float) =
        abs(dy) > abs(dx) && shouldCollapseUp(dy, density)

    fun preparationScale(dx: Float, dy: Float, density: Float, slop: Float = 0f): Float {
        if (!dy.isFinite() || !dx.isFinite() || !density.isFinite() || density <= 0f) return 1f
        if (dy >= -slop || abs(dx) >= abs(dy)) return 1f
        // Resistance increases continuously, even after the collapse threshold.
        val pull = (-dy - slop) / (THRESHOLD_DP * density)
        return 0.96f + 0.04f * exp(-1.6f * pull)
    }

    fun restorePreparation(from: Float, fraction: Float): Float =
        from + (1f - from) * PillMotion.panelFade(fraction, opening = false)

    private var panelScale: (View) -> Float = { 1f }
    fun preparationScale(root: View): Float = panelScale(root)
    private var resetGesture: () -> Unit = {}
    fun onPanelOpening() = resetGesture()

    fun pressScale(from: Float, pressed: Boolean, fraction: Float): Float {
        val target = if (pressed) 0.95f else 1f
        val response = PillMotion.panelFade(fraction, !pressed)
        return from + (target - from) * response
    }

    private class Drag(root: View, event: MotionEvent) {
        val view = WeakReference(root)
        val startX = event.rawX
        val startY = event.rawY
        val slop = ViewConfiguration.get(root.context).scaledTouchSlop
        var dx = 0f
        var dy = 0f
        var handled = false
        var card: Any? = null
        var horizontal = false

        fun update(event: MotionEvent) {
            dx = event.rawX - startX
            dy = event.rawY - startY
        }

    }

    fun install(module: XposedModule, loader: ClassLoader, releaseName: String, config: () -> DynbarConfig) {
        val release = loader.loadClass(releaseName)
        val ctor = release.declaredConstructors.single { it.parameterCount == 12 }
        val float = Float::class.javaPrimitiveType
        val spring = loader.loadClass("androidx.compose.animation.core.AnimationSpecKt")
            .getDeclaredMethod("spring\$default", float, float, Any::class.java, Int::class.javaPrimitiveType)
        val callback = loader.loadClass(releaseName.substringBefore("\$MagneticSwipeToDismiss") + "\$\$ExternalSyntheticLambda4")
        val scope = loader.loadClass("androidx.compose.ui.graphics.ReusableGraphicsLayerScope")
        val moveX = scope.getDeclaredMethod("setTranslationX", float)
        val moveY = scope.getDeclaredMethod("setTranslationY", float)
        val alpha = scope.getDeclaredMethod("setAlpha", float)
        val sx = scope.getDeclaredMethod("setScaleX", float)
        val sy = scope.getDeclaredMethod("setScaleY", float)
        val collapse = loader.loadClass("com.android.systemui.axdynamicbar.domain.AxDynamicBarInteractor")
            .getDeclaredMethod("collapseIsland").apply { isAccessible = true }
        val dispatch = ViewGroup::class.java.getDeclaredMethod("dispatchTouchEvent", MotionEvent::class.java)
        val axis = release.getDeclaredField("\$releaseAxis").apply { isAccessible = true }
        runCatching {
            val dismiss = release.getDeclaredField("\$shouldDismiss").apply { isAccessible = true }
            val animation = "androidx.compose.animation.core."
            val tween = loader.loadClass(animation + "AnimationSpecKt").declaredMethods.single {
                it.name == "tween\$default" && it.parameterCount == 4
            }
            val exit = tween.invoke(null, 150, 0, null, 6)
            val animate = loader.loadClass(animation + "Animatable").declaredMethods.single {
                it.name == "animateTo\$default" && it.parameterCount == 7 &&
                    it.parameterTypes[2].isInstance(exit)
            }
            val enabled = AtomicBoolean(true)
            module.hook(animate).intercept { chain ->
                // The ROM calls onDismiss only after animateTo returns. Keep its
                // coroutine and cancellation handling, but bound the exit time.
                val continuation = chain.getArg(5)
                if (!enabled.get() || !release.isInstance(continuation) ||
                    CameraPanel.panelView == null || !config().enableSwipePolish) {
                    return@intercept chain.proceed()
                }
                val args = runCatching {
                    if (!fastDismiss(axis.getInt(continuation), dismiss.getBoolean(continuation))) null
                    else chain.args.toTypedArray().apply { this[2] = exit }
                }.onFailure {
                    if (enabled.getAndSet(false)) android.util.Log.w("CrDynbarpp", "Disabled fast card dismissal", it)
                }.getOrNull()
                if (args == null) chain.proceed() else chain.proceed(args)
            }
            android.util.Log.i("CrDynbarpp", "Hooked horizontal card dismissal")
        }.onFailure { android.util.Log.w("CrDynbarpp", "Card dismissal timing unavailable", it) }
        val releasing = ThreadLocal<Boolean>()
        var drag: Drag? = null
        val offsetX = callback.getDeclaredField("f\$2").apply { isAccessible = true }
        val readOffset = offsetX.type.getDeclaredMethod("getFloatValue")
        val pressState = loader.loadClass("androidx.compose.runtime.ParcelableSnapshotMutableFloatState")
        val pressValue = pressState.getDeclaredConstructor(float).newInstance(1f)
        val preparation = pressState.getDeclaredConstructor(float).newInstance(1f)
        val readPress = pressState.getDeclaredMethod("getFloatValue")
        val writePress = pressState.getDeclaredMethod("setFloatValue", float)
        var animator: ValueAnimator? = null
        var pressing = false
        var pressedCard: WeakReference<Any>? = null
        val active = AtomicBoolean(true)
        fun disable(error: Throwable) {
            if (active.getAndSet(false)) {
                android.util.Log.w("CrDynbarpp", "Disabled expanded card gestures", error)
            }
        }
        var panelOwner: WeakReference<View>? = null
        var restore: ValueAnimator? = null
        panelScale = { root ->
            if (!active.get()) 1f else runCatching {
                val value = readPress.invoke(preparation) as Float
                if (panelOwner?.get() === root) value else 1f
            }.onFailure(::disable).getOrDefault(1f)
        }
        fun setPreparation(value: Float) {
            if (active.get()) runCatching { writePress.invoke(preparation, value) }.onFailure(::disable)
        }
        resetGesture = {
            restore?.cancel()
            animator?.cancel()
            pressing = false
            pressedCard = null
            drag = null
            panelOwner = null
            setPreparation(1f)
            if (active.get()) runCatching { writePress.invoke(pressValue, 1f) }.onFailure(::disable)
        }
        fun restorePanel(root: View) {
            val from = panelScale(root)
            if (from == 1f) return
            restore?.cancel()
            restore = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 300L
                interpolator = LinearInterpolator()
                addUpdateListener { setPreparation(restorePreparation(from, it.animatedFraction)) }
                start()
            }
        }
        fun press(down: Boolean) {
            if (pressing == down) return
            pressing = down
            animator?.cancel()
            val from = runCatching { readPress.invoke(pressValue) as Float }
                .onFailure(::disable).getOrNull() ?: return
            if (!down && from == 1f) return
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = if (down) 15L else 0L
                duration = if (down) 500L else 350L
                interpolator = LinearInterpolator()
                addUpdateListener {
                    if (active.get()) runCatching {
                        writePress.invoke(pressValue, pressScale(from, down, it.animatedFraction))
                    }.onFailure(::disable)
                }
                start()
            }
        }
        // The gesture coroutine and its graphics layer share the same X state.
        // Capture it on the actual card's down event, including consumed button taps.
        val pointer = loader.loadClass(releaseName.substringBeforeLast('$'))
        val pointerX = pointer.getDeclaredField("\$offsetX\$delegate").apply { isAccessible = true }
        val label = pointer.getDeclaredField("label").apply { isAccessible = true }
        val pointerEvent = loader.loadClass("androidx.compose.ui.input.pointer.PointerEvent")
        module.hook(pointer.getDeclaredMethod("invokeSuspend", Any::class.java)).intercept { chain ->
            val gesture = drag
            if (active.get() && gesture != null && gesture.card == null &&
                gesture.view.get() === CameraPanel.panelView && pointerEvent.isInstance(chain.getArg(0))) {
                runCatching {
                    val instance = chain.thisObject
                    if (label.getInt(instance) == 1) {
                        val card = checkNotNull(pointerX.get(instance))
                        gesture.card = card
                        if (config().enablePressFeedback) {
                            pressedCard = WeakReference(card)
                            press(true)
                        }
                    }
                }.onFailure(::disable)
            }
            chain.proceed()
        }
        module.hook(dispatch).intercept { chain ->
            val root = CameraPanel.panelView
            if (active.get() && root != null && chain.thisObject === root) {
                val event = chain.getArg(0) as MotionEvent
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (panelOwner?.get() !== root) {
                            restore?.cancel()
                            setPreparation(1f)
                        }
                        panelOwner = WeakReference(root)
                        drag = Drag(root, event)
                        press(false)
                    }
                    MotionEvent.ACTION_MOVE -> drag?.let {
                        it.update(event)
                        if (maxOf(abs(it.dx), abs(it.dy)) > it.slop) {
                            press(false)
                            if (it.card != null && !it.horizontal && config().enableSwipePolish) {
                                restore?.cancel()
                                setPreparation(preparationScale(it.dx, it.dy,
                                    root.resources.displayMetrics.density, it.slop.toFloat()))
                            }
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        press(false)
                        val gesture = drag ?: return@intercept chain.proceed()
                        gesture.update(event)
                        try {
                            return@intercept chain.proceed()
                        } finally {
                            if (gesture.card != null && !gesture.horizontal && config().enableSwipePolish &&
                                shouldCollapseCard(gesture.dx, gesture.dy, root.resources.displayMetrics.density)) {
                                val interactor = CameraPanel.panelInteractor
                                root.post {
                                    if (CameraPanel.panelView === root && interactor != null) {
                                        runCatching { collapse.invoke(interactor) }.onFailure(::disable)
                                    }
                                }
                            } else {
                                restorePanel(root)
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                        press(false)
                        restorePanel(root)
                        drag = null
                    }
                }
            }
            chain.proceed()
        }
        module.hook(ctor).intercept { chain ->
            val root = CameraPanel.panelView
            val gesture = drag
            if (!active.get() || root == null || gesture == null || gesture.view.get() !== root || !config().enableSwipePolish) {
                return@intercept chain.proceed()
            }
            val releaseAxis = chain.getArg(6) as Int
            if (releaseAxis == 1) gesture.horizontal = true
            if (!handlesRelease(releaseAxis) || gesture.handled) return@intercept chain.proceed()
            gesture.card = chain.getArg(8)
            gesture.handled = true
            val args = chain.args.toTypedArray()
            args[0] = false
            args[4] = 0f
            chain.proceed(args)
        }
        module.hook(release.getDeclaredMethod("invokeSuspend", Any::class.java)).intercept { chain ->
            val previous = releasing.get()
            val enabled = active.get() && config().enableSwipePolish && runCatching {
                handlesRelease(axis.getInt(chain.thisObject))
            }.onFailure(::disable).getOrDefault(false)
            releasing.set(enabled)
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
        fun applyLayer(root: View, layer: Any, block: Any) {
            val card = offsetX.get(block)
            // Every layer must observe the state so a newly pressed card redraws.
            val currentPress = readPress.invoke(pressValue) as Float
            val press = if (pressedCard?.get() === card) currentPress else 1f
            val gesture = drag
            if (config().enableSwipePolish && gesture?.view?.get() === root && gesture.card === card) {
                if (readOffset.invoke(card) as Float != 0f) {
                    alpha.invoke(layer, 1f)
                    return
                }
                if (gesture.dy < 0f && abs(gesture.dy) > abs(gesture.dx)) {
                    // The panel owns the upward transform for the whole stack.
                    moveX.invoke(layer, 0f)
                    moveY.invoke(layer, 0f)
                    alpha.invoke(layer, 1f)
                    sx.invoke(layer, 1f)
                    sy.invoke(layer, 1f)
                    return
                }
            }
            if (press != 1f) {
                sx.invoke(layer, press)
                sy.invoke(layer, press)
            }
        }
        module.hook(callback.getDeclaredMethod("invoke", Any::class.java)).intercept { chain ->
            val result = chain.proceed()
            val root = CameraPanel.panelView ?: return@intercept result
            val block = chain.thisObject ?: return@intercept result
            val layer = chain.getArg(0)
            if (active.get() && layer != null && scope.isInstance(layer)) {
                runCatching { applyLayer(root, layer, block) }.onFailure(::disable)
            }
            result
        }
    }
}
