package dev.ragekit.phpstorm.editor

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes as T

class RkBraceMatcher : PairedBraceMatcher {
    private val pairs = arrayOf(
        BracePair(T.EXPR_OPEN, T.EXPR_CLOSE, true),
        BracePair(T.LPAREN, T.RPAREN, false),
        BracePair(T.LBRACKET, T.RBRACKET, false),
    )

    override fun getPairs(): Array<BracePair> = pairs
    override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true
    override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset
}
