package com.polariss.crdynbarpp

import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import android.util.Log
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.math.roundToInt

class DynbarModule : XposedModule() {

    @Volatile
    private var config: DynbarConfig = DynbarConfig()

    private var remotePrefs: SharedPreferences? = null
    private var prefsListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    private val openingFade = ThreadLocal<Boolean>()

    override fun onPackageReady(param: PackageReadyParam) {
        if (param.packageName != SYSTEM_UI_PACKAGE || Application.getProcessName() != SYSTEM_UI_PACKAGE) return

        val classLoader = param.classLoader

        // 1. Load & subscribe to LibXposed API 102 RemotePreferences for real-time updates
        initRemotePrefs(classLoader)

        // 2. Apply iOS-style expand/collapse, PillRestore keyframes, and press spring physics
        MotionHook.apply(classLoader, config) { priority, msg, err ->
            if (err != null) log(priority, TAG, msg, err) else log(priority, TAG, msg)
        }

        // 3. Hook horizontal swipe-to-dismiss / magnetic snap-back & tap-to-collapse fade-out
        hookSwipeAndCollapseCoroutines(classLoader)
        runCatching {
            CompactSwipe.install(this, classLoader)
            hookCompactCycle(classLoader)
        }.onFailure { log(Log.WARN, TAG, "Compact swipe unavailable", it) }
        hookPillLayer(classLoader)
        hookPillContentBlur(classLoader)
        runCatching { PillIcon.install(this, classLoader) }
            .onFailure { log(Log.WARN, TAG, "Notification icon contrast unavailable", it) }
        runCatching { IslandContour.install(this, classLoader) { config.islandLanguage } }
            .onFailure { log(Log.WARN, TAG, "Using ROM card outline", it) }
        runCatching {
            CameraPanel.install(this, classLoader, { config.enableIosMotion }) { message, error ->
                if (error == null) log(Log.INFO, TAG, message) else log(Log.WARN, TAG, message, error)
            }
        }.onFailure { log(Log.WARN, TAG, "Camera panel unavailable, keeping ROM layout", it) }

        // 4. Hook media bottom progress bar on status bar pill & lockscreen chip
        val mediaEventClass = try {
            classLoader.loadClass(MEDIA_EVENT_CLASS)
        } catch (t: Throwable) {
            log(Log.ERROR, TAG, "Failed to load $MEDIA_EVENT_CLASS", t)
            return
        }

        hookMediaProgressArg(
            classLoader = classLoader,
            className = ISLAND_KT_CLASS,
            methodPredicate = { it.name == "IslandPill" },
            mediaEventClass = mediaEventClass,
            progressArgIndex = 3,
            enabledProvider = { config.hideStatusBarMediaProgress },
        )

        hookMediaProgressArg(
            classLoader = classLoader,
            className = KEYGUARD_CHIP_KT_CLASS,
            methodPredicate = { it.name.startsWith("KeyguardChipBody") },
            mediaEventClass = mediaEventClass,
            progressArgIndex = 3,
            enabledProvider = { config.hideKeyguardMediaProgress },
        )
    }

