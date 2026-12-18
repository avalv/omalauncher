package dev.omadesk;

import android.graphics.drawable.Drawable;

final class App {
    final String label, component, pkg;
    final Drawable icon;

    App(String label, String component, String pkg, Drawable icon) {
        this.label = label;
        this.component = component;
        this.pkg = pkg;
        this.icon = icon;
    }
}
