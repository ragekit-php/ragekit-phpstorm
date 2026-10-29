package dev.ragekit.phpstorm.lang.lexer

import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.ragekit.phpstorm.lang.RkLanguage

class RkTokenType(debugName: String) : IElementType(debugName, RkLanguage)

object RkTokenTypes {
    // Markup
    @JvmField val COMMENT = RkTokenType("COMMENT")
    @JvmField val TAG_OPEN = RkTokenType("TAG_OPEN")
    @JvmField val END_TAG_OPEN = RkTokenType("END_TAG_OPEN")
    @JvmField val TAG_NAME = RkTokenType("TAG_NAME")
    @JvmField val ATTR_NAME = RkTokenType("ATTR_NAME")
    @JvmField val EQ = RkTokenType("EQ")
    @JvmField val QUOTE = RkTokenType("QUOTE")
    @JvmField val ATTR_TEXT = RkTokenType("ATTR_TEXT")
    @JvmField val TAG_CLOSE = RkTokenType("TAG_CLOSE")
    @JvmField val EMPTY_TAG_CLOSE = RkTokenType("EMPTY_TAG_CLOSE")
    @JvmField val TEXT = RkTokenType("TEXT")
    @JvmField val WHITE_SPACE: IElementType = TokenType.WHITE_SPACE
    @JvmField val BAD_CHARACTER: IElementType = TokenType.BAD_CHARACTER

    // Rageblade
    @JvmField val EXPR_OPEN = RkTokenType("EXPR_OPEN")
    @JvmField val EXPR_CLOSE = RkTokenType("EXPR_CLOSE")
    @JvmField val DIRECTIVE = RkTokenType("DIRECTIVE")
    @JvmField val STYLE_DIRECTIVE = RkTokenType("STYLE_DIRECTIVE")
    @JvmField val AS = RkTokenType("AS")

    // Expression
    @JvmField val VARIABLE = RkTokenType("VARIABLE")
    @JvmField val IDENT = RkTokenType("IDENT")
    @JvmField val INT = RkTokenType("INT")
    @JvmField val FLOAT = RkTokenType("FLOAT")
    @JvmField val STRING = RkTokenType("STRING")
    @JvmField val LPAREN = RkTokenType("LPAREN")
    @JvmField val RPAREN = RkTokenType("RPAREN")
    @JvmField val LBRACKET = RkTokenType("LBRACKET")
    @JvmField val RBRACKET = RkTokenType("RBRACKET")
    @JvmField val COMMA = RkTokenType("COMMA")
    @JvmField val ARROW = RkTokenType("ARROW")
    @JvmField val DOUBLE_COLON = RkTokenType("DOUBLE_COLON")
    @JvmField val FAT_ARROW = RkTokenType("FAT_ARROW")
    @JvmField val QUESTION = RkTokenType("QUESTION")
    @JvmField val COLON = RkTokenType("COLON")
    /** Any of `|| && === !== == != < <= > >= . + - * / % !`. */
    @JvmField val OP = RkTokenType("OP")

    @JvmField val COMMENTS = TokenSet.create(COMMENT)
    @JvmField val WHITESPACES = TokenSet.create(WHITE_SPACE)
    @JvmField val STRINGS = TokenSet.create(STRING)
    @JvmField val EXPRESSION_TOKENS = TokenSet.create(
        VARIABLE, IDENT, INT, FLOAT, STRING, LPAREN, RPAREN, LBRACKET, RBRACKET, COMMA,
        ARROW, DOUBLE_COLON, FAT_ARROW, QUESTION, COLON, OP, AS,
    )
}
