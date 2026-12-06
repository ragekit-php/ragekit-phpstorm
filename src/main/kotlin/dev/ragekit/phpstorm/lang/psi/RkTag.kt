package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.util.PsiTreeUtil
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.resolve.RkReferences

/** `<Name attr="…">…</Name>` or `<Name … />`. */
class RkTag(node: ASTNode) : ASTWrapperPsiElement(node) {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    /** The start tag's `TAG_NAME` token. */
    val nameElement: PsiElement? get() = findChildByType(RkTokenTypes.TAG_NAME)

    /** The full name, prefix included (`ui:ImageButton`); empty while not typed yet. */
    override fun getName(): String = nameElement?.text ?: ""

    val prefix: String? get() = name.indexOf(':').takeIf { it >= 0 }?.let { name.substring(0, it) }

    val localName: String get() = name.substringAfter(':')

    /** The end tag's `TAG_NAME` token (`</Name>`), if there is one. */
    val endNameElement: PsiElement?
        get() {
            val endOpen = findChildByType<PsiElement>(RkTokenTypes.END_TAG_OPEN) ?: return null
            val next = PsiTreeUtil.skipWhitespacesAndCommentsForward(endOpen) ?: return null
            return next.takeIf { it.node.elementType == RkTokenTypes.TAG_NAME }
        }

    val attributes: List<RkAttribute> get() = findChildrenByClass(RkAttribute::class.java).toList()

    fun attribute(name: String): RkAttribute? = attributes.firstOrNull { it.name == name }

    /** Tags nested directly or through @if/@foreach blocks (not grandchildren). */
    val subTags: List<RkTag> get() = childTags(this)

    val styleDirective: RkStyleDirective? get() = findChildByClass(RkStyleDirective::class.java)

    /** The enclosing tag, looking through directive blocks. */
    val parentTag: RkTag? get() = PsiTreeUtil.getParentOfType(this, RkTag::class.java, true)

    /** Whether the start tag ends with `/>`. */
    val isEmpty: Boolean get() = findChildByType<PsiElement>(RkTokenTypes.EMPTY_TAG_CLOSE) != null
}
