package dev.ragekit.phpstorm.inspections

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemHighlightType
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.intellij.psi.util.PsiTreeUtil
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.lang.psi.RkFile
import dev.ragekit.phpstorm.lang.psi.RkTag
import dev.ragekit.phpstorm.lang.psi.RkText
import dev.ragekit.phpstorm.model.ElementCatalogs

/**
 * Text content outside `<Text>` (`TemplateParser`: `text content isn't supported, use text="…" (found "…")`), and a
 * weak warning for a control directive that doesn't start its line: Rageblade only reads directives at the start of
 * a line, so `… @if (…)` is shown as plain text. Silent inside `<Text>` and inside an element the catalog doesn't know.
 */
class RkTextAndDirectiveInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RkFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                if (element is RkText) {
                    textContent(element, holder)
                    midLineDirectives(element, holder)
                }
            }
        }
    }

    private fun textContent(text: RkText, holder: ProblemsHolder) {
        val tag = PsiTreeUtil.getParentOfType(text, RkTag::class.java) ?: return
        if (tag.name == "Text") return
        if (ElementCatalogs.forFile(holder.file).find(tag) == null) return
        // The text as XML sees it: comments aren't text.
        val parts = generateSequence(text.firstChild) { it.nextSibling }
            .filter { it.node.elementType != RkTokenTypes.COMMENT }
            .toList()
        val content = parts.joinToString("") { it.text }.trim()
        if (content.isEmpty()) return
        val first = parts.first { it.text.isNotBlank() }
        val last = parts.last { it.text.isNotBlank() }
        val base = text.textRange.startOffset
        val start = first.textRange.startOffset + (first.text.length - first.text.trimStart().length) - base
        val end = last.textRange.endOffset - (last.text.length - last.text.trimEnd().length) - base
        holder.registerProblem(text, TextRange(start, end), "text content isn't supported, use text=\"…\" (found \"$content\")")
    }

    private fun midLineDirectives(text: RkText, holder: ProblemsHolder) {
        val base = text.textRange.startOffset
        var child = text.firstChild
        while (child != null) {
            if (child.node.elementType == RkTokenTypes.TEXT) {
                for (match in DIRECTIVE.findAll(child.text)) {
                    val word = match.groups[1]!!
                    val start = child.textRange.startOffset - base + word.range.first
                    holder.registerProblem(text, "${word.value} here is plain text: directives must start a line",
                        ProblemHighlightType.WEAK_WARNING, TextRange(start, start + word.value.length))
                }
            }
            child = child.nextSibling
        }
    }

    private companion object {
        val DIRECTIVE = Regex("""(?<![\w@])(@(?:foreach|endforeach|if|elseif|else|endif))\b""")
    }
}
