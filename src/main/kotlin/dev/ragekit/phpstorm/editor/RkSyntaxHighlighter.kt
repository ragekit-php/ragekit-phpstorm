package dev.ragekit.phpstorm.editor

import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.tree.IElementType
import dev.ragekit.phpstorm.lang.lexer.RkLexer
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes as T

class RkSyntaxHighlighter : SyntaxHighlighterBase() {
    override fun getHighlightingLexer(): Lexer = RkLexer()

    override fun getTokenHighlights(tokenType: IElementType?): Array<TextAttributesKey> {
        val key = when (tokenType) {
            T.COMMENT -> RkColors.RK_COMMENT
            T.TAG_OPEN, T.END_TAG_OPEN, T.TAG_CLOSE, T.EMPTY_TAG_CLOSE, T.TAG_NAME -> RkColors.RK_TAG_NAME
            T.ATTR_NAME, T.EQ -> RkColors.RK_ATTR_NAME
            T.QUOTE, T.ATTR_TEXT -> RkColors.RK_ATTR_VALUE
            T.EXPR_OPEN, T.EXPR_CLOSE -> RkColors.RK_EXPR_BRACES
            T.DIRECTIVE, T.STYLE_DIRECTIVE, T.AS -> RkColors.RK_DIRECTIVE
            T.VARIABLE -> RkColors.RK_VARIABLE
            T.IDENT -> RkColors.RK_IDENT
            T.INT, T.FLOAT -> RkColors.RK_NUMBER
            T.STRING -> RkColors.RK_STRING
            T.OP, T.ARROW, T.DOUBLE_COLON, T.FAT_ARROW, T.QUESTION, T.COLON -> RkColors.RK_OPERATOR
            T.BAD_CHARACTER -> RkColors.RK_BAD_CHAR
            T.TEXT -> RkColors.RK_TEXT
            else -> return emptyArray()
        }
        return arrayOf(key)
    }
}

class RkSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
    override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?) = RkSyntaxHighlighter()
}
