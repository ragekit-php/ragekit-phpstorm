package dev.ragekit.phpstorm.lang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiReference
import com.intellij.psi.tree.IElementType
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.resolve.RkReferences

/** A Rageblade expression (RageKit's `Cli/Rageblade/Parser.php` nodes). */
sealed interface RkExpr : PsiElement

private fun PsiElement.exprChildren(): List<RkExpr> = children.filterIsInstance<RkExpr>()

private fun PsiElement.tokens(type: IElementType): List<PsiElement> {
    val out = mutableListOf<PsiElement>()
    var child = firstChild
    while (child != null) {
        if (child.node.elementType == type) out += child
        child = child.nextSibling
    }
    return out
}

/** The expression children after the first [type] token (or before it, with [before]). */
private fun PsiElement.exprsAround(type: IElementType, before: Boolean): List<RkExpr> {
    val out = mutableListOf<RkExpr>()
    var seen = false
    var child = firstChild
    while (child != null) {
        if (child.node.elementType == type && !seen) seen = true
        else if (child is RkExpr && seen != before) out += child
        child = child.nextSibling
    }
    return out
}

/** `(a, b)` after a call. */
class RkArgumentList(node: ASTNode) : ASTWrapperPsiElement(node) {
    val args: List<RkExpr> get() = exprChildren()
}

/** `$name` (or, in a `method(item)` handler, a bare item name). */
class RkVariableExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    val variableElement: PsiElement get() = firstChild

    /** Without the `$`. */
    override fun getName(): String = variableElement.text.removePrefix("$")
}

/** `$item->x`, `$item->x()`, `$this->m()`, `$context->m()`. */
class RkMemberExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    val qualifier: RkVariableExpr get() = findNotNullChildByClass(RkVariableExpr::class.java)

    val memberElement: PsiElement? get() = findChildByType(RkTokenTypes.IDENT)

    /** Null while not typed yet (`$item->`). */
    val memberName: String? get() = memberElement?.text

    val argumentList: RkArgumentList? get() = findChildByClass(RkArgumentList::class.java)

    val isCall: Boolean get() = argumentList != null

    val args: List<RkExpr> get() = argumentList?.args ?: emptyList()
}

/** `$store->session->userName`, `$store->session->signIn($name)`. */
class RkStoreExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    val storeElement: PsiElement? get() = tokens(RkTokenTypes.IDENT).getOrNull(0)

    val storeName: String? get() = storeElement?.text

    val memberElement: PsiElement? get() = tokens(RkTokenTypes.IDENT).getOrNull(1)

    val memberName: String? get() = memberElement?.text

    val argumentList: RkArgumentList? get() = findChildByClass(RkArgumentList::class.java)

    val isCall: Boolean get() = argumentList != null

    val args: List<RkExpr> get() = argumentList?.args ?: emptyList()
}

/** `$assets->images->logo`. */
class RkAssetsExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    val groupElement: PsiElement? get() = tokens(RkTokenTypes.IDENT).getOrNull(0)

    val group: String? get() = groupElement?.text

    val imageElement: PsiElement? get() = tokens(RkTokenTypes.IDENT).getOrNull(1)

    val image: String? get() = imageElement?.text
}

/**
 * `greeting()`, `press('x')`; in a handler also a bare `increment` (`hasParens = false`) and the
 * older `context.refresh` form ([isContext]).
 */
class RkCallExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    val nameElement: PsiElement get() = tokens(RkTokenTypes.IDENT).last()

    override fun getName(): String = nameElement.text

    /** `context.method` in a handler without `$` (RageKit's legacy handler syntax). */
    val isContext: Boolean get() = tokens(RkTokenTypes.IDENT).size >= 2

    val argumentList: RkArgumentList? get() = findChildByClass(RkArgumentList::class.java)

    val hasParens: Boolean get() = argumentList != null

    val args: List<RkExpr> get() = argumentList?.args ?: emptyList()
}

/** `self::MAX`, `static::MAX`. */
class RkConstExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    /** `self` or `static`. */
    val keywordElement: PsiElement get() = firstChild

    val nameElement: PsiElement?
        get() {
            val colons = findChildByType<PsiElement>(RkTokenTypes.DOUBLE_COLON) ?: return null
            var next = colons.nextSibling
            while (next != null && next.node.elementType == RkTokenTypes.WHITE_SPACE) next = next.nextSibling
            return next
        }

    override fun getName(): String? = nameElement?.text
}

