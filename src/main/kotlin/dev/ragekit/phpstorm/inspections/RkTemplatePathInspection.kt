package dev.ragekit.phpstorm.inspections

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElementVisitor
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression
import com.jetbrains.php.lang.psi.visitors.PhpElementVisitor
import dev.ragekit.phpstorm.php.RkPhp

/**
 * A component's `template()` literal naming a file that doesn't exist (`SlintCompiler`:
 * `X::template() points to templates/Y.rk, which doesn't exist`), with a fix creating it. Only a concrete
 * Component subclass in a RageKit app, checked on its own `template()` returning one plain literal; a computed
 * path or a class outside any app is never flagged.
 */
class RkTemplatePathInspection : LocalInspectionTool() {
    override fun getShortName(): String = SHORT_NAME

    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor = object : PhpElementVisitor() {
        override fun visitPhpClass(cls: PhpClass) {
            if (cls.isAbstract || cls.isInterface || cls.isTrait) return
            val method = cls.ownMethods.firstOrNull { it.isStatic && it.name.equals("template", ignoreCase = true) } ?: return
            val literal = RkPhp.singleReturnValue(method) as? StringLiteralExpression ?: return
            if (!RkPhp.plain(literal)) return
            val path = literal.contents
            if (path.isEmpty() || RkPhp.isAbsolutePath(path)) return
            if (!RkPhp.isSubclassOf(cls, RkPhp.COMPONENT)) return
            val rk = RkPhp.rkOf(cls) ?: return
            if (!RkPhp.isInProject(cls, rk)) return
            if (RkPhp.resolvePath(path, rk) != null) return
            holder.registerProblem(literal, ElementManipulators.getValueTextRange(literal),
                "${cls.name}::template() points to $path, which doesn't exist", CreateTemplateFix(path))
        }
    }

    companion object {
        const val SHORT_NAME = "RkTemplatePath"
    }
}
