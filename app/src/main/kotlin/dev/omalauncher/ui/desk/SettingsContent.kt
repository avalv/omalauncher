package dev.omalauncher.ui.desk

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.omalauncher.R
import dev.omalauncher.ui.desk.chrome.DeskStyle
import kotlin.concurrent.thread

@SuppressLint("ViewConstructor")
class SettingsContent(
    private val screen: DeskScreen,
    override val icon: Drawable?,
) : DeskContent {
    private val style: DeskStyle = screen.style
    private val context = screen.context
    private val prefs get() = screen.prefs
    private val host get() = screen.host
    private val scroll = ScrollView(context)
    private val column = LinearLayout(context)
    override val view: View get() = scroll
    override val appKey get() = DeskApps.SETTINGS
    override val title get() = context.getString(R.string.desk_settings)
    private val shellListener: () -> Unit = { scroll.post { build() } }

    init {
        scroll.setBackgroundColor(style.panelSolid)
        column.orientation = LinearLayout.VERTICAL
        column.setPadding(style.dp(28), style.dp(18), style.dp(28), style.dp(28))
        scroll.addView(column)
        build()
    }

    override fun attached(window: DeskWindow) = host.shell.listen(shellListener)

    override fun closed() = host.shell.unlisten(shellListener)

    private fun s(id: Int) = context.getString(id)

    fun build() {
        column.removeAllViews()
        section(R.string.desk_settings_monitor)
        val display = screen.display
        val modes = display.supportedModes.map { it.physicalWidth to it.physicalHeight }.distinct().sortedByDescending { it.first * it.second }
        val current = prefs.monitorMode ?: ""
        row(R.string.desk_settings_resolution, if (host.shell.up) null else s(R.string.desk_need_shell_short)) {
            segmented(
                listOf("" to s(R.string.desk_settings_native)) + modes.take(4).drop(1).map { "${it.first}x${it.second}" to "${it.first}×${it.second}" },
                current,
                enabled = host.shell.up,
            ) { value ->
                prefs.monitorMode = value.ifEmpty { null }
                val id = display.displayId
                thread(name = "desk-mode") {
                    val (w, h) = value.split('x').let { if (it.size == 2) it[0].toInt() to it[1].toInt() else 0 to 0 }
                    host.shell.displaySize(id, w, h)
                }
            }
        }
        row(R.string.desk_settings_ui_scale) {
            segmented(listOf(85, 100, 115, 130, 150).map { it.toString() to "$it%" }, prefs.uiScale.toString()) {
                prefs.uiScale = it.toInt()
                host.restartDesk()
            }
        }
        row(R.string.desk_settings_window_scale, s(R.string.desk_settings_window_scale_note)) {
            segmented(listOf(75, 90, 100, 110, 125, 150).map { it.toString() to "$it%" }, prefs.windowScale.toString()) {
                prefs.windowScale = it.toInt()
                build()
            }
        }
        row(R.string.desk_settings_open_on_connect) { toggle(prefs.openOnConnect) { prefs.openOnConnect = it } }

        section(R.string.desk_settings_dock)
        row(R.string.desk_settings_dock_side) {
            segmented(
                listOf(DeskPrefs.SIDE_LEFT to s(R.string.desk_side_left), DeskPrefs.SIDE_BOTTOM to s(R.string.desk_side_bottom), DeskPrefs.SIDE_RIGHT to s(R.string.desk_side_right)),
                prefs.dockSide,
            ) {
                prefs.dockSide = it
                screen.rebuildChrome()
                build()
            }
        }
        row(R.string.desk_settings_dock_size) {
            segmented(listOf(75, 100, 125, 150, 180).map { it.toString() to "$it%" }, prefs.dockSize.toString()) {
                prefs.dockSize = it.toInt()
                screen.rebuildChrome()
                build()
            }
        }
        row(R.string.desk_settings_dock_hide) {
            toggle(prefs.dockAutoHide) {
                prefs.dockAutoHide = it
                screen.rebuildChrome()
            }
        }

        section(R.string.desk_wallpaper)
        row(R.string.desk_wallpaper) {
            segmented(DeskPrefs.WALLPAPERS.map { it to screen.wallpaperName(it) }, prefs.wallpaper) {
                prefs.wallpaper = it
                screen.loadWallpaper()
                build()
            }
        }

        section(R.string.desk_settings_touchpad)
        row(R.string.desk_settings_speed) {
            segmented(listOf("0.6", "0.8", "1.0", "1.3", "1.7", "2.2").map { it to it.replace(".0", "") + "×" }, "%.1f".format(java.util.Locale.ROOT, prefs.pointerSpeed)) {
                prefs.pointerSpeed = it.toFloat()
                host.tuningChanged()
                build()
            }
        }
        row(R.string.desk_settings_natural) {
            toggle(prefs.naturalScroll) {
                prefs.naturalScroll = it
                host.tuningChanged()
            }
        }

        section(R.string.desk_settings_phone)
        row(R.string.desk_settings_phone_screen, if (host.shell.up) s(R.string.desk_settings_phone_note) else s(R.string.desk_need_shell_short)) {
            segmented(
                listOf(DeskPrefs.PHONE_KEEP to s(R.string.desk_phone_keep), DeskPrefs.PHONE_DIM to s(R.string.desk_phone_dim), DeskPrefs.PHONE_OFF to s(R.string.desk_phone_off)),
                prefs.phoneScreen,
                enabled = host.shell.up,
            ) {
                prefs.phoneScreen = it
                host.phoneScreenChanged()
                build()
            }
        }
        row(R.string.desk_settings_power, if (host.shell.up) s(R.string.desk_settings_power_note) else s(R.string.desk_need_shell_short)) {
            segmented(
                listOf(DeskPrefs.POWER_SCREEN to s(R.string.desk_power_screen), DeskPrefs.POWER_USUAL to s(R.string.desk_power_usual)),
                prefs.powerKey,
                enabled = host.shell.up,
            ) {
                prefs.powerKey = it
                host.applyPowerKey()
            }
        }
        row(R.string.desk_settings_screensaver, s(R.string.desk_settings_screensaver_note)) {
            toggle(prefs.noScreensaver, enabled = host.shell.up) {
                prefs.noScreensaver = it
                host.applyScreensaver(true)
            }
        }

        section(R.string.desk_settings_sound)
        if (host.shell.up) {
            val outputs = host.sound.outputs()
            row(R.string.desk_settings_output) {
                val box = LinearLayout(context).apply { minimumHeight = style.dp(30) }
                thread(name = "desk-sound") {
                    val now = host.sound.current()
                    box.post {
                        box.addView(
                            segmented(outputs.map { it.id.toString() to it.label }, now.toString()) { id ->
                                thread(name = "desk-sound") {
                                    host.shell.audio(id.toInt())
                                    box.post {
                                        screen.refreshSound()
                                        build()
                                    }
                                }
                            },
                        )
                    }
                }
                box
            }
        } else {
            note(s(R.string.desk_need_shell))
        }

        section(R.string.desk_settings_shell)
        val starter = host.starter
        val state = starter.state
        note(
            when {
                host.shell.up -> s(R.string.desk_shell_running)
                state == dev.omalauncher.desk.shell.ShellStarter.State.STARTING -> s(R.string.desk_shell_starting)
                state == dev.omalauncher.desk.shell.ShellStarter.State.PAIRING -> s(R.string.desk_shell_pairing)
                else -> s(R.string.desk_shell_stopped)
            },
        )
        starter.problem?.takeIf { !host.shell.up }?.let { note(it) }
        if (!host.shell.up) {
            if (!starter.paired || state == dev.omalauncher.desk.shell.ShellStarter.State.NEED_PAIRING) note(s(R.string.desk_shell_pair_steps))
            column.addView(pill(s(if (starter.paired) R.string.desk_shell_start else R.string.desk_shell_pair), true) { host.startShell(byUser = true) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, style.dp(30)).apply { topMargin = style.dp(10) })
            note(s(R.string.desk_shell_how))
            val command = host.adbCommand()
            val code = style.text(command, 12f, style.text).apply {
                isSingleLine = false
                typeface = android.graphics.Typeface.MONOSPACE
                background = style.round(0x22FFFFFF, 8f, style.line)
                setPadding(style.dp(12), style.dp(10), style.dp(12), style.dp(10))
            }
            column.addView(code, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = style.dp(8) })
            column.addView(pill(s(R.string.desk_copy_command), false) {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("adb", command))
                screen.showNotice(s(R.string.desk_copied))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, style.dp(30)).apply { topMargin = style.dp(10) })
        }
    }

    private fun section(id: Int) {
        val t = style.text(s(id), 12f, style.accent, bold = true)
        t.setPadding(0, style.dp(if (column.childCount == 0) 0 else 22), 0, style.dp(6))
        column.addView(t)
    }

    private fun note(text: String) {
        val t = style.text(text, 12.5f, style.textDim).apply { isSingleLine = false }
        column.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = style.dp(4) })
    }

    private fun row(
        label: Int,
        hint: String? = null,
        control: () -> View,
    ) {
        val r = LinearLayout(context)
        r.gravity = Gravity.CENTER_VERTICAL
        r.background = style.round(0x0DFFFFFF, 10f)
        r.setPadding(style.dp(14), style.dp(10), style.dp(10), style.dp(10))
        val texts = LinearLayout(context)
        texts.orientation = LinearLayout.VERTICAL
        texts.addView(style.text(s(label), 13.5f, style.text))
        if (hint != null) texts.addView(style.text(hint, 11.5f, style.textDim).apply { isSingleLine = false }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = style.dp(3) })
        r.addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = style.dp(12) })
        r.addView(control())
        column.addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = style.dp(6) })
    }

    private fun segmented(
        options: List<Pair<String, String>>,
        selected: String,
        enabled: Boolean = true,
        pick: (String) -> Unit,
    ): View {
        val box = LinearLayout(context)
        box.background = style.round(0x22000000, 8f, style.line)
        box.setPadding(style.dp(2), style.dp(2), style.dp(2), style.dp(2))
        for ((value, label) in options) {
            val on = value == selected
            val t = style.text(label, 12f, if (!enabled) style.textFaint else if (on) 0xFFFFFFFF.toInt() else style.text, bold = on)
            t.gravity = Gravity.CENTER
            t.setPadding(style.dp(10), 0, style.dp(10), 0)
            t.background = style.round(if (on) style.accent else 0, 6f)
            if (enabled && !on) {
                style.hoverable(t, 6f)
                t.setOnClickListener {
                    pick(value)
                    if (box.isAttachedToWindow) build()
                }
            }
            box.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, style.dp(26)))
        }
        return box
    }

    private fun toggle(
        value: Boolean,
        enabled: Boolean = true,
        change: (Boolean) -> Unit,
    ): View {
        val track = FrameLayout(context)
        val knob = View(context)
        var on = value
        fun paint() {
            track.background = style.round(if (!enabled) 0x22FFFFFF else if (on) style.accent else 0x33FFFFFF, 11f)
            knob.background = style.round(if (enabled) 0xFFFFFFFF.toInt() else 0xFF888888.toInt(), 9f)
            (knob.layoutParams as FrameLayout.LayoutParams).gravity = (if (on) Gravity.END else Gravity.START) or Gravity.CENTER_VERTICAL
            knob.requestLayout()
        }
        track.addView(knob, FrameLayout.LayoutParams(style.dp(18), style.dp(18)).apply { setMargins(style.dp(2), 0, style.dp(2), 0) })
        track.layoutParams = LinearLayout.LayoutParams(style.dp(40), style.dp(22))
        paint()
        if (enabled) {
            track.setOnClickListener {
                on = !on
                paint()
                change(on)
            }
        }
        return track
    }

    private fun pill(
        label: String,
        primary: Boolean,
        click: () -> Unit,
    ): TextView =
        style.text(label, 12.5f, if (primary) 0xFFFFFFFF.toInt() else style.text, bold = true).apply {
            gravity = Gravity.CENTER
            background = style.round(if (primary) style.accent else 0x22FFFFFF, 8f)
            setPadding(style.dp(14), 0, style.dp(14), 0)
            setOnClickListener { click() }
        }
}
