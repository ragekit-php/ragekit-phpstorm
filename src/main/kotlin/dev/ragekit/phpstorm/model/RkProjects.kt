package dev.ragekit.phpstorm.model

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiManager
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager

object RkProjects {
    const val PROJECT_YML = "project.yml"
    const val DEFAULT_KIT = "material"
    private const val RAGEKIT_PACKAGE = "ragekit/ragekit"

    private val KEY = Key.create<CachedValue<RkProject?>>("dev.ragekit.phpstorm.rkProject")

    /** The nearest `project.yml` at or above [file]'s folder. */
    fun projectYml(file: VirtualFile): VirtualFile? {
        var dir: VirtualFile? = if (file.isDirectory) file else file.parent
        while (dir != null) {
            dir.findChild(PROJECT_YML)?.takeIf { !it.isDirectory }?.let { return it }
            dir = dir.parent
        }
        return null
    }

    /** The app [file] belongs to; null without a project.yml above it or when that project.yml is malformed. */
    fun forFile(project: Project, file: VirtualFile): RkProject? {
        val yml = projectYml(file) ?: return null
        val psi = PsiManager.getInstance(project).findFile(yml) ?: return load(yml, KitLoader.readText(yml))
        return CachedValuesManager.getCachedValue(psi, KEY) {
            // Structure changes cover sources and vendor/ appearing or going away.
            // Only `psi` may be used here: the provider is kept with the cached value after the first call.
            CachedValueProvider.Result.create(psi.virtualFile?.let { load(it, psi.text) }, psi, VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS)
        }
    }

    private fun load(yml: VirtualFile, text: String?): RkProject? {
        if (text == null) return null
        val root = yml.parent ?: return null
        // Project::load: an empty project.yml is fine (all defaults); anything but a map is malformed.
        val config: Map<*, *> = if (text.isBlank()) emptyMap<Any, Any>() else KitLoader.parseYaml(text) as? Map<*, *> ?: return null
        val sources = (config["sources"] as? List<*>).orEmpty().mapNotNull { entry ->
            entry?.toString()?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }?.let { root.findFileByRelativePath(it) }
        }
        val kit = ((config["ragekit"] as? Map<*, *>)?.get("kit"))?.toString()?.takeIf { it.isNotEmpty() } ?: DEFAULT_KIT
        return RkProject(root, sources, kit, rageKitRoot(root))
    }

    private fun rageKitRoot(root: VirtualFile): VirtualFile? {
        root.findFileByRelativePath("vendor/ragekit/ragekit")?.takeIf { it.isDirectory }?.let { return it }
        var dir: VirtualFile? = root
        while (dir != null) {
            if (KitLoader.readMap(dir.findChild("composer.json"))?.get("name") == RAGEKIT_PACKAGE) return dir
            dir = dir.parent
        }
        return null
    }
}
