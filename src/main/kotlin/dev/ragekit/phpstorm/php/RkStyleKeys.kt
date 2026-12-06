package dev.ragekit.phpstorm.php

import com.intellij.find.findUsages.FindUsagesHandler
import com.intellij.find.findUsages.FindUsagesHandlerFactory
import com.intellij.patterns.ElementPattern
import com.intellij.patterns.PlatformPatterns
import com.intellij.pom.PomDeclarationSearcher
import com.intellij.pom.PomRenameableTarget
import com.intellij.pom.PomTarget
import com.intellij.pom.PomTargetPsiElement
import com.intellij.psi.DelegatePsiTarget
import com.intellij.psi.ElementDescriptionLocation
import com.intellij.psi.ElementDescriptionProvider
import com.intellij.psi.ElementManipulators
import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.refactoring.rename.RenameInputValidator
import com.intellij.usageView.UsageViewLongNameLocation
import com.intellij.usageView.UsageViewNodeTextLocation
import com.intellij.usageView.UsageViewShortNameLocation
import com.intellij.usageView.UsageViewTypeLocation
import com.intellij.util.Consumer
import com.intellij.util.ProcessingContext
import com.jetbrains.php.lang.psi.elements.ArrayCreationExpression
import com.jetbrains.php.lang.psi.elements.ArrayHashElement
import com.jetbrains.php.lang.psi.elements.Field
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression

/**
 * A key of a class's `STYLES` constant (`'card' => [...]`) as something Find Usages and Rename can start from: the
 * key literal is no named PHP element, so [RkStyleKeyDeclarationSearcher] declares this target at it, and template
 * references (`style="card"`, `@style(['card' => …])`) count as its usages.
 */
class RkStyleKeyTarget(val literal: StringLiteralExpression) : DelegatePsiTarget(literal), PomRenameableTarget<Any?> {
    override fun getName(): String = literal.contents

    override fun isWritable(): Boolean = literal.isWritable

    override fun setName(newName: String): Any? {
        ElementManipulators.handleContentChange(literal, newName)
        return null
    }
}

object RkStyleKeys {
    /** The target for [literal] when it is a plain key directly in a class constant `STYLES = [ … ]`; else null. */
    fun targetAt(literal: StringLiteralExpression): RkStyleKeyTarget? {
        if (!RkPhp.plain(literal) || literal.contents.isEmpty()) return null
        val hash = PsiTreeUtil.getParentOfType(literal, ArrayHashElement::class.java) ?: return null
        if (hash.key != literal) return null
        val array = hash.parent as? ArrayCreationExpression ?: return null
        val constant = array.parent as? Field ?: return null
        if (!constant.isConstant || constant.name != "STYLES" || constant.defaultValue != array || constant.containingClass == null) return null
        return RkStyleKeyTarget(literal)
    }

    /** The style-key target [element] stands for (the PSI form of [RkStyleKeyTarget]), if any. */
    fun targetOf(element: PsiElement?): RkStyleKeyTarget? = (element as? PomTargetPsiElement)?.target as? RkStyleKeyTarget
}

class RkStyleKeyDeclarationSearcher : PomDeclarationSearcher() {
    override fun findDeclarationsAt(element: PsiElement, offsetInElement: Int, consumer: Consumer<in PomTarget>) {
        val literal = element as? StringLiteralExpression ?: return
        RkStyleKeys.targetAt(literal)?.let { consumer.consume(it) }
    }
}

/** Find Usages for a style key (PHP's own handler only takes named PHP elements); the searching is RkReferencesSearch's. */
class RkStyleKeyFindUsagesHandlerFactory : FindUsagesHandlerFactory() {
    override fun canFindUsages(element: PsiElement): Boolean = RkStyleKeys.targetOf(element) != null

    override fun createFindUsagesHandler(element: PsiElement, forHighlightUsages: Boolean): FindUsagesHandler =
        object : FindUsagesHandler(element) {}
}

/** "style 'card'" in the Find Usages and Rename dialogs. */
class RkStyleKeyDescriptionProvider : ElementDescriptionProvider {
    override fun getElementDescription(element: PsiElement, location: ElementDescriptionLocation): String? {
        val target = RkStyleKeys.targetOf(element) ?: return null
        return when (location) {
            is UsageViewTypeLocation -> "style"
            is UsageViewShortNameLocation, is UsageViewLongNameLocation, is UsageViewNodeTextLocation -> target.name
            else -> null
        }
    }
}

/** A style name is any non-empty text without whitespace or quotes (not a PHP identifier: `top-bar` is fine). */
class RkStyleKeyRenameInputValidator : RenameInputValidator {
    override fun getPattern(): ElementPattern<out PsiElement> =
        PlatformPatterns.psiElement(PomTargetPsiElement::class.java).with(object : com.intellij.patterns.PatternCondition<PomTargetPsiElement>("styleKey") {
            override fun accepts(t: PomTargetPsiElement, context: ProcessingContext?): Boolean = t.target is RkStyleKeyTarget
        })

    override fun isInputValid(newName: String, element: PsiElement, context: ProcessingContext): Boolean =
        newName.isNotEmpty() && newName.none { it.isWhitespace() || it == '\'' || it == '"' || it == '\\' }
}
