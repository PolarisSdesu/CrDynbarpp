package com.polariss.crdynbarpp

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.Gravity
import android.widget.FrameLayout
import io.github.libxposed.api.XposedModule
import java.lang.reflect.Proxy
import java.util.Locale
import kotlin.math.*

private const val MEDIA_INSET = IslandContour.CARD_HORIZONTAL_PADDING_DP
private const val TITLE_START = MEDIA_INSET + 50f + 12f
private const val WAVE_CENTER = MEDIA_INSET + 14f

// Each face stays front-facing, switching at the edge-on midpoint.
internal fun coverAngle(progress: Float): Float =
    if (progress < 0.5f) progress * 180f else (progress - 1f) * 180f

internal object MediaLayout {
    fun install(module: XposedModule, loader: ClassLoader, islandLanguage: () -> String) {
        fun type(name: String) = loader.loadClass(name)
        val ui = "androidx.compose.ui."
        val base = "com.android.systemui.axdynamicbar."
        val card = type(base + "ui.compose.ExpandedMediaContentKt").declaredMethods.single { it.name == "MediaCard" }
        val style = type(base + "shared.IslandCardStyleKt").declaredMethods.single { it.name.startsWith("islandCard-") }
        val tokens = type(base + "shared.IslandContentTokensKt")
        val sendAction = runCatching {
            tokens.getDeclaredMethod("sendWithBal", android.app.PendingIntent::class.java,
                Context::class.java, android.content.Intent::class.java)
        }.getOrNull()
        val controller = card.parameterTypes[1]
        val openApp = controller.getDeclaredMethod("openMediaApp").apply { isAccessible = true }
        module.hook(openApp).intercept { chain ->
            val result = chain.proceed()
            CameraPanel.onAppOpened()
            result
        }
        if (sendAction != null) {
            val active = java.util.concurrent.atomic.AtomicBoolean(true)
            module.hook(sendAction).intercept { chain ->
                val result = chain.proceed()
                if (active.get()) {
                    runCatching {
                        if ((chain.getArg(0) as android.app.PendingIntent).isActivity) {
                            CameraPanel.onAppOpened()
                        }
                    }.onFailure {
                        if (active.getAndSet(false)) android.util.Log.w("CrDynbarpp", "Disabled card intent hook", it)
                    }
                }
                result
            }
        }
        val shape = tokens.getDeclaredField("ShapeCard").apply { isAccessible = true }.get(null)
        val radius = tokens.getDeclaredField("RadiusCard").apply { isAccessible = true }.getFloat(null)
        val modifier = type(ui + "Modifier")
        val empty = modifier.getField("Companion").get(null)
        val fill = type("androidx.compose.foundation.layout.SizeKt").declaredMethods.single { it.name == "fillMaxWidth\$default" }
        val clip = type(ui + "draw.ClipKt").getDeclaredMethod("clip", modifier, type(ui + "graphics.Shape"))
        val androidView = type(ui + "viewinterop.AndroidView_androidKt").declaredMethods.single {
            it.name == "AndroidView" && it.parameterCount == 6
        }
        val function = type("kotlin.jvm.functions.Function1")
        val unit = type("kotlin.Unit").getField("INSTANCE").get(null)
        val event = card.parameterTypes[0]
        val fields = event.declaredFields.associateBy { it.name }
        val actions = listOf("skipPrev", "togglePlayPause", "skipNext", "openMediaOutputSwitcher")
            .map { controller.getDeclaredMethod(it).apply { isAccessible = true } } + openApp
        val seek = controller.getDeclaredMethod("seekTo", Long::class.javaPrimitiveType).apply { isAccessible = true }
        fun callback(block: (Any) -> Any) = Proxy.newProxyInstance(loader, arrayOf(function)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "IslandMedia"
                else -> block(args!![0])
            }
        }
        fun render(composer: Any?, factory: Any, update: Any) {
            val full = fill.invoke(null, empty, 1f, 0, null)
            val shell = style.invoke(null, clip.invoke(null, full, shape), radius, composer, 54)
            androidView.invoke(null, factory, shell, update, composer, 0, 0)
        }
        val statusCards = mapOf(
            "System" to listOf("Hotspot", "Charging", "Bluetooth", "Vpn", "RingerMode"),
            "Timer" to listOf("Timer", "Stopwatch"),
            "Alert" to listOf("Alarm"),
            "Recording" to listOf("AudioRecording"),
            "Island" to listOf("Call", "BiometricUnlock"),
            "NowPlaying" to listOf("NowPlaying"),
            "Sports" to listOf("Sports"),
            "Notification" to listOf("Notification"),
            "Ongoing" to listOf("PromotedOngoing"),
        )
        var localized: android.content.res.Resources? = null
        var localeKey: String? = null
        fun cardResources(context: Context): android.content.res.Resources {
            val tag = islandLanguage()
            val locales = if (tag.isEmpty()) context.resources.configuration.locales
                else android.os.LocaleList.forLanguageTags(tag)
            val key = locales.toLanguageTags()
            if (key != localeKey) {
                val moduleContext = context.createPackageContext("com.polariss.crdynbarpp", 0)
                val configuration = android.content.res.Configuration().apply { setLocales(locales) }
                localized = moduleContext.createConfigurationContext(configuration).resources
                localeKey = key
            }
            return checkNotNull(localized)
        }
        for ((group, names) in statusCards) {
            val owner = type(base + "ui.compose.Expanded" + group + "ContentKt")
            for (name in names) {
                val entry = owner.declaredMethods.singleOrNull { it.name == name + "Expanded" } ?: continue
                val factory = callback { StatusCard(it as Context) }
                module.hook(entry).intercept { chain ->
                    if (CameraPanel.panelView == null) return@intercept chain.proceed()
                    val data = chain.getArg(0) ?: return@intercept chain.proceed()
                    val model = chain.args.firstOrNull { controller.isInstance(it) }
                    val top = if (CameraPanel.isSecondaryCard) 12f else max(12f, CameraPanel.cameraBottomDp)
                    val root = CameraPanel.panelView ?: return@intercept chain.proceed()
                    val strings = runCatching { cardResources(root.context) }.onFailure {
                        android.util.Log.w("CrDynbarpp", "Could not load card resources", it)
                    }.getOrNull() ?: return@intercept chain.proceed()
                    val content = StatusContent.from(name, data, model, strings) { intent ->
                        if (sendAction != null) sendAction.invoke(null, intent, root.context, null)
                        else {
                            intent.send()
                            if (intent.isActivity) CameraPanel.onAppOpened()
                        }
                    } ?: return@intercept chain.proceed()
                    val update = callback {
                        (it as StatusCard).bind(content, top)
                        unit
                    }
                    render(chain.getArg(entry.parameterCount - 2), factory, update)
                    null
                }
            }
        }
        val bars = runCatching { PillBars(loader, unit).apply { install(module, event) } }
            .onFailure { android.util.Log.w("DynamicBar", "PlaybackBars unavailable", it) }.getOrNull()
        val factory = callback { PlayerHost(it as Context, bars) }
        module.hook(card).intercept { chain ->
            if (CameraPanel.panelView == null) return@intercept chain.proceed()
            val data = chain.getArg(0)
            val model = chain.getArg(1)
            val composer = chain.getArg(2)
            val top = if (CameraPanel.isSecondaryCard) MEDIA_INSET else max(MEDIA_INSET, CameraPanel.cameraBottomDp)
            fun value(name: String) = fields.getValue(name).apply { isAccessible = true }.get(data)
            val update = callback {
                val host = it as PlayerHost
                val player = host.player
                val album = value("albumArt") as? Drawable
                val active = value("isPlaying") as Boolean
                val cover = album ?: value("appIcon") as? Drawable
                host.glow.setPlaying(active)
                player.updateCover(cover, album != null)
                val track = value("track") as? String
                val artist = value("artist") as? String
                host.updateBars(active, album, value("packageName") as? String)
                player.bind(top, track, artist, active,
                    value("duration") as Long, value("position") as Long, value("positionUpdateTime") as Long,
                    value("playbackSpeed") as Float)
                player.action = { index ->
                    runCatching { actions[index].invoke(model) }
                        .onFailure { android.util.Log.w("DynamicBar", "Media action failed: $index", it) }
                }
                player.seek = { time ->
                    try {
                        seek.invoke(model, time)
                    } catch (_: Throwable) {
                    }
                }
                unit
            }
            render(composer, factory, update)
            null
        }
    }
}