/** `1`, `1.5`, `'text'`, `"text"`, `true`, `false` (and `null`, which RageKit rejects). */
class RkLiteralExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    override fun getReferences(): Array<PsiReference> = RkReferences.of(this)

    override fun getReference(): PsiReference? = references.firstOrNull()

    enum class Kind { INT, FLOAT, STRING, BOOL, NULL }

    val kind: Kind
        get() = when (firstChild.node.elementType) {
            RkTokenTypes.INT -> Kind.INT
            RkTokenTypes.FLOAT -> Kind.FLOAT
            RkTokenTypes.STRING -> Kind.STRING
            else -> if (text.equals("null", ignoreCase = true)) Kind.NULL else Kind.BOOL
        }

    /** The value: a Long, Double, String (unquoted), Boolean, or null. */
    val value: Any?
        get() = when (kind) {
            Kind.INT -> parseInt(text)
            Kind.FLOAT -> text.replace("_", "").toDoubleOrNull()
            Kind.STRING -> unquote(text)
            Kind.BOOL -> text.equals("true", ignoreCase = true)
            Kind.NULL -> null
        }

    /** The unquoted string of a string literal, else null. */
    val stringValue: String? get() = if (kind == Kind.STRING) unquote(text) else null

    private companion object {
        fun parseInt(text: String): Long? {
            val t = text.replace("_", "")
            return when {
                t.startsWith("0x", true) -> t.substring(2).toLongOrNull(16)
                t.startsWith("0b", true) -> t.substring(2).toLongOrNull(2)
                t.length > 1 && t.startsWith("0") -> t.toLongOrNull(8)
                else -> t.toLongOrNull()
            }
        }

        /** Parser::unquote(): '…' unescapes \\ and \'; "…" follows stripcslashes. */
        fun unquote(literal: String): String {
            if (literal.isEmpty()) return literal
            val quote = literal[0]
            val inner = literal.substring(1, if (literal.length >= 2 && literal.last() == quote) literal.length - 1 else literal.length)
            val out = StringBuilder()
            var i = 0
            while (i < inner.length) {
                val c = inner[i]
                if (c == '\\' && i + 1 < inner.length) {
                    val n = inner[i + 1]
                    if (quote == '\'') {
                        if (n == '\\' || n == '\'') { out.append(n); i += 2; continue }
                    } else {
                        val mapped = when (n) {
                            'n' -> '\n'; 't' -> '\t'; 'r' -> '\r'; 'v' -> '\u000B'; 'f' -> '\u000C'
                            'a' -> '\u0007'; 'b' -> '\b'; '0' -> '\u0000'
                            else -> n
                        }
                        out.append(mapped); i += 2; continue
                    }
                }
                out.append(c)
                i++
            }
            return out.toString()
        }
    }
}

/** `a OP b`, OP one of `|| && === !== == != < <= > >= . + - * / %`. */
class RkBinaryExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    val operatorElement: PsiElement? get() = findChildByType(RkTokenTypes.OP)

    val operator: String get() = operatorElement?.text ?: ""

    val left: RkExpr? get() = exprsAround(RkTokenTypes.OP, before = true).firstOrNull()

    val right: RkExpr? get() = exprsAround(RkTokenTypes.OP, before = false).firstOrNull()
}

/** `!a`, `-a`. */
class RkUnaryExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    val operatorElement: PsiElement get() = firstChild

    val operator: String get() = operatorElement.text

    val operand: RkExpr? get() = findChildByClass(RkExpr::class.java)
}

/** `a ? b : c`. */
class RkTernaryExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    val condition: RkExpr? get() = exprsAround(RkTokenTypes.QUESTION, before = true).firstOrNull()

    val thenExpr: RkExpr?
        get() {
            val afterQuestion = exprsAround(RkTokenTypes.QUESTION, before = false)
            val afterColon = exprsAround(RkTokenTypes.COLON, before = false)
            return afterQuestion.firstOrNull { it !in afterColon }
        }

    val elseExpr: RkExpr? get() = if (findChildByType<PsiElement>(RkTokenTypes.COLON) == null) null else exprsAround(RkTokenTypes.COLON, before = false).firstOrNull()
}

/** `(a)`. */
class RkParenExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    val inner: RkExpr? get() = findChildByClass(RkExpr::class.java)
}

/** `['row', 'selected' => $isSelected]`. */
class RkArrayExpr(node: ASTNode) : ASTWrapperPsiElement(node), RkExpr {
    val items: List<RkArrayItem> get() = findChildrenByClass(RkArrayItem::class.java).toList()
}

/** One array entry: `value` or `key => value` ([key] is null in the first form). */
class RkArrayItem(node: ASTNode) : ASTWrapperPsiElement(node) {
    private val hasArrow: Boolean get() = findChildByType<PsiElement>(RkTokenTypes.FAT_ARROW) != null

    val key: RkExpr? get() = if (hasArrow) exprsAround(RkTokenTypes.FAT_ARROW, before = true).firstOrNull() else null

    val value: RkExpr?
        get() = if (hasArrow) exprsAround(RkTokenTypes.FAT_ARROW, before = false).firstOrNull() else exprChildren().firstOrNull()
}
