package dev.ragekit.phpstorm.inspections

import com.intellij.codeInspection.LocalInspectionTool
import com.intellij.codeInspection.ProblemsHolder
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiElementVisitor
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.elements.PhpClassMember
import com.jetbrains.php.lang.psi.elements.PhpNamedElement
import dev.ragekit.phpstorm.lang.psi.RkAttributeValue
import dev.ragekit.phpstorm.lang.psi.RkCallExpr
import dev.ragekit.phpstorm.lang.psi.RkFile
import dev.ragekit.phpstorm.lang.psi.RkHandler
import dev.ragekit.phpstorm.lang.psi.RkLiteralExpr
import dev.ragekit.phpstorm.lang.psi.RkMemberExpr
import dev.ragekit.phpstorm.lang.psi.RkStoreExpr
import dev.ragekit.phpstorm.lang.psi.RkVariableExpr
import dev.ragekit.phpstorm.php.RkPhp
import dev.ragekit.phpstorm.php.TemplateOwner
import dev.ragekit.phpstorm.resolve.RkScope
import dev.ragekit.phpstorm.resolve.RkStyleReference
import dev.ragekit.phpstorm.resolve.RkVarTarget

/**
 * Template names that aren't in the PHP they point at, with RageKit's messages (`ExpressionCompiler`,
 * `ValueCompiler`, `StyleResolver`, `RowType`). Silent whenever the owner class is unknown (orphan template,
 * computed `template()`), and for each chain whose class can't be established: no single RootStore for
 * `$store`, a store property whose class doesn't resolve, a loop item without a known Collection `OF` class, or a
 * `STYLES` that can't be read completely, and for RageKit's base members (close, maximized…) when RageKit's PHP can't be read. A name RageKit would reject for another reason (a method used as a
 * property, a property called as a method) is left alone.
 */
class RkReferenceInspection : LocalInspectionTool() {
    override fun buildVisitor(holder: ProblemsHolder, isOnTheFly: Boolean): PsiElementVisitor {
        if (holder.file !is RkFile) return PsiElementVisitor.EMPTY_VISITOR
        return object : PsiElementVisitor() {
            override fun visitElement(element: PsiElement) {
                when (element) {
                    is RkVariableExpr -> variable(element, holder)
                    is RkCallExpr -> call(element, holder)
                    is RkMemberExpr -> member(element, holder)
                    is RkStoreExpr -> store(element, holder)
                    is RkAttributeValue, is RkLiteralExpr -> styles(element, holder)
                }
            }
        }
    }

    private fun owner(element: PsiElement): TemplateOwner? = RkScope.owner(element)

    /** A property, any public method or a constant of [cls] named [name]: something RageKit at least recognises. */
    private fun known(cls: PhpClass, name: String): Boolean =
        RkPhp.mayBeUnreadBaseMember(cls, name) ||
            RkPhp.publicProperties(cls).any { it.name == name } ||
            RkPhp.publicMethods(cls, withoutRequiredParams = false).any { it.name.equals(name, ignoreCase = true) } ||
            RkPhp.constants(cls).any { it.name == name }

    /** Member names in declaration order (as reflection lists them), each class's own before its parents'. */
    private fun declared(members: List<PhpNamedElement>): List<String> {
        val byClass = LinkedHashMap<PsiElement?, MutableList<PhpNamedElement>>()
        for (member in members) byClass.getOrPut((member as? PhpClassMember)?.containingClass) { mutableListOf() } += member
        return byClass.values.flatMap { group -> group.sortedBy { it.textOffset } }.map { it.name }
    }

    private fun notFound(name: String, cls: PhpClass) = "'$name' is not a property, method or constant of ${cls.name}"

    /** `$x` (ExpressionCompiler::variable). */
    private fun variable(expr: RkVariableExpr, holder: ProblemsHolder) {
        val token = expr.variableElement
        if (!token.text.startsWith("$")) return // a legacy handler's bare `item`: loop variables only
        val name = expr.name
        if (name.isEmpty() || name in SPECIAL) return
        val owner = owner(expr) ?: return
        if (RkScope.resolveVariable(name, expr) != null || known(owner.phpClass, name)) return
        val range = rangeIn(expr, token).let { it.grown(-1).shiftRight(1) }
        holder.registerProblem(expr, range, notFound(name, owner.phpClass),
            *RkQuickFixes.changeTo(name, RkScope.visibleVariables(expr).keys - SPECIAL))
    }

    /** `greeting()` in an expression, `increment` / `press('x')` as a handler. */
    private fun call(expr: RkCallExpr, holder: ProblemsHolder) {
        if (expr.isContext) return
        val inHandler = expr.parent is RkHandler
        // ExpressionCompiler: count() is built in unless the owner has a `count` method (then it's that, and known).
        if (!inHandler && expr.name.equals("count", ignoreCase = true)) return
        method(expr, expr.nameElement, expr.name, inHandler, holder)
    }

