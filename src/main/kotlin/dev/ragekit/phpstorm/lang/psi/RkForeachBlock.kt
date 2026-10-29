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

    private val declarations: List<RkVariableDecl> get() = findChildrenByClass(RkVariableDecl::class.java).toList()

    /** `$item` in both forms. */
    val itemVariable: RkVariableDecl? get() = declarations.lastOrNull()

    /** `$i` in `$items as $i => $item`. */
    val indexVariable: RkVariableDecl? get() = declarations.takeIf { it.size >= 2 }?.first()

    /** The `@endforeach` token (possibly inside an error element), if the block is closed. */
    val endDirective: PsiElement?
        get() = directChildTokens(this, RkTokenTypes.DIRECTIVE).lastOrNull { it.text == "@endforeach" }

    val subTags: List<RkTag> get() = childTags(this)
}
