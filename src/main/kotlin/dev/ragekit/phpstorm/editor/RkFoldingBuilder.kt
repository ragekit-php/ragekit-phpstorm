package dev.ragekit.phpstorm.editor

import com.intellij.lang.ASTNode
import com.intellij.lang.folding.FoldingBuilderEx
import com.intellij.lang.folding.FoldingDescriptor
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import dev.ragekit.phpstorm.lang.psi.RkForeachBlock
import dev.ragekit.phpstorm.lang.psi.RkIfBlock
import dev.ragekit.phpstorm.lang.psi.RkTag

class RkFoldingBuilder : FoldingBuilderEx(), DumbAware {
    override fun buildFoldRegions(root: PsiElement, document: Document, quick: Boolean): Array<FoldingDescriptor> {
        val out = mutableListOf<FoldingDescriptor>()
        for (element in PsiTreeUtil.findChildrenOfAnyType(root, RkTag::class.java, RkIfBlock::class.java, RkForeachBlock::class.java)) {
            val range = element.textRange
            if (range.isEmpty) continue
            if (document.getLineNumber(range.startOffset) == document.getLineNumber(range.endOffset)) continue
            out += FoldingDescriptor(element.node, range)
        }
        return out.toTypedArray()
    }

    override fun getPlaceholderText(node: ASTNode): String = when (val psi = node.psi) {
        is RkTag -> "<${psi.name} …>"
        is RkIfBlock -> "@if (…)"
        is RkForeachBlock -> "@foreach (…)"
        else -> "…"
    }

    override fun isCollapsedByDefault(node: ASTNode): Boolean = false
}
