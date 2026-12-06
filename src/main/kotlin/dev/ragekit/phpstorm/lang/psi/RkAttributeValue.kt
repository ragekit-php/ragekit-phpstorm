package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiReference
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.resolve.RkReferences

/** `"…"` including its quotes; holds `ATTR_TEXT` and `{{ }}` holders, or one [RkHandler]. */
class RkAttributeValue(node: ASTNode) : ASTWrapperPsiElement(node) {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    /** The range of the value without its quotes, relative to this element. */
    val valueRange: TextRange
        get() {
            val text = text
            val start = if (firstChild?.node?.elementType == RkTokenTypes.QUOTE) 1 else 0
            val last = lastChild
            val end = if (last != null && last != firstChild && last.node.elementType == RkTokenTypes.QUOTE) text.length - 1 else text.length
            return TextRange(start, maxOf(start, end))
        }

    /** The value without its quotes, as written. */
    val literalText: String get() = valueRange.substring(text)

    val expressions: List<RkExpressionHolder> get() = findChildrenByClass(RkExpressionHolder::class.java).toList()

    val handler: RkHandler? get() = findChildByClass(RkHandler::class.java)
}