    private fun hookCompactCycle(loader: ClassLoader) {
        val model = loader.loadClass("com.android.systemui.axdynamicbar.ui.AxDynamicBarChipViewModel")
        val previous = model.getDeclaredMethod("cyclePrev")
        val next = model.getDeclaredMethod("cycleNext")
        val redirect = ThreadLocal<Boolean>()
        var transitionUntil = 0L
        for (method in listOf(previous, next)) {
            hook(method).intercept { chain ->
                val dx = CompactSwipe.releaseDxDp
                if (redirect.get() == true || !config.enableIosMotion) {
                    return@intercept chain.proceed()
                }
                if (dx != null && !IslandSwipe.shouldCollapse(dx, 1f)) return@intercept null
                transitionUntil = android.os.SystemClock.uptimeMillis() + 350L
                if (dx == null) return@intercept chain.proceed()
                val target = if ((dx > 0f) != CompactSwipe.rtl) previous else next
                if (target == method) return@intercept chain.proceed()
                redirect.set(true)
                try {
                    target.invoke(chain.thisObject)
                } finally {
                    redirect.remove()
                }
            }
        }

        // R8 branch 0 is AnimatedContent("chip_event"). Its two crossfading
        // black surfaces expose the wallpaper even when both pills are opaque.
        val transition = loader.loadClass("com.android.systemui.axdynamicbar.ui.compose.AxDynamicBarChipKt\$\$ExternalSyntheticLambda0")
        val branch = transition.getDeclaredField("\$r8\$classId").apply { isAccessible = true }
        val animation = "androidx.compose.animation."
        val enter = loader.loadClass(animation + "EnterTransitionImpl")
        val exit = loader.loadClass(animation + "ExitTransitionImpl")
        val noneIn = enter.getDeclaredField("None").apply { isAccessible = true }.get(null)
        val noneOut = exit.getDeclaredField("None").apply { isAccessible = true }.get(null)
        val animatedContent = loader.loadClass(animation + "AnimatedContentKt")
        val together = animatedContent
            .getDeclaredMethod("togetherWith", enter, exit).apply { isAccessible = true }
        val sizeTransform = together.returnType.getDeclaredField("sizeTransform").apply { isAccessible = true }
        val topCenter = loader.loadClass("androidx.compose.ui.Alignment\$Companion")
            .getDeclaredField("TopCenter").apply { isAccessible = true }.get(null)
        val content = animatedContent.declaredMethods.single {
            it.name == "AnimatedContent" && it.parameterCount == 10 && it.parameterTypes[4] == String::class.java
        }
        val active = AtomicBoolean(true)
        fun disable(error: Throwable) {
            if (active.getAndSet(false)) log(Log.WARN, TAG, "Disabled centered chip resize", error)
        }
        hook(content).intercept { chain ->
            if (!active.get() || !config.enableIosMotion || chain.getArg(4) != "chip_event") {
                return@intercept chain.proceed()
            }
            // The ROM marks alignment as a default argument and a static value.
            val args = chain.args.toTypedArray()
            args[3] = topCenter
            args[8] = (args[8] as Int) and (7 shl 12).inv()
            args[9] = (args[9] as Int) and 8.inv()
            chain.proceed(args)
        }
        hook(transition.getDeclaredMethod("invoke", Any::class.java)).intercept { chain ->
            if (!active.get() || android.os.SystemClock.uptimeMillis() >= transitionUntil) {
                return@intercept chain.proceed()
            }
            val swap = runCatching {
                if (branch.getInt(chain.thisObject) != 0) return@runCatching null
                val transform = together.invoke(null, noneIn, noneOut)
                // Measure the target immediately. Only the centered layer interpolates width.
                sizeTransform.set(transform, null)
                transform
            }.onFailure(::disable).getOrNull()
            swap ?: chain.proceed()
        }
        log(Log.INFO, TAG, "Hooked centered chip resize")
    }

    private fun hookPillLayer(loader: ClassLoader) {
        // R8 merges unrelated callbacks into this class. Only branch 2 belongs to IslandPill.
        runCatching {
            val callback = loader.loadClass(ISLAND_KT_CLASS + "\$\$ExternalSyntheticLambda0")
            val branch = callback.getDeclaredField("\$r8\$classId").apply { isAccessible = true }
            val layer = loader.loadClass("androidx.compose.ui.graphics.ReusableGraphicsLayerScope")
            val width = layer.getDeclaredField("scaleX").apply { isAccessible = true }
            val height = layer.getDeclaredField("scaleY").apply { isAccessible = true }
            val opacity = layer.getDeclaredField("alpha").apply { isAccessible = true }
            val setHeight = layer.getDeclaredMethod("setScaleY", Float::class.javaPrimitiveType)
            val setOpacity = layer.getDeclaredMethod("setAlpha", Float::class.javaPrimitiveType)
            val active = AtomicBoolean(true)
            hook(callback.getDeclaredMethod("invoke", Any::class.java)).intercept { chain ->
                val scope = chain.getArg(0)
                val result = chain.proceed()
                if (!config.enableIosMotion || !active.get() || !layer.isInstance(scope)) {
                    return@intercept result
                }
                try {
                    if (branch.getInt(chain.thisObject) == 2 && height.getFloat(scope) == 1f) {
                        val x = width.getFloat(scope)
                        if (x.isFinite() && x != 1f) {
                            setHeight.invoke(scope, PillMotion.height(x))
                            val alpha = opacity.getFloat(scope)
                            val adjusted = PillMotion.opacity(x, alpha)
                            if (adjusted != alpha) setOpacity.invoke(scope, adjusted)
                        }
                        CompactSwipe.applyLayer(scope)
                    }
                } catch (e: Exception) {
                    if (active.getAndSet(false)) log(Log.WARN, TAG, "Disabled pill layer adjustment", e)
                }
                result
            }
            log(Log.INFO, TAG, "Hooked IslandPill vertical scale and fade")
        }.onFailure { log(Log.WARN, TAG, "Pill layer unavailable, keeping ROM transform", it) }
    }

