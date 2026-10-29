package dev.ragekit.phpstorm.editor

import com.intellij.codeInsight.highlighting.HighlightUsagesHandlerBase
import com.intellij.codeInsight.highlighting.HighlightUsagesHandlerFactoryBase
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.lang.psi.RkBranch
import dev.ragekit.phpstorm.lang.psi.RkForeachBlock
import dev.ragekit.phpstorm.lang.psi.RkIfBlock
import dev.ragekit.phpstorm.lang.psi.RkTag

/** Highlights the matching parts of a directive block (`@if`/`@else`/`@endif`) or tag (open and close names). */
class RkPairHighlighterFactory : HighlightUsagesHandlerFactoryBase() {
    override fun createHighlightUsagesHandler(editor: Editor, file: PsiFile, target: PsiElement): HighlightUsagesHandlerBase<*>? {
        val type = target.node?.elementType
        val group = when (type) {
            RkTokenTypes.DIRECTIVE -> directiveGroup(target)
            RkTokenTypes.TAG_NAME -> (target.parent as? RkTag)?.let { listOfNotNull(it.nameElement, it.endNameElement) }
            else -> null
        } ?: return null
        if (group.size < 2) return null
        return object : HighlightUsagesHandlerBase<PsiElement>(editor, file) {
            override fun getTargets(): List<PsiElement> = listOf(target)
            override fun selectTargets(targets: List<PsiElement>, selectionConsumer: com.intellij.util.Consumer<in List<PsiElement>>) =
                selectionConsumer.consume(targets)

            override fun computeUsages(targets: List<PsiElement>) {
                for (element in group) addOccurrence(element)
            }
        }
    }

    private fun directiveGroup(token: PsiElement): List<PsiElement>? {
        val owner = PsiTreeUtil.findFirstParent(token, true) { it is RkBranch || it is RkForeachBlock || it is RkIfBlock }
        return when (owner) {
            is RkBranch -> (owner.parent as? RkIfBlock)?.let { block -> block.branches.map { it.directive } + listOfNotNull(block.endDirective) }
            is RkIfBlock -> owner.branches.map { it.directive } + listOfNotNull(owner.endDirective)
            is RkForeachBlock -> listOfNotNull(owner.directive, owner.endDirective)
            else -> null
        }
    }
}
