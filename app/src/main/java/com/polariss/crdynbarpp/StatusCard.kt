package com.polariss.crdynbarpp

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.service.notification.StatusBarNotification
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import java.util.Locale
import kotlin.math.roundToInt

internal class StatusContent {
    var title = ""
    var detail = ""
    var icon: Drawable? = null
    var symbol = ""
    var value = ""
    var ring = -1
    var tint = 0
    var clock: (() -> Long)? = null
    var open: (() -> Unit)? = null
    val buttons = mutableListOf<Pair<String, () -> Unit>>()
    val stats = mutableListOf<String>()

    companion object {
        private fun field(obj: Any?, key: String): Any? = obj?.javaClass?.declaredFields
            ?.firstOrNull { it.name == key }?.apply { isAccessible = true }?.get(obj)

        fun from(kind: String, data: Any, model: Any?, strings: android.content.res.Resources, send: (PendingIntent) -> Unit): StatusContent? {
            fun get(key: String) = field(data, key)
            fun text(key: String) = get(key)?.toString().orEmpty()
            fun number(key: String) = (get(key) as? Number)?.toLong() ?: 0L
            val result = StatusContent()
            with(result) {
                icon = get("appIcon") as? Drawable
                val notification = (get("sbn") as? StatusBarNotification)?.notification
                val launch = get("contentIntent") as? PendingIntent ?: notification?.contentIntent
                if (launch != null) open = { send(launch) }
                for (item in get("actions") as? List<*> ?: emptyList<Any>()) {
                    val action = (item as? Notification.Action) ?: field(item, "action") as? Notification.Action ?: continue
                    val intent = action.actionIntent ?: continue
                    if (!action.remoteInputs.isNullOrEmpty()) return null
                    buttons.add(action.title.toString() to { send(intent) })
                }
                when (kind) {
                    "Hotspot" -> {
                        symbol = "wifi"
                        title = strings.getString(R.string.hotspot)
                        detail = strings.getString(R.string.connected_devices)
                        value = text("numDevices")
                        ring = 100
                        tint = 0xff79d7ff.toInt()
                    }
                    "Charging", "Bluetooth" -> {
                        val charging = kind == "Charging"
                        title = if (!charging) text("deviceName") else if (get("isWireless") == true) strings.getString(R.string.wireless) else strings.getString(R.string.charging)
                        detail = if (charging) text("timeRemaining") else strings.getString(R.string.connected)
                        symbol = if (charging) "bolt" else "ᛒ"
                        icon = get("deviceImage") as? Drawable ?: get("deviceIcon") as? Drawable
                        ring = number(if (charging) "level" else "batteryLevel").toInt()
                        if (ring in 0..100) value = "$ring%"
                        tint = 0xff80e6ab.toInt()
                        val readings = get("readings")
                        for ((key, unit) in listOf("currentMa" to "mA", "powerW" to "W", "voltageV" to "V", "temperatureC" to "°C")) {
                            val n = field(readings, key) as? Number ?: continue
                            stats.add(if (unit == "mA") "%.0f mA".format(Locale.ROOT, n.toFloat()) else "%.1f %s".format(Locale.ROOT, n.toFloat(), unit))
                        }
                        for ((key, label) in listOf("leftBatteryLevel" to "L", "rightBatteryLevel" to "R", "caseBatteryLevel" to "▣")) {
                            if (get(key) != null) stats.add("$label " + text(key) + "%")
                        }
                    }
                    "Vpn" -> {
                        symbol = "VPN"
                        title = "VPN"
                        detail = if (get("isValidated") == true) strings.getString(R.string.connected) else strings.getString(R.string.validating)
                    }
                    "RingerMode" -> {
                        symbol = "♪"
                        title = text("label")
                        val target = if (number("mode") == 2L) 0 else 2
                        if (model != null) buttons.add((if (target == 2) strings.getString(R.string.ring) else strings.getString(R.string.mute)) to {
                            model.javaClass.getDeclaredMethod("setRingerMode", Integer.TYPE).invoke(model, target)
                        })
                    }
                    "Timer", "Stopwatch", "AudioRecording", "Alarm" -> {
                        title = text("label").ifBlank {
                            when (kind) {
                                "Timer" -> strings.getString(R.string.timer)
                                "Stopwatch" -> strings.getString(R.string.stopwatch)
                                "Alarm" -> strings.getString(R.string.alarm)
                                else -> text("appName")
                            }
                        }
                        symbol = if (kind == "AudioRecording") "●" else "◷"
                        tint = if (kind == "AudioRecording") 0xffff918b.toInt() else 0xffffc477.toInt()
                        val start = number("startTimeMs")
                        val end = number("endTimeMs")
                        when {
                            kind == "Alarm" -> value = android.text.format.DateFormat.format("HH:mm", number("triggerTimeMs")).toString()
                            kind == "Timer" && get("isPaused") != true -> clock = { end - System.currentTimeMillis() }
                            kind == "Stopwatch" && get("isRunning") == true -> clock = { System.currentTimeMillis() - start }
                            kind == "AudioRecording" && start > 0 -> clock = { System.currentTimeMillis() - start }
                            else -> return null
                        }
                    }
                    "Call" -> {
                        icon = get("callerPhoto") as? Drawable ?: icon
                        title = text("callerName").ifBlank { text("number") }
                        detail = text("callType")
                        symbol = "☎"
                        val start = number("callStartTimeMs")
                        if (get("connected") == true && start > 0) clock = { System.currentTimeMillis() - start }
                        for (key in listOf("mute", "speaker")) {
                            val toggle = get(key) ?: continue
                            val intent = field(toggle, "intent") as? PendingIntent ?: continue
                            val enabled = field(toggle, "on") == true
                            val label = if (key == "mute") {
                                if (enabled) R.string.unmute else R.string.mute
                            } else if (enabled) R.string.speaker_off else R.string.speaker
                            buttons.add(0, strings.getString(label) to { send(intent) })
                        }
                        if (buttons.isEmpty()) return null
                    }
                    "BiometricUnlock" -> {
                        symbol = "✓"
                        title = text("sourceName")
                    }
                    "NowPlaying" -> {
                        title = text("songTitle")
                        detail = text("artist")
                        symbol = "♫"
                    }
                    "Sports" -> {
                        title = text("team1Name") + "  ·  " + text("team2Name")
                        detail = text("statusDetail").ifBlank { text("league") }
                        value = text("score1") + " : " + text("score2")
                    }
                    "Notification", "PromotedOngoing" -> {
                        if (get("replyAction") != null || get("notificationImage") != null || get("isGroupSummary") == true) return null
                        if (notification?.contentView != null || notification?.bigContentView != null) return null
                        title = text("title").ifBlank { text("appName") }
                        detail = text("text").ifBlank { text("shortText") }
                        val max = number("progressMax")
                        if (max > 0) ring = (number("progress") * 100 / max).toInt()
                        val progress = get("progress") as? Float
                        if (progress != null && progress in 0f..1f && get("isIndeterminate") != true) ring = (progress * 100).roundToInt()
                        if (ring >= 0) value = "$ring%"
                    }
                    else -> return null
                }
                if (title.isBlank()) return null
                if (kind == "AudioRecording" && buttons.isEmpty()) return null
                if (kind == "Timer" && buttons.isEmpty()) return null
            }
            return result
        }
    }
}

