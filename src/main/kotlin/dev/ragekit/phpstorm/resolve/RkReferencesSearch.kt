package dev.ragekit.phpstorm.resolve

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReference
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.SearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.util.Processor
import com.jetbrains.php.lang.psi.elements.Field
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.PhpNamedElement
import dev.ragekit.phpstorm.lang.RkFileType
import dev.ragekit.phpstorm.model.RkProject
import dev.ragekit.phpstorm.model.RkProjects
import dev.ragekit.phpstorm.php.RkPhp
import dev.ragekit.phpstorm.php.RkStyleKeys

/**
 * Finds template references to a PHP property, method, class constant or class (Find Usages and Rename). Only the
 * `.rk` files of the RageKit app(s) the target belongs to are searched (a `../shared` source belongs to every app
 * listing it), within the search's effective scope, and only files whose text mentions the name are parsed.
 *
 * A `STYLES` key is searched through its [RkStyleKeyTarget] (the PSI form PhpStorm gives Find Usages and Rename).
 */
class RkReferencesSearch : QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters>(true) {

    override fun processQuery(parameters: ReferencesSearch.SearchParameters, consumer: Processor<in PsiReference>) {
        val target = parameters.elementToSearch
        val words = words(target) ?: return
        // PHP method and class names are case-insensitive; property, constant and style names aren't.
        val ignoreCase = target !is Field && RkStyleKeys.targetOf(target) == null
        for (vf in templatesFor(target, parameters.effectiveSearchScope)) {
            val file = PsiManager.getInstance(target.project).findFile(vf) ?: continue
            if (!processFile(file, target, words, ignoreCase, consumer)) return
        }
    }

    companion object {
        /**
         * The `.rk` files in [scope] belonging to the app(s) whose sources hold [target]; empty for anything that
         * isn't an app's PHP property, method, constant or class.
         */
        fun templatesFor(target: PsiElement, scope: SearchScope): List<VirtualFile> {
            // Cheap checks first: the app scan below runs for every PHP rename and Find Usages.
            if (words(target) == null || !reachable(target)) return emptyList()
            if (scope is LocalSearchScope && scope.virtualFiles.none { it.fileType == RkFileType }) return emptyList()
            if (scope !is GlobalSearchScope && scope !is LocalSearchScope) return emptyList()
            val project = target.project
            if (projectYmls(project).isEmpty()) return emptyList()
            val roots = appsOf(target).map { it.root }.toSet()
            if (roots.isEmpty()) return emptyList()
            val candidates: Collection<VirtualFile> = when (scope) {
                is GlobalSearchScope -> FileTypeIndex.getFiles(RkFileType, scope)
                is LocalSearchScope -> scope.virtualFiles.filter { it.fileType == RkFileType }
                else -> emptyList()
            }
            return candidates.filter { RkProjects.forFile(project, it)?.root in roots }
        }

        /** Templates only reach public properties and methods (constants of any visibility, and classes). */
        private fun reachable(target: PsiElement): Boolean = when (target) {
            is Field -> target.isConstant || target.modifier.isPublic
            is Method -> target.access.isPublic
            else -> true
        }

        private val YMLS_KEY = Key.create<CachedValue<List<VirtualFile>>>("dev.ragekit.phpstorm.projectYmls")

        /** Every project.yml in the project, until files are added, removed or renamed. */
        private fun projectYmls(project: Project): List<VirtualFile> =
            CachedValuesManager.getManager(project).getCachedValue(project, YMLS_KEY, {
                CachedValueProvider.Result.create(
                    FilenameIndex.getVirtualFilesByName(RkProjects.PROJECT_YML, GlobalSearchScope.allScope(project)).toList(),
                    VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
                )
            }, false)

        /** The names a template writes for [target], or null when templates can't refer to it. */
        private fun words(target: PsiElement): List<String>? {
            RkStyleKeys.targetOf(target)?.let { return listOf(it.name) }
            val name = (target as? PhpNamedElement)?.name?.takeIf { it.isNotEmpty() } ?: return null
            return when (target) {
                // A constant is also an asset image, written in its template form (AssetRegistry::templateName).
                is Field -> if (target.isConstant) listOf(name, RkPhp.assetName(name)).distinct() else listOf(name)
                is Method, is PhpClass -> listOf(name)
                else -> null
            }
        }

        /**
         * Every app listing [target]'s file among its sources: usually its own app, but a folder outside the apps
         * (`../shared`), or another app's folder, can be listed by several.
         */
        private fun appsOf(target: PsiElement): List<RkProject> {
            val anchor = RkStyleKeys.targetOf(target)?.literal ?: target
            return projectYmls(target.project).filter { it.isValid }
                .mapNotNull { RkProjects.forFile(target.project, it) }
                .distinctBy { it.root }
                .filter { RkPhp.isInProject(anchor, it) }
        }

        /** Feeds [consumer] the references in [file] to [target] at each occurrence of one of [words]. */
        private fun processFile(
            file: PsiFile,
            target: PsiElement,
            words: List<String>,
            ignoreCase: Boolean,
            consumer: Processor<in PsiReference>,
        ): Boolean {
            val text = file.viewProvider.contents
            if (words.none { text.contains(it, ignoreCase) }) return true
            val seen = HashSet<PsiReference>()
            for (word in words) {
                var at = text.indexOf(word, 0, ignoreCase)
                while (at >= 0) {
                    for (reference in referencesAt(file, at, word.length)) {
                        if (seen.add(reference) && reference.isReferenceTo(target) && !consumer.process(reference)) return false
                    }
                    at = text.indexOf(word, at + word.length, ignoreCase)
                }
            }
            return true
        }

        /** The references whose name range is exactly [start, start + length) in [file]. */
        private fun referencesAt(file: PsiFile, start: Int, length: Int): List<PsiReference> {
            val out = mutableListOf<PsiReference>()
            var element: PsiElement? = file.findElementAt(start)
            while (element != null && element !is PsiFile) {
                val offset = element.textRange.startOffset
                for (reference in element.references) {
                    val range = reference.rangeInElement
                    if (offset + range.startOffset == start && range.length == length) out += reference
                }
                element = element.parent
            }
            return out
        }
    }
}
