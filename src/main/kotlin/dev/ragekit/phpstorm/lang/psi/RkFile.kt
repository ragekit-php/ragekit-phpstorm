package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.tree.IElementType
import dev.ragekit.phpstorm.lang.RkFileType
import dev.ragekit.phpstorm.lang.RkLanguage

class RkFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, RkLanguage) {
    override fun getFileType(): FileType = RkFileType

    /** The top-level tags (directly or through top-level directive blocks). */
    val rootTags: List<RkTag> get() = childTags(this)

    override fun toString(): String = "RkFile"
}

/** Tags under [parent], looking through @if/@foreach blocks but not into other tags. */
internal fun childTags(parent: PsiElement): List<RkTag> {
    val out = mutableListOf<RkTag>()
    fun walk(element: PsiElement) {
        var child = element.firstChild
        while (child != null) {
            when (child) {
                is RkTag -> out += child
                is RkIfBlock, is RkBranch, is RkForeachBlock -> walk(child)
            }
            child = child.nextSibling
        }
    }
    walk(parent)
    return out
}

/** Children of [parent] of [type], including ones an error element wraps (a directive with a parse error). */
internal fun directChildTokens(parent: PsiElement, type: IElementType): List<PsiElement> {
    val out = mutableListOf<PsiElement>()
    var child = parent.firstChild
    while (child != null) {
        val token = if (child is PsiErrorElement) child.firstChild else child
        if (token != null && token.node.elementType == type) out += token
        child = child.nextSibling
    }
    return out
}

internal fun childToken(parent: PsiElement, type: IElementType): PsiElement? = directChildTokens(parent, type).firstOrNull()