    // CameraSplitRow receives the modifier after the pill background and outline.
    // Append a separate content layer so neither the shell nor the expanded card is blurred.
    private fun hookPillContentBlur(loader: ClassLoader) {
        runCatching {
            val methods = loader.loadClass(ISLAND_KT_CLASS).declaredMethods
            val modifier = loader.loadClass("androidx.compose.ui.Modifier")
            val getter = loader.loadClass("kotlin.jvm.functions.Function0")
            val block = loader.loadClass("kotlin.jvm.functions.Function1")
            val read = getter.getMethod("invoke")
            val apply = block.getMethod("invoke", Any::class.java)
            val pill = methods.single {
                it.name == "IslandPill" && it.parameterTypes.getOrNull(4) == getter
            }
            val row = methods.single {
                it.name.startsWith("CameraSplitRow-") && it.parameterTypes.getOrNull(1) == modifier
            }
            val layer = loader.loadClass("androidx.compose.ui.graphics.GraphicsLayerModifierKt")
                .getDeclaredMethod("graphicsLayer", modifier, block).apply { isAccessible = true }
            val blur = loader.loadClass("androidx.compose.ui.draw.BlurKt\$blur\$1")
                .getDeclaredConstructor(
                    Float::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                    Int::class.javaPrimitiveType, loader.loadClass("androidx.compose.ui.graphics.Shape"),
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true }
            // Use the ROM's own density-aware Compose blocks, with transparent edges.
            val effects = Array(8) { i ->
                val dp = (i + 1) * 0.25f
                blur.newInstance(dp, dp, 3, null, false)
            }
            val unit = loader.loadClass("kotlin.Unit").getField("INSTANCE").get(null)
            val currentScale = ThreadLocal<Any>()
            val active = AtomicBoolean(true)
            fun disable(e: Exception) {
                if (active.getAndSet(false)) log(Log.WARN, TAG, "Disabled pill content blur", e)
            }
            hook(row).intercept { chain ->
                val scale = currentScale.get() ?: return@intercept chain.proceed()
                if (!active.get()) return@intercept chain.proceed()
                val args = chain.args.toTypedArray()
                try {
                    var previous = 1f
                    var shrinking = false
                    val callback = Proxy.newProxyInstance(loader, arrayOf(block)) { proxy, method, params ->
                        when (method.name) {
                            "equals" -> proxy === params?.get(0)
                            "hashCode" -> System.identityHashCode(proxy)
                            "toString" -> "PillContentBlur"
                            else -> {
                                try {
                                    // Reading snapshot state here invalidates only this graphics layer.
                                    val x = (read.invoke(scale) as Number).toFloat()
                                    if (x != previous) shrinking = x < previous
                                    previous = x
                                    val swipe = if (config.enableIosMotion) CompactSwipe.blurProgress() else 0f
                                    if (swipe > 0f) {
                                        val step = (swipe * effects.size).roundToInt().coerceIn(0, effects.size)
                                        if (step > 0) apply.invoke(effects[step - 1], params!![0])
                                    } else if (active.get() && config.enableIosMotion && shrinking) {
                                        val step = PillMotion.blurStep(x)
                                        if (step > 0) apply.invoke(effects[step - 1], params!![0])
                                    }
                                } catch (e: Exception) {
                                    disable(e)
                                }
                                unit
                            }
                        }
                    }
                    args[1] = layer.invoke(null, args[1], callback)
                } catch (e: Exception) {
                    disable(e)
                    return@intercept chain.proceed()
                }
                chain.proceed(args)
            }
            hook(pill).intercept { chain ->
                val previous = currentScale.get()
                currentScale.set(chain.getArg(4))
                try {
                    chain.proceed()
                } finally {
                    if (previous == null) currentScale.remove() else currentScale.set(previous)
                }
            }
            log(Log.INFO, TAG, "Hooked IslandPill content blur")
        }.onFailure { log(Log.WARN, TAG, "Pill content blur unavailable", it) }
    }

