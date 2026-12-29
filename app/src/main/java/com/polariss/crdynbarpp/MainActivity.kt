package com.polariss.crdynbarpp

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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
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
        var selected by rememberSaveable { mutableIntStateOf(0) }
        val featureScroll = rememberScrollState()
        val motionScroll = rememberScrollState()
        var dialog by rememberSaveable { mutableStateOf<Int?>(null) }
        Scaffold(
            topBar = { TopAppBar(title = androidx.compose.ui.res.stringResource(R.string.app_name), scrollBehavior = behavior) },
        ) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TabRow(
                    tabs = listOf(stringResource(R.string.features), stringResource(R.string.motion)),
                    selectedTabIndex = selected,
                    onTabSelected = { selected = it },
                    modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth(),
                )
                Column(
                    Modifier.widthIn(max = 640.dp).fillMaxWidth()
                        .nestedScroll(behavior.nestedScrollConnection)
                        .verticalScroll(if (selected == 0) featureScroll else motionScroll)
                        .padding(horizontal = 16.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!remote) {
                        Text(
                            stringResource(R.string.local_only),
                            modifier = Modifier.padding(horizontal = 12.dp),
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            fontSize = 13.sp,
                        )
                    }
                    if (selected == 0) {
                        Card(insideMargin = PaddingValues(0.dp)) {
                            Toggle(stringResource(R.string.expand), config.enableIosMotion, stringResource(R.string.expand_summary)) {
                                config.copy(enableIosMotion = it)
                            }
                            Toggle(stringResource(R.string.press), config.enablePressFeedback) { config.copy(enablePressFeedback = it) }
                            Toggle(stringResource(R.string.gestures), config.enableSwipePolish, stringResource(R.string.gesture_summary)) {
                                config.copy(enableSwipePolish = it)
                            }
                            Toggle(stringResource(R.string.fade), config.enableFastCollapseFade, enabled = config.enableIosMotion) {
                                config.copy(enableFastCollapseFade = it)
                            }
                        }
                        Card(insideMargin = PaddingValues(0.dp)) {
                            Toggle(stringResource(R.string.hide_all), config.hideAllProgress, stringResource(R.string.hide_summary)) {
                                config.copy(hideAllProgress = it)
                            }
                            Toggle(stringResource(R.string.hide_status), config.hideStatusBarMediaProgress) {
                                config.copy(hideStatusBarMediaProgress = it)
                            }
                            Toggle(stringResource(R.string.hide_lock), config.hideKeyguardMediaProgress) {
                                config.copy(hideKeyguardMediaProgress = it)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            TextButton(stringResource(R.string.reset), onClick = { dialog = R.string.reset }, modifier = Modifier.weight(1f))
                            TextButton(stringResource(R.string.restart), onClick = { dialog = R.string.restart }, modifier = Modifier.weight(1f))
                        }
                    } else {
                        Card(insideMargin = PaddingValues(0.dp)) {
                            OverlaySpinnerPreference(
                                title = stringResource(R.string.preset),
                                items = MotionPreset.entries.map { DropdownItem(stringResource(it.label)) },
                                selectedIndex = config.preset.ordinal,
                                enabled = config.enableIosMotion,
                                onSelectedIndexChange = { selectPreset(MotionPreset.entries[it]) },
                            )
                        }
                        Card(insideMargin = PaddingValues(0.dp)) {
                            Parameters()
                        }
                    }
                }
            }
            val action = dialog
            OverlayDialog(
                show = action != null,
                title = action?.let { stringResource(it) },
                summary = if (action == R.string.reset) stringResource(R.string.reset_summary) else stringResource(R.string.restart_summary),
                onDismissRequest = { dialog = null },
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TextButton(stringResource(R.string.cancel), onClick = { dialog = null }, modifier = Modifier.weight(1f))
                    TextButton(stringResource(R.string.confirm), colors = ButtonDefaults.textButtonColorsPrimary(), modifier = Modifier.weight(1f),
                        onClick = {
                            dialog = null
                            if (action == R.string.reset) {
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
        Slider(stringResource(R.string.open_response), config.openResponse, 0.18f..0.65f, "s") { config.copy(openResponse = it) }
        Slider(stringResource(R.string.open_damping), config.openDamping, 0.45f..0.98f) { config.copy(openDamping = it) }
        Slider(stringResource(R.string.close_response), config.closeResponse, 0.16f..0.55f, "s") { config.copy(closeResponse = it) }
        Slider(stringResource(R.string.close_damping), config.closeDamping, 0.50f..0.98f) { config.copy(closeDamping = it) }
        Slider(stringResource(R.string.stagger), config.axisStagger, 0f..0.12f, "s") { config.copy(axisStagger = it) }
        Slider(stringResource(R.string.stiffness), config.swipeStiffness, 300f..1200f, step = 10f, swipe = true) { config.copy(swipeStiffness = it) }
        Slider(stringResource(R.string.damping), config.swipeReturnDamping, 0.48f..0.95f, swipe = true) { config.copy(swipeReturnDamping = it) }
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
                Toast.makeText(this, if (ok) R.string.restarting else R.string.restart_failed, Toast.LENGTH_SHORT).show()
            }
        }.start()
    }
}
