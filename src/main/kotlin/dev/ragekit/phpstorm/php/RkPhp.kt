package dev.ragekit.phpstorm.php

import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileSystemItem
import com.intellij.psi.PsiManager
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.search.FilenameIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValue
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import com.intellij.psi.util.PsiTreeUtil
import com.jetbrains.php.PhpIndex
import com.jetbrains.php.lang.PhpLanguage
import com.jetbrains.php.lang.psi.elements.ArrayCreationExpression
import com.jetbrains.php.lang.psi.elements.ArrayHashElement
import com.jetbrains.php.lang.psi.elements.ClassConstantReference
import com.jetbrains.php.lang.psi.elements.ClassReference
import com.jetbrains.php.lang.psi.elements.Field
import com.jetbrains.php.lang.psi.elements.GroupStatement
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.PhpPsiElement
import com.jetbrains.php.lang.psi.elements.PhpReturn
import com.jetbrains.php.lang.psi.elements.StringLiteralExpression
import com.jetbrains.php.lang.psi.resolve.types.PhpType
import dev.ragekit.phpstorm.model.ElementSource
import dev.ragekit.phpstorm.model.ElementSpec
import dev.ragekit.phpstorm.model.PropSpec
import dev.ragekit.phpstorm.model.RkProject
import dev.ragekit.phpstorm.model.RkProjects

/**
 * The app's PHP as RageKit's `introspect.php` reads it, from PhpStorm's index instead of reflection.
 *
 * Every lookup is scoped to one [RkProject]: a class counts only when its file is in that app's `sources:`
 * (the files `ClassScanner` loads), so two apps declaring `Demo\HomeScreen` never see each other's. RageKit's own
 * classes are recognised by name (`\RageKit\…`), not resolved: a project may hold several copies of RageKit.
 */
object RkPhp {
    const val COMPONENT = "\\RageKit\\Component"
    const val SCREEN = "\\RageKit\\Screen"
    const val WINDOW = "\\RageKit\\Window"
    const val APP = "\\RageKit\\App"
    const val STORE = "\\RageKit\\Store"
    const val ROOT_STORE = "\\RageKit\\RootStore"
    const val COLLECTION = "\\RageKit\\Collection"

    /** RageKit's own hierarchy above the classes apps extend. */
    private val RAGEKIT_PARENT = mapOf(SCREEN to COMPONENT, WINDOW to COMPONENT)

    /**
     * introspect.php `$windowMembers`: the members of RageKit's base classes that templates may still use
     * (Window's flag and buttons, Screen's focus/scroll plumbing). Everything else declared there is hidden.
     */
    private val BASE_MEMBERS_SHOWN = setOf(
        "maximized", "minimize", "toggleMaximize", "close", "back", "canGoBack",
        "focus", "focusRef", "focusCount", "scrollTo", "scrollRef", "scrollRow", "scrollCount",
    )

    private val ABSOLUTE = Regex("""^([A-Za-z]:[\\/]|[\\/])""")

    // ---- members ------------------------------------------------------------------------------------------

    /** Public non-static properties, own and inherited (RageKit's base classes only contribute [BASE_MEMBERS_SHOWN]). */
    fun publicProperties(cls: PhpClass): List<Field> {
        val out = LinkedHashMap<String, Field>()
        val lineage = lineage(cls)
        for (c in lineage.classes) for (f in ownFields(c)) {
            if (!f.isConstant && f.modifier.isPublic && !f.modifier.isStatic) out.putIfAbsent(f.name, f)
        }
        for (base in baseClasses(lineage, cls)) for (f in base.ownFields) {
            if (!f.isConstant && f.modifier.isPublic && !f.modifier.isStatic && f.name in BASE_MEMBERS_SHOWN) out.putIfAbsent(f.name, f)
        }
        return out.values.toList()
    }

