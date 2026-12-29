package com.polariss.crdynbarpp

import android.util.Log
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Dynamically tunes crDroid Dynamic Bar's Compose SpringSpec & KeyframesSpec instances in
 * IslandMorphMotion and PressScaleKt so expand, tap-to-collapse, pill catch-rebound, and
 * press feedback follow the MIUI island transition timings.
 *
 * Original stock parameters are snapshotted on first apply so toggling off restores stock
 * immediately without restarting SystemUI.
 */
object MotionHook {
    private const val MORPH_MOTION_CLASS = "com.android.systemui.axdynamicbar.shared.IslandMorphMotion"
    private const val PRESS_SCALE_CLASS = "com.android.systemui.axdynamicbar.shared.PressScaleKt"
    private const val SPRING_SPEC_CLASS = "androidx.compose.animation.core.SpringSpec"
    private const val KEYFRAMES_SPEC_CLASS = "androidx.compose.animation.core.KeyframesSpec"
    private const val KEYFRAMES_BASE_CONFIG_CLASS = "androidx.compose.animation.core.KeyframesSpecBaseConfig"

    private data class SpringParams(val damping: Float, val stiffness: Float)

    private var dampingField: Field? = null
    private var stiffnessField: Field? = null

    private val morphSpecs = mutableMapOf<String, Any>()
    private val stockMorphParams = mutableMapOf<String, SpringParams>()

    private val pressSpecs = mutableMapOf<String, Any>()
    private val stockPressParams = mutableMapOf<String, SpringParams>()

    private class PillRestore(
        val spec: Any,
        val configField: Field,
        val stock: Any,
        val newConfig: () -> Any,
        val duration: Field,
        val at: Method,
        val timeFirst: Boolean,
    ) {
        fun addFrame(config: Any, time: Int, scale: Float) {
            if (timeFirst) at.invoke(config, time, scale) else at.invoke(config, scale, time)
        }
    }

    private var pillRestore: PillRestore? = null

    private var initialized = false

    @Synchronized
    fun apply(
        classLoader: ClassLoader,
        config: DynbarConfig,
        logger: (Int, String, Throwable?) -> Unit,
    ) {
        try {
            ensureInitialized(classLoader, logger)
            applyMorphMotion(config, logger)
            applyPillRestore(config, logger)
            applyPressScale(config, logger)
        } catch (t: Throwable) {
            logger(Log.ERROR, "Failed to apply island motion specs", t)
        }
    }

    private fun ensureInitialized(classLoader: ClassLoader, logger: (Int, String, Throwable?) -> Unit) {
        if (initialized) return

        val springSpecClass = classLoader.loadClass(SPRING_SPEC_CLASS)
        val df = springSpecClass.getDeclaredField("dampingRatio").apply { isAccessible = true }
        val sf = springSpecClass.getDeclaredField("stiffness").apply { isAccessible = true }
        dampingField = df
        stiffnessField = sf

        val mc = classLoader.loadClass(MORPH_MOTION_CLASS)
        val morphFieldNames = listOf(
            "OpenWidth",
            "OpenHeight",
            "OpenPosition",
            "CloseWidth",
            "CloseHeight",
            "ClosePosition",
            "PillShrink",
        )
        for (name in morphFieldNames) {
            val spec = getStaticObject(mc, name) ?: continue
            morphSpecs[name] = spec
            stockMorphParams[name] = SpringParams(df.getFloat(spec), sf.getFloat(spec))
        }

        pillRestore = runCatching {
            val spec = checkNotNull(getStaticObject(mc, "PillRestore")) { "Missing IslandMorphMotion.PillRestore" }
            val configField = classLoader.loadClass(KEYFRAMES_SPEC_CLASS)
                .getDeclaredField("config").apply { isAccessible = true }
            val stock = checkNotNull(configField.get(spec))
            val type = stock.javaClass
            // Optimized SystemUI builds can reorder the extension receiver and timestamp.
            val at = try {
                type.getDeclaredMethod("at", Integer.TYPE, Any::class.java)
            } catch (_: NoSuchMethodException) {
                try {
                    type.getDeclaredMethod("at", Any::class.java, Integer.TYPE)
                } catch (_: NoSuchMethodException) {
                    type.getMethod("at", Any::class.java, Integer.TYPE)
                }
            }
            val duration = classLoader.loadClass(KEYFRAMES_BASE_CONFIG_CLASS)
                .getDeclaredField("durationMillis").apply { isAccessible = true }
            PillRestore(
                spec, configField, stock, configFactory(classLoader, type, configField),
                duration, at.apply { isAccessible = true }, at.parameterTypes[0] == Integer.TYPE,
            )
        }.onFailure {
            logger(Log.WARN, "Cannot initialize PillRestore, keeping ROM keyframes", it)
        }.getOrNull()
        val pc = runCatching { classLoader.loadClass(PRESS_SCALE_CLASS) }.getOrNull()
        if (pc != null) {
            for (name in listOf("PressDownSpring", "ReleaseSpring")) {
                val spec = getStaticObject(pc, name) ?: continue
                pressSpecs[name] = spec
                stockPressParams[name] = SpringParams(df.getFloat(spec), sf.getFloat(spec))
            }
        }

        initialized = true
    }

