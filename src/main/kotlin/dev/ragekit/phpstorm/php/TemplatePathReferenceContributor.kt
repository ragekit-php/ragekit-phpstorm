package dev.ragekit.phpstorm.php

import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiReference
import com.intellij.psi.PsiReferenceContributor
import com.intellij.psi.PsiReferenceProvider
import com.intellij.psi.PsiReferenceRegistrar
import com.intellij.psi.impl.source.resolve.reference.impl.providers.FileReferenceSet
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.ProcessingContext
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.PhpReturn
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression

/**
 * `return 'templates/Foo.rk';` in a Component's static `template()`: file references resolved from the app's
 * root (the folder with project.yml), as RageKit resolves the path. Soft: a wrong path is the template-path
 * inspection's business, not an unresolved-reference error.
 */
class TemplatePathReferenceContributor : PsiReferenceContributor() {
    override fun registerReferenceProviders(registrar: PsiReferenceRegistrar) {
        registrar.registerReferenceProvider(PlatformPatterns.psiElement(StringLiteralExpression::class.java), Provider)
    }

    private object Provider : PsiReferenceProvider() {
        override fun getReferencesByElement(element: PsiElement, context: ProcessingContext): Array<PsiReference> {
            val literal = element as? StringLiteralExpression ?: return PsiReference.EMPTY_ARRAY
            if (literal.parent !is PhpReturn || !RkPhp.plain(literal)) return PsiReference.EMPTY_ARRAY
            val path = literal.contents
            if (path.isEmpty() || RkPhp.isAbsolutePath(path)) return PsiReference.EMPTY_ARRAY
            val method = PsiTreeUtil.getParentOfType(literal, Method::class.java) ?: return PsiReference.EMPTY_ARRAY
            if (!method.isStatic || !method.name.equals("template", ignoreCase = true)) return PsiReference.EMPTY_ARRAY
            val cls = method.containingClass ?: return PsiReference.EMPTY_ARRAY
            if (!RkPhp.isSubclassOf(cls, RkPhp.COMPONENT)) return PsiReference.EMPTY_ARRAY
            val root = RkPhp.rkOf(cls)?.root ?: return PsiReference.EMPTY_ARRAY

            val set = object : FileReferenceSet(path.replace('\\', '/'), literal, literal.valueRange.startOffset, this, true) {
                override fun isSoft(): Boolean = true
                override fun computeDefaultContexts(): Collection<PsiFileSystemItem> =
                    listOfNotNull(PsiManager.getInstance(literal.project).findDirectory(root))
            }
            @Suppress("UNCHECKED_CAST")
            return set.allReferences as Array<PsiReference>
        }
    }
}
