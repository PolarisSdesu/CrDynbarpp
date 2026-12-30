package com.polariss.crdynbarpp

import android.graphics.Path
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Proxy
import kotlin.math.min

internal object IslandContour {
    // Shared HyperOS-inspired geometry for every expanded island content card.
    const val CARD_HORIZONTAL_PADDING_DP = 14f
    const val CARD_PRIMARY_TOP_PADDING_DP = 12f
    const val CARD_STACK_TOP_PADDING_DP = 12f
    const val CARD_BOTTOM_PADDING_DP = 12f
    const val CARD_STACK_GAP_DP = 6f
    const val EXPANDED_CARD_WIDTH_DP = 336f
    const val EXPANDED_CARD_HEIGHT_DP = 220f

    // A continuous corner with a gradual transition from straight edges, expressed
    // as two cubics meeting at the diagonal with matching tangent.
    fun draw(path: Path, width: Float, height: Float, radius: Float) {
        val r = min(radius, min(width, height) / 2f)
        val d = r * 0.22f
        val k = r * 0.64f
        path.rewind()
        path.moveTo(r, 0f)
        path.lineTo(width - r, 0f)
        path.cubicTo(width - k, 0f, width - 2f * d, 0f, width - d, d)
        path.cubicTo(width, 2f * d, width, k, width, r)
        path.lineTo(width, height - r)
        path.cubicTo(width, height - k, width, height - 2f * d, width - d, height - d)
        path.cubicTo(width - 2f * d, height, width - k, height, width - r, height)
        path.lineTo(r, height)
        path.cubicTo(k, height, 2f * d, height, d, height - d)
        path.cubicTo(0f, height - 2f * d, 0f, height - k, 0f, height - r)
        path.lineTo(0f, r)
        path.cubicTo(0f, k, 0f, 2f * d, d, d)
        path.cubicTo(2f * d, 0f, k, 0f, r, 0f)
        path.close()
    }

    fun install(module: XposedModule, loader: ClassLoader, islandLanguage: () -> String) {
        val prefix = "androidx.compose.ui.graphics."
        val shape = loader.loadClass(prefix + "Shape")
        val androidPath = loader.loadClass(prefix + "AndroidPath")
        val wrap = androidPath.getDeclaredConstructor(Path::class.java)
        val outline = loader.loadClass(prefix + "Outline\$Generic").getDeclaredConstructor(androidPath)
        val density = loader.loadClass("androidx.compose.ui.unit.Density").getMethod("getDensity")
        val stock = loader.loadClass("com.android.systemui.axdynamicbar.shared.IslandContentTokensKt")
            .getDeclaredField("ShapeCard").apply { isAccessible = true }.get(null)
        val contour = Proxy.newProxyInstance(loader, arrayOf(shape)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "IslandContour"
                else -> {
                    val packed = args!![0] as Long
                    val path = Path()
                    val dp = density.invoke(args[2]) as Float
                    draw(path, Float.fromBits((packed ushr 32).toInt()), Float.fromBits(packed.toInt()), 30f * dp)
                    outline.newInstance(wrap.newInstance(path))
                }
            }
        }
        val clip = loader.loadClass("androidx.compose.ui.draw.ClipKt").getDeclaredMethod(
            "clip", loader.loadClass("androidx.compose.ui.Modifier"), shape,
        )
        module.hook(clip).intercept { chain ->
            if (chain.getArg(1) !== stock) return@intercept chain.proceed()
            chain.proceed(arrayOf(chain.getArg(0), contour))
        }

