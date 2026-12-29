package com.polariss.crdynbarpp

import android.content.res.Configuration
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import io.github.libxposed.api.XposedModule
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import kotlin.math.abs
import kotlin.math.roundToInt

internal object CameraPanel {
    private const val UI = "com.android.systemui.axdynamicbar.ui"
    private const val COMPOSE = "androidx.compose.ui"
    private const val TITLE = "AxDynamicBarExpanded"

    // Keep the expanded shell close to the top edge. The camera hole itself is
    // reserved during layout so the two upper corners remain usable.
    internal fun geometry(width: Int, center: Int, safeTop: Int, density: Float): Pair<Int, Float>? {
        if (width <= 0 || density <= 0 || !density.isFinite() ||
            abs(center - width / 2) > 4f * density || safeTop / density !in 20f..64f) return null
        val offset = (5f * density).roundToInt()
        return offset to (safeTop - offset) / density - 2f + 3f
    }

    private class Panel(view: View, val inset: Any, val cameraBottom: Float, val interactor: Any) {
        val root = WeakReference(view)
        var content: Any? = null
        var secondaryContent: Any? = null
        var source: Any? = null
    }

    private var current: Panel? = null
    val cameraBottomDp: Float get() = current?.cameraBottom ?: 0f
    val panelView: View? get() = current?.root?.get()
    val panelInteractor: Any? get() = current?.interactor
    private var expandedInteractor: Any? = null
    private var collapseAfterLaunch: java.lang.reflect.Method? = null
    private val launchCollapseEnabled = java.util.concurrent.atomic.AtomicBoolean(true)

    fun onAppOpened() {
        val target = expandedInteractor ?: return
        if (!launchCollapseEnabled.get()) return
        runCatching { collapseAfterLaunch?.invoke(target) }.onFailure {
            if (launchCollapseEnabled.getAndSet(false)) {
                android.util.Log.w("CrDynbarpp", "Disabled collapse after card launch", it)
            }
        }
    }
    val splitFadeActive: Boolean get() = current?.content != null
    private val cardIndex = ThreadLocal<Int>()
    val isSecondaryCard: Boolean get() = (cardIndex.get() ?: 0) > 0

    private fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private const val CONTENT_START = 0.32f
    internal fun shellAlpha(a: Float) = smooth(a / CONTENT_START)
    internal fun contentAlpha(a: Float) = smooth((a - CONTENT_START) / (1f - CONTENT_START))
    internal fun contentOffset(a: Float, density: Float) = 8f * density * (1f - contentAlpha(a))

