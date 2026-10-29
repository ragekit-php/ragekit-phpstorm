package dev.ragekit.phpstorm.resolve

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import com.jetbrains.php.lang.psi.elements.Field
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.PhpNamedElement
import com.jetbrains.php.lang.psi.resolve.types.PhpType
import dev.ragekit.phpstorm.lang.psi.RkCallExpr
import dev.ragekit.phpstorm.lang.psi.RkExpr
import dev.ragekit.phpstorm.lang.psi.RkForeachBlock
import dev.ragekit.phpstorm.lang.psi.RkMemberExpr
import dev.ragekit.phpstorm.lang.psi.RkParenExpr
import dev.ragekit.phpstorm.lang.psi.RkStoreExpr
import dev.ragekit.phpstorm.lang.psi.RkVariableDecl
import dev.ragekit.phpstorm.lang.psi.RkVariableExpr
import dev.ragekit.phpstorm.model.RkProject
import dev.ragekit.phpstorm.model.RkProjects
import dev.ragekit.phpstorm.php.OwnerKind
import dev.ragekit.phpstorm.php.OwnerResolver
import dev.ragekit.phpstorm.php.RkPhp
import dev.ragekit.phpstorm.php.TemplateOwner

/** What a `$name` in a template stands for. */
sealed interface RkVarTarget {
    /** A public property of the template's owner class. */
    data class OwnerProperty(val field: Field) : RkVarTarget

    /** A `@foreach` item; [itemClass] is the Collection's `OF` class, null for a list of strings or a constant. */
    data class LoopItem(val decl: RkVariableDecl, val itemClass: PhpClass?) : RkVarTarget

    /** A `@foreach` index (`$i` in `$items as $i => $item`). */
    data class LoopIndex(val decl: RkVariableDecl) : RkVarTarget

    /** `$store` (the app's RootStore). */
    object Store : RkVarTarget

    /** `$assets` (what the App registers in `assets()`). */
    object Assets : RkVarTarget

    /** `$this` (the owner). */
    object This : RkVarTarget

    /** `$context` in a window template (the window's context interface). */
    object Context : RkVarTarget
}

/**
 * Names a template expression can see, as RageKit's compiler scopes them: `@foreach` variables (innermost loop first)
 * shadow the owner's public properties; `$store`, `$assets`, `$this` and (in a window template) `$context` are
 * RageKit's own. Every PHP lookup goes through [RkPhp]'s per-app caches and gives null when unknown.
 */
object RkScope {
    private val SPECIAL = mapOf("store" to RkVarTarget.Store, "assets" to RkVarTarget.Assets, "this" to RkVarTarget.This)

    /** The class the template [element] is in belongs to (a window template: the window class); null when unknown. */
    fun owner(element: PsiElement): TemplateOwner? {
        val file = element.containingFile ?: return null
        return OwnerResolver.ownerOf(file)
    }

    /** The app the template [element] is in belongs to. */
    fun rk(element: PsiElement): RkProject? {
        val vf = element.containingFile?.originalFile?.virtualFile ?: return null
        return RkProjects.forFile(element.project, vf)
    }

    /** What `$name` means at [at]: a loop variable (innermost first), RageKit's own, else an owner public property. */
    fun resolveVariable(name: String, at: PsiElement): RkVarTarget? {
        for (loop in enclosingLoops(at)) {
            loop.itemVariable?.takeIf { it.name == name }?.let { return RkVarTarget.LoopItem(it, typeOfSource(loop.source)) }
            loop.indexVariable?.takeIf { it.name == name }?.let { return RkVarTarget.LoopIndex(it) }
        }
        SPECIAL[name]?.let { return it }
        val owner = owner(at) ?: return null
        if (name == "context") return if (owner.kind == OwnerKind.WINDOW) RkVarTarget.Context else null
        return RkPhp.publicProperties(owner.phpClass).firstOrNull { it.name == name }?.let { RkVarTarget.OwnerProperty(it) }
    }

