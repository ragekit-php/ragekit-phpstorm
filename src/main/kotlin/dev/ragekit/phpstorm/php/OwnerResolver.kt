package dev.ragekit.phpstorm.php

import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression
import dev.ragekit.phpstorm.model.RkProject
import dev.ragekit.phpstorm.model.RkProjects

enum class OwnerKind { SCREEN, WINDOW, COMPONENT }

/** The PHP class a template belongs to: its members are what the template may refer to. */
data class TemplateOwner(val phpClass: PhpClass, val kind: OwnerKind)

/** What a component's `static template()` says, as introspect.php reads it. */
internal sealed interface DeclaredTemplate {
    /** `return '<path>';` (a non-empty plain literal). */
    data class Literal(val literal: StringLiteralExpression, val path: String) : DeclaredTemplate

    /** No template() of the app's own, or it returns `''`: the `templates/<path under the source folder>.rk` convention. */
    data object None : DeclaredTemplate

    /** Anything else (concatenation, a constant, several statements): unknown without running PHP. */
    data object Computed : DeclaredTemplate
}

/**
 * Template ↔ owner class, as RageKit decides it (introspect.php `describe`/`defaultTemplate`): a concrete
 * Component subclass in the template's app whose `template()` literal points at the file, else the one whose
 * source path matches by convention. None or several: null (unknown is not wrong).
 */
object OwnerResolver {

    /** The class [file] (a `.rk` template) belongs to; null when there is none or more than one. */
    fun ownerOf(file: PsiFile): TemplateOwner? {
        val vf = file.originalFile.virtualFile ?: return null
        val rk = RkProjects.forFile(file.project, vf) ?: return null
        return RkPhp.appClasses(rk, file.project)?.owners?.get(vf)
    }

    /** The template [phpClass] compiles with (its `template()` literal, else the convention); null when unknown or missing. */
    fun templateOf(phpClass: PhpClass): PsiFile? {
        if (phpClass.isInterface || phpClass.isTrait) return null
        // Cheapest first (the gutter asks for every PHP class): outside any app there is nothing to walk.
        val rk = RkPhp.rkOf(phpClass) ?: return null
        if (!RkPhp.isInProject(phpClass, rk) || !RkPhp.isSubclassOf(phpClass, RkPhp.COMPONENT)) return null
        val file = when (val declared = declaredTemplate(phpClass)) {
            is DeclaredTemplate.Literal -> RkPhp.resolvePath(declared.path, rk)
            DeclaredTemplate.None -> conventionalTemplate(phpClass, rk)
            DeclaredTemplate.Computed -> null
        } ?: return null
        if (file.isDirectory) return null
        return PsiManager.getInstance(phpClass.project).findFile(file)
    }

    /** The literal in `return '…';` of [phpClass]'s own or inherited static `template()`. */
    fun templatePathLiteral(phpClass: PhpClass): StringLiteralExpression? =
        (declaredTemplate(phpClass) as? DeclaredTemplate.Literal)?.literal

    internal fun declaredTemplate(phpClass: PhpClass): DeclaredTemplate {
        val method = RkPhp.staticMethod(phpClass, "template") ?: return DeclaredTemplate.None
        val literal = RkPhp.singleReturnValue(method) as? StringLiteralExpression ?: return DeclaredTemplate.Computed
        if (!RkPhp.plain(literal)) return DeclaredTemplate.Computed
        val path = literal.contents
        return if (path.isEmpty()) DeclaredTemplate.None else DeclaredTemplate.Literal(literal, path)
    }

    /** `<rk.root>/templates/<path of the class file under the source folder holding it, .php → .rk>`, if it exists. */
    internal fun conventionalTemplate(phpClass: PhpClass, rk: RkProject): VirtualFile? {
        val vf = phpClass.containingFile?.originalFile?.virtualFile ?: return null
        if (!vf.name.endsWith(".php")) return null
        for (source in rk.sources) {
            if (!source.isDirectory || !VfsUtilCore.isAncestor(source, vf, true)) continue
            val relative = VfsUtilCore.getRelativePath(vf, source) ?: continue
            return rk.root.findFileByRelativePath("templates/" + relative.removeSuffix(".php") + ".rk")?.takeIf { !it.isDirectory }
        }
        return null
    }
}
