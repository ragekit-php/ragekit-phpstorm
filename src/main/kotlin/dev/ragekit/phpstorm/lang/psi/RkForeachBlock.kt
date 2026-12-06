package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes

/** `@foreach ($items as $item) … @endforeach` or `@foreach ($items as $i => $item)`. */
class RkForeachBlock(node: ASTNode) : ASTWrapperPsiElement(node) {
    /** The `@foreach` token. */
    val directive: PsiElement get() = childToken(this, RkTokenTypes.DIRECTIVE) ?: firstChild

    val source: RkExpr? get() = findChildByClass(RkExpr::class.java)

    /** The `=>` of `$i => $item`, if typed. */
    private val arrow: PsiElement? get() = childToken(this, RkTokenTypes.FAT_ARROW)

    private fun declarations(afterArrow: Boolean): List<RkVariableDecl> {
        val arrowOffset = arrow?.textRange?.startOffset ?: return if (afterArrow) findChildrenByClass(RkVariableDecl::class.java).toList() else emptyList()
        return findChildrenByClass(RkVariableDecl::class.java).filter { (it.textRange.startOffset > arrowOffset) == afterArrow }
    }

    /** `$item` in both forms: the variable after `=>`, or the only one without `=>` (null while `$i =>` is half-typed). */
    val itemVariable: RkVariableDecl? get() = declarations(afterArrow = true).firstOrNull()

    /** `$i` in `$items as $i => $item` (the variable before `=>`). */
    val indexVariable: RkVariableDecl? get() = declarations(afterArrow = false).firstOrNull()

    /** The `@endforeach` token (possibly inside an error element), if the block is closed. */
    val endDirective: PsiElement?
        get() = directChildTokens(this, RkTokenTypes.DIRECTIVE).lastOrNull { it.text == "@endforeach" }

    val subTags: List<RkTag> get() = childTags(this)
}