    fun install(
        module: XposedModule, loader: ClassLoader, enabled: () -> Boolean,
        report: (String, Throwable?) -> Unit,
    ) {
        fun type(name: String) = loader.loadClass(name)
        val modifier = type("$COMPOSE.Modifier")
        val empty = modifier.getField("Companion").get(null)
        val then = modifier.getMethod("then", modifier)
        val style = type("com.android.systemui.axdynamicbar.shared.IslandCardStyleKt").declaredMethods.single {
            it.name.startsWith("islandCard-") && it.returnType == modifier
        }
        val motion = type("com.android.systemui.axdynamicbar.shared.IslandMorphMotionKt\$\$ExternalSyntheticLambda2")
            .getDeclaredMethod("invoke", Any::class.java)
        val scope = type("$COMPOSE.graphics.ReusableGraphicsLayerScope")
        fun field(name: String) = scope.getDeclaredField(name).apply { isAccessible = true }
        fun setter(name: String) = scope.getDeclaredMethod(name, Float::class.javaPrimitiveType)
        val scaleX = field("scaleX")
        val scaleY = field("scaleY")
        val alpha = field("alpha")
        val size = field("size")
        val resizeX = setter("setScaleX")
        val resizeY = setter("setScaleY")
        val moveX = setter("setTranslationX")
        val moveY = setter("setTranslationY")
        val fade = setter("setAlpha")
        val add = type("android.view.WindowManagerImpl").getDeclaredMethod(
            "addView", View::class.java, ViewGroup.LayoutParams::class.java,
        )
        // Lazy list items can recompose independently. Use the ROM's stack
        // index instead of relying on composition order to identify the top card.
        runCatching {
            val stack = type("$UI.compose.CardStackRevealKt").declaredMethods.single {
                it.name == "StackedCard" && it.parameterTypes.getOrNull(1) == Integer.TYPE
            }
            module.hook(stack).intercept { chain ->
                if (current == null) return@intercept chain.proceed()
                val previous = cardIndex.get()
                cardIndex.set(chain.getArg(1) as Int)
                try {
                    chain.proceed()
                } finally {
                    if (previous == null) cardIndex.remove() else cardIndex.set(previous)
                }
            }
        }.onFailure { report("Using a shared camera inset for the card stack", it) }
        // Inside the card clip, observe the same snapshot state as the outer layer.
        // No second clock: a reversal or interrupted gesture also reverses the fade.
        runCatching {
            val wrapper = type("com.android.systemui.axdynamicbar.shared.IslandMorphMotionKt\$\$ExternalSyntheticLambda5")
            fun Class<*>.member(name: String) = getDeclaredField(name).apply { isAccessible = true }
            val modifierField = wrapper.member("f\$1")
            val inner = type("$COMPOSE.CombinedModifier").member("inner")
            val block = type("$COMPOSE.graphics.BlockGraphicsLayerElement").member("block")
            val animation = motion.declaringClass.member("f\$4")
            val stateField = animation.type.member("internalState")
            val delegate = stateField.type.member("value\$delegate")
            val getter = type("androidx.compose.runtime.State").getMethod("getValue")
            val function = type("kotlin.jvm.functions.Function1")
            val graphics = type("$COMPOSE.graphics.GraphicsLayerModifierKt")
                .getDeclaredMethod("graphicsLayer", modifier, function).apply { isAccessible = true }
            val unit = type("kotlin.Unit").getField("INSTANCE").get(null)
            module.hook(wrapper.getDeclaredMethod("invoke", Any::class.java, Any::class.java)).intercept { chain ->
                val panel = current ?: return@intercept chain.proceed()
                val source = modifierField.get(chain.thisObject)
                if (source !== panel.source) {
                    panel.source = source
                    panel.secondaryContent = null
                    panel.content = runCatching {
                        val transform = block.get(inner.get(source))
                        val observable = delegate.get(stateField.get(animation.get(transform)))
                        val callback = Proxy.newProxyInstance(loader, arrayOf(function)) { proxy, method, args ->
                            when (method.name) {
                                "equals" -> proxy === args?.get(0)
                                "hashCode" -> System.identityHashCode(proxy)
                                "toString" -> "CameraPanelContent"
                                else -> {
                                    val value = (getter.invoke(observable) as Number).toFloat()
                                    val layer = args!![0]
                                    val density = panel.root.get()?.resources?.displayMetrics?.density ?: 1f
                                    moveY.invoke(layer, contentOffset(value, density))
                                    fade.invoke(layer, contentAlpha(value))
                                    unit
                                }
                            }
                        }
                        panel.secondaryContent = graphics.invoke(null, empty, callback)
                        then.invoke(panel.inset, panel.secondaryContent)
                    }.onFailure { report("Using single panel fade", it) }.getOrNull()
                }
                chain.proceed()
            }
        }.onFailure { report("Split panel fade unavailable", it) }
        // Only the regular expanded panel uses this callback. Leave separate
        // notification alerts, IME windows and keyguard panels at their ROM positions.
        val show = type("$UI.AxDynamicBarExpandedPanel\$init\$6\$\$ExternalSyntheticLambda0")
        val state = show.getDeclaredField("f\$0").apply { isAccessible = true }
        val owner = show.getDeclaredField("f\$1").apply { isAccessible = true }
        val model = owner.type.getDeclaredField("viewModel").apply { isAccessible = true }
        val interactor = model.type.getDeclaredField("interactor").apply { isAccessible = true }
        collapseAfterLaunch = runCatching {
            interactor.type.getDeclaredMethod("collapseIsland").apply { isAccessible = true }
        }.onFailure { report("Card launch collapse unavailable", it) }.getOrNull()
        val openingInteractor = ThreadLocal<Any>()
        val expanded = state.type.getDeclaredField("expanded").apply { isAccessible = true }
        val opening = ThreadLocal<Boolean>()
        module.hook(show.getDeclaredMethod("invoke")).intercept { chain ->
            val previous = opening.get()
            val previousInteractor = openingInteractor.get()
            val isExpanded = expanded.getBoolean(state.get(chain.thisObject))
            if (isExpanded && expandedInteractor == null) IslandSwipe.onPanelOpening()
            expandedInteractor = if (isExpanded) interactor.get(model.get(owner.get(chain.thisObject))) else null
            opening.set(enabled() && isExpanded)
            if (opening.get() == true) openingInteractor.set(expandedInteractor)
            try {
                chain.proceed()
            } finally {
                if (previous == null) opening.remove() else opening.set(previous)
                if (previousInteractor == null) openingInteractor.remove() else openingInteractor.set(previousInteractor)
            }
        }
        module.hook(style).intercept { chain ->
            val result = chain.proceed()
            val panel = current ?: return@intercept result
            if (panel.root.get() == null) return@intercept result
            // This modifier follows the background, inside the same rounded clip and swipe layer.
            val content = if (isSecondaryCard) panel.secondaryContent else panel.content ?: panel.inset
            if (content == null) result else then.invoke(result, content)
        }
        module.hook(motion).intercept { chain ->
            val result = chain.proceed()
            val panel = current ?: return@intercept result
            val root = panel.root.get() ?: return@intercept result
            val layer = chain.getArg(0)
            if (!scope.isInstance(layer)) return@intercept result
            // Compose uses a top-left transform origin here. Derive translation
            // from the current width rather than a second, lagging position spring.
            val width = Float.fromBits((size.getLong(layer) ushr 32).toInt())
            val preparation = IslandSwipe.preparationScale(root)
            val x = scaleX.getFloat(layer) * preparation
            if (width.isFinite() && width > 0 && x.isFinite() && root.width > 0) {
                moveX.invoke(layer, width * (1f - x) * 0.5f)
                val y = scaleY.getFloat(layer) * preparation
                if (preparation != 1f) {
                    resizeX.invoke(layer, x)
                    resizeY.invoke(layer, y)
                }
                moveY.invoke(layer, 2f * root.resources.displayMetrics.density * (1f - y))
                val a = alpha.getFloat(layer)
                if (a > 0f && a < 1f) {
                    fade.invoke(layer, if (panel.content != null) shellAlpha(a) else 1f - (1f - a) * (1f - a))
                }
            }
            result
        }
        module.hook(add).intercept { chain ->
            val lp = chain.getArg(1) as? WindowManager.LayoutParams
            if (lp == null || lp.title != TITLE || opening.get() != true || lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                return@intercept chain.proceed()
            }
            val view = chain.getArg(0) as View
            val wm = chain.thisObject as WindowManager
            val metrics = wm.currentWindowMetrics
            val hole = metrics.windowInsets.displayCutout
            val rect = hole?.boundingRects?.singleOrNull { it.top == 0 }
            if (rect == null || view.resources.configuration.orientation != Configuration.ORIENTATION_PORTRAIT) {
                return@intercept chain.proceed()
            }
            val bounds = android.graphics.RectF()
            hole.cutoutPath?.computeBounds(bounds, true)
            val bottom = bounds.bottom.roundToInt().takeIf { it in 1..rect.bottom } ?: hole.safeInsetTop
            val (y, dp) = geometry(metrics.bounds.width(), rect.centerX(), bottom,
                view.resources.displayMetrics.density) ?: return@intercept chain.proceed()
            val inset = empty ?: return@intercept chain.proceed()
            val panel = Panel(view, inset, dp, openingInteractor.get() ?: return@intercept chain.proceed())
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    if (current === panel) current = null
                    v.removeOnAttachStateChangeListener(this)
                }
            }
            view.addOnAttachStateChangeListener(listener)
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            lp.fitInsetsTypes = lp.fitInsetsTypes and
                (WindowInsets.Type.displayCutout() or WindowInsets.Type.statusBars()).inv()
            lp.y = y
            current = panel
            try {
                chain.proceed()
            } catch (e: Throwable) {
                current = null
                view.removeOnAttachStateChangeListener(listener)
                throw e
            }
        }
        report("Camera panel hooks ready", null)
    }
}
