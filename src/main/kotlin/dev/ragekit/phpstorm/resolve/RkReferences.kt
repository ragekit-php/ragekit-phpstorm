package dev.ragekit.phpstorm.resolve

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementResolveResult
import com.intellij.psi.PsiPolyVariantReferenceBase
import com.intellij.psi.PsiReference
import com.intellij.psi.ResolveResult
import com.intellij.psi.impl.source.resolve.ResolveCache
import com.intellij.psi.impl.source.tree.LeafElement
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.util.IncorrectOperationException
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.lang.psi.RkArrayExpr
import dev.ragekit.phpstorm.lang.psi.RkArrayItem
import dev.ragekit.phpstorm.lang.psi.RkAssetsExpr
import dev.ragekit.phpstorm.lang.psi.RkAttribute
import dev.ragekit.phpstorm.lang.psi.RkAttributeValue
import dev.ragekit.phpstorm.lang.psi.RkCallExpr
import dev.ragekit.phpstorm.lang.psi.RkConstExpr
import dev.ragekit.phpstorm.lang.psi.RkLiteralExpr
import dev.ragekit.phpstorm.lang.psi.RkMemberExpr
import dev.ragekit.phpstorm.lang.psi.RkStoreExpr
import dev.ragekit.phpstorm.lang.psi.RkStyleDirective
import dev.ragekit.phpstorm.lang.psi.RkTag
import dev.ragekit.phpstorm.lang.psi.RkVariableExpr
import dev.ragekit.phpstorm.model.ElementCatalogs
import dev.ragekit.phpstorm.model.ElementSource
import dev.ragekit.phpstorm.model.ElementSpec
import dev.ragekit.phpstorm.php.OwnerKind
import dev.ragekit.phpstorm.php.RkPhp
import dev.ragekit.phpstorm.php.RkStyleKeys

/**
 * A template name pointing into PHP (or at a `@foreach` variable). [rangeInElement] covers only the name (no `$`,
 * no quotes); [handleElementRename] rewrites only that text. Resolution is cached by [ResolveCache] and is empty
 * whenever the owner, store, asset or item class can't be established (unknown is not wrong).
 */
abstract class RkReference(element: PsiElement, range: TextRange) : PsiPolyVariantReferenceBase<PsiElement>(element, range) {
    /** What the name refers to; empty when unknown. */
    protected abstract fun targets(): List<PsiElement>

    /** Nothing while indexing: every target is looked up in PHP's index (and isn't cached as empty meanwhile). */
    final override fun multiResolve(incompleteCode: Boolean): Array<ResolveResult> {
        if (DumbService.isDumb(element.project)) return ResolveResult.EMPTY_ARRAY
        return ResolveCache.getInstance(element.project).resolveWithCaching(this, RESOLVER, false, incompleteCode)
    }

    override fun getVariants(): Array<Any> = emptyArray()

    /** The text that replaces the name when its target is renamed to [newName]. */
    protected open fun renamedText(newName: String): String? = newName

    override fun handleElementRename(newElementName: String): PsiElement {
        val text = renamedText(newElementName) ?: return element
        return replaceRange(element, rangeInElement, text)
    }

    private companion object {
        val RESOLVER = ResolveCache.PolyVariantResolver<RkReference> { ref, _ ->
            ref.targets().distinct().map { PsiElementResolveResult(it) }.toTypedArray<ResolveResult>()
        }
    }
}

/** Replaces [range] (relative to [element], inside one token) with [text]; returns [element]. */
internal fun replaceRange(element: PsiElement, range: TextRange, text: String): PsiElement {
    val leaf = element.findElementAt(range.startOffset) ?: throw IncorrectOperationException("nothing to rename")
    val leafStart = leaf.textRange.startOffset - element.textRange.startOffset
    val inLeaf = range.shiftLeft(leafStart)
    val node = leaf.node as? LeafElement ?: throw IncorrectOperationException("not a token")
    if (inLeaf.startOffset < 0 || inLeaf.endOffset > leaf.textLength) throw IncorrectOperationException("the name spans several tokens")
    node.replaceWithText(inLeaf.replace(leaf.text, text))
    return element
}

private fun TextRange.relativeTo(parent: PsiElement, child: PsiElement): TextRange =
    shiftRight(child.textRange.startOffset - parent.textRange.startOffset)