    /**
     * Public non-static methods (not `__magic`), own and inherited; RageKit's base classes only contribute
     * [BASE_MEMBERS_SHOWN]. [withoutRequiredParams]: only those callable without arguments (template "computed" values).
     */
    fun publicMethods(cls: PhpClass, withoutRequiredParams: Boolean): List<Method> {
        val out = LinkedHashMap<String, Method>()
        fun accept(m: Method) = m.access.isPublic && !m.isStatic && !m.name.startsWith("__") &&
            (!withoutRequiredParams || requiredParams(m) == 0)
        val lineage = lineage(cls)
        for (c in lineage.classes) for (m in ownMethods(c)) if (accept(m)) out.putIfAbsent(m.name.lowercase(), m)
        for (base in baseClasses(lineage, cls)) for (m in base.ownMethods) {
            if (m.name in BASE_MEMBERS_SHOWN && accept(m)) out.putIfAbsent(m.name.lowercase(), m)
        }
        return out.values.toList()
    }

    /** Parameters a call must pass (not optional, not variadic). */
    fun requiredParams(method: Method): Int = method.parameters.count { !it.isOptional && !it.isVariadic }

    /** Class constants of any visibility, own, inherited and from implemented interfaces (not RageKit's). */
    fun constants(cls: PhpClass): List<Field> {
        val out = LinkedHashMap<String, Field>()
        val rk = rkOf(cls)
        val seen = HashSet<String>()
        fun add(c: PhpClass) {
            if (isRageKit(c.fqn) || !seen.add(c.fqn.lowercase())) return
            for (f in ownFields(c)) if (f.isConstant) out.putIfAbsent(f.name, f)
            for (name in c.interfaceNames) findClass(name, rk, c.project)?.let { add(it) }
        }
        for (c in lineage(cls).classes) add(c)
        return out.values.toList()
    }

    /**
     * The keys of [cls]'s `STYLES` constant, each to its key literal. Follows `...Other::STYLES` (and `self::`,
     * `static::`, `parent::`) spreads; a constant already being expanded is skipped, so cycles end.
     */
    fun styles(cls: PhpClass): Map<String, PsiElement> = readStyles(cls).first

    /**
     * [styles] when every key is known: null when a spread can't be followed, a key isn't a string literal or the
     * value isn't an array, so a name missing from the map may still be there (unknown is not wrong). No `STYLES`
     * constant at all is an empty map, as RageKit reads it.
     */
    fun stylesIfKnown(cls: PhpClass): Map<String, PsiElement>? = readStyles(cls).let { if (it.second) it.first else null }

    private fun readStyles(cls: PhpClass): Pair<Map<String, PsiElement>, Boolean> {
        val styles = constants(cls).firstOrNull { it.name == "STYLES" } ?: return emptyMap<String, PsiElement>() to true
        val out = LinkedHashMap<String, PsiElement>()
        val walk = StyleWalk(out)
        collectStyles(styles, walk, HashSet())
        return out to walk.complete
    }

    private class StyleWalk(val out: MutableMap<String, PsiElement>) {
        var complete = true
    }

    private fun collectStyles(constant: Field, walk: StyleWalk, visiting: MutableSet<String>) {
        val owner = constant.containingClass ?: return run { walk.complete = false }
        if (!visiting.add(owner.fqn.lowercase() + "::" + constant.name)) return
        collectStyleValue(constant.defaultValue, owner, walk, visiting)
    }

    private fun collectStyleValue(value: PsiElement?, owner: PhpClass, walk: StyleWalk, visiting: MutableSet<String>) {
        val out = walk.out
        when (value) {
            is ClassConstantReference -> followConstant(value, owner, walk, visiting)
            is ArrayCreationExpression -> for (child in value.children) {
                if (child is ArrayHashElement) {
                    val key = child.key as? StringLiteralExpression
                    if (key == null) {
                        walk.complete = false
                        continue
                    }
                    if (!plain(key)) walk.complete = false
                    out.remove(key.contents)
                    out[key.contents] = key
                } else if (child is PhpPsiElement && isSpread(child)) {
                    val ref = child as? ClassConstantReference
                        ?: PsiTreeUtil.findChildOfType(child, ClassConstantReference::class.java)
                    if (ref == null) {
                        walk.complete = false
                        continue
                    }
                    followConstant(ref, owner, walk, visiting)
                }
            }
            else -> walk.complete = false
        }
    }

    private fun isSpread(element: PsiElement): Boolean {
        if (element.text.startsWith("...")) return true
        var previous = element.prevSibling
        while (previous is PsiWhiteSpace) previous = previous.prevSibling
        return previous?.text == "..."
    }

