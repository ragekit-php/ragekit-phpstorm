package dev.ragekit.phpstorm.model

import dev.ragekit.phpstorm.lang.psi.RkTag

/** One attribute an element accepts (kit.yml `props:` entry, mirrors `PropSpec.php`). */
data class PropSpec(val name: String, val type: String, val enumValues: List<String>, val twoWay: Boolean)

enum class ElementSource { KIT, BUILTIN, COMPONENT }

/** A tag a template may use: a kit element, a compiler built-in or a child component. */
data class ElementSpec(
    val name: String,
    val props: Map<String, PropSpec>,
    val events: Set<String>,
    val children: Boolean,
    val styled: Boolean,
    /** Attributes the compiler accepts besides props and events: grow, when, each, padded, ref, fallback… */
    val extraAttributes: Set<String>,
    val windowOnly: Boolean,
    val source: ElementSource,
) {
    /** Every attribute `ragekit build` accepts on this element (`CompileContext::checkAttributes`). */
    fun allowedAttributes(): Set<String> = buildSet {
        addAll(props.keys)
        addAll(events)
        addAll(extraAttributes)
        if (styled) {
            add("style")
            addAll(StyleProperties.names)
        }
    }
}

/** A loaded kit.yml: its `name:` and its elements by tag. */
data class RkKit(val name: String, val elements: Map<String, ElementSpec>)

/** What tags a template may use, for one app (the nearest project.yml). */
class ElementCatalog(
    /** Unprefixed tags: built-ins, then child components, then the main kit's core elements (Material fills gaps). */
    val elements: Map<String, ElementSpec>,
    /** Every discovered kit by its `name:`, for `xmlns:prefix="kit"` tags. */
    val kitsByName: Map<String, Map<String, ElementSpec>>,
    /** False when the main kit isn't found, the installed RageKit is newer than builtins.json, or there is no project.yml. */
    val checkElements: Boolean,
) {
    /** The spec for [tag]; a prefixed tag resolves through the nearest `xmlns:<prefix>` on it or an ancestor. */
    fun find(tag: RkTag): ElementSpec? {
        val name = tag.name
        if (name.isEmpty()) return null
        val prefix = tag.prefix ?: return elements[name]
        val kit = namespaceOf(tag, prefix) ?: return null
        return kitsByName[kit]?.get(tag.localName)
    }

    companion object {
        /** The kit name bound to [prefix] by `xmlns:<prefix>="…"` on [tag] or its nearest ancestor declaring it. */
        fun namespaceOf(tag: RkTag, prefix: String): String? {
            var current: RkTag? = tag
            while (current != null) {
                val attribute = current.attribute("xmlns:$prefix")
                if (attribute != null) return attribute.value?.literalText
                current = current.parentTag
            }
            return null
        }
    }
}
