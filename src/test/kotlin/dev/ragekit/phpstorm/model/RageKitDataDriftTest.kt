package dev.ragekit.phpstorm.model

import junit.framework.TestCase
import java.io.File

/**
 * Compares the plugin's bundled RageKit data with a RageKit checkout, so the data can't silently fall behind:
 * built-in tags and attributes (`src/Cli/Slint/Elements`), the kit core list, style property names and the bundled
 * Material kit.yml, and the RageKit version the data targets.
 *
 * The checkout is `$RAGEKIT_SRC`, else `../ragekit` next to this project; without one the test does nothing.
 * When it fails, update `src/main/resources/ragekit/` from the checkout (see the README's "RageKit data").
 */
class RageKitDataDriftTest : TestCase() {
    private val root: File? = (System.getenv("RAGEKIT_SRC")?.let(::File) ?: File("../ragekit"))
        .takeIf { File(it, "src/Cli/Slint/Elements").isDirectory }

    private fun php(path: String): String = File(root, path).readText()

    private fun quoted(text: String): List<String> = Regex("""'([^'\\]*)'""").findAll(text).map { it.groupValues[1] }.toList()

    /** The body of `public const NAME = [ … ];` (or private) in [text]. */
    private fun constArray(text: String, name: String): String {
        val start = Regex("""const $name = \[""").find(text) ?: error("no const $name")
        var depth = 0
        for (i in start.range.last until text.length) {
            when (text[i]) {
                '[' -> depth++
                ']' -> if (--depth == 0) return text.substring(start.range.last + 1, i)
            }
        }
        error("unclosed const $name")
    }

    /** Compilers that handle a fixed set of tags (not kit elements, components or control flow). */
    private fun compilerFiles(): List<File> =
        File(root, "src/Cli/Slint/Elements").listFiles()!!.filter { f ->
            f.name.endsWith("Compiler.php") && f.name !in setOf(
                "ElementCompiler.php", "KitElementCompiler.php", "ChildComponentCompiler.php", "ControlFlowCompiler.php",
            )
        }.sortedBy { it.name }

    fun testBuiltinTagsMatchCompilers() {
        if (root == null) return
        val tags = sortedSetOf<String>()
        for (file in compilerFiles()) {
            val text = file.readText()
            val body = Regex("""function tags\(\): array\s*\{(.*?)\n    }""", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
                ?: error("no tags() in ${file.name}")
            tags += quoted(body)
            // `array_keys(self::LAYOUTS)`: the constant's keys.
            for (ref in Regex("""self::(\w+)""").findAll(body)) {
                tags += Regex("""'(\w+)'\s*=>""").findAll(constArray(text, ref.groupValues[1])).map { it.groupValues[1] }
            }
        }
        assertEquals("built-in tags (builtins.json `elements` vs the compilers' tags())", tags, Builtins.elements.keys.toSortedSet())
    }

    /**
     * Every `checkAttributes(…, [list], styled: …)` call's list must be some built-in's attributes (and its styled
     * flag), and every built-in's attributes some call's list: a list that gained or lost a name matches nothing.
     * Comparing whole lists needs no map of which call checks which tag (`WindowDrag` is checked by StackCompiler).
     */
    fun testBuiltinAttributesMatchCompilers() {
        if (root == null) return
        val calls = mutableSetOf<Pair<Set<String>, Boolean>>()
        val elements = File(root, "src/Cli/Slint/Elements").listFiles()!!.filter {
            it.name.endsWith(".php") && it.name !in setOf("KitElementCompiler.php", "ChildComponentCompiler.php", "CompileContext.php")
        }
        for (file in elements) {
            for (m in Regex("""checkAttributes\(\$\w+,\s*\[([^\]]*)](\s*,\s*styled:\s*true)?""").findAll(file.readText())) {
                // rk-* attributes are the compiler's own (implicit stacks), never written in a template.
                calls += quoted(m.groupValues[1]).filter { !it.startsWith("rk-") }.toSet() to m.groupValues[2].isNotEmpty()
            }
        }
        val builtins = Builtins.elements.mapValues { (_, spec) -> (spec.props.keys + spec.events + spec.extraAttributes) to spec.styled }
        val unmatchedCalls = calls.filter { it !in builtins.values }
        val unmatchedTags = builtins.filterValues { it !in calls }
        assertTrue(
            "RageKit checks attribute lists no built-in has: $unmatchedCalls; built-ins whose list RageKit doesn't check: $unmatchedTags",
            unmatchedCalls.isEmpty() && unmatchedTags.isEmpty(),
        )
    }

    fun testKitCoreMatches() {
        if (root == null) return
        val core = quoted(constArray(php("src/Cli/Slint/Elements/KitElementCompiler.php"), "CORE"))
        assertEquals("builtins.json `kitCore` vs KitElementCompiler::CORE", core.toSortedSet(), Builtins.kitCore.toSortedSet())
    }

    fun testStylePropertiesMatch() {
        if (root == null) return
        val names = Regex("""(?m)^ {8}'(\w+)'\s*=>""").findAll(constArray(php("src/Cli/Slint/StyleProperties.php"), "ALL"))
            .map { it.groupValues[1] }.toSortedSet()
        assertEquals("style-properties.txt vs StyleProperties::ALL", names, StyleProperties.names.toSortedSet())
    }

    fun testBundledMaterialKitMatches() {
        if (root == null) return
        assertEquals("material-kit.yml vs kits/material/kit.yml", php("kits/material/kit.yml"), Resources.text("/ragekit/material-kit.yml"))
    }

    /** The data must target RageKit's latest release's minor version (patch releases only fix things). */
    fun testDataTargetsLatestRelease() {
        if (root == null) return
        val latest = Regex("""(?m)^## \[(\d+\.\d+\.\d+)]""").find(php("CHANGELOG.md"))?.groupValues?.get(1) ?: return
        assertFalse(
            "RageKit $latest is a newer minor version than the data (${Builtins.ragekitVersion}): check the data, then set builtins.json's ragekitVersion",
            RageKitVersion.isNewerMinor(latest, Builtins.ragekitVersion),
        )
    }
}