    private fun followConstant(ref: ClassConstantReference, owner: PhpClass, walk: StyleWalk, visiting: MutableSet<String>) {
        val cls = classOf(ref.classReference, owner) ?: return run { walk.complete = false }
        val name = ref.name ?: return run { walk.complete = false }
        val constant = constants(cls).firstOrNull { it.name == name } ?: return run { walk.complete = false }
        collectStyles(constant, walk, visiting)
    }

    // ---- types and classes named in PHP -------------------------------------------------------------------

    /**
     * For a `\RageKit\Collection` subclass in [type], the class its `OF` constant names. [rk] scopes the lookup;
     * without it, only a class that exists once in the project is used.
     */
    fun collectionItemClass(type: PhpType, project: Project, rk: RkProject? = null): PhpClass? {
        val candidates = type.types.filter { it.startsWith("\\") && !it.startsWith("\\?") }
            .mapNotNull { findClass(it, rk, project) }
            .filter { isSubclassOf(it, COLLECTION) }
        val collection = candidates.singleOrNull() ?: return null
        val of = constants(collection).firstOrNull { it.name == "OF" } ?: return null
        return classNamedBy(of.defaultValue, collection)?.takeIf { !it.isInterface && !it.isTrait }
    }

    /** The app's one non-abstract `\RageKit\RootStore` subclass; null when there are none or several. */
    fun rootStore(rk: RkProject, project: Project): PhpClass? = appClasses(rk, project)?.rootStores?.singleOrNull()

    /**
     * What the app's App subclass registers in `assets()` (`['images' => Images::class]`), group → class.
     * Empty when it can't be read: no App, several Apps registering assets, or `assets()` isn't one literal array.
     */
    fun assetGroups(rk: RkProject, project: Project): Map<String, PhpClass> =
        assetEntries(rk, project).mapValues { it.value.second }

    /** The `'images'` key literals of [assetGroups], group → literal (for navigation and rename). */
    fun assetGroupKeys(rk: RkProject, project: Project): Map<String, StringLiteralExpression> =
        assetEntries(rk, project).mapValues { it.value.first }

    private fun assetEntries(rk: RkProject, project: Project): Map<String, Pair<StringLiteralExpression, PhpClass>> {
        val apps = appClasses(rk, project)?.apps.orEmpty()
        val registering = apps.map { assetsOf(it) }.filter { it == null || it.isNotEmpty() }
        return registering.singleOrNull() ?: emptyMap()
    }

    /** One App's assets() entries; null when assets() is overridden but not a single literal array. */
    private fun assetsOf(app: PhpClass): Map<String, Pair<StringLiteralExpression, PhpClass>>? {
        val method = lineage(app).classes.firstNotNullOfOrNull { c -> ownMethods(c).firstOrNull { it.name.equals("assets", true) } }
            ?: return emptyMap()
        val array = singleReturnValue(method) as? ArrayCreationExpression ?: return null
        val out = LinkedHashMap<String, Pair<StringLiteralExpression, PhpClass>>()
        for (entry in array.hashElements) {
            val key = entry.key as? StringLiteralExpression ?: continue
            out[key.contents] = key to (classNamedBy(entry.value, method.containingClass ?: app) ?: continue)
        }
        return out
    }

    /** `AssetRegistry::templateName`: LOGO → logo, APP_LOGO → appLogo. */
    fun assetName(constant: String): String {
        val parts = constant.lowercase().split('_')
        return parts.first() + parts.drop(1).joinToString("") { it.replaceFirstChar(Char::uppercaseChar) }
    }

    /** A window's `static context(): string` returning `X::class` (or `'X'`): that interface. */
    fun contextInterface(window: PhpClass): PhpClass? {
        if (!isSubclassOf(window, WINDOW)) return null
        val method = staticMethod(window, "context") ?: return null
        return classNamedBy(singleReturnValue(method), method.containingClass ?: window)?.takeIf { it.isInterface }
    }

    /** A screen's `static window(): string` returning `X::class`: that Window subclass; null for Window itself or unknown. */
    fun windowOf(screen: PhpClass): PhpClass? {
        if (!isSubclassOf(screen, SCREEN)) return null
        val method = staticMethod(screen, "window") ?: return null
        return classNamedBy(singleReturnValue(method), method.containingClass ?: screen)?.takeIf { isSubclassOf(it, WINDOW) }
    }

