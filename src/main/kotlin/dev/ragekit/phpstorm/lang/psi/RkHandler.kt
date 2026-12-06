package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode

/**
 * The value of an `on[A-Z]…` attribute. A bare method name (`increment`) is an [RkCallExpr] with
 * `hasParens = false`; `press('x')`, `$store->session->signIn($name)`, `$context->refresh()` parse as usual.
 */
class RkHandler(node: ASTNode) : ASTWrapperPsiElement(node) {
    val expression: RkExpr? get() = findChildByClass(RkExpr::class.java)
}
