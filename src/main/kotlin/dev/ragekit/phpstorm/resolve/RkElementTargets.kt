package dev.ragekit.phpstorm.resolve

import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.jetbrains.php.PhpIndex
import com.jetbrains.php.lang.psi.elements.ArrayHashElement
import com.jetbrains.php.lang.psi.elements.ClassConstantReference
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression
import dev.ragekit.phpstorm.model.ElementSpec
import dev.ragekit.phpstorm.model.RkProject

/** Where a built-in or kit tag is defined: RageKit's compiler class for it, or its entry in a kit.yml. */
object RkElementTargets {
    private const val ELEMENT_COMPILER = "\\RageKit\\Cli\\Slint\\Elements\\ElementCompiler"

    /**
     * The `ElementCompiler` whose `tags()` lists [tag] (as a literal, or as a literal in a constant it reads, e.g.
     * `array_keys(self::LAYOUTS)`), preferring the copy under [rk]'s RageKit root; null when RageKit's PHP isn't there.
     */
    fun compilerClass(tag: String, rk: RkProject?, project: Project): PhpClass? {
        val all = mutableListOf<PhpClass>()
        PhpIndex.getInstance(project).processAllSubclasses(ELEMENT_COMPILER) { c -> if (!c.isInterface) all += c; true }
        val root = rk?.rageKitRoot
        val preferred = if (root == null) all else all.filter { c ->
            c.containingFile?.virtualFile?.let { VfsUtilCore.isAncestor(root, it, true) } == true
        }.ifEmpty { all }
        return preferred.firstOrNull { handles(it, tag) }
    }

    private fun handles(cls: PhpClass, tag: String): Boolean {
        val method = cls.findOwnMethodByName("tags") ?: return false
        val places = mutableListOf<PsiElement>(method)
        for (ref in PsiTreeUtil.findChildrenOfType(method, ClassConstantReference::class.java)) {
            val constant = ref.name?.let { cls.findOwnFieldByName(it, true) } ?: continue
            constant.defaultValue?.let { places += it }
        }
        return places.any { place ->
            PsiTreeUtil.findChildrenOfType(place, StringLiteralExpression::class.java).any { it.contents == tag && !isHashValue(it) }
        }
    }

    /** `'VerticalLayout'` in `['VStack' => 'VerticalLayout']`: a value, not a tag. */
    private fun isHashValue(literal: StringLiteralExpression): Boolean {
        val hash = PsiTreeUtil.getParentOfType(literal, ArrayHashElement::class.java) ?: return false
        val value = hash.value ?: return false
        return PsiTreeUtil.isAncestor(value, literal, false)
    }

    /** The `<Tag>:` key under `elements:` in the kit.yml [spec] was read from; null for the bundled kit. */
    fun kitEntry(spec: ElementSpec, project: Project): PsiElement? {
        val vf = spec.definedIn?.takeIf { it.isValid } ?: return null
        val file = PsiManager.getInstance(project).findFile(vf) ?: return null
        val text = file.viewProvider.contents.toString()
        val elements = ELEMENTS.find(text) ?: return null
        // The indentation of the first entry is the one every element key has; deeper keys may share a tag's name.
        val indent = FIRST_ENTRY.find(text, elements.range.last + 1)?.groupValues?.get(1) ?: return null
        val entry = Regex("(?m)^" + Regex.escape(indent) + Regex.escape(spec.name) + "[ \\t]*:")
            .find(text, elements.range.last + 1) ?: return null
        return file.findElementAt(entry.range.first + indent.length)
    }

    private val ELEMENTS = Regex("(?m)^elements[ \\t]*:[ \\t]*(#.*)?$")
    private val FIRST_ENTRY = Regex("(?m)^([ \\t]+)[^\\s#]")
}