    /** The app's child components (`SlintCompiler`: concrete Components that aren't Screens or Windows), by short name. */
    fun childComponents(rk: RkProject, project: Project): Map<String, PhpClass> = appClasses(rk, project)?.children.orEmpty()

    /** Child component short names that more than one class has (RageKit rejects the build; which one is meant is unknown). */
    fun ambiguousChildNames(rk: RkProject, project: Project): Set<String> = appClasses(rk, project)?.ambiguousChildren.orEmpty()

    /**
     * Whether [element]'s file is one of [rk]'s PHP sources: it is, or is under, a `sources:` entry. RageKit resolves
     * sources against the app folder, so `../shared` counts; for a source inside the app folder the file's nearest
     * project.yml must also be [rk]'s, which keeps a nested app's files out.
     */
    fun isInProject(element: PsiElement, rk: RkProject): Boolean = virtualFile(element)?.let { isInProject(it, rk) } ?: false

    private fun isInProject(vf: VirtualFile, rk: RkProject): Boolean {
        val source = rk.sources.firstOrNull { it == vf || VfsUtilCore.isAncestor(it, vf, true) } ?: return false
        if (!VfsUtilCore.isAncestor(rk.root, source, false)) return true
        return RkProjects.projectYml(vf)?.parent == rk.root
    }

    /** The child components of [file]'s app as elements (`ChildComponentCompiler`): props, grow/when/each, styled. */
    internal fun componentSpecs(file: PsiFile): Map<String, ElementSpec> {
        val vf = file.originalFile.virtualFile ?: return emptyMap()
        val rk = RkProjects.forFile(file.project, vf) ?: return emptyMap()
        return appClasses(rk, file.project)?.componentSpecs.orEmpty()
    }

    // ---- class hierarchy ---------------------------------------------------------------------------------

    /** Whether [cls] (an app class, not RageKit's) extends [baseFqn], one of RageKit's classes. */
    fun isSubclassOf(cls: PhpClass, baseFqn: String): Boolean {
        if (isRageKit(cls.fqn)) return false
        return rageKitAncestors(lineage(cls).base).any { it.equals(normalize(baseFqn), ignoreCase = true) }
    }

    fun isRageKit(fqn: String?): Boolean = fqn != null && normalize(fqn).startsWith("\\RageKit\\", ignoreCase = true)

    /** [cls] and its app parents up to the first RageKit class ([base]); [base] null when the chain ends elsewhere. */
    internal class Lineage(val classes: List<PhpClass>, val base: String?)

    internal fun lineage(cls: PhpClass): Lineage {
        val rk = rkOf(cls)
        val classes = mutableListOf<PhpClass>()
        val seen = HashSet<String>()
        var current: PhpClass? = cls
        while (current != null && seen.add(current.fqn.lowercase())) {
            classes += current
            val parent = current.superFQN?.takeIf { it.isNotEmpty() && it != "\\" } ?: return Lineage(classes, null)
            if (isRageKit(parent)) return Lineage(classes, normalize(parent))
            current = findClass(parent, rk, cls.project) ?: findParentOutsideSources(parent, rk, cls.project)
        }
        return Lineage(classes, null)
    }

    /**
     * A parent class that isn't among the app's sources (vendor/, an unlisted folder): PHP still loads it through the
     * autoloader and reflection follows it (introspect.php), so the hierarchy goes on there. The one copy under the
     * app's folder, else the only one in the project; null when there is none or it's ambiguous.
     */
    private fun findParentOutsideSources(fqn: String, rk: RkProject?, project: Project): PhpClass? {
        val all = PhpIndex.getInstance(project).getAnyByFQN(normalize(fqn)).filter { !it.isInterface && !it.isTrait }
        val root = rk?.root
        if (root != null) {
            all.filter { c -> virtualFile(c)?.let { VfsUtilCore.isAncestor(root, it, true) } == true }.singleOrNull()?.let { return it }
        }
        return all.singleOrNull()
    }

    /**
     * Whether [name] may be one of RageKit's base members ([BASE_MEMBERS_SHOWN]) that [cls] inherits but which can't
     * be read: RageKit's PHP isn't on disk for the app (composer install not run) or several copies compete.
     */
    fun mayBeUnreadBaseMember(cls: PhpClass, name: String): Boolean {
        if (BASE_MEMBERS_SHOWN.none { it.equals(name, ignoreCase = true) }) return false
        val lineage = lineage(cls)
        val rk = rkOf(cls)
        return rageKitAncestors(lineage.base).any { rageKitClass(it, rk, cls.project) == null }
    }

