package dev.ragekit.phpstorm.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.completion.CompletionContributor
import com.intellij.codeInsight.completion.CompletionInitializationContext
import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.completion.CompletionProvider
import com.intellij.codeInsight.completion.CompletionResultSet
import com.intellij.codeInsight.completion.CompletionType
import com.intellij.codeInsight.completion.CompletionUtil
import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.completion.util.ParenthesesInsertHandler
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.icons.AllIcons
import com.intellij.patterns.PlatformPatterns.psiElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import com.intellij.psi.tree.IElementType
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.ProcessingContext
import com.jetbrains.php.lang.psi.elements.Field
import com.jetbrains.php.lang.psi.elements.Method
import com.jetbrains.php.lang.psi.elements.PhpClass
import com.jetbrains.php.lang.psi.resolve.types.PhpType
import dev.ragekit.phpstorm.lang.RkIcons
import dev.ragekit.phpstorm.lang.RkLanguage
import dev.ragekit.phpstorm.lang.lexer.RkTokenTypes
import dev.ragekit.phpstorm.lang.psi.RkArrayExpr
import dev.ragekit.phpstorm.lang.psi.RkArrayItem
import dev.ragekit.phpstorm.lang.psi.RkAttribute
import dev.ragekit.phpstorm.lang.psi.RkLiteralExpr
import dev.ragekit.phpstorm.lang.psi.RkStyleDirective
import dev.ragekit.phpstorm.lang.psi.RkTag
import dev.ragekit.phpstorm.model.ElementCatalog
import dev.ragekit.phpstorm.model.ElementCatalogs
import dev.ragekit.phpstorm.model.ElementSource
import dev.ragekit.phpstorm.model.ElementSpec
import dev.ragekit.phpstorm.model.StyleProperties
import dev.ragekit.phpstorm.php.OwnerKind
import dev.ragekit.phpstorm.php.RkPhp
import dev.ragekit.phpstorm.resolve.RkScope
import dev.ragekit.phpstorm.resolve.RkVarTarget

/**
 * Completion in `.rk` templates, by the token the caret is in (the dummy identifier is inserted there, so a
 * half-typed `<`, `$`, `->` or `@` still lexes as a name). The PSI around the caret may be an error node, so
 * context comes from neighbouring tokens and the document text; every PHP lookup goes through the cached
 * [RkPhp] / [RkScope] / [ElementCatalogs] lookups.
 */
class RkCompletionContributor : CompletionContributor() {
    init {
        extend(CompletionType.BASIC, token(RkTokenTypes.TAG_NAME), provider(::tagNames))
        extend(CompletionType.BASIC, token(RkTokenTypes.ATTR_NAME), provider(::attributeNames))
        extend(CompletionType.BASIC, token(RkTokenTypes.ATTR_TEXT), provider(::attributeValues))
        extend(CompletionType.BASIC, token(RkTokenTypes.VARIABLE), provider(::variables))
        extend(CompletionType.BASIC, token(RkTokenTypes.IDENT), provider(::identifiers))
        extend(CompletionType.BASIC, token(RkTokenTypes.TEXT), provider(::directives))
        extend(CompletionType.BASIC, token(RkTokenTypes.STRING), provider(::styleDirectiveKeys))
    }

    override fun beforeCompletion(context: CompletionInitializationContext) {
        // No trailing space: `$IntellijIdeaRulezzz->` and `<ui:IntellijIdeaRulezzz` stay one token.
        context.dummyIdentifier = CompletionUtil.DUMMY_IDENTIFIER_TRIMMED
    }

    private fun token(type: IElementType) = psiElement(type).withLanguage(RkLanguage)

    private fun provider(body: (CompletionParameters, CompletionResultSet) -> Unit) =
        object : CompletionProvider<CompletionParameters>() {
            override fun addCompletions(parameters: CompletionParameters, context: ProcessingContext, result: CompletionResultSet) =
                body(parameters, result)
        }

    // ---- elements -------------------------------------------------------------------------------------------