        // Keep the camera inset outside this padding. Only the media card's
        // first uniform padding becomes asymmetric, leaving controls intact.
        val padding = loader.loadClass("androidx.compose.foundation.layout.PaddingKt")
        val uniform = padding.declaredMethods.single { it.name == "padding-3ABfNKs" }
        val edges = padding.declaredMethods.single { it.name == "padding-qDBjuR0" }
        val cardDepth = ThreadLocal<Int>()
        installCardRipples(module, loader, cardDepth)
        val mediaScope = ThreadLocal<Boolean>()
        val firstPadding = ThreadLocal<Boolean>()
        // PrimaryCard owns the SpaceXxl inset around status/notification slots.
        // Consume it once, before invoking the nested card content.
        val primaryInset = ThreadLocal<Boolean>()
        try {
            val primary = loader.loadClass("com.android.systemui.axdynamicbar.ui.compose.ExpandedIslandContentKt")
                .declaredMethods.single { it.name == "PrimaryCard" && it.parameterCount == 5 }
            module.hook(primary).intercept { chain ->
                if (CameraPanel.panelView == null) return@intercept chain.proceed()
                val previous = primaryInset.get()
                primaryInset.set(true)
                try {
                    chain.proceed()
                } finally {
                    if (previous == null) primaryInset.remove() else primaryInset.set(previous)
                }
            }
        } catch (_: Throwable) {
        }
        try { MediaLayout.install(module, loader, islandLanguage) } catch (_: Throwable) { }
        val cardComposables = mapOf(
            "ExpandedMediaContentKt" to setOf("MediaCard", "MediaTransport-XO-JAsU", "TransportButton-pc5RIQQ"),
            "ExpandedSystemContentKt" to setOf(
                "ChargingExpanded", "HotspotExpanded", "BluetoothExpanded", "BluetoothEarbudBatteries",
                "RingerModeExpanded", "VpnExpanded",
            ),
            "ExpandedIslandContentKt" to setOf("CallExpanded", "BiometricUnlockExpanded"),
            "ExpandedAlertContentKt" to setOf("AlarmExpanded"),
            "ExpandedAppHistoryContentKt" to setOf("AppHistoryExpanded"),
            "ExpandedClipboardContentKt" to setOf("ClipboardExpanded", "ClipboardSingleItem", "ClipboardStashItem"),
            "ExpandedNotificationContentKt" to setOf("NotificationExpanded", "NotificationGroupCard"),
            "ExpandedNowPlayingContentKt" to setOf("NowPlayingExpanded"),
            "ExpandedOngoingContentKt" to setOf("PromotedOngoingExpanded", "PromotedOngoingFallback"),
            "ExpandedRecordingContentKt" to setOf("AudioRecordingExpanded"),
            "ExpandedSportsContentKt" to setOf("SportsExpanded"),
            "ExpandedTimerContentKt" to setOf("TimerExpanded", "StopwatchExpanded"),
            "ExpandedTorchContentKt" to setOf("TorchExpanded"),
        )
        cardComposables.forEach { (file, names) ->
            try {
                val content = loader.loadClass("com.android.systemui.axdynamicbar.ui.compose.$file")
                content.declaredMethods.filter {
                    it.name in names && it.parameterTypes.takeLast(2).let { tail ->
                        tail[0].name == "androidx.compose.runtime.Composer" && tail[1] == Int::class.javaPrimitiveType
                    }
                }.forEach { composable ->
                    module.hook(composable).intercept { chain ->
                        if (CameraPanel.panelView == null) return@intercept chain.proceed()
                        val previous = cardDepth.get() ?: 0
                        cardDepth.set(previous + 1)
                        if (previous == 0) {
                            firstPadding.set(true)
                            mediaScope.set(file == "ExpandedMediaContentKt")
                        }
                        try {
                            chain.proceed()
                        } finally {
                            if (previous == 0) {
                                cardDepth.remove()
                                firstPadding.remove()
                                mediaScope.remove()
                            } else cardDepth.set(previous)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }
        // Only adjust the outermost inset. Preserve button and nested content spacing.
        fun topPadding(): Float {
            if (CameraPanel.isSecondaryCard) return CARD_STACK_TOP_PADDING_DP
            val clearance = CameraPanel.cameraBottomDp
            // The 48dp cover sits beside the hole. The two-line title starts
            // below the hole when the header is vertically centered.
            return if (mediaScope.get() == true) maxOf(12f, clearance - 4f)
            else maxOf(12f, clearance)
        }
        module.hook(uniform).intercept { chain ->
            if (primaryInset.get() == true && chain.getArg(1) == 16f) {
                primaryInset.set(false)
                val args = chain.args.toTypedArray()
                args[1] = CARD_HORIZONTAL_PADDING_DP
                return@intercept chain.proceed(args)
            }
            if (firstPadding.get() != true || (chain.getArg(1) as Float) < 12f) {
                return@intercept chain.proceed()
            }
            firstPadding.set(false)
            edges.invoke(null, chain.getArg(0), 12f, topPadding(), 12f, 12f)
        }
        module.hook(edges).intercept { chain ->
            if (firstPadding.get() != true) return@intercept chain.proceed()
            val args = chain.args.toTypedArray()
            if (args[1] != args[3] || (args[1] as Float) < 12f) return@intercept chain.proceed()
            firstPadding.set(false)
            args[1] = 12f
            args[2] = topPadding()
            args[3] = 12f
            args[4] = 12f
            chain.proceed(args)
        }

        val layout = "androidx.compose.foundation.layout."
        val arrangement = loader.loadClass(layout + "Arrangement")
        val spacing = arrangement.getDeclaredMethod("spacedBy-0680j_4", Float::class.javaPrimitiveType)
            .invoke(arrangement.getField("INSTANCE").get(null), CARD_STACK_GAP_DP)
        val list = loader.loadClass("androidx.compose.foundation.lazy.LazyDslKt")
            .declaredMethods.single { it.name == "LazyColumn" && it.parameterCount == 12 }
        val cards = loader.loadClass("com.android.systemui.axdynamicbar.ui.compose.ExpandedIslandContentKt\$\$ExternalSyntheticLambda3")
        module.hook(list).intercept { chain ->
            if (!cards.isInstance(chain.getArg(8))) {
                return@intercept chain.proceed()
            }
            val args = chain.args.toTypedArray()
            args[3] = spacing
            chain.proceed(args)
        }
    }

    private fun installCardRipples(module: XposedModule, loader: ClassLoader, cardDepth: ThreadLocal<Int>) {
        val active = java.util.concurrent.atomic.AtomicBoolean(true)
        fun disable(error: Throwable) {
            if (active.getAndSet(false)) android.util.Log.w("CrDynbarpp", "Disabled Compose card ripples", error)
        }
        runCatching {
            val standard = listOf(Boolean::class.javaPrimitiveType, Float::class.javaPrimitiveType,
                Long::class.javaPrimitiveType)
            // R8 can remove the Indication interface and reorder the default arguments.
            val optimized = listOf(Float::class.javaPrimitiveType, Integer.TYPE, java.lang.Long.TYPE,
                java.lang.Boolean.TYPE)
            val factory = listOf("material3", "material").firstNotNullOf { library ->
                runCatching {
                    loader.loadClass("androidx.compose.$library.RippleKt").declaredMethods.firstOrNull {
                        it.name.startsWith("ripple-") && it.name.endsWith("\$default") &&
                            (it.parameterTypes.take(3) == standard || it.parameterTypes.toList() == optimized)
                    }
                }.getOrNull()
            }
            // Use the ROM's bounded ripple with its default radius, color and shape.
            val defaults = Array<Any?>(factory.parameterCount) { index ->
                when (factory.parameterTypes[index]) {
                    Boolean::class.javaPrimitiveType -> true
                    Float::class.javaPrimitiveType -> 0f
                    Long::class.javaPrimitiveType -> 0L
                    Int::class.javaPrimitiveType -> -2
                    else -> null
                }
            }
            val ripple = if (factory.parameterTypes.toList() == optimized) {
                factory.invoke(null, 0f, 7, 0L, true)
            } else factory.invoke(null, *defaults)
            val clickable = loader.loadClass("androidx.compose.foundation.ClickableKt")
            for (method in clickable.declaredMethods) {
                if (!method.name.startsWith("clickable-") && !method.name.startsWith("combinedClickable-")) continue
                val index = method.parameterTypes.indexOfFirst {
                    it.simpleName in setOf("Indication", "IndicationNodeFactory", "RippleNodeFactory") &&
                        it.isInstance(ripple)
                }
                if (index < 0) continue
                module.hook(method).intercept { chain ->
                    if (!active.get() || cardDepth.get() == null || chain.getArg(index) != null) {
                        return@intercept chain.proceed()
                    }
                    val args = runCatching {
                        chain.args.toTypedArray().apply { this[index] = ripple }
                    }.onFailure(::disable).getOrNull() ?: return@intercept chain.proceed()
                    chain.proceed(args)
                }
            }
            android.util.Log.i("CrDynbarpp", "Hooked Compose card ripples")
        }.onFailure(::disable)
    }
}