    private fun initRemotePrefs(classLoader: ClassLoader) {
        try {
            val prefs = getRemotePreferences(Prefs.GROUP_NAME)
            remotePrefs = prefs
            // A single edit can notify once per key on Binder threads. Read the latest
            // snapshot once per burst and only mutate live Compose specs on the main thread.
            val main = Handler(Looper.getMainLooper())
            val queued = AtomicBoolean()
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, _ ->
                if (queued.compareAndSet(false, true)) {
                    main.post {
                        queued.set(false)
                        val updated = runCatching { Prefs.load(sp) }.getOrElse {
                            log(Log.WARN, TAG, "Keeping previous preferences", it)
                            return@post
                        }
                        val previous = config
                        config = updated
                        if (updated.requiresMotionUpdate(previous)) {
                            MotionHook.apply(classLoader, updated) { priority, msg, err ->
                                if (err != null) log(priority, TAG, msg, err) else log(priority, TAG, msg)
                            }
                        }
                    }
                }
            }
            prefsListener = listener
            prefs.registerOnSharedPreferenceChangeListener(listener)
            config = Prefs.load(prefs)
            log(Log.INFO, TAG, "RemotePreferences synced: preset=${config.preset.id}, iosMotion=${config.enableIosMotion}")
        } catch (t: Throwable) {
            log(Log.WARN, TAG, "RemotePreferences unavailable, using defaults", t)
            config = DynbarConfig()
        }
    }

    private fun hookSwipeAndCollapseCoroutines(classLoader: ClassLoader) {
        runCatching {
            IslandSwipe.install(this, classLoader, MAGNETIC_SWIPE_RELEASE_CLASS) { config }
            log(Log.INFO, TAG, "Installed directional island swipe")
        }.onFailure { log(Log.WARN, TAG, "Using ROM swipe behavior", it) }

        // Scope the tween override to the two alpha coroutines, leaving the
        // geometry springs and unrelated SystemUI transitions untouched.
        runCatching {
            val tween = classLoader.loadClass(TWEEN_SPEC_CLASS).declaredConstructors.single {
                it.parameterCount == 3 && it.parameterTypes.take(2).all { type -> type == Integer.TYPE }
            }
            for (opening in listOf(false, true)) {
                val name = if (opening) COLLAPSE_ALPHA_CLASS.replace("\$2\$5", "\$1\$5") else COLLAPSE_ALPHA_CLASS
                val invoke = classLoader.loadClass(name).getDeclaredMethod("invokeSuspend", Any::class.java)
                hook(invoke).intercept { chain ->
                    if (!config.enableIosMotion || (!opening && !config.enableFastCollapseFade)) {
                        return@intercept chain.proceed()
                    }
                    val previous = openingFade.get()
                    openingFade.set(opening)
                    try {
                        chain.proceed()
                    } finally {
                        if (previous == null) openingFade.remove() else openingFade.set(previous)
                    }
                }
            }
            val easing = tween.parameterTypes[2]
            fun panelEasing(open: Boolean) = Proxy.newProxyInstance(classLoader, arrayOf(easing)) { proxy, method, params ->
                when (method.name) {
                    "equals" -> proxy === params?.get(0)
                    "hashCode" -> System.identityHashCode(proxy)
                    "toString" -> "HyperOSPanelEase(open=$open)"
                    else -> PillMotion.panelFade(params!![0] as Float, open)
                }
            }
            val show = panelEasing(true)
            val hide = panelEasing(false)
            hook(tween).intercept { chain ->
                val opening = openingFade.get() ?: return@intercept chain.proceed()
                val args = chain.args.toTypedArray()
                if (config.preset == MotionPreset.MIUI_STANDARD) {
                    args[0] = if (opening) 350 else 200
                    args[1] = if (opening) 50 else 0
                    args[2] = if (opening) show else hide
                } else if (opening) {
                    args[0] = (config.openResponse * 875f).roundToInt()
                    args[1] = 50
                } else {
                    args[0] = if (CameraPanel.splitFadeActive) {
                        (config.closeResponse * 500f).roundToInt().coerceAtLeast(145)
                    } else {
                        (config.closeResponse * 400f).roundToInt().coerceIn(75, 125)
                    }
                }
                chain.proceed(args)
            }
            log(Log.INFO, TAG, "Hooked island alpha transitions")
        }.onFailure { log(Log.WARN, TAG, "Failed to hook island alpha transitions", it) }
    }

    private fun hookMediaProgressArg(
        classLoader: ClassLoader,
        className: String,
        methodPredicate: (Method) -> Boolean,
        mediaEventClass: Class<*>,
        progressArgIndex: Int,
        enabledProvider: () -> Boolean,
    ) {
        val targetClass = try {
            classLoader.loadClass(className)
        } catch (t: Throwable) {
            log(Log.WARN, TAG, "Class not found: $className", t)
            return
        }

        val methods = targetClass.declaredMethods.filter { method ->
            methodPredicate(method) &&
                method.parameterTypes.size > progressArgIndex &&
                method.parameterTypes[0].name == ISLAND_EVENT_CLASS &&
                method.parameterTypes[progressArgIndex] == Float::class.javaObjectType
        }

        if (methods.isEmpty()) {
            log(Log.WARN, TAG, "No matching method found in $className")
            return
        }

        for (method in methods) {
            try {
                hook(method).intercept { chain ->
                    if (config.hideAllProgress || enabledProvider()) {
                        val event = chain.getArg(0)
                        val progress = chain.getArg(progressArgIndex)
                        if (progress != null && (config.hideAllProgress || mediaEventClass.isInstance(event))) {
                            val modifiedArgs = chain.args.toTypedArray()
                            modifiedArgs[progressArgIndex] = null
                            return@intercept chain.proceed(modifiedArgs)
                        }
                    }
                    chain.proceed()
                }
                log(Log.INFO, TAG, "Hooked $className.${method.name}")
            } catch (t: Throwable) {
                log(Log.ERROR, TAG, "Failed to hook $className.${method.name}", t)
            }
        }
    }

    private companion object {
        private const val TAG = "CrDynbarpp"
        private const val SYSTEM_UI_PACKAGE = "com.android.systemui"
        private const val ISLAND_EVENT_CLASS = "com.android.systemui.axdynamicbar.model.IslandEvent"
        private const val MEDIA_EVENT_CLASS = "com.android.systemui.axdynamicbar.model.IslandEvent\$Media"
        private const val ISLAND_KT_CLASS = "com.android.systemui.axdynamicbar.ui.compose.AxDynamicBarIslandKt"
        private const val KEYGUARD_CHIP_KT_CLASS = "com.android.systemui.axdynamicbar.ui.compose.AxDynamicBarKeyguardChipKt"
        private const val MAGNETIC_SWIPE_RELEASE_CLASS =
            "com.android.systemui.axdynamicbar.ui.compose.MagneticSwipeToDismissKt\$MagneticSwipeToDismiss\$2\$2\$1\$1\$1"
        private const val COLLAPSE_ALPHA_CLASS =
            "com.android.systemui.axdynamicbar.shared.IslandMorphMotionKt\$ChipMorphContainer\$2\$1\$2\$5"
        private const val TWEEN_SPEC_CLASS = "androidx.compose.animation.core.TweenSpec"
    }
}