// Resolve the same composable, color and artwork input used by IslandTrailing.
private class PillBars(private val loader: ClassLoader, private val unit: Any) {
    val spectrum = AudioSpectrum()
    private val enabled = java.util.concurrent.atomic.AtomicBoolean(true)
    private val drawing = ThreadLocal<FloatArray>()
    private val index = ThreadLocal<Int>()

    private val base = "com.android.systemui.axdynamicbar.ui.compose."
    private val color = loader.loadClass(base + "AxDynamicBarIslandKt")
        .getDeclaredField("IslandContent").apply { isAccessible = true }.getLong(null)
    private val draw = loader.loadClass(base + "PlaybackBarsKt").declaredMethods.single {
        it.name.startsWith("PlaybackBars-") && it.parameterCount == 8
    }.apply { isAccessible = true }
    private val function = loader.loadClass("kotlin.jvm.functions.Function2")
    private val viewType = loader.loadClass("androidx.compose.ui.platform.ComposeView")
    private val ctor = viewType.getConstructor(Context::class.java)
    private val setContent = viewType.declaredMethods.single {
        it.name.startsWith("setContent") && it.parameterTypes.contentEquals(arrayOf(function))
    }.apply { isAccessible = true }

    fun install(module: XposedModule, event: Class<*>) {
        val trailing = loader.loadClass(base + "AxDynamicBarIslandKt").declaredMethods.single {
            it.name.startsWith("IslandTrailing-")
        }
        val playing = event.getDeclaredField("isPlaying").apply { isAccessible = true }
        val album = event.getDeclaredField("albumArt").apply { isAccessible = true }
        val app = event.getDeclaredField("packageName").apply { isAccessible = true }
        val callback = loader.loadClass(base + "PlaybackBarsKt\$\$ExternalSyntheticLambda0")
            .getDeclaredMethod("invoke", Any::class.java)
        val rectangle = loader.loadClass("androidx.compose.ui.graphics.drawscope.DrawScope")
            .declaredMethods.single { it.name == "drawRoundRect-ZuiqVtQ\$default" && it.parameterCount == 9 }

        fun disable(error: Throwable) {
            if (enabled.getAndSet(false)) {
                spectrum.update(null, false)
                android.util.Log.w("CrDynbarpp", "Disabled spectrum hooks", error)
            }
        }

        module.hook(rectangle).intercept { chain ->
            val levels = drawing.get() ?: return@intercept chain.proceed()
            val args = runCatching {
                val position = chain.getArg(2) as Long
                val size = chain.getArg(3) as Long
                val bar = index.get() ?: 0
                index.set(bar + 1)
                val bottom = Float.fromBits(position.toInt()) + Float.fromBits(size.toInt())
                val width = Float.fromBits((size ushr 32).toInt())
                val height = width + (bottom - width) * levels[bar]
                chain.args.toTypedArray().apply {
                    this[2] = (position and -0x100000000L) or ((bottom - height).toRawBits().toLong() and 0xffffffffL)
                    this[3] = (size and -0x100000000L) or (height.toRawBits().toLong() and 0xffffffffL)
                }
            }.onFailure(::disable).getOrNull() ?: return@intercept chain.proceed()
            chain.proceed(args)
        }
        module.hook(callback).intercept { chain ->
            if (!enabled.get()) return@intercept chain.proceed()
            val levels = runCatching { spectrum.frame() }.onFailure(::disable).getOrNull()
                ?: return@intercept chain.proceed()
            drawing.set(levels)
            index.set(0)
            try {
                chain.proceed()
            } finally {
                drawing.remove()
                index.remove()
            }
        }
        module.hook(trailing).intercept { chain ->
            val media = chain.getArg(0)
            if (!enabled.get() || !event.isInstance(media)) return@intercept chain.proceed()
            val active = runCatching {
                playing.getBoolean(media).also { spectrum.update(app.get(media) as? String, it) }
            }.onFailure(::disable).getOrNull() ?: return@intercept chain.proceed()
            if (active) return@intercept chain.proceed()
            // Stock IslandTrailing skips the bars entirely when paused.
            runCatching {
                draw.invoke(null, color, null, album.get(media), 0f, 0f, 0f, chain.getArg(3), 6)
            }.onFailure(::disable).getOrElse { return@intercept chain.proceed() }
            null
        }
        android.util.Log.i("CrDynbarpp", "Installed audio spectrum hooks")
    }

