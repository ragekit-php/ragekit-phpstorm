package dev.ragekit.phpstorm.model

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings

/** Reads kit.yml files (mirrors `Kit::load`, `ElementSpec::fromArray`, `PropSpec::fromYaml`) and finds them (`KitRegistry::discover`). */
object KitLoader {
    /** Parses YAML (or JSON); null when it is malformed. Never throws. */
    fun parseYaml(text: String): Any? = try {
        Load(LoadSettings.builder().build()).loadFromString(text)
    } catch (e: Exception) {
        null
    }

    /** The file's text, including unsaved editor changes; null when it can't be read. */
    fun readText(file: VirtualFile): String? = try {
        FileDocumentManager.getInstance().getCachedDocument(file)?.text ?: VfsUtilCore.loadText(file)
    } catch (e: Exception) {
        null
    }

    /** Reads a JSON/YAML file into a map; null when missing, unreadable or not a map. */
    fun readMap(file: VirtualFile?): Map<*, *>? {
        if (file == null || file.isDirectory || !file.isValid) return null
        return parseYaml(readText(file) ?: return null) as? Map<*, *>
    }

    /** A kit from kit.yml text (read from [file], if any); null when malformed or without a `name:`. */
    fun load(text: String, file: VirtualFile? = null): RkKit? {
        val raw = parseYaml(text) as? Map<*, *> ?: return null
        val name = raw["name"]?.toString()?.takeIf { it.isNotEmpty() } ?: return null
        val elements = (raw["elements"] as? Map<*, *>).orEmpty().entries.mapNotNull { (tag, spec) ->
            element(tag.toString(), spec as? Map<*, *> ?: return@mapNotNull null, file)
        }.associateBy { it.name }
        return RkKit(name, elements)
    }

    /** Kit.yml files the app sees: RageKit's `kits/<kit>/kit.yml`, the app's `kits/<kit>/kit.yml`, Composer packages with `extra.ragekit.kit`. */
    fun discover(rk: RkProject): List<VirtualFile> {
        val files = mutableListOf<VirtualFile>()
        for (dir in listOfNotNull(rk.rageKitRoot?.findChild("kits"), rk.root.findChild("kits"))) {
            if (!dir.isDirectory) continue
            dir.children.sortedBy { it.name }.mapNotNullTo(files) { it.findChild("kit.yml")?.takeIf { f -> !f.isDirectory } }
        }
        val composer = rk.root.findFileByRelativePath("vendor/composer")
        for (pkg in installedPackages(composer?.findChild("installed.json"))) {
            val kit = ((pkg["extra"] as? Map<*, *>)?.get("ragekit") as? Map<*, *>)?.get("kit") as? String ?: continue
            val installPath = pkg["install-path"] as? String ?: continue
            composer?.findFileByRelativePath("$installPath/$kit")?.takeIf { !it.isDirectory }?.let { files += it }
        }
        return files.distinct()
    }

    /** The packages of a Composer `installed.json` (Composer 2 `{"packages": […]}` or Composer 1 `[…]`). */
    fun installedPackages(installed: VirtualFile?): List<Map<*, *>> {
        if (installed == null || installed.isDirectory || !installed.isValid) return emptyList()
        val data = parseYaml(readText(installed) ?: return emptyList())
        val packages = (data as? Map<*, *>)?.get("packages") ?: data
        return (packages as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
    }

    /** RageKit's default kit, bundled for when none is on disk. */
    val bundledMaterial: RkKit by lazy { load(Resources.text("/ragekit/material-kit.yml")) ?: error("bad material-kit.yml") }

    private fun element(tag: String, raw: Map<*, *>, file: VirtualFile?): ElementSpec? {
        if (raw["component"] == null) return null
        val props = (raw["props"] as? Map<*, *>).orEmpty().entries.mapNotNull { (key, value) -> prop(key.toString(), value) }
            .associateBy { it.name }
        val events = (raw["events"] as? Map<*, *>).orEmpty().keys.map { it.toString() }.toSet()
        val extra = buildSet {
            addAll(listOf("grow", "when", "each"))
            // KitElementCompiler: fallback only when the `source` prop is an image; ref only with `focus:`.
            if (props["source"]?.type == "image") add("fallback")
            if (raw["focus"] != null) add("ref")
        }
        return ElementSpec(
            name = tag,
            props = props,
            events = events,
            children = raw["children"] == true,
            styled = true,
            extraAttributes = extra,
            windowOnly = false,
            source = ElementSource.KIT,
            definedIn = file,
        )
    }

    private fun prop(name: String, raw: Any?): PropSpec? = when (raw) {
        is String -> PropSpec(name, raw, emptyList(), twoWay = false)
        is Map<*, *> -> PropSpec(
            name,
            raw["type"]?.toString() ?: "string",
            when (val e = raw["enum"]) {
                null -> emptyList()
                is List<*> -> e.map { it.toString() }
                else -> listOf(e.toString())
            },
            twoWay = raw["twoWay"] != null,
        )
        else -> null
    }
}
