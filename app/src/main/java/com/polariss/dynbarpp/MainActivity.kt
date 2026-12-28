package com.polariss.dynbarpp

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.libxposed.service.XposedService
import java.util.Locale
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

class MainActivity : ComponentActivity() {
    private var config by mutableStateOf(DynbarConfig())
    private var remote by mutableStateOf(false)
    private lateinit var settings: DynbarApp.Settings
    private val handler = Handler(Looper.getMainLooper())
    private val delayedSave = Runnable { flushConfig() }
    private val listener: (XposedService?) -> Unit = {
        runOnUiThread {
            if (!isDestroyed) {
                flushConfig()
                settings = DynbarApp.instance.readSettings()
                config = settings.config
                remote = settings.remote
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MiuixTheme(controller = remember { ThemeController() }) {
                SettingsScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        DynbarApp.instance.addServiceListener(listener)
    }

    override fun onPause() {
        DynbarApp.instance.removeServiceListener(listener)
        flushConfig()
        super.onPause()
    }

    private fun flushConfig() {
        handler.removeCallbacks(delayedSave)
        if (!::settings.isInitialized || config == settings.config) return
        Prefs.save(settings.prefs, config)
        settings = settings.copy(config = config)
    }

    private fun selectPreset(preset: MotionPreset) {
        config = if (preset == MotionPreset.CUSTOM) config.copy(preset = preset) else config.copy(
            preset = preset,
            openResponse = preset.openResponse,
            openDamping = preset.openDamping,
            closeResponse = preset.closeResponse,
            closeDamping = preset.closeDamping,
            axisStagger = preset.axisStagger,
            swipeStiffness = preset.swipeStiffness,
            swipeReturnDamping = preset.swipeReturnDamping,
        )
        flushConfig()
    }

    @Composable
    private fun SettingsScreen() {
        val behavior = MiuixScrollBehavior()
        var advanced by remember { mutableStateOf(false) }
        var dialog by remember { mutableStateOf<String?>(null) }
        Scaffold(
            topBar = { TopAppBar(title = "灵动岛", scrollBehavior = behavior) },
        ) { padding ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth()
                        .nestedScroll(behavior.nestedScrollConnection)
                        .verticalScroll(rememberScrollState())
                        .padding(padding).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        if (remote) "远程配置已连接" else "仅本地保存 · 未同步",
                        modifier = Modifier.padding(horizontal = 12.dp),
                        color = if (remote) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        fontSize = 13.sp,
                    )
                    Card(insideMargin = PaddingValues(0.dp)) {
                        Toggle("展开与收起", config.enableIosMotion, "连续形变、摄像头融合与内容虚化") {
                            config.copy(enableIosMotion = it)
                        }
                        OverlaySpinnerPreference(
                            title = "动画预设",
                            items = MotionPreset.entries.map { DropdownItem(it.label) },
                            selectedIndex = config.preset.ordinal,
                            enabled = config.enableIosMotion,
                            onSelectedIndexChange = { selectPreset(MotionPreset.entries[it]) },
                        )
                        Toggle("按压反馈", config.enablePressFeedback) { config.copy(enablePressFeedback = it) }
                        Toggle("展开卡片手势", config.enableSwipePolish, "横滑沿用系统手势并添加模糊，上滑超过 50 dp 收起") {
                            config.copy(enableSwipePolish = it)
                        }
                        Toggle("收起时先淡出内容", config.enableFastCollapseFade, enabled = config.enableIosMotion) {
                            config.copy(enableFastCollapseFade = it)
                        }
                    }
                    Card(insideMargin = PaddingValues(0.dp)) {
                        Toggle("隐藏所有进度条", config.hideAllProgress, "隐藏灵动岛的阅读、媒体等进度条和进度环，优先于单项设置") {
                            config.copy(hideAllProgress = it)
                        }
                        Toggle("隐藏状态栏媒体进度条", config.hideStatusBarMediaProgress) {
                            config.copy(hideStatusBarMediaProgress = it)
                        }
                        Toggle("隐藏锁屏媒体进度条", config.hideKeyguardMediaProgress) {
                            config.copy(hideKeyguardMediaProgress = it)
                        }
                    }
                    Card(insideMargin = PaddingValues(0.dp)) {
                        SwitchPreference(checked = advanced, onCheckedChange = { advanced = it }, title = "高级调节")
                        if (advanced) Parameters()
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton("恢复默认", onClick = { dialog = "恢复默认" }, modifier = Modifier.weight(1f))
                        TextButton("重启 SystemUI", onClick = { dialog = "重启 SystemUI" }, modifier = Modifier.weight(1f))
                    }
                }
            }
            val action = dialog
            OverlayDialog(
                show = action != null,
                title = action,
                summary = if (action == "恢复默认") "所有开关和动画参数将恢复默认值。" else "状态栏会短暂消失，手机可能重新锁屏。",
                onDismissRequest = { dialog = null },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton("取消", onClick = { dialog = null }, modifier = Modifier.weight(1f))
                    TextButton("确认", colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.weight(1f),
                        onClick = {
                            dialog = null
                            if (action == "恢复默认") {
                                config = DynbarConfig()
                                flushConfig()
                            } else if (action != null) restartSystemUi()
                        })
                }
            }
        }
    }

    @Composable
    private fun Toggle(
        title: String, checked: Boolean, summary: String? = null, enabled: Boolean = true,
        change: (Boolean) -> DynbarConfig,
    ) {
        SwitchPreference(title = title, checked = checked, summary = summary, enabled = enabled,
            onCheckedChange = {
                config = change(it)
                flushConfig()
            })
    }

    @Composable
    private fun Parameters() {
        Slider("展开响应", config.openResponse, 0.18f..0.65f, "s") { config.copy(openResponse = it) }
        Slider("展开阻尼", config.openDamping, 0.45f..0.98f) { config.copy(openDamping = it) }
        Slider("收起响应", config.closeResponse, 0.16f..0.55f, "s") { config.copy(closeResponse = it) }
        Slider("收起阻尼", config.closeDamping, 0.50f..0.98f) { config.copy(closeDamping = it) }
        Slider("宽高错峰", config.axisStagger, 0f..0.12f, "s") { config.copy(axisStagger = it) }
        Slider("上滑回弹刚度", config.swipeStiffness, 300f..1200f, step = 10f, swipe = true) { config.copy(swipeStiffness = it) }
        Slider("上滑回弹阻尼", config.swipeReturnDamping, 0.48f..0.95f, swipe = true) { config.copy(swipeReturnDamping = it) }
    }

    @Composable
    private fun Slider(
        title: String, value: Float, range: ClosedFloatingPointRange<Float>, unit: String = "",
        step: Float = 0.01f, swipe: Boolean = false, change: (Float) -> DynbarConfig,
    ) {
        SliderPreference(
            title = title, value = value, valueRange = range,
            valueText = String.format(Locale.ROOT, if (step > 1f) "%.0f" else "%.2f%s", value, unit),
            steps = ((range.endInclusive - range.start) / step).roundToInt() - 1,
            enabled = if (swipe) config.enableSwipePolish else config.enableIosMotion,
            onValueChange = {
                val rounded = if (step > 1f) (it / step).roundToInt() * step else (it * 100f).roundToInt() / 100f
                config = change(rounded.coerceIn(range)).copy(preset = MotionPreset.CUSTOM)
                handler.removeCallbacks(delayedSave)
                handler.postDelayed(delayedSave, 100L)
            },
            onValueChangeFinished = { flushConfig() },
        )
    }

    private fun restartSystemUi() {
        flushConfig()
        Thread {
            val ok = runCatching {
                ProcessBuilder("su", "-c", "killall com.android.systemui").start().waitFor() == 0
            }.getOrDefault(false)
            runOnUiThread {
                Toast.makeText(this, if (ok) "正在重启 SystemUI" else "重启失败，请检查 Root 权限", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }
}