private fun rangeOf(parent: PsiElement, child: PsiElement): TextRange = TextRange(0, child.textLength).relativeTo(parent, child)

/**
 * `$name` → owner property (Field), `@foreach` variable (RkVariableDecl), `$this` → owner class, `$context` → the
 * window's context interface. A bare `item` (a legacy handler argument) only names loop variables.
 */
class RkVariableReference(element: RkVariableExpr, range: TextRange) : RkReference(element, range) {
    private val variable get() = element as RkVariableExpr

    private fun target(): RkVarTarget? {
        val v = variable
        if (!v.variableElement.text.startsWith("$")) {
            return RkScope.resolveVariable(v.name, v)?.takeIf { it is RkVarTarget.LoopItem || it is RkVarTarget.LoopIndex || it is RkVarTarget.EachItem }
        }
        return RkScope.resolveVariable(v.name, v)
    }

    override fun targets(): List<PsiElement> = when (val t = target()) {
        is RkVarTarget.OwnerProperty -> listOf(t.field)
        is RkVarTarget.LoopItem -> listOf(t.decl)
        is RkVarTarget.LoopIndex -> listOf(t.decl)
        is RkVarTarget.EachItem -> listOf(t.attribute)
        RkVarTarget.This -> listOfNotNull(RkScope.owner(element)?.phpClass)
        RkVarTarget.Context -> listOfNotNull(RkScope.owner(element)?.phpClass?.let { RkPhp.contextInterface(it) })
        else -> emptyList()
    }

    /** `$this` / `$context` keep their names when the class they point at is renamed. */
    override fun renamedText(newName: String): String? = when (target()) {
        RkVarTarget.This, RkVarTarget.Context, is RkVarTarget.EachItem -> null
        else -> newName.removePrefix("$")
    }
}

/** `greeting()`, a handler's `increment` / `press('x')`, `$this->m()` → the owner's public method. */
class RkMethodReference(element: PsiElement, range: TextRange, private val name: String) : RkReference(element, range) {
    override fun targets(): List<PsiElement> {
        // `count(…)` without a `count` method of the owner's is ExpressionCompiler's built-in: then this is empty too.
        val owner = RkScope.owner(element) ?: return emptyList()
        return listOfNotNull(RkScope.member(owner.phpClass, name, call = true))
    }
}

/** `$context->m()` and the legacy handler `context.m` → the method of the window's context interface. */
class RkContextReference(element: PsiElement, range: TextRange, private val name: String) : RkReference(element, range) {
    override fun targets(): List<PsiElement> {
        val owner = RkScope.owner(element)?.takeIf { it.kind == OwnerKind.WINDOW } ?: return emptyList()
        val context = RkPhp.contextInterface(owner.phpClass) ?: return emptyList()
        return listOfNotNull(context.findMethodByName(name))
    }
}

/** `$item->member` / `$item->member()` → the member of the loop item's (Collection `OF`) class. */
class RkMemberReference(element: RkMemberExpr, range: TextRange) : RkReference(element, range) {
    override fun targets(): List<PsiElement> {
        val expr = element as RkMemberExpr
        val name = expr.memberName ?: return emptyList()
        val item = RkScope.resolveVariable(expr.qualifier.name, expr) as? RkVarTarget.LoopItem ?: return emptyList()
        val cls = item.itemClass ?: return emptyList()
        return listOfNotNull(RkScope.member(cls, name, expr.isCall))
    }
}

/** `self::KEYPAD` / `static::KEYPAD` → the owner's class constant. */
class RkConstReference(element: RkConstExpr, range: TextRange) : RkReference(element, range) {
    override fun targets(): List<PsiElement> {
        val name = (element as RkConstExpr).name ?: return emptyList()
        val owner = RkScope.owner(element) ?: return emptyList()
        return listOfNotNull(RkPhp.constants(owner.phpClass).firstOrNull { it.name == name })
    }
}

/** `$store->session` → the RootStore property; `$store->session->userName` / `->signIn()` → Session's member. */
class RkStoreReference(element: RkStoreExpr, range: TextRange, private val isStore: Boolean) : RkReference(element, range) {
    override fun targets(): List<PsiElement> {
        val expr = element as RkStoreExpr
        val store = expr.storeName ?: return emptyList()
        if (isStore) return listOfNotNull(RkScope.storeField(store, expr))
        val member = expr.memberName ?: return emptyList()
        val cls = RkScope.storeClass(store, expr) ?: return emptyList()
        return listOfNotNull(RkScope.member(cls, member, expr.isCall))
    }
}

