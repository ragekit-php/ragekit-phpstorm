package dev.ragekit.phpstorm.inspections

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import dev.ragekit.phpstorm.lang.psi.RkFile
import dev.ragekit.phpstorm.lang.psi.RkTag
import dev.ragekit.phpstorm.model.ElementCatalogs
import dev.ragekit.phpstorm.php.OwnerKind
import dev.ragekit.phpstorm.php.RkPhp
import dev.ragekit.phpstorm.resolve.RkScope

/**
 * Tags `ragekit build` doesn't know (`unknown element <X>`, `kit k has no element <X>`) and the window-frame
 * elements outside a window's template. Silent when the catalog isn't confident (kit not found, RageKit version
 * unknown or newer than the bundled built-ins), for an undeclared prefix or unknown kit (`xmlns:p="k"` or a plain
 * `xmlns="k"`), for a name some app class may hold as a component whose parents can't be followed, and, for the
 * window-only rule, when the owner class is unknown.
 */
class RkElementInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RkFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element is RkTag) check(element, holder)
            }
        }
    }

    private fun check(tag: RkTag, holder: ProblemsHolder) {
        val nameElement = tag.nameElement ?: return
        val name = tag.name
        if (name.isEmpty() || tag.localName.isEmpty()) return
        val catalog = ElementCatalogs.forFile(holder.file)
        if (!catalog.checkElements) return
        val range = rangeIn(tag, nameElement)

        val prefix = tag.prefix
        // A prefixed tag, or an unprefixed one under `xmlns="kit"`: KitElementCompiler looks it up in that kit.
        val kit = catalog.kitOf(tag)
        if (prefix != null || kit != null) {
            if (kit == null) return
            val elements = catalog.kitsByName[kit] ?: return
            if (tag.localName !in elements) {
                holder.registerProblem(tag, range, "kit $kit has no element <${tag.localName}>",
                    *RkQuickFixes.changeTo(tag.localName, elements.keys, prefix?.let { "$it:" } ?: ""))
            }
            return
        }

        val spec = catalog.elements[name]
        if (spec == null) {
            // A class of that name whose hierarchy can't be followed may be a child component: unknown, not wrong.
            val rk = RkScope.rk(tag)
            if (rk != null && RkPhp.mayBeChildComponent(rk, name, tag.project)) return
            val inKit = catalog.kitsByName.values.any { name in it }
            val hint = if (inKit) " (kit elements need their prefix, e.g. <ui:$name>)" else ""
            val window = RkScope.owner(tag)?.kind == OwnerKind.WINDOW
            val candidates = catalog.elements.filterValues { !it.windowOnly || window }.keys
            holder.registerProblem(tag, range, "unknown element <$name>$hint", *RkQuickFixes.changeTo(name, candidates))
            return
        }
        if (spec.windowOnly) {
            val owner = RkScope.owner(tag) ?: return
            if (owner.kind != OwnerKind.WINDOW) {
                val shown = if (name == "Content") "<Content />" else "<$name>"
                holder.registerProblem(tag, range, "$shown is only allowed in a Window's template")
            }
        }
    }
}

/** [child]'s range relative to [parent]. */
internal fun rangeIn(parent: PsiElement, child: PsiElement): TextRange =
    TextRange(0, child.textLength).shiftRight(child.textRange.startOffset - parent.textRange.startOffset)
