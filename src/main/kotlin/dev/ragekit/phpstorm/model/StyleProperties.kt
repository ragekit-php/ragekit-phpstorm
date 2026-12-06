package dev.ragekit.phpstorm.model

/** The inline style attributes a styled element accepts (keys of RageKit's `StyleProperties::ALL`). */
object StyleProperties {
    val names: Set<String> by lazy {
        Resources.text("/ragekit/style-properties.txt").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }
}

internal object Resources {
    fun text(path: String): String =
        (Resources::class.java.getResourceAsStream(path) ?: error("missing resource $path")).use { it.readBytes().toString(Charsets.UTF_8) }
}
