package dev.ragekit.phpstorm.editor

import com.intellij.openapi.editor.DefaultLanguageHighlighterColors as D
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.XmlHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey

object RkColors {
    @JvmField val RK_TAG_NAME = createTextAttributesKey("RK_TAG_NAME", XmlHighlighterColors.XML_TAG_NAME)
    @JvmField val RK_ATTR_NAME = createTextAttributesKey("RK_ATTR_NAME", XmlHighlighterColors.XML_ATTRIBUTE_NAME)
    @JvmField val RK_ATTR_VALUE = createTextAttributesKey("RK_ATTR_VALUE", XmlHighlighterColors.XML_ATTRIBUTE_VALUE)
    @JvmField val RK_COMMENT = createTextAttributesKey("RK_COMMENT", XmlHighlighterColors.XML_COMMENT)
    @JvmField val RK_DIRECTIVE = createTextAttributesKey("RK_DIRECTIVE", D.KEYWORD)
    @JvmField val RK_EXPR_BRACES = createTextAttributesKey("RK_EXPR_BRACES", D.TEMPLATE_LANGUAGE_COLOR)
    @JvmField val RK_VARIABLE = createTextAttributesKey("RK_VARIABLE", D.INSTANCE_FIELD)
    @JvmField val RK_IDENT = createTextAttributesKey("RK_IDENT", D.FUNCTION_CALL)
    @JvmField val RK_NUMBER = createTextAttributesKey("RK_NUMBER", D.NUMBER)
    @JvmField val RK_STRING = createTextAttributesKey("RK_STRING", D.STRING)
    @JvmField val RK_OPERATOR = createTextAttributesKey("RK_OPERATOR", D.OPERATION_SIGN)
    @JvmField val RK_TEXT = createTextAttributesKey("RK_TEXT", HighlighterColors.TEXT)
    @JvmField val RK_BAD_CHAR = createTextAttributesKey("RK_BAD_CHAR", HighlighterColors.BAD_CHARACTER)
}
