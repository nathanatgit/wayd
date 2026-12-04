package com.nathanhanapps.wayd.analysis

/** Turns an APK component name into the full class name Thanox's 原Activity / 替换为Activity fields expect. */
object ActivityNames {
    private val CLASS = Regex("""^[A-Za-z_][A-Za-z0-9_]*(\.[A-Za-z_][A-Za-z0-9_]*)+$""")

    fun full(pkg: String, raw: String?): String? {
        if (!pkg.matches(CLASS)) return null
        val name = raw?.trim()?.take(300).orEmpty()
        if (name.isEmpty()) return null
        val full = if (name.startsWith(".")) pkg + name else name
        return full.takeIf { it.length <= 255 && it.matches(CLASS) }
    }
}
