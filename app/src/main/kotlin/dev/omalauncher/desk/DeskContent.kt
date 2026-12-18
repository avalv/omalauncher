package dev.omalauncher.desk

import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.view.View

interface DeskContent {
    val view: View
    val appKey: String
    val icon: Drawable?
    val title: String
    val scalable: Boolean get() = false
    val portrait: Boolean get() = false

    fun attached(window: DeskWindow) = Unit

    fun raised() = Unit

    fun hidden(gone: Boolean) = Unit

    fun focusChanged(focused: Boolean) = Unit

    fun key(event: KeyEvent): Boolean = false

    fun text(value: CharSequence): Boolean = false

    fun back(): Boolean = false

    fun setScale(percent: Int) = Unit

    fun snapshot(done: (Bitmap?) -> Unit) = done(null)

    fun closed() = Unit
}
