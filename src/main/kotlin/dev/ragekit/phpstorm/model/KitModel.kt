package dev.ragekit.phpstorm.model

import com.intellij.openapi.vfs.VirtualFile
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
    /** The kit.yml a [ElementSource.KIT] element was read from; null for built-ins, components and the bundled kit. */
    val definedIn: VirtualFile? = null,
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
    /**
     * The spec for [tag]; a prefixed tag resolves through the nearest `xmlns:<prefix>` on it or an ancestor, an
     * unprefixed one in a plain `xmlns="kit"` scope in that kit (ElementDispatcher sends every namespaced tag there).
     */
    fun find(tag: RkTag): ElementSpec? {
        val name = tag.name
        if (name.isEmpty()) return null
        val kit = kitOf(tag) ?: return if (tag.prefix == null) elements[name] else null
        return kitsByName[kit]?.get(tag.localName)
    }

    /** The kit name [tag] is namespaced into (by its prefix or a default `xmlns`); null when it has none or the prefix is undeclared. */
    fun kitOf(tag: RkTag): String? {
        val prefix = tag.prefix ?: return defaultNamespaceOf(tag)
        return namespaceOf(tag, prefix)
    }

    companion object {
        /**
         * The kit an unprefixed [tag] is in through a plain `xmlns="kit"` on it or its nearest ancestor declaring one
         * (as the DOM namespaces it; `xmlns=""` takes it out again); null when it has no namespace.
         */
        fun defaultNamespaceOf(tag: RkTag): String? {
            var current: RkTag? = tag
            while (current != null) {
                val attribute = current.attribute("xmlns")
                if (attribute != null) return attribute.value?.literalText?.takeIf { it.isNotEmpty() }
                current = current.parentTag
            }
            return null
        }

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
