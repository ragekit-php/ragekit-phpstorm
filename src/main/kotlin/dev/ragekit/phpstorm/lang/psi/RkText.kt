package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode

/** A run of text content and `{{ }}` holders inside an element (`<Text>Hello {{ $name }}</Text>`). */
class RkText(node: ASTNode) : ASTWrapperPsiElement(node) {
    val expressions: List<RkExpressionHolder> get() = findChildrenByClass(RkExpressionHolder::class.java).toList()
}