    // Some optimized ROMs inline the config constructor into Compose's keyframes DSL.
    // Let that factory initialize the backing map rather than touching the live spec.
    private fun configFactory(loader: ClassLoader, type: Class<*>, field: Field): () -> Any {
        val ctor = runCatching { type.getDeclaredConstructor().apply { isAccessible = true } }.getOrNull()
        if (ctor != null) return { ctor.newInstance() }

        val block = loader.loadClass("kotlin.jvm.functions.Function1")
        val factory = loader.loadClass("androidx.compose.animation.core.AnimationSpecKt")
            .getDeclaredMethod("keyframes", block).apply { isAccessible = true }
        val unit = getStaticObject(loader.loadClass("kotlin.Unit"), "INSTANCE")
        val empty = Proxy.newProxyInstance(loader, arrayOf(block)) { _, _, _ -> unit }
        return { checkNotNull(field.get(factory.invoke(null, empty))) }
    }

    private fun applyMorphMotion(
        config: DynbarConfig,
        logger: (Int, String, Throwable?) -> Unit,
    ) {
        if (!config.enableIosMotion) {
            for ((name, spec) in morphSpecs) {
                val stock = stockMorphParams[name] ?: continue
                writeSpring(spec, stock.damping, stock.stiffness)
            }
            logger(Log.INFO, "Restored stock IslandMorphMotion springs", null)
            return
        }

        val openResp = config.openResponse
        val openDamp = config.openDamping
        val closeResp = config.closeResponse
        val closeDamp = config.closeDamping
        val stagger = config.axisStagger

        // MIUI CHANGE_EASE drives all geometry together. A user-defined stagger
        // can still delay height and position while retaining the same damping.
        updateMorph("OpenWidth", openResp, openDamp)
        updateMorph("OpenHeight", (openResp + stagger).coerceAtMost(0.75f), openDamp)
        updateMorph("OpenPosition", (openResp + stagger * 0.5f).coerceAtMost(0.70f), openDamp)
        updateMorph("CloseWidth", closeResp, closeDamp)
        updateMorph("CloseHeight", (closeResp + stagger * 0.5f).coerceAtMost(0.65f), closeDamp)
        updateMorph("ClosePosition", (closeResp + stagger * 0.35f).coerceAtMost(0.65f), closeDamp)
        // HIDDEN_EASE uses critical damping and a response half as long as CHANGE_EASE.
        updateMorph("PillShrink", (openResp * 0.5f).coerceAtLeast(0.12f), 1f)

        logger(
            Log.INFO,
            "Applied island morph springs [${config.preset.id}]: open=(r=$openResp, d=$openDamp), close=(r=$closeResp, d=$closeDamp), stagger=$stagger",
            null,
        )
    }

    // Never clear the live keyframe map. Compose may still be reading the previous config.
    private fun applyPillRestore(
        config: DynbarConfig,
        logger: (Int, String, Throwable?) -> Unit,
    ) {
        val restore = pillRestore ?: return

        runCatching {
            if (!config.enableIosMotion || !config.enableFastCollapseFade) {
                if (restore.configField.get(restore.spec) !== restore.stock) {
                    restore.configField.set(restore.spec, restore.stock)
                    logger(Log.INFO, "Restored stock PillRestore keyframes", null)
                }
                return
            }

            val totalMs = (config.closeResponse * 1000f).roundToInt()
            val cfg = restore.newConfig()
            restore.duration.setInt(cfg, totalMs)
            // Interpolate samples of a single spring, even when the user changes
            // damping. Do not restart an easing curve at each intermediate point.
            for (step in 0..32) {
                val progress = step / 32f
                val time = (totalMs * progress).roundToInt()
                val scale = PillMotion.restoreScale(progress, config.closeDamping)
                restore.addFrame(cfg, time, scale)
            }
            restore.configField.set(restore.spec, cfg)
            logger(Log.INFO, "Applied PillRestore spring samples: ${totalMs}ms", null)
        }.onFailure {
            logger(Log.WARN, "Failed to update PillRestore keyframes", it)
        }
    }

    private fun applyPressScale(
        config: DynbarConfig,
        logger: (Int, String, Throwable?) -> Unit,
    ) {
        if (pressSpecs.isEmpty()) return

        if (!config.enablePressFeedback) {
            for ((name, spec) in pressSpecs) {
                val stock = stockPressParams[name] ?: continue
                writeSpring(spec, stock.damping, stock.stiffness)
            }
            return
        }

        pressSpecs["PressDownSpring"]?.let { writeSpringFromResponse(it, 0.5f, 1f) }
        pressSpecs["ReleaseSpring"]?.let { writeSpringFromResponse(it, 0.35f, 0.95f) }
        logger(Log.INFO, "Applied MIUI scale and release springs", null)
    }

    private fun updateMorph(name: String, response: Float, damping: Float) {
        val spec = morphSpecs[name] ?: return
        writeSpringFromResponse(spec, response, damping)
    }

    private fun writeSpringFromResponse(spec: Any, response: Float, damping: Float) {
        val omega = (2.0 * PI) / response.toDouble()
        val stiffness = (omega * omega).toFloat()
        writeSpring(spec, damping, stiffness)
    }

    private fun writeSpring(spec: Any, damping: Float, stiffness: Float) {
        dampingField?.setFloat(spec, damping)
        stiffnessField?.setFloat(spec, stiffness)
    }

    private fun getStaticObject(clazz: Class<*>, name: String): Any? =
        runCatching { clazz.getDeclaredField(name).apply { isAccessible = true }.get(null) }.getOrNull()
}