    fun create(context: Context) = ctor.newInstance(context) as View

    fun bind(view: View, album: Drawable?) {
        val content = Proxy.newProxyInstance(loader, arrayOf(function)) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args?.get(0)
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "IslandPlaybackBars"
                else -> {
                    draw.invoke(null, color, null, album, 0f, 0f, 0f, args!![0], 6)
                    unit
                }
            }
        }
        setContent.invoke(view, content)
    }
}

private class PlayerHost(context: Context, private val bars: PillBars?) : FrameLayout(context) {
    val glow = MediaGlow(context)
    val player = Player(context, glow)
    private var wave: View? = null
    private var artwork: Drawable? = null
    private var disabled = false

    init {
        addView(glow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(player, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun updateBars(active: Boolean, album: Drawable?, packageName: String?) {
        val renderer = bars ?: return
        if (disabled) return
        runCatching {
            renderer.spectrum.update(packageName, active)
            if (wave != null && artwork === album) return
            val view = wave ?: renderer.create(context)
            renderer.bind(view, album)
            artwork = album
            if (wave == null) {
                wave = view
                addView(view, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.RIGHT))
            }
        }.onFailure {
            wave?.let { child -> removeView(child) }
            wave = null
            disabled = true
            android.util.Log.w("CrDynbarpp", "Playback bars unavailable", it)
        }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        wave?.let {
            val dp = resources.displayMetrics.density
            it.scaleX = 1.3f
            it.scaleY = 1.3f
            it.translationX = -WAVE_CENTER * dp + it.width / 2f
            it.translationY = player.headerCenter * dp - it.height / 2f
        }
    }
}

private class Player(context: Context, private val glow: MediaGlow) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private var textWidth = -1f
    private var visibleTitle = ""
    private var visibleArtist = ""
    private var elapsedSecond = -1L
    private var remainingSecond = -1L
    private var elapsedLabel = ""
    private var remainingLabel = "—"
    private val pauseEdges = floatArrayOf(-9f, 3f)
    // Google Material Icons, hardware/cast, 24dp (Apache 2.0).
    private val castIcon = androidx.core.graphics.PathParser.createPathFromPathData(
        "M21 3H3c-1.1 0-2 .9-2 2v3h2V5h18v14h-7v2h7c1.1 0 2-.9 2-2V5c0-1.1-.9-2-2-2z" +
            "M1 18v3h3c0-1.66-1.34-3-3-3zm0-4v2c2.76 0 5 2.24 5 5h2c0-3.87-3.13-7-7-7z" +
            "m0-4v2c4.97 0 9 4.03 9 9h2c0-6.08-4.93-11-11-11z"
    )
    private val path = Path()
    private val secondary = context.getColor(android.R.color.system_neutral2_200)
    private val foreground = context.getColor(android.R.color.system_neutral1_50)
    private var topDp = MEDIA_INSET
    val headerCenter get() = topDp + 25f
    private var art: Drawable? = null
    private var source: Drawable? = null
    private var pixels: IntArray? = null
    private var outgoing: Drawable? = null
    private val camera = Camera().apply { setLocation(0f, 0f, -8f * dp) }
    private val flipMatrix = Matrix()
    private var flipProgress = 1f
    private var direction = 1f
    private var requestedDirection = 1f
    private var waitingUntil = 0L
    private var pendingFallback: Drawable? = null
    private val showFallback = Runnable {
        waitingUntil = 0L
        val fallback = pendingFallback
        pendingFallback = null
        updateCover(fallback, false)
        invalidate()
    }
    private val entranceEase = android.view.animation.PathInterpolator(0.2f, 0f, 0.2f, 1f)
    private val flipEase = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)
    private val flip = ValueAnimator.ofFloat(0f, 1f).apply {
        addUpdateListener {
            flipProgress = it.animatedFraction
            glow.setProgress(flipProgress)
            if (flipProgress == 1f) outgoing = null
            invalidate()
        }
    }

