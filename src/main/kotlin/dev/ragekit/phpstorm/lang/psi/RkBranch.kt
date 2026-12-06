package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes

/** One branch of an [RkIfBlock]: its directive, its condition and its content. */
class RkBranch(node: ASTNode) : ASTWrapperPsiElement(node) {
    /** The `@if` / `@elseif` / `@else` token. */
    val directive: PsiElement get() = childToken(this, RkTokenTypes.DIRECTIVE) ?: firstChild

    /** `if`, `elseif` or `else`. */
    val kind: String get() = directive.text.removePrefix("@")

    val condition: RkExpr? get() = findChildByClass(RkExpr::class.java)

    val subTags: List<RkTag> get() = childTags(this)
}
