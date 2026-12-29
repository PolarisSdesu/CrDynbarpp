package com.polariss.crdynbarpp

import android.graphics.Bitmap
import android.graphics.Canvas
import android.service.notification.StatusBarNotification
import android.util.Log
import android.util.LruCache
import io.github.libxposed.api.XposedModule
import java.util.concurrent.atomic.AtomicBoolean

internal object PillIcon {
    // The status bar tints notification masks. The island draws the same pixels
    // unmodified on black, so an opaque black vector otherwise disappears.
    fun needsLightTint(pixels: IntArray): Boolean {
        var hasInk = false
        for (pixel in pixels) {
            val alpha = pixel ushr 24
            if (alpha == 0) continue
            hasInk = true
            val brightest = maxOf(pixel shr 16 and 255, pixel shr 8 and 255, pixel and 255)
            if (brightest * alpha >= 112 * 255) return false
        }
        return hasInk
    }

    private fun visibleBitmap(source: Bitmap, packageName: String): Bitmap {
        val bitmap = if (source.config == Bitmap.Config.HARDWARE) {
            source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
        } else source
        val width = bitmap.width
        val height = bitmap.height
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        if (pixels.none { it ushr 24 != 0 }) {
            val app = Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication")
                .invoke(null) as? android.app.Application ?: return source
            val icon = runCatching { app.packageManager.getApplicationIcon(packageName) }.getOrNull() ?: return source
            return Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                icon.setBounds(0, 0, width, height)
                icon.draw(Canvas(it))
            }
        }
        if (!needsLightTint(pixels)) return source
        // Keep antialiased edges and avoid mutating the ROM's shared bitmap.
        for (index in pixels.indices) pixels[index] = pixels[index] or 0x00ffffff
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    fun install(module: XposedModule, loader: ClassLoader) {
        val base = "com.android.systemui.axdynamicbar."
        val leading = loader.loadClass(base + "ui.compose.AxDynamicBarIslandKt").declaredMethods.single {
            it.name.startsWith("IslandLeading-")
        }
        val notificationTypes = listOf("Notification", "PromotedOngoing").associate { name ->
            val type = loader.loadClass(base + "model.IslandEvent\$$name")
            type to type.getDeclaredField("sbn").apply { isAccessible = true }
        }
        val scaled = loader.loadClass(base + "shared.IslandContentTokensKt").declaredMethods.single {
            it.name.startsWith("toScaledBitmap-")
        }
        val bitmapField = scaled.returnType.getDeclaredField("bitmap").apply { isAccessible = true }
        val wrap = scaled.returnType.getDeclaredConstructor(Bitmap::class.java).apply { isAccessible = true }
        val currentPackage = ThreadLocal<String>()
        val iconSize = ThreadLocal<Float>()
        val cache = LruCache<Bitmap, Any>(24)
        val active = AtomicBoolean(true)
        fun disable(error: Throwable) {
            if (active.getAndSet(false)) Log.w("CrDynbarpp", "Disabled pill icon contrast", error)
        }
        val pillIcons = loader.loadClass(base + "ui.compose.PillIslandContentKt").declaredMethods.filter {
            it.name == "NotificationPillIcon" || it.name.startsWith("PromotedOngoingPillIcon-") ||
                it.name.startsWith("StaticPillEventIcon-")
        }
        // Compose can recompose the child icon without entering IslandLeading again.
        for (method in pillIcons + leading) module.hook(method).intercept { chain ->
            val event = chain.getArg(0)
            val field = notificationTypes[event?.javaClass]
            if (!active.get() || field == null) return@intercept chain.proceed()
            val sbn = runCatching { field.get(event) as? StatusBarNotification }
                .onFailure(::disable).getOrNull() ?: return@intercept chain.proceed()
            val previous = currentPackage.get()
            currentPackage.set(sbn.packageName)
            try {
                chain.proceed()
            } finally {
                iconSize.remove()
                if (previous == null) currentPackage.remove() else currentPackage.set(previous)
            }
        }
        module.hook(scaled).intercept { chain ->
            val original = chain.proceed()
            val packageName = currentPackage.get() ?: return@intercept original
            if (!active.get() || original == null) return@intercept original
            runCatching {
                iconSize.set(chain.getArg(1) as Float)
                val source = bitmapField.get(original) as Bitmap
                cache.get(source) ?: run {
                    val visible = visibleBitmap(source, packageName)
                    val result = if (visible === source) original else wrap.newInstance(visible)
                    cache.put(source, result)
                    result
                }
            }.onFailure(::disable).getOrDefault(original)
        }
        // ART can inline clip(). Replace the icon's size + clip modifier at the
        // Image call instead, using the same dp size as the ROM's bitmap.
        val modifier = loader.loadClass("androidx.compose.ui.Modifier")
        val empty = modifier.getField("Companion").get(null)
        val size = loader.loadClass("androidx.compose.foundation.layout.SizeKt")
            .getDeclaredMethod("size-3ABfNKs", modifier, Float::class.javaPrimitiveType)
        val image = loader.loadClass("androidx.compose.foundation.ImageKt").declaredMethods.single {
            it.name.startsWith("Image-") && it.parameterTypes.firstOrNull() == scaled.returnType
        }
        module.hook(image).intercept { chain ->
            val dp = iconSize.get() ?: return@intercept chain.proceed()
            if (!active.get() || currentPackage.get() == null) return@intercept chain.proceed()
            iconSize.remove()
            val args = runCatching {
                chain.args.toTypedArray().apply { this[2] = size.invoke(null, empty, dp) }
            }.onFailure(::disable).getOrNull() ?: return@intercept chain.proceed()
            chain.proceed(args)
        }
        Log.i("CrDynbarpp", "Hooked notification pill icon contrast")
    }
}
