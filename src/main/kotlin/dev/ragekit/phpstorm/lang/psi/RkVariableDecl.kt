package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.PsiNameIdentifierOwner
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.IncorrectOperationException
import dev.ragekit.phpstorm.lang.RkLanguage
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes

/** A `@foreach` loop variable (`$item`, `$i`); its name has no `$`. */
class RkVariableDecl(node: ASTNode) : ASTWrapperPsiElement(node), PsiNameIdentifierOwner {
    override fun getNameIdentifier(): PsiElement? = findChildByType(RkTokenTypes.VARIABLE)

    override fun getName(): String? = nameIdentifier?.text?.removePrefix("$")

    override fun getTextOffset(): Int = nameIdentifier?.textOffset ?: super.getTextOffset()

    override fun setName(name: String): PsiElement {
        val identifier = nameIdentifier ?: throw IncorrectOperationException("no variable to rename")
        val clean = name.removePrefix("$")
        if (!clean.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) throw IncorrectOperationException("'$name' is not a variable name")
        val dummy = PsiFileFactory.getInstance(project)
            .createFileFromText("dummy.rk", RkLanguage, "@foreach (\$x as \$$clean)\n@endforeach")
        val replacement = PsiTreeUtil.findChildOfType(dummy, RkVariableDecl::class.java)?.nameIdentifier
            ?: throw IncorrectOperationException("cannot create variable \$$clean")
        identifier.replace(replacement)
        return this
    }

    val foreachBlock: RkForeachBlock? get() = parent as? RkForeachBlock
}