internal fun cardRipple(radius: Float, background: Drawable? = null): RippleDrawable {
    val mask = GradientDrawable().apply {
        setColor(Color.WHITE)
        cornerRadius = radius
    }
    return RippleDrawable(ColorStateList.valueOf(0x33ffffff), background, mask)
}

internal class StatusCard(context: Context) : LinearLayout(context) {
    private val density = resources.displayMetrics.density
    private fun dp(value: Int) = (density * value).roundToInt()
    private val foreground = context.getColor(android.R.color.system_on_surface_dark)
    private val muted = context.getColor(android.R.color.system_neutral2_200)
    private val accent = context.getColor(android.R.color.system_on_primary_container_dark)
    private val iconContainer = context.getColor(android.R.color.system_primary_container_dark)
    private val surface = context.getColor(android.R.color.system_surface_container_highest_dark)
    private var clock: (() -> Long)? = null
    private var timeLabel: TextView? = null
    private val refresh = object : Runnable {
        override fun run() {
            val seconds = (clock?.invoke() ?: return).coerceAtLeast(0) / 1000
            timeLabel?.text = android.text.format.DateUtils.formatElapsedTime(seconds)
            postDelayed(this, 500)
        }
    }

    init { orientation = VERTICAL }

    private fun label(value: String, size: Float, color: Int) = TextView(context).apply {
        text = value
        textSize = size
        setTextColor(color)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun row() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun pill() = GradientDrawable().apply {
        setColor(surface)
        cornerRadius = dp(22).toFloat()
    }

    private fun invokeAction(action: () -> Unit) {
        runCatching(action).onFailure { android.util.Log.w("DynamicBar", "Card action failed", it) }
    }

    // Recomposition can otherwise detach a pressed button between DOWN and UP.
    private var touching = false
    private var pendingBind: Pair<StatusContent, Float>? = null

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        val handled = super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> touching = handled
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                touching = false
                if (pendingBind != null) post {
                    pendingBind?.let { (content, top) -> bind(content, top) }
                }
            }
        }
        return handled
    }

    fun bind(content: StatusContent, top: Float) {
        if (touching) {
            pendingBind = content to top
            return
        }
        pendingBind = null
        removeCallbacks(refresh)
        removeAllViews()
        // PrimaryCard supplies the entire inset, including the action row.
        val color = content.tint.takeIf { it != 0 } ?: accent
        val header = row()
        addView(header)
        val symbol = content.symbol
        if (content.icon != null || symbol.isNotEmpty()) {
            val icon = if (content.icon != null) ImageView(context).apply {
                setImageDrawable(content.icon?.constantState?.newDrawable(resources) ?: content.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                val inset = dp(6)
                setPadding(inset, inset, inset, inset)
                if (drawable is android.graphics.drawable.VectorDrawable || drawable is android.graphics.drawable.BitmapDrawable &&
                    (drawable as android.graphics.drawable.BitmapDrawable).bitmap.config == Bitmap.Config.ALPHA_8) {
                    setColorFilter(accent)
                }
                background = pill().apply { setColor(iconContainer) }
            } else if (symbol == "bolt") object : View(context) {
                private val bolt = Path().apply {
                    moveTo(23f, 2f)
                    lineTo(7f, 22f)
                    lineTo(17f, 22f)
                    lineTo(13f, 36f)
                    lineTo(31f, 15f)
                    lineTo(20f, 15f)
                    close()
                }
                private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    pathEffect = CornerPathEffect(1.4f)
                }
                override fun onDraw(canvas: Canvas) {
                    canvas.scale(density, density)
                    canvas.drawPath(bolt, ink)
                }
            } else if (symbol == "wifi") object : View(context) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    strokeWidth = dp(3).toFloat()
                    strokeCap = Paint.Cap.ROUND
                    style = Paint.Style.STROKE
                }
                override fun onDraw(canvas: Canvas) {
                    val center = width / 2f
                    for (radius in listOf(8, 15, 22)) {
                        val r = dp(radius).toFloat()
                        canvas.drawArc(center-r, center-r+dp(10), center+r, center+r+dp(10), 225f, 90f, false, paint)
                    }
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(center, center+dp(10), dp(2).toFloat(), paint)
                    paint.style = Paint.Style.STROKE
                }
            } else label(symbol, if (symbol.length > 1) 12f else 24f, color).apply { gravity = Gravity.CENTER }
            header.addView(icon, LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) })
        }
        val names = LinearLayout(context).apply { orientation = VERTICAL }
        val title = label(content.title, 15f, foreground).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        names.addView(title)
        if (content.detail.isNotBlank()) names.addView(label(content.detail, 13f, muted).apply {
            maxLines = 2
            setPadding(0, dp(2), 0, 0)
        })
        // Keep both side indicators centered with the camera-safe text block.
        val screen = resources.displayMetrics.widthPixels
        val leading = if (header.childCount == 0) 0 else dp(48)
        val beforeCutout = screen / 2 - dp(12 + IslandContour.CARD_HORIZONTAL_PADDING_DP.toInt() + 16) - leading
        if (title.paint.measureText(content.title) > beforeCutout) {
            header.setPadding(0, ((top - IslandContour.CARD_HORIZONTAL_PADDING_DP).coerceAtLeast(0f) * density).roundToInt(), 0, 0)
        }
        header.addView(names, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        clock = content.clock
        timeLabel = null
        if (content.ring in 0..100) {
            val ring = object : TextView(context) {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeWidth = dp(3).toFloat()
                }
                override fun onDraw(canvas: Canvas) {
                    val inset = dp(3).toFloat()
                    val end = width - inset
                    paint.color = surface
                    canvas.drawOval(inset, inset, end, end, paint)
                    paint.color = color
                    canvas.drawArc(inset, inset, end, end, -90f, content.ring * 3.6f, false, paint)
                    super.onDraw(canvas)
                }
            }
            ring.gravity = Gravity.CENTER
            ring.textSize = if (symbol == "wifi") 18f else 13f
            ring.text = content.value
            ring.setTextColor(color)
            header.addView(ring, LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
        } else if (clock != null || content.value.isNotEmpty()) {
            val time = label(content.value, 21f, color)
            header.addView(time, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)).apply { marginStart = dp(8) })
            timeLabel = time
            if (clock != null) refresh.run()
        }
        if (content.stats.isNotEmpty()) {
            val stats = row()
            addView(stats, LayoutParams(LayoutParams.MATCH_PARENT, dp(22)).apply { topMargin = dp(4) })
            for (part in content.stats) stats.addView(label(part, 12f, muted).apply {
                gravity = Gravity.CENTER
            }, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        if (content.buttons.isNotEmpty()) {
            val controls = row()
            addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(9) })
            for ((name, action) in content.buttons) {
                val button = label(name, 14f, color).apply {
                    gravity = Gravity.CENTER
                    background = cardRipple(dp(22).toFloat(), pill())
                    setOnClickListener { invokeAction(action) }
                }
                controls.addView(button, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f).apply {
                    if (controls.childCount > 0) marginStart = dp(8)
                })
            }
        }
        val open = content.open
        if (open != null) header.foreground = cardRipple(dp(16).toFloat())
        header.setOnClickListener(if (open == null) null else OnClickListener { invokeAction(open) })
        header.isClickable = open != null
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(refresh)
        touching = false
        pendingBind = null
        super.onDetachedFromWindow()
    }
}
