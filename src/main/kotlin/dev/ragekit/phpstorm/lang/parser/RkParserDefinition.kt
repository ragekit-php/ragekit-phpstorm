package dev.ragekit.phpstorm.lang.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import dev.ragekit.phpstorm.lang.lexer.RkLexer
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.lang.psi.RkFile

class RkParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = RkLexer()

    override fun createParser(project: Project?): PsiParser = RkParser()

    override fun getFileNodeType(): IFileElementType = RkElementTypes.FILE

    override fun getWhitespaceTokens(): TokenSet = RkTokenTypes.WHITESPACES

    override fun getCommentTokens(): TokenSet = RkTokenTypes.COMMENTS

    override fun getStringLiteralElements(): TokenSet = RkTokenTypes.STRINGS

    override fun createElement(node: ASTNode): PsiElement = RkElementTypes.createElement(node)

    override fun createFile(viewProvider: FileViewProvider): PsiFile = RkFile(viewProvider)
}
