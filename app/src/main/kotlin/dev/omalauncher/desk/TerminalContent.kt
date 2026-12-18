package dev.omalauncher.desk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.View
import dev.omalauncher.Runtime
import dev.omalauncher.ui.terminal.NativeTerminalView
import dev.omalauncher.ui.terminal.TerminalColors
import dev.omalauncher.ui.terminal.TerminalWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

class TerminalContent(
    context: Context,
    private val runtime: Runtime,
    private val scope: CoroutineScope,
    private val terminal: TerminalWindows.Window,
    override val icon: Drawable?,
) : DeskContent {
    private val terminalView = NativeTerminalView(context)
    override val view: View get() = terminalView
    override val appKey get() = "t:" + terminal.name
    override val title get() = terminal.name
    private var facesLoaded = false
    private var window: DeskWindow? = null

    override fun attached(window: DeskWindow) {
        this.window = window
        val font = runtime.terminalFont
        terminalView.emPx = font.emPx(terminal.ownSize ?: font.size)
        terminalView.padPx = font.padPx
        terminalView.colors = TerminalColors.from(runtime.themes.current?.colors.orEmpty())
        terminal.session?.let { terminalView.session = it }
        terminalView.onGrid = { _, _, _, _ -> start() }
        terminal.onEnd = { window.post { window.close() } }
        scope.launch {
            terminalView.faces = runtime.terminalWindows.faces(font.family)
            facesLoaded = true
            start()
        }
    }

    private fun start() {
        if (terminal.session != null || !facesLoaded || terminalView.columns == 0) return
        terminalView.session =
            runCatching { runtime.terminalWindows.start(terminal, terminalView.columns, terminalView.rows, terminalView.cellWidth, terminalView.cellHeight) }
                .getOrElse {
                    runtime.terminalWindows.close(terminal)
                    window?.close()
                    return
                }
    }

    override fun focusChanged(focused: Boolean) {
        terminalView.keyboardFocus = focused
        if (focused) runtime.keyboard.target = terminalView
        terminalView.invalidate()
    }

    override fun key(event: KeyEvent): Boolean {
        runtime.keyboard.target = terminalView
        return runtime.keyboard.handle(event)
    }

    override fun text(value: CharSequence): Boolean {
        runtime.keyboard.target = terminalView
        runtime.keyboard.type(value)
        return true
    }

    override fun snapshot(done: (Bitmap?) -> Unit) {
        if (terminalView.width < 2) return done(null)
        val scale = minOf(1f, AndroidContent.SNAPSHOT_WIDTH / terminalView.width)
        val bitmap = Bitmap.createBitmap((terminalView.width * scale).toInt(), (terminalView.height * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.scale(scale, scale)
        terminalView.draw(canvas)
        done(bitmap)
    }

    override fun closed() {
        if (runtime.keyboard.target === terminalView) runtime.keyboard.target = null
        terminal.onEnd = null
        runtime.terminalWindows.close(terminal)
    }
}
