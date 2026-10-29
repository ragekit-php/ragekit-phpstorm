package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes

/** `name="value"`. */
class RkAttribute(node: ASTNode) : ASTWrapperPsiElement(node) {
    val nameElement: PsiElement get() = findNotNullChildByType(RkTokenTypes.ATTR_NAME)

    override fun getName(): String = nameElement.text

    val value: RkAttributeValue? get() = findChildByClass(RkAttributeValue::class.java)

    /** The parsed handler of an `on[A-Z]…` attribute (`onClick="press('x')"`). */
    val handler: RkHandler? get() = value?.handler

    val tag: RkTag? get() = parent as? RkTag

    companion object {
        /** Attributes whose value is a handler expression (`onClick`, `onChange`, …). */
        fun isHandlerName(name: String): Boolean = name.length >= 3 && name.startsWith("on") && name[2] in 'A'..'Z'
    }
}
