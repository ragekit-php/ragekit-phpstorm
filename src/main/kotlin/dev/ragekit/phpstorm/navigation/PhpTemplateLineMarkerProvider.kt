package dev.ragekit.phpstorm.navigation

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.psi.PsiElement
import com.jetbrains.php.lang.psi.elements.PhpClass
import dev.ragekit.phpstorm.lang.RkIcons
import dev.ragekit.phpstorm.php.OwnerResolver

/** A gutter icon on a Component class's name that opens its `.rk` template. */
class PhpTemplateLineMarkerProvider : RelatedItemLineMarkerProvider() {
    override fun collectNavigationMarkers(element: PsiElement, result: MutableCollection<in RelatedItemLineMarkerInfo<*>>) {
        val cls = element.parent as? PhpClass ?: return
        if (cls.nameIdentifier != element || cls.isInterface || cls.isTrait || cls.superFQN.isNullOrEmpty()) return
        val template = OwnerResolver.templateOf(cls) ?: return
        result += NavigationGutterIconBuilder.create(RkIcons.FILE)
            .setTargets(template)
            .setTooltipText(TOOLTIP)
            .createLineMarkerInfo(element)
    }

    companion object {
        const val TOOLTIP = "Go to template"
    }
}