    /**
     * Whether the app may have a child component named [shortName] that couldn't be established: a concrete class of
     * that name among its sources whose parent chain ends at a class that can't be found (or is ambiguous), so
     * whether it is a Component is unknown.
     */
    fun mayBeChildComponent(rk: RkProject, shortName: String, project: Project): Boolean =
        PhpIndex.getInstance(project).getClassesByName(shortName).any { c ->
            !c.isAbstract && !c.isInterface && !c.isTrait && !isRageKit(c.fqn) && isInProject(c, rk) &&
                lineage(c).let { it.base == null && !it.classes.last().superFQN.isNullOrEmpty() && it.classes.last().superFQN != "\\" }
        }

    /** [base] and RageKit's classes above it, nearest first. */
    private fun rageKitAncestors(base: String?): List<String> {
        val out = mutableListOf<String>()
        var current = base?.let { name -> (RAGEKIT_PARENT.keys + RAGEKIT_PARENT.values).firstOrNull { it.equals(name, true) } ?: name }
        while (current != null && current !in out) {
            out += current
            current = RAGEKIT_PARENT[current]
        }
        return out
    }

    /** RageKit's own classes [cls] inherits from, as PSI (from the app's RageKit copy). */
    private fun baseClasses(lineage: Lineage, cls: PhpClass): List<PhpClass> {
        val rk = rkOf(cls)
        return rageKitAncestors(lineage.base).mapNotNull { rageKitClass(it, rk, cls.project) }
    }

    /** The class (or interface or trait) [fqn] for [rk]: the one among its sources; without [rk] the only one. */
    internal fun findClass(fqn: String, rk: RkProject?, project: Project): PhpClass? {
        val name = normalize(fqn)
        if (isRageKit(name)) return rageKitClass(name, rk, project)
        val all = PhpIndex.getInstance(project).getAnyByFQN(name)
        if (rk == null) return all.singleOrNull()
        return all.filter { isInProject(it, rk) }.singleOrNull()
    }

    /** RageKit's class [fqn], preferably the copy under [rk]'s RageKit root. */
    private fun rageKitClass(fqn: String, rk: RkProject?, project: Project): PhpClass? {
        val all = PhpIndex.getInstance(project).getAnyByFQN(normalize(fqn))
        val root = rk?.rageKitRoot
        if (root != null) all.firstOrNull { c -> virtualFile(c)?.let { VfsUtilCore.isAncestor(root, it, true) } == true }?.let { return it }
        return all.singleOrNull()
    }

    /** The class an expression names: `X::class`, `'X'`; in [owner]'s context for `self`/`static`/`parent`. */
    internal fun classNamedBy(value: PsiElement?, owner: PhpClass): PhpClass? = when (value) {
        is ClassConstantReference -> if (value.name.equals("class", true)) classOf(value.classReference, owner) else null
        is StringLiteralExpression -> value.contents.takeIf { plain(value) && it.isNotBlank() }?.let { findClass(it, rkOf(owner), owner.project) }
        else -> null
    }

    /** The class a `X::` qualifier refers to. */
    private fun classOf(reference: PsiElement?, owner: PhpClass): PhpClass? {
        if (reference !is ClassReference) return null
        return when (reference.text.lowercase()) {
            "self", "static" -> owner
            "parent" -> owner.superFQN?.takeIf { it.isNotEmpty() }?.let { findClass(it, rkOf(owner), owner.project) }
            else -> reference.fqn?.let { findClass(it, rkOf(owner), owner.project) }
        }
    }

    /** The first static method [name] declared by [cls] or an app parent (never RageKit's default). */
    internal fun staticMethod(cls: PhpClass, name: String): Method? =
        lineage(cls).classes.firstNotNullOfOrNull { c -> ownMethods(c).firstOrNull { it.isStatic && it.name.equals(name, true) } }

    /** The value of a method whose body is exactly `return <value>;`. */
    internal fun singleReturnValue(method: Method): PsiElement? {
        val body = PsiTreeUtil.getChildOfType(method, GroupStatement::class.java) ?: return null
        val statements = body.statements
        val only = statements.singleOrNull() as? PhpReturn ?: return null
        return only.argument
    }

