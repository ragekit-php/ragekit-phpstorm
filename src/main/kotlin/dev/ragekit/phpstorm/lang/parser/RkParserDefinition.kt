package dev.ragekit.phpstorm.lang.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.EmptyLexer
import com.intellij.lexer.Lexer
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import com.intellij.extapi.psi.PsiFileBase
import com.intellij.psi.impl.source.tree.LeafPsiElement
import dev.ragekit.phpstorm.lang.RkFileType
import dev.ragekit.phpstorm.lang.RkLanguage

/** Minimal placeholder; replaced by the real lexer/parser in later tasks. */
class RkParserDefinition : ParserDefinition {
    override fun createLexer(project: Project?): Lexer = EmptyLexer()

    override fun createParser(project: Project?): PsiParser = PsiParser { root, builder ->
        val marker = builder.mark()
        while (!builder.eof()) builder.advanceLexer()
        marker.done(root)
        builder.treeBuilt
    }

    override fun getFileNodeType(): IFileElementType = FILE

    override fun getCommentTokens(): TokenSet = TokenSet.EMPTY

    override fun getStringLiteralElements(): TokenSet = TokenSet.EMPTY

    override fun createElement(node: ASTNode): PsiElement = LeafPsiElement(node.elementType, node.text)

    override fun createFile(viewProvider: FileViewProvider): PsiFile = RkPlaceholderFile(viewProvider)

    companion object {
        val FILE = IFileElementType(RkLanguage)
    }
}

private class RkPlaceholderFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, RkLanguage) {
    override fun getFileType() = RkFileType
}
