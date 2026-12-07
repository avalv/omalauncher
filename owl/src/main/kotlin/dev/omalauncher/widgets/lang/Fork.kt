package dev.omalauncher.widgets.lang

object Fork {
    const val STEP = 0.1

    val LEVEL = Compiler.LEVEL + STEP

    private const val BEFORE_STEPS = 31.0

    internal val SINCE: Map<String, Double> =
        mapOf(WIDGET_TILE to 30.0, TILE_LONG_PRESS to 30.0) +
            mapOf(SPEECH_LANGUAGE to 30.1) +
            listOf("android.speak", "speak", "stopSpeaking", "agent", "android.translate", "translate", "translation", "location(\"precise\")").associateWith { 30.1 }

    fun declared(owl: Double) = if (owl == BEFORE_STEPS && Compiler.LEVEL < BEFORE_STEPS) Compiler.LEVEL + STEP else owl

    fun name(owl: Double) = if (owl == Math.floor(owl)) owl.toInt().toString() else "%.1f".format(java.util.Locale.ROOT, owl)

    fun known(feature: String) = feature in SINCE
}