/** `$assets->images` → the `'images'` key in the App's `assets()`; `->logo` → the `LOGO` constant of that class. */
class RkAssetReference(element: RkAssetsExpr, range: TextRange, private val isGroup: Boolean) : RkReference(element, range) {
    override fun targets(): List<PsiElement> {
        val expr = element as RkAssetsExpr
        val group = expr.group ?: return emptyList()
        val rk = RkScope.rk(expr) ?: return emptyList()
        if (isGroup) return listOfNotNull(RkPhp.assetGroupKeys(rk, expr.project)[group])
        val image = expr.image ?: return emptyList()
        val cls = RkPhp.assetGroups(rk, expr.project)[group] ?: return emptyList()
        return listOfNotNull(RkPhp.constants(cls).firstOrNull { RkPhp.assetName(it.name) == image })
    }

    /** A renamed constant `APP_LOGO` is written `appLogo` (AssetRegistry::templateName). */
    override fun renamedText(newName: String): String = if (isGroup) newName else RkPhp.assetName(newName)
}

/** A word of `style="a b"` or a style name in `@style([...])` → its key literal in the owner's `STYLES`. */
class RkStyleReference(element: PsiElement, range: TextRange, private val name: String) : RkReference(element, range) {
    override fun targets(): List<PsiElement> {
        val owner = RkScope.owner(element) ?: return emptyList()
        return listOfNotNull(RkPhp.styles(owner.phpClass)[name])
    }

    /** Also a usage of the key's [dev.ragekit.phpstorm.php.RkStyleKeyTarget] (Find Usages and Rename from PHP). */
    override fun isReferenceTo(element: PsiElement): Boolean {
        val key = RkStyleKeys.targetOf(element) ?: return super.isReferenceTo(element)
        return multiResolve(false).any { it.element == key.literal }
    }
}

/**
 * `<History …>` / `</History>`: a child component → its class; a built-in (`<View>`) → RageKit's compiler class for
 * it; a kit element (`<Button>`, `<ui:Icon>`) → its entry in the kit's kit.yml.
 */
class RkTagReference(element: RkTag, range: TextRange) : RkReference(element, range) {
    private fun spec(): ElementSpec? {
        val tag = element as RkTag
        return ElementCatalogs.forFile(tag.containingFile).find(tag)
    }

    override fun targets(): List<PsiElement> {
        val tag = element as RkTag
        val spec = spec() ?: return emptyList()
        return when (spec.source) {
            ElementSource.COMPONENT -> {
                val rk = RkScope.rk(tag) ?: return emptyList()
                listOfNotNull(RkPhp.childComponents(rk, tag.project)[tag.localName])
            }
            ElementSource.BUILTIN -> listOfNotNull(RkElementTargets.compilerClass(spec.name, RkScope.rk(tag), tag.project))
            ElementSource.KIT -> listOfNotNull(RkElementTargets.kitEntry(spec, tag.project))
        }
    }

    /**
     * Renames the start and the end tag together (end first, so the start's range stays put): both are usages of one
     * class on one element, and once one is rewritten the other's range would be stale. The second usage then finds
     * its name already written and leaves it.
     */
    override fun handleElementRename(newElementName: String): PsiElement {
        val tag = element as RkTag
        // Only a component's tag is its class's name; renaming a compiler class or a kit key leaves tags alone.
        if (spec()?.source != ElementSource.COMPONENT) return tag
        val old = rangeInElement.substring(tag.text)
        for (name in listOfNotNull(tag.endNameElement, tag.nameElement)) {
            if (name.text == old && old != newElementName) replaceRange(tag, rangeOf(tag, name), newElementName)
        }
        return tag
    }
}

/** The references each template element carries (called from the PSI classes' `getReferences()`). */
object RkReferences {
    private val WORD = Regex("\\S+")

    /**
     * [element]'s references, kept until PSI changes, so [ResolveCache] (keyed by the reference objects) can reuse
     * their resolution between highlighting passes.
     */
    fun of(element: PsiElement): Array<PsiReference> =
        CachedValuesManager.getCachedValue(element) {
            CachedValueProvider.Result.create(compute(element), PsiModificationTracker.MODIFICATION_COUNT)
        }