    /** A string literal without interpolation (its contents are its value). */
    internal fun plain(literal: StringLiteralExpression): Boolean =
        !literal.isHeredoc && (literal.isSingleQuote || ('$' !in literal.contents && '\\' !in literal.contents))

    internal fun isAbsolutePath(path: String): Boolean = ABSOLUTE.containsMatchIn(path)

    /** A project-root-relative (or absolute) path, as `template()` declares it. */
    internal fun resolvePath(path: String, rk: RkProject): VirtualFile? {
        val normalized = path.replace('\\', '/')
        return if (isAbsolutePath(path)) rk.root.fileSystem.findFileByPath(normalized) else rk.root.findFileByRelativePath(normalized)
    }

    private fun ownFields(cls: PhpClass): List<Field> = cls.ownFields.toList() + traitsOf(cls).flatMap { it.ownFields.toList() }

    private fun ownMethods(cls: PhpClass): List<Method> = cls.ownMethods.toList() + traitsOf(cls).flatMap { it.ownMethods.toList() }

    private fun traitsOf(cls: PhpClass): List<PhpClass> {
        val out = mutableListOf<PhpClass>()
        val seen = HashSet<String>()
        fun walk(c: PhpClass) {
            for (trait in c.traits) if (seen.add(trait.fqn.lowercase())) {
                out += trait
                walk(trait)
            }
        }
        walk(cls)
        return out
    }

    private val RK_OF_KEY = Key.create<CachedValue<RkProject?>>("dev.ragekit.phpstorm.phpFileApp")

    /**
     * The app a PHP element belongs to: the nearest project.yml's app when the file is one of its sources; else the
     * one app whose `sources:` list it from outside (`../shared`); else (several or none) the nearest app, if any.
     */
    internal fun rkOf(element: PsiElement): RkProject? {
        val file = (element as? PsiFile ?: element.containingFile)?.originalFile
        if (file == null || file.virtualFile == null) return virtualFile(element)?.let { RkProjects.forFile(element.project, it) }
        // Only `file` may be used in the provider: it is kept with the cached value after the first call.
        return CachedValuesManager.getCachedValue(file, RK_OF_KEY) {
            CachedValueProvider.Result.create(
                file.virtualFile?.let { appListing(file.project, it) },
                PsiModificationTracker.MODIFICATION_COUNT, VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
            )
        }
    }

    private fun appListing(project: Project, vf: VirtualFile): RkProject? {
        val nearest = RkProjects.forFile(project, vf)
        if (nearest != null && isInProject(vf, nearest)) return nearest
        val listing = FilenameIndex.getVirtualFilesByName(RkProjects.PROJECT_YML, GlobalSearchScope.allScope(project))
            .mapNotNull { RkProjects.forFile(project, it) }
            .filter { it.root != nearest?.root && isInProject(vf, it) }
        return listing.singleOrNull() ?: nearest
    }

    private fun virtualFile(element: PsiElement): VirtualFile? =
        (element as? PsiFileSystemItem)?.virtualFile ?: element.containingFile?.originalFile?.virtualFile

    private fun normalize(fqn: String): String = "\\" + fqn.trimStart('\\')

    /** introspect.php `typeName`: `array` → `list`, nullable → `?T`, unknown → `mixed`. */
    internal fun typeName(type: PhpType): String {
        val types = type.types.filter { !it.equals("\\null", true) }
        val single = types.singleOrNull() ?: return "mixed"
        val primitives = setOf("int", "float", "string", "bool", "array", "mixed", "object", "iterable", "callable", "void", "true", "false")
        val bare = single.trimStart('\\')
        val name = when {
            bare.equals("array", true) || single.endsWith("[]") -> "list"
            bare.lowercase() in primitives -> bare.lowercase()
            else -> bare
        }
        val nullable = types.size < type.types.size
        return if (nullable && name != "mixed") "?$name" else name
    }

    // ---- per-app cache ------------------------------------------------------------------------------------