    /** Every name visible at [at], innermost first (loop variables shadow properties). */
    fun visibleVariables(at: PsiElement): Map<String, RkVarTarget> {
        val out = LinkedHashMap<String, RkVarTarget>()
        for (loop in enclosingLoops(at)) {
            loop.itemVariable?.let { decl -> decl.name?.let { out.putIfAbsent(it, RkVarTarget.LoopItem(decl, typeOfSource(loop.source))) } }
            loop.indexVariable?.let { decl -> decl.name?.let { out.putIfAbsent(it, RkVarTarget.LoopIndex(decl)) } }
        }
        for ((name, target) in SPECIAL) out.putIfAbsent(name, target)
        val owner = owner(at) ?: return out
        if (owner.kind == OwnerKind.WINDOW) out.putIfAbsent("context", RkVarTarget.Context)
        for (field in RkPhp.publicProperties(owner.phpClass)) out.putIfAbsent(field.name, RkVarTarget.OwnerProperty(field))
        return out
    }

    /** The class of the RootStore property [storeName] (`$store->session` → `Session`). */
    fun storeClass(storeName: String, at: PsiElement): PhpClass? {
        val field = storeField(storeName, at) ?: return null
        return classOfType(field.declaredType, at)
    }

    /** The RootStore's public property [storeName]. */
    fun storeField(storeName: String, at: PsiElement): Field? {
        val rk = rk(at) ?: return null
        val root = RkPhp.rootStore(rk, at.project) ?: return null
        return RkPhp.publicProperties(root).firstOrNull { it.name == storeName }
    }

    /** The class the App registers as asset [group] (`$assets->images` → `Images`). */
    fun assetGroupClass(group: String, at: PsiElement): PhpClass? {
        val rk = rk(at) ?: return null
        return RkPhp.assetGroups(rk, at.project)[group]
    }

    /** The item class of a `@foreach` source that is a Collection (a property, method, store or item member); else null. */
    fun typeOfSource(source: RkExpr?): PhpClass? {
        val element = sourceElement(source) ?: return null
        val type = (element as? PhpNamedElement)?.let { if (it is Field || it is Method) it.declaredType else null } ?: return null
        val rk = rk(source!!) ?: return null
        return RkPhp.collectionItemClass(type, source.project, rk)
    }

    /** The PHP member a loop source reads. */
    private fun sourceElement(source: RkExpr?): PsiElement? = when (source) {
        is RkParenExpr -> sourceElement(source.inner)
        is RkVariableExpr -> (resolveVariable(source.name, source) as? RkVarTarget.OwnerProperty)?.field
        is RkCallExpr, is RkMemberExpr, is RkStoreExpr -> source.references.lastOrNull()?.resolve()
        else -> null
    }

    /** A public member of [cls]: a method when [call] (case-insensitive, as PHP), else a property. */
    fun member(cls: PhpClass, name: String, call: Boolean): PhpNamedElement? =
        if (call) RkPhp.publicMethods(cls, withoutRequiredParams = false).firstOrNull { it.name.equals(name, ignoreCase = true) }
        else RkPhp.publicProperties(cls).firstOrNull { it.name == name }

    /** The one app class a declared [type] names (`Session`, `?Session`). */
    fun classOfType(type: PhpType, at: PsiElement): PhpClass? {
        val rk = rk(at)
        return type.types.filter { it.startsWith("\\") && !it.startsWith("\\?") }
            .mapNotNull { RkPhp.findClass(it, rk, at.project) }
            .distinct().singleOrNull()
    }

    /** The `@foreach` blocks whose body holds [at], innermost first (a loop's own source is outside it). */
    private fun enclosingLoops(at: PsiElement): Sequence<RkForeachBlock> =
        generateSequence(PsiTreeUtil.getParentOfType(at, RkForeachBlock::class.java)) {
            PsiTreeUtil.getParentOfType(it, RkForeachBlock::class.java, true)
        }.filter { inBody(it, at) }

    private fun inBody(loop: RkForeachBlock, at: PsiElement): Boolean {
        val headerEnd = listOfNotNull(loop.source, loop.itemVariable, loop.indexVariable, loop.directive)
            .maxOf { it.textRange.endOffset }
        return at.textRange.startOffset >= headerEnd
    }
}