    private fun compute(element: PsiElement): Array<PsiReference> = when (element) {
        is RkVariableExpr -> arrayOf(RkVariableReference(element, variableRange(element)))
        is RkMemberExpr -> member(element)
        is RkCallExpr -> call(element)
        is RkConstExpr -> element.nameElement?.let { arrayOf<PsiReference>(RkConstReference(element, rangeOf(element, it))) } ?: PsiReference.EMPTY_ARRAY
        is RkStoreExpr -> listOfNotNull(
            element.storeElement?.let { RkStoreReference(element, rangeOf(element, it), isStore = true) },
            element.memberElement?.let { RkStoreReference(element, rangeOf(element, it), isStore = false) },
        ).toTypedArray()
        is RkAssetsExpr -> listOfNotNull(
            element.groupElement?.let { RkAssetReference(element, rangeOf(element, it), isGroup = true) },
            element.imageElement?.let { RkAssetReference(element, rangeOf(element, it), isGroup = false) },
        ).toTypedArray()
        is RkLiteralExpr -> styleName(element)
        is RkAttributeValue -> styleWords(element)
        is RkTag -> tag(element)
        else -> PsiReference.EMPTY_ARRAY
    }

    private fun variableRange(element: RkVariableExpr): TextRange {
        val token = element.variableElement
        val skip = if (token.text.startsWith("$")) 1 else 0
        return TextRange(skip, token.textLength).relativeTo(element, token)
    }

    private fun member(element: RkMemberExpr): Array<PsiReference> {
        val token = element.memberElement ?: return PsiReference.EMPTY_ARRAY
        val name = token.text
        val range = rangeOf(element, token)
        return arrayOf(
            when (element.qualifier.name) {
                "this" -> RkMethodReference(element, range, name)
                "context" -> RkContextReference(element, range, name)
                else -> RkMemberReference(element, range)
            },
        )
    }

    private fun call(element: RkCallExpr): Array<PsiReference> {
        val token = element.nameElement
        val name = token.text
        val range = rangeOf(element, token)
        if (element.isContext) return arrayOf(RkContextReference(element, range, name))
        // `count()` too: whether it is built in depends on the owner (index), so that is decided when resolving.
        return arrayOf(RkMethodReference(element, range, name))
    }

    private fun styleName(element: RkLiteralExpr): Array<PsiReference> {
        if (element.kind != RkLiteralExpr.Kind.STRING) return PsiReference.EMPTY_ARRAY
        val item = element.parent as? RkArrayItem ?: return PsiReference.EMPTY_ARRAY
        val array = item.parent as? RkArrayExpr ?: return PsiReference.EMPTY_ARRAY
        if (array.parent !is RkStyleDirective) return PsiReference.EMPTY_ARRAY
        // StyleResolver: an entry's first part names the style ('row' or 'name' => condition).
        if ((item.key ?: item.value) != element) return PsiReference.EMPTY_ARRAY
        val name = element.stringValue ?: return PsiReference.EMPTY_ARRAY
        val text = element.text
        if (text.length < 2 || text.last() != text.first()) return PsiReference.EMPTY_ARRAY
        return arrayOf(RkStyleReference(element, TextRange(1, text.length - 1), name))
    }

    private fun styleWords(value: RkAttributeValue): Array<PsiReference> {
        if ((value.parent as? RkAttribute)?.name != "style") return PsiReference.EMPTY_ARRAY
        val out = mutableListOf<PsiReference>()
        var child = value.firstChild
        while (child != null) {
            if (child.node.elementType == RkTokenTypes.ATTR_TEXT) {
                for (word in WORD.findAll(child.text)) {
                    val range = TextRange(word.range.first, word.range.last + 1).relativeTo(value, child)
                    out += RkStyleReference(value, range, word.value)
                }
            }
            child = child.nextSibling
        }
        return out.toTypedArray()
    }

    /** Every named tag; what it points at (component, compiler class, kit.yml entry) needs the index, so [RkTagReference] decides. */
    private fun tag(tag: RkTag): Array<PsiReference> {
        if (tag.localName.isEmpty()) return PsiReference.EMPTY_ARRAY
        val skip = tag.name.length - tag.localName.length
        return listOfNotNull(tag.nameElement, tag.endNameElement)
            .map { name -> rangeOf(tag, name).let { RkTagReference(tag, TextRange(it.startOffset + skip, it.endOffset)) } }
            .toTypedArray()
    }
}
