package dev.ragekit.phpstorm.lang.parser

import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import dev.ragekit.phpstorm.lang.RkLanguage
import dev.ragekit.phpstorm.lang.psi.*

class RkElementType(debugName: String) : IElementType(debugName, RkLanguage)

object RkElementTypes {
    @JvmField val FILE = IFileElementType(RkLanguage)

    // Markup and Rageblade blocks
    @JvmField val TAG = RkElementType("TAG")
    @JvmField val ATTRIBUTE = RkElementType("ATTRIBUTE")
    @JvmField val ATTRIBUTE_VALUE = RkElementType("ATTRIBUTE_VALUE")
    @JvmField val EXPRESSION_HOLDER = RkElementType("EXPRESSION_HOLDER")
    @JvmField val HANDLER = RkElementType("HANDLER")
    @JvmField val STYLE_DIRECTIVE = RkElementType("STYLE_DIRECTIVE")
    @JvmField val IF_BLOCK = RkElementType("IF_BLOCK")
    @JvmField val BRANCH = RkElementType("BRANCH")
    @JvmField val FOREACH_BLOCK = RkElementType("FOREACH_BLOCK")
    @JvmField val VARIABLE_DECL = RkElementType("VARIABLE_DECL")
    @JvmField val TEXT = RkElementType("TEXT")

    // Expressions
    @JvmField val VARIABLE_EXPR = RkElementType("VARIABLE_EXPR")
    @JvmField val MEMBER_EXPR = RkElementType("MEMBER_EXPR")
    @JvmField val STORE_EXPR = RkElementType("STORE_EXPR")
    @JvmField val ASSETS_EXPR = RkElementType("ASSETS_EXPR")
    @JvmField val CALL_EXPR = RkElementType("CALL_EXPR")
    @JvmField val CONST_EXPR = RkElementType("CONST_EXPR")
    @JvmField val LITERAL_EXPR = RkElementType("LITERAL_EXPR")
    @JvmField val BINARY_EXPR = RkElementType("BINARY_EXPR")
    @JvmField val UNARY_EXPR = RkElementType("UNARY_EXPR")
    @JvmField val TERNARY_EXPR = RkElementType("TERNARY_EXPR")
    @JvmField val PAREN_EXPR = RkElementType("PAREN_EXPR")
    @JvmField val ARRAY_EXPR = RkElementType("ARRAY_EXPR")
    @JvmField val ARRAY_ITEM = RkElementType("ARRAY_ITEM")
    @JvmField val ARGUMENT_LIST = RkElementType("ARGUMENT_LIST")

    fun createElement(node: ASTNode): PsiElement = when (node.elementType) {
        TAG -> RkTag(node)
        ATTRIBUTE -> RkAttribute(node)
        ATTRIBUTE_VALUE -> RkAttributeValue(node)
        EXPRESSION_HOLDER -> RkExpressionHolder(node)
        HANDLER -> RkHandler(node)
        STYLE_DIRECTIVE -> RkStyleDirective(node)
        IF_BLOCK -> RkIfBlock(node)
        BRANCH -> RkBranch(node)
        FOREACH_BLOCK -> RkForeachBlock(node)
        VARIABLE_DECL -> RkVariableDecl(node)
        TEXT -> RkText(node)
        VARIABLE_EXPR -> RkVariableExpr(node)
        MEMBER_EXPR -> RkMemberExpr(node)
        STORE_EXPR -> RkStoreExpr(node)
        ASSETS_EXPR -> RkAssetsExpr(node)
        CALL_EXPR -> RkCallExpr(node)
        CONST_EXPR -> RkConstExpr(node)
        LITERAL_EXPR -> RkLiteralExpr(node)
        BINARY_EXPR -> RkBinaryExpr(node)
        UNARY_EXPR -> RkUnaryExpr(node)
        TERNARY_EXPR -> RkTernaryExpr(node)
        PAREN_EXPR -> RkParenExpr(node)
        ARRAY_EXPR -> RkArrayExpr(node)
        ARRAY_ITEM -> RkArrayItem(node)
        ARGUMENT_LIST -> RkArgumentList(node)
        else -> throw IllegalArgumentException("Unknown element type: ${node.elementType}")
    }
}
