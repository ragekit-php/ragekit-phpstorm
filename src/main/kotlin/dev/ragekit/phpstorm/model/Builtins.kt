package dev.ragekit.phpstorm.model

/**
 * Elements RageKit's compilers handle themselves (`src/Cli/Slint/Elements/…Compiler.php`), from the bundled
 * `builtins.json`; they take precedence over kit elements and child components of the same tag.
 */
object Builtins {
    /** Attributes the compiler treats generically rather than as element data: kept out of `props`. */
    private val GENERIC = setOf("grow", "when", "each", "padded", "ref", "fallback")

    private val data: Map<*, *> by lazy {
        KitLoader.parseYaml(Resources.text("/ragekit/builtins.json")) as? Map<*, *> ?: error("bad builtins.json")
    }

    /** The RageKit version these lists were taken from. */
    val ragekitVersion: String by lazy { data["ragekitVersion"].toString() }

    /** Kit elements usable without a prefix (`KitElementCompiler::CORE`); others need `xmlns:x="kit"`. */
    val kitCore: Set<String> by lazy { strings(data["kitCore"]).toSet() }

    val elements: Map<String, ElementSpec> by lazy {
        val raw = data["elements"] as? Map<*, *> ?: emptyMap<Any, Any>()
        raw.entries.associate { (key, value) ->
            val name = key.toString()
            val spec = value as? Map<*, *> ?: emptyMap<Any, Any>()
            val events = strings(spec["events"]).toSet()
            val enums = spec["enums"] as? Map<*, *> ?: emptyMap<Any, Any>()
            val attributes = strings(spec["attributes"]).filter { it !in events }
            name to ElementSpec(
                name = name,
                props = attributes.filter { it !in GENERIC }
                    .associateWith { PropSpec(it, "string", strings(enums[it]), twoWay = false) },
                events = events,
                children = spec["children"] == true,
                styled = spec["styled"] == true,
                extraAttributes = attributes.filter { it in GENERIC }.toSet(),
                windowOnly = spec["windowOnly"] == true,
                source = ElementSource.BUILTIN,
            )
        }
    }

    private fun strings(value: Any?): List<String> = (value as? List<*>)?.map { it.toString() } ?: emptyList()
}
