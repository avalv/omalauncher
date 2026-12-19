package dev.omalauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.omalauncher.ui.desk.DeskHost
import dev.omalauncher.ui.desk.DeskPrefs
import dev.omalauncher.ui.desk.DeskScreen
import dev.omalauncher.desk.input.PadGesture
import dev.omalauncher.desk.input.PadOutput
import dev.omalauncher.desk.input.PadScheduler
import dev.omalauncher.desk.input.PadTuning
import dev.omalauncher.desk.input.Touchpad
import dev.omalauncher.ui.desk.chrome.DeskStyle
import dev.omalauncher.ui.desk.chrome.Glyph
import kotlin.concurrent.thread

class DeskActivity :
    Activity(),
    PadOutput {
    private lateinit var host: DeskHost
    private lateinit var style: DeskStyle
    private val main = Handler(Looper.getMainLooper())
    private val tuning = PadTuning()
    private lateinit var touchpad: Touchpad
    private lateinit var status: TextView
    private lateinit var shellChip: TextView
    private lateinit var hint: TextView
    private lateinit var keys: EditText
    private var screen: DeskScreen? = null
    private var panelOff = false
    private var clearing = false
    private val xs = FloatArray(10)
    private val ys = FloatArray(10)

    private val scheduler =
        object : PadScheduler {
            override fun post(
                delayMs: Long,
                task: () -> Unit,
            ): Any {
                val r = Runnable(task)
                main.postDelayed(r, delayMs)
                return r
            }

            override fun cancel(token: Any?) {
                (token as? Runnable)?.let(main::removeCallbacks)
            }
        }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val runtime = (application as App).runtime
        runtime.start()
        host = runtime.desk
        host.activity = this
        style = DeskStyle(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = BACKGROUND
        window.navigationBarColor = BACKGROUND
        tune()
        touchpad = Touchpad(tuning, this, scheduler)
        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.setBackgroundColor(BACKGROUND)
        column.fitsSystemWindows = true
        val top = LinearLayout(this)
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(style.dp(18), style.dp(14), style.dp(18), style.dp(10))
        status = style.text("", 14f, style.text, bold = true)
        top.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        shellChip = style.text("", 12f, style.textDim)
        shellChip.setPadding(style.dp(10), style.dp(5), style.dp(10), style.dp(5))
        top.addView(shellChip)
        column.addView(top)
        val pad =
            object : View(this) {
                override fun onTouchEvent(e: MotionEvent): Boolean {
                    pad(e)
                    return true
                }
            }
        pad.background = style.round(0xFF17171B.toInt(), 22f, 0x14FFFFFF)
        val padBox = FrameLayout(this)
        padBox.addView(pad, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        hint = style.text(getString(R.string.desk_pad_hint), 13f, 0xFF4A4A52.toInt())
        hint.isSingleLine = false
        hint.gravity = Gravity.CENTER
        hint.setLineSpacing(style.dp(4).toFloat(), 1f)
        padBox.addView(hint, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply { setMargins(style.dp(30), 0, style.dp(30), 0) })
        column.addView(padBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(style.dp(12), style.dp(4), style.dp(12), style.dp(10)) })
        val row = LinearLayout(this)
        row.setPadding(style.dp(8), 0, style.dp(8), style.dp(10))
        row.addView(button(Glyph.Kind.BACK, R.string.desk_pad_back) { screen?.back() })
        row.addView(button(Glyph.Kind.KEYBOARD, R.string.desk_pad_keyboard) { showKeys() })
        row.addView(button(Glyph.Kind.WINDOWS, R.string.desk_pad_windows) { screen?.openOverview() })
        row.addView(button(Glyph.Kind.GRID, R.string.desk_apps) { screen?.toggleLaunchpad() })
        row.addView(button(Glyph.Kind.SCREEN, R.string.desk_pad_screen) { panel(false) })
        column.addView(row)
        keys = EditText(this)
        keys.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        keys.alpha = 0.01f
        keys.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence,
                    start: Int,
                    count: Int,
                    after: Int,
                ) = Unit

                override fun onTextChanged(
                    s: CharSequence,
                    start: Int,
                    before: Int,
                    count: Int,
                ) {
                    if (!clearing && count > 0) screen?.text(s.subSequence(start, start + count))
                }

                override fun afterTextChanged(e: Editable) {
                    if (clearing || e.isEmpty()) return
                    clearing = true
                    e.clear()
                    clearing = false
                }
            },
        )
        keys.setOnKeyListener { _, code, e ->
            if (code == KeyEvent.KEYCODE_DEL || code == KeyEvent.KEYCODE_ENTER) {
                screen?.key(e)
                true
            } else {
                false
            }
        }
        column.addView(keys, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
        setContentView(column)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { screen?.back() ?: finish() }
        }
        monitorChanged()
        shellChanged()
        if (!host.shell.up && host.starter.paired) host.startShell(byUser = false)
    }

    fun askNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun button(
        kind: Glyph.Kind,
        label: Int,
        click: () -> Unit,
    ): View {
        val b = LinearLayout(this)
        b.orientation = LinearLayout.VERTICAL
        b.gravity = Gravity.CENTER
        b.background = style.pressable(0xFF1D1D22.toInt(), 14f)
        b.addView(ImageView(this).apply { setImageDrawable(Glyph(kind, style.text)) }, LinearLayout.LayoutParams(style.dp(22), style.dp(22)))
        b.addView(style.text(getString(label), 11f, style.textDim).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = style.dp(5) })
        b.setOnClickListener { click() }
        b.layoutParams = LinearLayout.LayoutParams(0, style.dp(64), 1f).apply { setMargins(style.dp(4), 0, style.dp(4), 0) }
        return b
    }

    fun tune() {
        tuning.density = resources.displayMetrics.density
        tuning.longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
        tuning.doubleTapMs = ViewConfiguration.getDoubleTapTimeout().toLong()
        tuning.speed = host.prefs.pointerSpeed
        tuning.naturalScroll = host.prefs.naturalScroll
    }

    private fun pad(e: MotionEvent) {
        val n = minOf(e.pointerCount, xs.size)
        for (i in 0 until n) {
            xs[i] = e.getX(i)
            ys[i] = e.getY(i)
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) wake()
        touchpad.touch(e.actionMasked, e.eventTime, n, xs, ys, e.actionIndex)
    }

    fun monitorChanged() {
        val monitor = host.monitor()
        if (monitor == null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val wasDark = panelOff
            screen?.dismiss()
            screen = null
            host.screen = null
            status.text = getString(R.string.desk_no_monitor)
            hint.text = getString(R.string.desk_no_monitor_hint)
            if (wasDark && host.shell.up) {
                panelOff = false
                thread(name = "desk-panel") { host.shell.sleep() }
            } else {
                panel(true)
            }
            host.applyScreensaver(false)
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        status.text = monitor.name
        hint.text = getString(R.string.desk_pad_hint)
        if (screen?.display?.displayId != monitor.displayId) {
            screen?.dismiss()
            val s = DeskScreen(host, this, monitor)
            screen = s
            host.screen = s
            s.show()
            host.applyScreensaver(true)
            applyPhoneScreen()
        }
    }

    fun restartDesk() {
        screen?.dismiss()
        screen = null
        host.screen = null
        monitorChanged()
    }

    fun shellChanged() {
        val up = host.shell.up
        val starting = host.starter.state == dev.omalauncher.desk.shell.ShellStarter.State.STARTING || host.starter.state == dev.omalauncher.desk.shell.ShellStarter.State.PAIRING
        shellChip.text = getString(if (up) R.string.desk_shell_chip_on else if (starting) R.string.desk_shell_chip_starting else R.string.desk_shell_chip_off)
        shellChip.setTextColor(if (up) 0xFF7BD88F.toInt() else style.textDim)
        shellChip.background = style.round(if (up) 0x1F7BD88F else 0x14FFFFFF, 12f)
        if (up) applyPhoneScreen()
    }

    private val idle = Runnable { panel(false) }
    private var resumed = false
    private var darkOnResume = false

    fun powerPressed() {
        when {
            panelOff -> {
                panel(true)
                wake()
            }
            resumed -> {
                main.removeCallbacks(idle)
                panel(false)
            }
            else -> {
                darkOnResume = true
                host.open()
            }
        }
    }

    fun applyPhoneScreen() {
        main.removeCallbacks(idle)
        if (screen == null || !host.shell.up) return
        when (host.prefs.phoneScreen) {
            DeskPrefs.PHONE_OFF -> panel(false)
            DeskPrefs.PHONE_DIM -> main.postDelayed(idle, IDLE_MS)
        }
    }

    private fun wake() {
        main.removeCallbacks(idle)
        if (host.prefs.phoneScreen != DeskPrefs.PHONE_KEEP && screen != null && host.shell.up) main.postDelayed(idle, IDLE_MS)
    }

    private fun panel(on: Boolean) {
        if (!on && (screen == null || !host.shell.up)) return
        if (panelOff == !on) return
        panelOff = !on
        if (!on) screen?.showNotice(getString(R.string.desk_phone_dark))
        thread(name = "desk-panel") { host.shell.panel(on) }
    }

    private var heldAt = floatArrayOf(0f, 0f)
    private var swallowTouch = false
    private val lightUp =
        Runnable {
            swallowTouch = true
            panel(true)
            wake()
        }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swallowTouch = false
                heldAt = floatArrayOf(e.x, e.y)
                if (panelOff) main.postDelayed(lightUp, LIGHT_UP_MS)
            }
            MotionEvent.ACTION_MOVE -> if (Math.hypot((e.x - heldAt[0]).toDouble(), (e.y - heldAt[1]).toDouble()) > style.dp(PadTuning.SLOP_DP)) main.removeCallbacks(lightUp)
            else -> main.removeCallbacks(lightUp)
        }
        if (!swallowTouch) return super.dispatchTouchEvent(e)
        val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
        return true
    }

    private fun showKeys() {
        keys.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(keys, 0)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val s = screen ?: return super.dispatchKeyEvent(event)
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_MUTE) return super.dispatchKeyEvent(event)
        val hardware = event.device?.isVirtual == false
        if (!hardware) return super.dispatchKeyEvent(event)
        wake()
        s.key(event)
        return true
    }

    override fun move(
        dx: Float,
        dy: Float,
    ) {
        screen?.move(dx, dy)
    }

    override fun button(
        button: Int,
        down: Boolean,
    ) {
        screen?.button(button, down)
    }

    override fun scroll(
        horizontal: Float,
        vertical: Float,
    ) {
        screen?.scroll(horizontal, vertical)
    }

    override fun gesture(gesture: PadGesture) {
        screen?.gesture(gesture)
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        monitorChanged()
        shellChanged()
        if (darkOnResume) panel(false)
        darkOnResume = false
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        main.removeCallbacks(idle)
        main.removeCallbacks(lightUp)
        panel(true)
        touchpad.cancel()
    }

    override fun onDestroy() {
        main.removeCallbacks(idle)
        panel(true)
        host.applyScreensaver(false)
        screen?.dismiss()
        screen = null
        host.screen = null
        if (host.activity === this) host.activity = null
        super.onDestroy()
    }

    companion object {
        const val BACKGROUND = 0xFF0E0E11.toInt()
        const val IDLE_MS = 30_000L
        const val LIGHT_UP_MS = 700L
    }
}
