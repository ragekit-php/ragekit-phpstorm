package dev.ragekit.phpstorm.model

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import dev.ragekit.phpstorm.php.RkPhp

object ElementCatalogs {
    /**
     * The template's child components by tag (`RkPhp.childComponents` as element specs). Cached itself, per app
     * until PHP or the file tree changes: it runs whenever PSI changed since the template's catalog was last built.
     */
    @Volatile
    internal var componentProvider: (PsiFile) -> Map<String, ElementSpec> = { RkPhp.componentSpecs(it) }

    private val CATALOG_KEY = Key.create<CachedValue<ElementCatalog>>("dev.ragekit.phpstorm.elementCatalog")
    private val KITS_KEY = Key.create<CachedValue<KitPart>>("dev.ragekit.phpstorm.kitPart")

    /** What tags [file] may use: kit part cached per project.yml, plus child components (PSI-dependent). */
    fun forFile(file: PsiFile): ElementCatalog {
        val original = file.originalFile
        return CachedValuesManager.getCachedValue(original, CATALOG_KEY) {
            val kits = kitPart(original)
            val elements = LinkedHashMap(kits.kitElements)
            // ElementDispatcher: built-ins first, then child components, then kit elements.
            elements.putAll(componentProvider(original))
            elements.putAll(kits.builtins)
            CachedValueProvider.Result.create(
                ElementCatalog(elements, kits.kitsByName, kits.checkElements),
                *kits.dependencies, PsiModificationTracker.MODIFICATION_COUNT,
            )
        }
    }

    /** Everything that doesn't depend on the app's PHP: kits, version, confidence. */
    private class KitPart(
        val kitElements: Map<String, ElementSpec>,
        /** [Builtins.elements] with the kit-dependent parts filled in from [kitElements]. */
        val builtins: Map<String, ElementSpec>,
        val kitsByName: Map<String, Map<String, ElementSpec>>,
        val checkElements: Boolean,
        val dependencies: Array<Any>,
    )

    private fun kitPart(file: PsiFile): KitPart {
        val project = file.project
        val vf = file.virtualFile ?: return noProject()
        val ymlFile = RkProjects.projectYml(vf) ?: return noProject()
        val yml = PsiManager.getInstance(project).findFile(ymlFile)
            ?: return RkProjects.forFile(project, vf)?.let { build(project, it) } ?: noProject()
        // The provider is stored with the cached value on first use, so it may only rely on `yml`, never on locals.
        return CachedValuesManager.getCachedValue(yml, KITS_KEY) {
            val rk = yml.virtualFile?.let { RkProjects.forFile(yml.project, it) }
            val part = if (rk == null) noProject() else build(yml.project, rk)
            CachedValueProvider.Result.create(part, yml, *part.dependencies)
        }
    }

    private fun noProject(): KitPart {
        val material = KitLoader.bundledMaterial
        val core = core(material, material)
        return KitPart(core, builtinsFor(core), mapOf(material.name to material.elements), false,
            arrayOf(VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS))
    }

    private fun build(project: Project, rk: RkProject): KitPart {
        val psiManager = PsiManager.getInstance(project)
        val dependencies = mutableListOf<Any>(VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS)
        fun track(file: VirtualFile?) {
            if (file != null) dependencies += psiManager.findFile(file) ?: file
        }

        val kits = LinkedHashMap<String, RkKit>()
        for (file in KitLoader.discover(rk)) {
            track(file)
            val kit = KitLoader.load(KitLoader.readText(file) ?: continue, file) ?: continue
            kits[kit.name] = kit
        }
        track(RageKitVersion.installedJson(rk))
        track(RageKitVersion.changelog(rk))

        val material = kits[RkProjects.DEFAULT_KIT] ?: KitLoader.bundledMaterial
        val main = kits[rk.kitName]
        val version = RageKitVersion.installed(rk)
        val tooNew = version != null && RageKitVersion.isNewerMinor(version, Builtins.ragekitVersion)
        val byName = LinkedHashMap<String, Map<String, ElementSpec>>()
        kits.forEach { (name, kit) -> byName[name] = kit.elements }
        byName.putIfAbsent(material.name, material.elements)
        val core = core(main ?: material, material)
        // Unknown is not wrong: without an established version the builtins may not match what `ragekit build` does.
        val confident = main != null && version != null && !tooNew
        return KitPart(core, builtinsFor(core), byName, confident, dependencies.toTypedArray())
    }

    /**
     * DropdownMenuCompiler checks `variant` against the core kit's DropdownMenu spec (active kit, else Material),
     * so its enum comes from [core] rather than builtins.json.
     */
    private fun builtinsFor(core: Map<String, ElementSpec>): Map<String, ElementSpec> {
        val builtins = LinkedHashMap(Builtins.elements)
        val dropdown = builtins["DropdownMenu"] ?: return builtins
        val variant = dropdown.props["variant"] ?: return builtins
        val enum = core["DropdownMenu"]?.props?.get("variant")?.enumValues.orEmpty()
        builtins["DropdownMenu"] = dropdown.copy(props = dropdown.props + ("variant" to variant.copy(enumValues = enum)))
        return builtins
    }

    /** Unprefixed kit elements: the core ones of [main], then Material's for what [main] lacks (`CompileContext::coreSpec`). */
    private fun core(main: RkKit, material: RkKit): Map<String, ElementSpec> {
        val elements = LinkedHashMap<String, ElementSpec>()
        for (kit in listOf(main, material)) {
            for ((tag, spec) in kit.elements) if (tag in Builtins.kitCore) elements.putIfAbsent(tag, spec)
        }
        return elements
    }
}
