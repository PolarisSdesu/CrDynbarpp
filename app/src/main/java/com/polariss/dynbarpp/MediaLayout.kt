package com.polariss.dynbarpp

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

internal object MediaLayout {
    fun install(module: XposedModule, loader: ClassLoader, hideProgress: () -> Boolean) {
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
        val controller = card.parameterTypes[1]
        val actions = listOf("skipPrev", "togglePlayPause", "skipNext", "openMediaOutputSwitcher", "openMediaApp")
            .map { controller.getDeclaredMethod(it).apply { isAccessible = true } }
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
                    val content = StatusContent.from(name, data, model) { intent ->
                        if (sendAction != null) sendAction.invoke(null, intent, root.context, null)
                        else intent.send()
                    } ?: return@intercept chain.proceed()
                    if (hideProgress() && content.ring >= 0) {
                        content.ring = -1
                        if (name == "Notification" || name == "PromotedOngoing") content.value = ""
                    }
                    val update = callback {
                        (it as StatusCard).bind(content, top)
                        unit
                    }
                    render(chain.getArg(entry.parameterCount - 2), factory, update)
                    null
                }
            }
        }
        val bars = runCatching { PillBars(loader, unit) }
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
                host.updateBars(active, album)
                player.bind(hideProgress(), top, album ?: value("appIcon") as? Drawable,
                    value("track") as? String, value("artist") as? String, active,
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
    val player = Player(context)
    private var wave: View? = null
    private var artwork: Drawable? = null
    private var disabled = false

    init { addView(player, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)) }

    private var paused = false
    private val freeze = Runnable {
        val live = wave ?: return@Runnable
        if (!paused || live is android.widget.ImageView || live.width <= 0 || live.height <= 0) return@Runnable
        // Capture only the ROM bars and detach their animation while paused.
        runCatching {
            val bitmap = Bitmap.createBitmap(live.width, live.height, Bitmap.Config.ARGB_8888)
            live.draw(Canvas(bitmap))
            val still = android.widget.ImageView(context).apply { setImageBitmap(bitmap) }
            removeView(live)
            wave = still
            addView(still, LayoutParams(bitmap.width, bitmap.height, Gravity.TOP or Gravity.RIGHT))
        }.onFailure { android.util.Log.w("DynamicBar", "Could not freeze playback bars", it) }
    }

    fun updateBars(active: Boolean, album: Drawable?) {
        val renderer = bars ?: return
        if (disabled) return
        if (wave != null && artwork === album && paused == !active) return
        removeCallbacks(freeze)
        paused = !active
        val hasLiveFrame = wave != null && wave !is android.widget.ImageView && artwork === album
        if (wave is android.widget.ImageView) {
            removeView(wave)
            wave = null
        }
        runCatching {
            val view = wave ?: renderer.create(context)
            if (!hasLiveFrame) renderer.bind(view, album)
            artwork = album
            if (wave == null) {
                wave = view
                addView(view, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                    Gravity.TOP or Gravity.RIGHT))
            }
            // On a cold paused bind, allow the artwork accent to resolve first.
            if (paused) postDelayed(freeze, if (hasLiveFrame) 0L else 300L)
        }.onFailure {
            wave?.let { child -> removeView(child) }
            wave = null
            disabled = true
            android.util.Log.w("DynamicBar", "Playback bars unavailable", it)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(freeze)
        super.onDetachedFromWindow()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (paused && wave !is android.widget.ImageView) postDelayed(freeze, 300L)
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

private class Player(context: Context) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val trackColor = context.getColor(android.R.color.system_neutral2_700)
    private var textWidth = -1f
    private var visibleTitle = ""
    private var visibleArtist = ""
    private var elapsedSecond = -1L
    private var remainingSecond = -1L
    private var elapsedLabel = ""
    private var remainingLabel = "—"
    private val pauseEdges = floatArrayOf(-9f, 3f)
    private val routeRadii = floatArrayOf(7f, 12f)
    private val path = Path()
    private val secondary = context.getColor(android.R.color.system_neutral2_200)
    private val foreground = context.getColor(android.R.color.system_neutral1_50)
    private var topDp = MEDIA_INSET
    val headerCenter get() = topDp + 25f
    private var art: Drawable? = null
    private var title = ""
    private var artist = ""
    private var playing = false
    private var duration = 0L
    private var position = 0L
    private var updated = 0L
    private var speed = 1f
    private var drag = -1f
    private var pressed = -1
    private val trackStart = MEDIA_INSET + 44f
    private val trackEnd get() = width / dp - trackStart
    private val progressY get() = topDp + 65f
    private var hideTrack = false
    private val controlsY get() = progressY + if (hideTrack) 16f else 38f
    var action: (Int) -> Unit = {}
    var seek: (Long) -> Unit = {}

    fun bind(hidden: Boolean, top: Float, cover: Drawable?, track: String?, author: String?, active: Boolean,
             length: Long, elapsed: Long, stamp: Long, rate: Float) {
        if (hideTrack != hidden) {
            hideTrack = hidden
            if (pressed == 5) {
                pressed = -1
                drag = -1f
                parent?.requestDisallowInterceptTouchEvent(false)
            }
            requestLayout()
        }
        if (topDp != top) {
            topDp = top
            requestLayout()
        }
        art = cover?.constantState?.newDrawable(resources)?.mutate() ?: cover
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
        art?.let {
            canvas.save()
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
        if (!hideTrack) {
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
            paint.color = trackColor
            canvas.drawRoundRect(trackStart, progressY - 3f, trackEnd, progressY + 3f, 3f, 3f, paint)
            paint.color = foreground
            canvas.drawRoundRect(trackStart, progressY - 3f, trackStart + progress * (trackEnd - trackStart),
                progressY + 3f, 3f, 3f, paint)
        }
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
                    paint.style = Paint.Style.STROKE
                    for (r in routeRadii) canvas.drawArc(-r, -r, r, r, 135f, 270f, false, paint)
                    paint.style = Paint.Style.FILL
                    canvas.rotate(-90f)
                    canvas.translate(-6f, 0f)
                    triangle(canvas, 0f, 7f)
                }
            }
            canvas.restore()
        }
        if (playing && isShown && windowVisibility == VISIBLE) {
            if (!hideTrack) postInvalidateDelayed(100)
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
                    !hideTrack && abs(y - progressY) < 16f && duration > 0 -> 5
                    abs(y - controlsY) <= 23f -> (0..3).minBy { abs(x - center(it)) }
                    y < progressY - 16f -> 4
                    else -> return false
                }
                if (pressed == 5) parent.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_CANCEL -> {
                pressed = -1
                drag = -1f
            }
            MotionEvent.ACTION_UP -> {
                if (pressed == 5) {
                    position = (duration * drag.coerceIn(0f, 1f)).toLong()
                    updated = SystemClock.elapsedRealtime()
                    seek(position)
                } else if (pressed in 0..4) {
                    performClick()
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
