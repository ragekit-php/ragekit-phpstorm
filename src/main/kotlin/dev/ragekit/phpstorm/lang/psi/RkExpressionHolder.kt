package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode

/** `{{ expression }}` in an attribute value or in text content. */
class RkExpressionHolder(node: ASTNode) : ASTWrapperPsiElement(node) {
    val expression: RkExpr? get() = findChildByClass(RkExpr::class.java)
}