    fun updateCover(cover: Drawable?, hasAlbum: Boolean) {
        if (source === cover) return
        // Keep the old album while a skip is waiting for its replacement.
        if (!hasAlbum && art != null && SystemClock.uptimeMillis() < waitingUntil) {
            pendingFallback = cover
            removeCallbacks(showFallback)
            postDelayed(showFallback, (waitingUntil - SystemClock.uptimeMillis()).coerceAtLeast(0L))
            return
        }
        removeCallbacks(showFallback)
        pendingFallback = null
        source = cover
        val sample = if (hasAlbum && cover != null) sampleCover(cover, resources) else null
        if (sample != null && sample.contentEquals(pixels)) return
        pixels = sample
        val next = cover?.constantState?.newDrawable(resources)?.mutate() ?: cover
        val turn = if (SystemClock.uptimeMillis() < waitingUntil) requestedDirection else 1f
        waitingUntil = 0L
        requestedDirection = 1f
        // Wait for the matching palette before starting either side of the transition.
        glow.prepareColor(sample) { color ->
            val previous = if (flipProgress < 0.5f) outgoing else art
            flip.cancel()
            art = next
            glow.beginTransition(color)
            outgoing = if (hasAlbum && next != null) previous else null
            direction = turn
            val entrance = previous == null && color != Color.TRANSPARENT
            if (isAttachedToWindow && (entrance || previous != null)) {
                flip.duration = if (entrance) 150L else 360L
                flip.interpolator = if (entrance) entranceEase else flipEase
                flipProgress = 0f
                flip.start()
            } else {
                outgoing = null
                flipProgress = 1f
                glow.setProgress(1f)
                invalidate()
            }
        }
    }