    /** A call of the owner's method (`ExpressionCompiler::call`, `ValueCompiler::ragebladeHandler`). */
    private fun method(expr: PsiElement, nameElement: PsiElement, name: String, inHandler: Boolean, holder: ProblemsHolder) {
        val owner = owner(expr) ?: return
        val cls = owner.phpClass
        val methods = RkPhp.publicMethods(cls, withoutRequiredParams = false)
        if (methods.any { it.name.equals(name, ignoreCase = true) } || RkPhp.mayBeUnreadBaseMember(cls, name)) return
        val range = rangeIn(expr, nameElement)
        if (inHandler) {
            holder.registerProblem(expr, range, "'$name' is not a public method of ${cls.name}",
                *RkQuickFixes.changeTo(name, methods.map { it.name }))
        } else {
            if (known(cls, name)) return
            holder.registerProblem(expr, range, notFound(name, cls),
                *RkQuickFixes.changeTo(name, RkPhp.publicMethods(cls, withoutRequiredParams = true).map { it.name }))
        }
    }

    /** `$this->m()` (a call of the owner's method) and `$item->x` (RowType::field). */
    private fun member(expr: RkMemberExpr, holder: ProblemsHolder) {
        val token = expr.memberElement ?: return
        val name = expr.memberName ?: return
        when (expr.qualifier.name) {
            "this" -> method(expr, token, name, inHandler = expr.parent is RkHandler, holder)
            "context", "store", "assets" -> return
            else -> {
                if (owner(expr) == null) return
                val item = RkScope.resolveVariable(expr.qualifier.name, expr) as? RkVarTarget.LoopItem ?: return
                val cls = item.itemClass ?: return
                val properties = declared(RkPhp.publicProperties(cls))
                val methods = RkPhp.publicMethods(cls, withoutRequiredParams = false)
                if (name in properties || methods.any { it.name.equals(name, ignoreCase = true) }) return
                val computed = declared(RkPhp.publicMethods(cls, withoutRequiredParams = true))
                val label = "\$${expr.qualifier.name}->$name" + if (expr.isCall) "()" else ""
                val members = (properties + computed.map { "$it()" }).joinToString(", ")
                holder.registerProblem(expr, rangeIn(expr, token),
                    "$label: ${cls.name} has no public property or method '$name' (it has: $members)",
                    *RkQuickFixes.changeTo(name, if (expr.isCall) computed else properties))
            }
        }
    }

    /** `$store->s->m` (ValueCompiler::store / storeValue). */
    private fun store(expr: RkStoreExpr, holder: ProblemsHolder) {
        val storeToken = expr.storeElement ?: return
        val storeName = expr.storeName ?: return
        if (owner(expr) == null) return
        val rk = RkScope.rk(expr) ?: return
        val root = RkPhp.rootStore(rk, expr.project) ?: return
        val field = RkScope.storeField(storeName, expr)
        if (field == null) {
            val stores = RkPhp.publicProperties(root).filter { RkScope.classOfType(it.declaredType, expr) != null }.map { it.name }
            holder.registerProblem(expr, rangeIn(expr, storeToken),
                "\$store->$storeName: ${root.name} has no store '$storeName' (its stores: ${stores.joinToString(", ")})",
                *RkQuickFixes.changeTo(storeName, stores))
            return
        }
        val memberToken = expr.memberElement ?: return
        val member = expr.memberName ?: return
        val cls = RkScope.classOfType(field.declaredType, expr) ?: return
        val properties = declared(RkPhp.publicProperties(cls))
        val methods = declared(RkPhp.publicMethods(cls, withoutRequiredParams = false))
        if (member in properties || methods.any { it.equals(member, ignoreCase = true) }) return
        val members = (properties + methods.map { "$it()" }).joinToString(", ")
        holder.registerProblem(expr, rangeIn(expr, memberToken),
            "\$store->$storeName->$member: '$member' is not a property or method of ${cls.name} (it has: $members)",
            *RkQuickFixes.changeTo(member, properties + methods))
    }

    /** Words of `style="a b"` and names in `@style([...])` (StyleResolver::named). */
    private fun styles(element: PsiElement, holder: ProblemsHolder) {
        val references = element.references.filterIsInstance<RkStyleReference>()
        if (references.isEmpty()) return
        val owner = owner(element) ?: return
        val styles = RkPhp.stylesIfKnown(owner.phpClass) ?: return
        for (reference in references) {
            val name = reference.rangeInElement.substring(element.text)
            if (name in styles) continue
            holder.registerProblem(element, reference.rangeInElement,
                "style '$name' isn't in ${owner.phpClass.name}::STYLES", *RkQuickFixes.changeTo(name, styles.keys))
        }
    }

    private companion object {
        /** RageKit's own names; `$context` outside a window template is RageKit's to explain. */
        val SPECIAL = setOf("store", "assets", "this", "context")
    }
}