    private fun tagNames(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        val tag = position.parent as? RkTag ?: return
        val typed = typedBefore(parameters) { isNameChar(it) }
        val catalog = ElementCatalogs.forFile(parameters.originalFile)
        val out = result.withPrefixMatcher(typed)
        val colon = typed.indexOf(':')
        if (colon >= 0) {
            val prefix = typed.substring(0, colon)
            val kit = ElementCatalog.namespaceOf(tag, prefix) ?: return
            for (spec in catalog.kitsByName[kit].orEmpty().values) out.addElement(element("$prefix:${spec.name}", spec))
            out.stopHere()
            return
        }
        val window = RkScope.owner(position)?.kind == OwnerKind.WINDOW
        for (spec in catalog.elements.values) {
            if (spec.windowOnly && !window) continue
            out.addElement(element(spec.name, spec))
        }
        // Elements of kits bound to a prefix here (`xmlns:ui="icons"` → `ui:ImageButton`).
        for ((prefix, kit) in declaredPrefixes(tag)) {
            for (spec in catalog.kitsByName[kit].orEmpty().values) out.addElement(element("$prefix:${spec.name}", spec))
        }
        out.stopHere()
    }

    private fun element(name: String, spec: ElementSpec): LookupElement =
        LookupElementBuilder.create(name)
            .withIcon(RkIcons.FILE)
            .withTypeText(when (spec.source) {
                ElementSource.KIT -> "kit"
                ElementSource.BUILTIN -> "built-in"
                ElementSource.COMPONENT -> "component"
            })