    private var title = ""
    private var artist = ""
    private var playing = false
    private var duration = 0L
    private var position = 0L
    private var updated = 0L
    private var speed = 1f
    private var drag = -1f
    private var pressed = -1
    private val ripples = Array(5) { index ->
        cardRipple(if (index == 4) 16f * dp else 23f * dp).apply { callback = this@Player }
    }
    private val pressedState = intArrayOf(android.R.attr.state_enabled, android.R.attr.state_pressed)
    private val idleState = intArrayOf(android.R.attr.state_enabled)

    override fun verifyDrawable(who: Drawable) = super.verifyDrawable(who) || who in ripples

    private fun pressAction(event: MotionEvent) {
        val ripple = ripples[pressed]
        if (pressed == 4) {
            ripple.setBounds(0, 0, width, ((progressY - 16f) * dp).roundToInt())
        } else {
            val x = (center(pressed) * dp).roundToInt()
            val y = (controlsY * dp).roundToInt()
            val radius = (23f * dp).roundToInt()
            ripple.setBounds(x - radius, y - radius, x + radius, y + radius)
        }
        ripple.setHotspot(event.x, event.y)
        ripple.state = pressedState
    }

    override fun onDetachedFromWindow() {
        flip.cancel()
        glow.setProgress(1f)
        outgoing = null
        flipProgress = 1f
        waitingUntil = 0L
        removeCallbacks(showFallback)
        pendingFallback = null
        for (ripple in ripples) {
            ripple.state = idleState
            ripple.jumpToCurrentState()
        }
        pressed = -1
        drag = -1f
        super.onDetachedFromWindow()
    }
    private val trackStart = MEDIA_INSET + 44f
    private val trackEnd get() = width / dp - trackStart
    private val progressY get() = topDp + 65f
    private val controlsY get() = progressY + 38f
    var action: (Int) -> Unit = {}
    var seek: (Long) -> Unit = {}

