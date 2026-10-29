package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes

/** `@if (…) … @elseif (…) … @else … @endif`. */
class RkIfBlock(node: ASTNode) : ASTWrapperPsiElement(node) {
    val branches: List<RkBranch> get() = findChildrenByClass(RkBranch::class.java).toList()

    /** The `@endif` token (possibly inside an error element), if the block is closed. */
    val endDirective: PsiElement? get() = directChildTokens(this, RkTokenTypes.DIRECTIVE).lastOrNull { it.text == "@endif" }
}
