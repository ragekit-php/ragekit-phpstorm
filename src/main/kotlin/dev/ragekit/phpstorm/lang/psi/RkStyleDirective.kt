package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode

/** `@style([...])` inside a start tag. */
class RkStyleDirective(node: ASTNode) : ASTWrapperPsiElement(node) {
    val expression: RkExpr? get() = findChildByClass(RkExpr::class.java)

    val array: RkArrayExpr? get() = expression as? RkArrayExpr
}