    fun bind(top: Float, track: String?, author: String?, active: Boolean,
             length: Long, elapsed: Long, stamp: Long, rate: Float) {
        if (topDp != top) {
            topDp = top
            requestLayout()
        }
        if (title != track.orEmpty() || artist != author.orEmpty()) textWidth = -1f
        title = track.orEmpty()
        artist = author.orEmpty()
        playing = active
        duration = length.coerceAtLeast(0)
        position = elapsed.coerceAtLeast(0)
        updated = stamp
        speed = rate
        contentDescription = "$title, $artist"
        invalidate()
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), resolveSize(((controlsY + 35f) * dp).roundToInt(), h))
    }

    private fun time(ms: Long) = String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60)

    private fun center(index: Int): Float {
        val widthDp = width / dp
        return if (index == 3) widthDp - MEDIA_INSET - 16f else widthDp / 2f + (index - 1) * min(64f, widthDp / 5f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = width / dp
        val y = topDp
        canvas.save()
        canvas.scale(dp, dp)
        paint.style = Paint.Style.FILL
        paint.color = foreground
        paint.textSize = 16f
        paint.typeface = medium
        val available = max(1f, w - TITLE_START - WAVE_CENTER - 22f)
        if (available != textWidth) {
            visibleTitle = TextUtils.ellipsize(title, paint, available, TextUtils.TruncateAt.END).toString()
        }
        canvas.drawText(visibleTitle, TITLE_START, y + 21f, paint)
        paint.typeface = Typeface.DEFAULT
        paint.color = secondary
        paint.textSize = 13f
        if (available != textWidth) {
            visibleArtist = TextUtils.ellipsize(artist, paint, available, TextUtils.TruncateAt.END).toString()
            textWidth = available
        }
        canvas.drawText(visibleArtist, TITLE_START, y + 41f, paint)
        val face = if (flipProgress < 0.5f) outgoing ?: art else art
        face?.let {
            canvas.save()
            if (outgoing != null) {
                camera.save()
                camera.rotateY(direction * coverAngle(flipProgress))
                camera.getMatrix(flipMatrix)
                camera.restore()
                val cx = MEDIA_INSET + 25f
                val cy = y + 25f
                flipMatrix.preTranslate(-cx, -cy)
                flipMatrix.postTranslate(cx, cy)
                canvas.concat(flipMatrix)
            }
            path.reset()
            path.addRoundRect(MEDIA_INSET, y, MEDIA_INSET + 50f, y + 50f, 10f, 10f, Path.Direction.CW)
            canvas.clipPath(path)
            canvas.translate(MEDIA_INSET, y)
            canvas.scale(1f / dp, 1f / dp)
            val edge = (50f * dp).roundToInt()
            val sourceWidth = it.intrinsicWidth.coerceAtLeast(1)
            val sourceHeight = it.intrinsicHeight.coerceAtLeast(1)
            val scale = edge.toFloat() / min(sourceWidth, sourceHeight)
            val dx = ((sourceWidth * scale - edge) / 2).roundToInt()
            val dy = ((sourceHeight * scale - edge) / 2).roundToInt()
            it.setBounds(-dx, -dy, edge + dx, edge + dy)
            it.draw(canvas)
            canvas.restore()
        }
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 2f
        val delta = if (playing && updated > 0) (SystemClock.elapsedRealtime() - updated).coerceAtLeast(0) * speed else 0f
        val elapsed = if (drag >= 0f) (duration * drag).toLong() else (position + delta.toLong()).coerceIn(0, duration)
        val progress = if (duration > 0) elapsed.toFloat() / duration else 0f
        paint.textSize = 11f
        paint.color = secondary
        if (elapsedSecond != elapsed / 1000) {
            elapsedSecond = elapsed / 1000
            elapsedLabel = time(elapsed)
        }
        val left = if (duration > 0) (duration - elapsed) / 1000 else -1L
        if (remainingSecond != left) {
            remainingSecond = left
            remainingLabel = if (left >= 0) "-" + time(duration - elapsed) else "—"
        }
        canvas.drawText(elapsedLabel, MEDIA_INSET, progressY + 4f, paint)
        canvas.drawText(remainingLabel, w - MEDIA_INSET - paint.measureText(remainingLabel), progressY + 4f, paint)
        // Tint the gradient with 20% foreground, then layer 50% for 60% total on the played segment.
        paint.color = foreground
        paint.alpha = 51
        canvas.drawRoundRect(trackStart, progressY - 3f, trackEnd, progressY + 3f, 3f, 3f, paint)
        paint.alpha = 128
        canvas.drawRoundRect(trackStart, progressY - 3f, trackStart + progress * (trackEnd - trackStart),
            progressY + 3f, 3f, 3f, paint)
        paint.color = foreground
        for (index in 0..3) {
            canvas.save()
            canvas.translate(center(index), controlsY)
            if (pressed == index) canvas.scale(.87f, .87f)
            paint.color = foreground
            when (index) {
                0, 2 -> {
                    if (index == 0) canvas.scale(-1f, 1f)
                    triangle(canvas, -7f, 8f)
                    triangle(canvas, 7f, 8f)
                }
                1 -> if (playing) {
                    for (x in pauseEdges) canvas.drawRoundRect(x, -12f, x + 6f, 12f, 2f, 2f, paint)
                } else triangle(canvas, 0f, 13f)
                3 -> {
                    canvas.translate(-12f, -12f)
                    canvas.drawPath(castIcon, paint)
                }
            }
            canvas.restore()
        }
        canvas.restore()
        for (ripple in ripples) ripple.draw(canvas)
        if (playing && isShown && windowVisibility == VISIBLE) {
            postInvalidateDelayed(100)
        }
    }

    private fun triangle(canvas: Canvas, x: Float, r: Float) {
        path.reset()
        path.moveTo(x - r * .7f, -r)
        path.lineTo(x + r, 0f)
        path.lineTo(x - r * .7f, r)
        path.close()
        paint.pathEffect = CornerPathEffect(2f)
        canvas.drawPath(path, paint)
        paint.pathEffect = null
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x / dp
        val y = event.y / dp
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressed = when {
                    abs(y - progressY) < 16f && duration > 0 -> 5
                    abs(y - controlsY) <= 23f -> (0..3).minBy { abs(x - center(it)) }
                    y < progressY - 16f -> 4
                    else -> return false
                }
                if (pressed == 5) parent.requestDisallowInterceptTouchEvent(true)
                else pressAction(event)
            }
            MotionEvent.ACTION_CANCEL -> {
                ripples.getOrNull(pressed)?.state = idleState
                pressed = -1
                drag = -1f
            }
            MotionEvent.ACTION_UP -> {
                if (pressed == 5) {
                    position = (duration * drag.coerceIn(0f, 1f)).toLong()
                    updated = SystemClock.elapsedRealtime()
                    seek(position)
                } else if (pressed in 0..4) {
                    ripples[pressed].state = idleState
                    performClick()
                    if (pressed == 0 || pressed == 2) {
                        requestedDirection = if (pressed == 0) -1f else 1f
                        waitingUntil = SystemClock.uptimeMillis() + 1500L
                    }
                    action(pressed)
                }
                drag = -1f
                pressed = -1
            }
        }
        if (pressed == 5) drag = ((x - trackStart) / (trackEnd - trackStart)).coerceIn(0f, 1f)
        invalidate()
        return true
    }
}
