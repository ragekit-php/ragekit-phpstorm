package dev.ragekit.phpstorm.navigation

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder
import com.intellij.icons.AllIcons
import com.intellij.psi.PsiElement
import dev.ragekit.phpstorm.lang.psi.RkFile
import dev.ragekit.phpstorm.lang.psi.RkTag
import dev.ragekit.phpstorm.php.OwnerResolver

/** A gutter icon on a template's root tag name that opens the PHP class owning the template. */
class RkLineMarkerProvider : RelatedItemLineMarkerProvider() {
    override fun collectNavigationMarkers(element: PsiElement, result: MutableCollection<in RelatedItemLineMarkerInfo<*>>) {
        val tag = element.parent as? RkTag ?: return
        if (tag.nameElement != element) return
        val file = tag.containingFile as? RkFile ?: return
        if (file.rootTags.firstOrNull() != tag) return
        val owner = OwnerResolver.ownerOf(file) ?: return
        result += NavigationGutterIconBuilder.create(AllIcons.Nodes.Class)
            .setTargets(owner.phpClass.nameIdentifier ?: owner.phpClass)
            .setTooltipText(TOOLTIP)
            .createLineMarkerInfo(element)
    }

    companion object {
        const val TOOLTIP = "Go to PHP class"
    }
}