    /** `xmlns:p="kit"` declarations on [tag] and its ancestors, nearest first. */
    private fun declaredPrefixes(tag: RkTag): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var current: RkTag? = tag
        while (current != null) {
            for (attribute in current.attributes) {
                val name = attribute.name
                if (name.startsWith("xmlns:")) {
                    val kit = attribute.value?.literalText ?: continue
                    out.putIfAbsent(name.removePrefix("xmlns:"), kit)
                }
            }
            current = current.parentTag
        }
        return out
    }

    // ---- attributes -----------------------------------------------------------------------------------------

    private fun attributeNames(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        val tag = PsiTreeUtil.getParentOfType(position, RkTag::class.java) ?: return
        val current = PsiTreeUtil.getParentOfType(position, RkAttribute::class.java)
        val spec = ElementCatalogs.forFile(parameters.originalFile).find(tag) ?: return
        val present = tag.attributes.filter { it != current }.map { it.name }.toSet()
        val out = result.withPrefixMatcher(typedBefore(parameters) { isNameChar(it) })
        fun add(name: String, type: String, priority: Double) {
            if (name in present) return
            val item = LookupElementBuilder.create(name).withTypeText(type).withInsertHandler(ATTRIBUTE_VALUE)
            out.addElement(PrioritizedLookupElement.withPriority(item, priority))
        }
        for (prop in spec.props.values) add(prop.name, prop.type, 3.0)
        for (event in spec.events) add(event, "event", 3.0)
        for (extra in spec.extraAttributes) add(extra, "attribute", 2.0)
        if (spec.styled) {
            add("style", "style", 2.0)
            for (name in StyleProperties.names) add(name, "style property", 1.0)
        }
        out.stopHere()
    }

    private fun attributeValues(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        val attribute = PsiTreeUtil.getParentOfType(position, RkAttribute::class.java) ?: return
        val name = attribute.name
        val out = result.withPrefixMatcher(typedBefore(parameters) { !it.isWhitespace() && it != '"' && it != '\'' && it != '}' })
        when {
            name == "style" -> addStyleNames(position, out)
            name.startsWith("xmlns:") -> {
                for (kit in ElementCatalogs.forFile(parameters.originalFile).kitsByName.keys) {
                    out.addElement(LookupElementBuilder.create(kit).withTypeText("kit"))
                }
            }
            else -> {
                val tag = attribute.tag ?: return
                val prop = ElementCatalogs.forFile(parameters.originalFile).find(tag)?.props?.get(name) ?: return
                for (value in prop.enumValues) out.addElement(LookupElementBuilder.create(value).withTypeText(prop.name))
            }
        }
        out.stopHere()
    }

    /** The owner's `STYLES` keys. */
    private fun addStyleNames(position: PsiElement, out: CompletionResultSet) {
        val owner = RkScope.owner(position) ?: return
        for ((key, literal) in RkPhp.styles(owner.phpClass)) {
            out.addElement(LookupElementBuilder.create(literal, key).withIcon(AllIcons.Nodes.Constant).withTypeText("style"))
        }
    }

    /** A style name in `@style([...])`: a keyless entry `'row'` or the key of `'row' => …` (not a value). */
    private fun styleDirectiveKeys(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        val literal = position.parent as? RkLiteralExpr ?: return
        val item = literal.parent as? RkArrayItem ?: return
        val array = item.parent as? RkArrayExpr ?: return
        val directive = PsiTreeUtil.getParentOfType(array, RkStyleDirective::class.java) ?: return
        if (directive.array != array) return
        val isName = if (item.key != null) item.key == literal else item.value == literal
        if (!isName) return
        val out = result.withPrefixMatcher(typedBefore(parameters) { it != '\'' && it != '"' && !it.isWhitespace() })
        addStyleNames(position, out)
        out.stopHere()
    }

    // ---- expressions ----------------------------------------------------------------------------------------

    private fun variables(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        val out = result.withPrefixMatcher(typedBefore(parameters) { isIdentChar(it) })
        val owner = RkScope.owner(position)
        val handler = inHandler(position)
        for ((name, target) in RkScope.visibleVariables(position)) {
            // A handler calls something: on the store, the owner or the window's context.
            if (handler && target !is RkVarTarget.Store && target !is RkVarTarget.This && target !is RkVarTarget.Context) continue
            val item = when (target) {
                is RkVarTarget.OwnerProperty -> php(target.field, name)
                is RkVarTarget.LoopItem -> LookupElementBuilder.create(target.decl, name)
                    .withIcon(AllIcons.Nodes.Variable).withTypeText(target.itemClass?.name ?: "mixed")
                is RkVarTarget.LoopIndex -> LookupElementBuilder.create(target.decl, name)
                    .withIcon(AllIcons.Nodes.Variable).withTypeText("int")
                is RkVarTarget.EachItem -> LookupElementBuilder.create(name).withIcon(AllIcons.Nodes.Variable).withTypeText("mixed")
                RkVarTarget.Store -> special(name, RkScope.rk(position)?.let { RkPhp.rootStore(it, position.project)?.name } ?: "store")
                RkVarTarget.Assets -> special(name, "assets")
                RkVarTarget.This -> special(name, owner?.phpClass?.name ?: "this")
                RkVarTarget.Context -> special(name, owner?.phpClass?.let { RkPhp.contextInterface(it)?.name } ?: "context")
            }
            out.addElement(item)
        }
        out.stopHere()
    }

    private fun special(name: String, type: String) =
        LookupElementBuilder.create(name).withIcon(AllIcons.Nodes.Variable).withTypeText(type).bold()

    private fun identifiers(parameters: CompletionParameters, result: CompletionResultSet) {
        val position = parameters.position
        val out = result.withPrefixMatcher(typedBefore(parameters) { isIdentChar(it) })
        val prev = prevToken(position)
        when (prev?.node?.elementType) {
            RkTokenTypes.ARROW -> members(position, prev, out)
            RkTokenTypes.DOUBLE_COLON -> {
                val keyword = prevToken(prev)?.text?.lowercase()
                if (keyword == "self" || keyword == "static") {
                    val owner = RkScope.owner(position) ?: return
                    for (constant in RkPhp.constants(owner.phpClass)) out.addElement(php(constant, constant.name))
                }
            }
            RkTokenTypes.AS -> return
            else -> {
                val owner = RkScope.owner(position) ?: return
                if (inHandler(position)) {
                    val before = prev?.takeIf { it.text == "." }?.let { prevToken(it) }
                    if (before?.text == "context") {
                        // Legacy `context.method`.
                        if (owner.kind != OwnerKind.WINDOW) return
                        val context = RkPhp.contextInterface(owner.phpClass) ?: return
                        for (m in RkPhp.publicMethods(context, withoutRequiredParams = false)) out.addElement(handlerMethod(m))
                    } else if (before == null) {
                        for (m in RkPhp.publicMethods(owner.phpClass, withoutRequiredParams = false)) out.addElement(handlerMethod(m))
                    }
                } else {
                    for (m in RkPhp.publicMethods(owner.phpClass, withoutRequiredParams = true)) out.addElement(call(m))
                    if (RkPhp.publicMethods(owner.phpClass, withoutRequiredParams = false).none { it.name.equals("count", true) }) {
                        out.addElement(LookupElementBuilder.create("count").withIcon(AllIcons.Nodes.Function)
                            .withTypeText("int").withTailText("(\$list)", true)
                            .withInsertHandler(ParenthesesInsertHandler.WITH_PARAMETERS))
                    }
                }
            }
        }
        out.stopHere()
    }

    /** `$x->…`, `$store->s->…`, `$assets->g->…` at the identifier after [arrow]. */
    private fun members(position: PsiElement, arrow: PsiElement, out: CompletionResultSet) {
        val qualifier = prevToken(arrow) ?: return
        when (qualifier.node.elementType) {
            RkTokenTypes.VARIABLE -> {
                val name = qualifier.text.removePrefix("$")
                when (val target = RkScope.resolveVariable(name, qualifier)) {
                    RkVarTarget.Store -> {
                        val rk = RkScope.rk(position) ?: return
                        val root = RkPhp.rootStore(rk, position.project) ?: return
                        for (field in RkPhp.publicProperties(root)) out.addElement(php(field, field.name))
                    }
                    RkVarTarget.Assets -> {
                        val rk = RkScope.rk(position) ?: return
                        for ((group, cls) in RkPhp.assetGroups(rk, position.project)) {
                            out.addElement(LookupElementBuilder.create(cls, group).withIcon(AllIcons.Nodes.Class).withTypeText(cls.name))
                        }
                    }
                    RkVarTarget.This -> {
                        val owner = RkScope.owner(position) ?: return
                        for (m in RkPhp.publicMethods(owner.phpClass, withoutRequiredParams = false)) out.addElement(call(m))
                    }
                    RkVarTarget.Context -> {
                        val owner = RkScope.owner(position) ?: return
                        val context = RkPhp.contextInterface(owner.phpClass) ?: return
                        for (m in RkPhp.publicMethods(context, withoutRequiredParams = false)) out.addElement(call(m))
                    }
                    is RkVarTarget.LoopItem -> {
                        val cls = target.itemClass ?: return
                        for (field in RkPhp.publicProperties(cls)) out.addElement(php(field, field.name))
                        for (m in RkPhp.publicMethods(cls, withoutRequiredParams = true)) out.addElement(call(m))
                    }
                    else -> return
                }
            }
            RkTokenTypes.IDENT -> {
                val outerArrow = prevToken(qualifier)?.takeIf { it.node.elementType == RkTokenTypes.ARROW } ?: return
                val root = prevToken(outerArrow)?.takeIf { it.node.elementType == RkTokenTypes.VARIABLE } ?: return
                when (root.text) {
                    "\$store" -> {
                        val cls = RkScope.storeClass(qualifier.text, position) ?: return
                        for (field in RkPhp.publicProperties(cls)) out.addElement(php(field, field.name))
                        for (m in RkPhp.publicMethods(cls, withoutRequiredParams = false)) out.addElement(call(m))
                    }
                    "\$assets" -> {
                        val cls = RkScope.assetGroupClass(qualifier.text, position) ?: return
                        for (constant in RkPhp.constants(cls)) {
                            out.addElement(LookupElementBuilder.create(constant, RkPhp.assetName(constant.name))
                                .withIcon(constant.getIcon(0)).withTailText(" ${constant.name}", true).withTypeText(cls.name))
                        }
                    }
                }
            }
        }
    }

    /** A PHP property or constant, with its type and icon. */
    private fun php(field: Field, name: String): LookupElement =
        LookupElementBuilder.create(field, name).withIcon(field.getIcon(0)).withTypeText(shortType(field.declaredType))

    /** A method in an expression: `name()`, caret inside when it takes parameters. */
    private fun call(method: Method): LookupElement =
        LookupElementBuilder.create(method, method.name).withIcon(method.getIcon(0))
            .withTailText(parameterTail(method), true)
            .withTypeText(shortType(method.declaredType))
            .withInsertHandler(if (method.parameters.isEmpty()) ParenthesesInsertHandler.NO_PARAMETERS else ParenthesesInsertHandler.WITH_PARAMETERS)

    /** A method in a handler: `name` when it takes no parameters, else `name()` with the caret inside. */
    private fun handlerMethod(method: Method): LookupElement {
        val item = LookupElementBuilder.create(method, method.name).withIcon(method.getIcon(0))
            .withTailText(parameterTail(method), true)
            .withTypeText(shortType(method.declaredType))
        return if (method.parameters.isEmpty()) item else item.withInsertHandler(ParenthesesInsertHandler.WITH_PARAMETERS)
    }

    private fun parameterTail(method: Method) = method.parameters.joinToString(", ", "(", ")") { "\$" + it.name }

    // ---- directives -----------------------------------------------------------------------------------------

    private fun directives(parameters: CompletionParameters, result: CompletionResultSet) {
        val text = parameters.editor.document.charsSequence
        val typed = typedBefore(parameters) { isIdentChar(it) }
        var i = parameters.offset - typed.length - 1
        if (i < 0 || text[i] != '@') return
        i--
        while (i >= 0 && (text[i] == ' ' || text[i] == '\t')) i--
        if (i >= 0 && text[i] != '\n' && text[i] != '\r') return
        val out = result.withPrefixMatcher(typed)
        for (directive in DIRECTIVES) {
            val item = LookupElementBuilder.create(directive).bold()
            out.addElement(if (directive in WITH_ARGS) item.withTailText(" (…)", true).withInsertHandler(DIRECTIVE_ARGS) else item)
        }
        out.stopHere()
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    /** What was typed before the caret, as far back as [accept] holds (from the real document, not the copy). */
    private fun typedBefore(parameters: CompletionParameters, accept: (Char) -> Boolean): String {
        val text = parameters.editor.document.charsSequence
        val end = parameters.offset
        var start = end
        while (start > 0 && accept(text[start - 1])) start--
        return text.subSequence(start, end).toString()
    }

    /** The previous token that isn't whitespace. */
    private fun prevToken(element: PsiElement): PsiElement? {
        var prev = PsiTreeUtil.prevLeaf(element)
        while (prev != null && (prev is PsiWhiteSpace || prev.textLength == 0)) prev = PsiTreeUtil.prevLeaf(prev)
        return prev
    }

    /** Whether [position] is in an `on[A-Z]…` attribute's value. */
    private fun inHandler(position: PsiElement): Boolean {
        val attribute = PsiTreeUtil.getParentOfType(position, RkAttribute::class.java) ?: return false
        return RkAttribute.isHandlerName(attribute.name)
    }

    private companion object {
        val DIRECTIVES = listOf("if", "elseif", "else", "endif", "foreach", "endforeach")
        val WITH_ARGS = setOf("if", "elseif", "foreach")

        fun isIdentChar(c: Char) = c.isLetterOrDigit() || c == '_'
        fun isNameChar(c: Char) = c.isLetterOrDigit() || c == '_' || c == '-' || c == ':' || c == '.'

        /** `ClassName` from `\App\ClassName`, `?Session`, `int|string`. */
        fun shortType(type: PhpType): String {
            if (type.isEmpty) return ""
            val name = RkPhp.typeName(type)
            return if (name.startsWith("?")) "?" + name.substring(1).substringAfterLast('\\') else name.substringAfterLast('\\')
        }

        /** Choosing an attribute writes `=""` with the caret between the quotes (unless a value follows). */
        val ATTRIBUTE_VALUE = InsertHandler<LookupElement> { context, _ ->
            val document = context.document
            val offset = context.tailOffset
            if (offset < document.textLength && document.charsSequence[offset] == '=') return@InsertHandler
            document.insertString(offset, "=\"\"")
            context.editor.caretModel.moveToOffset(offset + 2)
            AutoPopupController.getInstance(context.project).scheduleAutoPopup(context.editor)
        }

        /** `@if` → `@if (|)`. */
        val DIRECTIVE_ARGS = InsertHandler<LookupElement> { context, _ ->
            val document = context.document
            val offset = context.tailOffset
            if (offset < document.textLength && document.charsSequence[offset] in " (") return@InsertHandler
            document.insertString(offset, " ()")
            context.editor.caretModel.moveToOffset(offset + 2)
        }
    }
}
