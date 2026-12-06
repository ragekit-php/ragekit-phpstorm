package dev.ragekit.phpstorm.inspections

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import dev.ragekit.phpstorm.lang.psi.RkAttribute
import dev.ragekit.phpstorm.lang.psi.RkFile
import dev.ragekit.phpstorm.model.ElementCatalogs
import dev.ragekit.phpstorm.model.ElementSource
import dev.ragekit.phpstorm.php.RkPhp
import dev.ragekit.phpstorm.resolve.RkScope

/**
 * Attributes an element doesn't take (`UnknownAttribute`: `<X> has no attribute 'y' (allowed: …)`) and enum values
 * outside their list (`ValueCompiler::value`: `variant="z" must be one of: …`). Silent when the catalog isn't
 * confident, the element is unknown (or an ambiguous child component), for `xmlns:*`, the older `each=`/`when=`
 * (RageKit only hints), the internal `rk-style`, and for dynamic values (`{{ }}`/`{name}`).
 */
class RkAttributeInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RkFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element is RkAttribute) check(element, holder)
            }
        }
    }

    private fun check(attribute: RkAttribute, holder: ProblemsHolder) {
        val name = attribute.name
        if (name.isEmpty() || name == "xmlns" || name.startsWith("xmlns:")) return
        val tag = attribute.tag ?: return
        val catalog = ElementCatalogs.forFile(holder.file)
        if (!catalog.checkElements) return
        val spec = catalog.find(tag) ?: return
        if (spec.source == ElementSource.COMPONENT) {
            val rk = RkScope.rk(tag) ?: return
            if (tag.localName in RkPhp.ambiguousChildNames(rk, tag.project)) return
        }

        if (name !in ALWAYS_ACCEPTED && name !in spec.allowedAttributes()) {
            val allowed = (spec.props.keys + spec.events + spec.extraAttributes).distinct()
            holder.registerProblem(attribute, rangeIn(attribute, attribute.nameElement),
                "<${tag.localName}> has no attribute '$name' (allowed: ${allowed.joinToString(", ")})",
                *RkQuickFixes.changeTo(name, spec.allowedAttributes() - tag.attributes.map { it.name }.toSet()))
            return
        }

        val enum = spec.props[name]?.enumValues.orEmpty()
        if (enum.isEmpty()) return
        val value = attribute.value ?: return
        val raw = value.literalText
        if ('{' in raw || raw in enum) return
        val message = if (spec.source == ElementSource.BUILTIN && tag.localName == "MenuItem" && name == "variant") {
            "<MenuItem variant=\"$raw\">: variant is default or destructive"
        } else {
            "$name=\"$raw\" must be one of: ${enum.joinToString(", ")}"
        }
        val range = value.valueRange.takeIf { !it.isEmpty } ?: rangeIn(value, value)
        holder.registerProblem(value, range, message, *RkQuickFixes.changeTo(raw, enum))
    }

    private companion object {
        /** Older `each=`/`when=` (still built, with a hint) and what `@style` compiles to. */
        val ALWAYS_ACCEPTED = setOf("each", "when", "rk-style")
    }
}