    /** What one app's PHP declares, cached on its project.yml until PHP or the file tree changes. */
    internal class AppClasses(
        /** Concrete Component subclasses with their kind. */
        val components: List<TemplateOwner>,
        val children: Map<String, PhpClass>,
        /** Short names several child components share. */
        val ambiguousChildren: Set<String>,
        val componentSpecs: Map<String, ElementSpec>,
        val rootStores: List<PhpClass>,
        val apps: List<PhpClass>,
        /** Template file → its owner; null value = several classes claim it. */
        val owners: Map<VirtualFile, TemplateOwner?>,
    )

    private val APP_KEY = Key.create<CachedValue<AppClasses?>>("dev.ragekit.phpstorm.appClasses")

    internal fun appClasses(rk: RkProject, project: Project): AppClasses? {
        val ymlFile = rk.root.findChild(RkProjects.PROJECT_YML) ?: return null
        val yml = PsiManager.getInstance(project).findFile(ymlFile) ?: return compute(rk, project)
        // Only `yml` may be used in the provider: it is kept with the cached value after the first call.
        return CachedValuesManager.getCachedValue(yml, APP_KEY) {
            val current = yml.virtualFile?.let { RkProjects.forFile(yml.project, it) }
            CachedValueProvider.Result.create(
                current?.let { compute(it, yml.project) },
                yml,
                PsiModificationTracker.getInstance(yml.project).forLanguage(PhpLanguage.INSTANCE),
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
            )
        }
    }

    private fun subclasses(fqn: String, rk: RkProject, project: Project): List<PhpClass> {
        val out = mutableListOf<PhpClass>()
        PhpIndex.getInstance(project).processAllSubclasses(fqn) { c ->
            if (!c.isAbstract && !c.isInterface && !c.isTrait && !isRageKit(c.fqn) && isInProject(c, rk) && isSubclassOf(c, fqn)) out += c
            true
        }
        return out.distinct().sortedBy { it.fqn.lowercase() }
    }

    private fun compute(rk: RkProject, project: Project): AppClasses {
        val components = subclasses(COMPONENT, rk, project).map { TemplateOwner(it, kindOf(it)) }
        val children = LinkedHashMap<String, PhpClass>()
        // Short names must be unique (SlintCompiler rejects duplicates); the first by FQN stands in meanwhile.
        val ambiguous = HashSet<String>()
        for (owner in components) if (owner.kind == OwnerKind.COMPONENT) {
            if (children.putIfAbsent(owner.phpClass.name, owner.phpClass) != null) ambiguous += owner.phpClass.name
        }
        val specs = children.mapValues { (short, cls) ->
            ElementSpec(
                name = short,
                props = publicProperties(cls).associate { it.name to PropSpec(it.name, typeName(it.declaredType), emptyList(), false) },
                events = emptySet(),
                children = false,
                styled = true,
                extraAttributes = setOf("grow", "when", "each"),
                windowOnly = false,
                source = ElementSource.COMPONENT,
            )
        }

        val byLiteral = HashMap<VirtualFile, MutableList<TemplateOwner>>()
        val byConvention = HashMap<VirtualFile, MutableList<TemplateOwner>>()
        for (owner in components) {
            when (val declared = OwnerResolver.declaredTemplate(owner.phpClass)) {
                is DeclaredTemplate.Literal -> resolvePath(declared.path, rk)?.let { byLiteral.getOrPut(it) { mutableListOf() } += owner }
                DeclaredTemplate.None -> OwnerResolver.conventionalTemplate(owner.phpClass, rk)?.let { byConvention.getOrPut(it) { mutableListOf() } += owner }
                DeclaredTemplate.Computed -> {}
            }
        }
        val owners = HashMap<VirtualFile, TemplateOwner?>()
        for (file in byLiteral.keys + byConvention.keys) {
            val candidates = byLiteral[file] ?: byConvention[file].orEmpty()
            owners[file] = candidates.singleOrNull()
        }
        return AppClasses(
            components, children, ambiguous, specs,
            rootStores = subclasses(ROOT_STORE, rk, project),
            apps = subclasses(APP, rk, project),
            owners = owners,
        )
    }

    internal fun kindOf(cls: PhpClass): OwnerKind = when {
        isSubclassOf(cls, SCREEN) -> OwnerKind.SCREEN
        isSubclassOf(cls, WINDOW) -> OwnerKind.WINDOW
        else -> OwnerKind.COMPONENT
    }
}
