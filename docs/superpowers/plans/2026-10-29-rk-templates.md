# RageKit `.rk` Template Support Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [x]`) syntax for tracking.

**Goal:** A PhpStorm plugin that makes RageKit `.rk` templates a first-class language: highlighting, completion and navigation that know the owning PHP class, rename/find-usages across PHP and templates, and error checks that never flag a template `ragekit build` accepts.

**Architecture:** One custom language (`Rk`) with a hand-written Kotlin lexer that mirrors RageKit's `Rageblade/Directives.php` state machine and a hand-written `PsiBuilder` parser (no XML layer, no Grammar-Kit). A per-template "RageKit project" model (nearest `project.yml`, its kits from `kit.yml`, bundled built-in element data) and a PHP model built on PhpStorm's PHP PSI/index feed completion, references, and inspections. Everything is cached with `CachedValuesManager` and is quiet when unsure.

**Tech Stack:** Kotlin, Gradle (wrapper), IntelliJ Platform Gradle Plugin 2.19.0, PhpStorm 2025.1.4.1 SDK + bundled `com.jetbrains.php`, snakeyaml-engine for `kit.yml`/`project.yml`, JUnit 4 + IntelliJ test framework.

**Spec:** `docs/superpowers/specs/2026-10-29-rk-templates-design.md`

**RageKit source (read-only reference):** `~/projects/ragekit`. Each task names the files it mirrors.

## Global Constraints

- Plugin id `dev.ragekit.phpstorm`, name `RageKit`, vendor `hunwalk`, licence **GPLv3** (`LICENSE` = GPLv3 text).
- `sinceBuild = "251"`; no `untilBuild`. Build/test against PhpStorm **2025.1.4.1**; `verifyPlugin` also against latest 2025.2.
- JDK 21. Kotlin plugin 2.4.21 with `apiVersion`/`languageVersion` = `2.1`; `kotlin.stdlib.default.dependency=false`.
- `plugin.xml` depends on `com.intellij.modules.platform` and `com.jetbrains.php`.
- Kotlin package root `dev.ragekit.phpstorm`.
- Target RageKit **0.8.1**. `builtins.json` records `"ragekitVersion": "0.8.1"`.
- **Never flag what `ragekit build` accepts.** When the owner class, kit, or RageKit version can't be established, inspections report nothing for that category. Unknown is not wrong.
- Nothing on the typing path runs PHP or spawns a process.
- Every lookup is scoped to the nearest `project.yml` above the template (apps and the RageKit repo's `demo/*`).
- Single plugin module (no frontend/backend split).
- `runIde`-style task `runLocalPhpStorm` uses the local IDE at `~/.cache/JetBrains/RemoteDev/dist/41fd4f3c7755d_PhpStorm-2025.1.4.1`.

## Review Focus

1. **Half-typed templates** (unclosed `{{`, unclosed quote, `<Lab` with no `>`, `@if (` with no `)`): lexer and parser must terminate, never throw, and keep highlighting the rest. Pinned in Task 2 (`testEveryPrefixOfDemoTemplatesLexes`) and Task 3 (`testEveryPrefixParses`).
2. **No kit found** (no `vendor/`, `composer install` not run, unknown `kit:`): completion still offers built-ins and the bundled Material list, and no element/attribute errors are reported. Pinned in Task 5 (`testMissingKitFallsBackAndIsNotConfident`) and Task 10 (`testNoKitNoElementErrors`).
3. **No owner class** (orphan `.rk`, `template()` computed rather than a literal): no unresolved-reference errors. Pinned in Task 10 (`testOrphanTemplateHasNoReferenceErrors`).
4. **Two apps with the same short class name** (RageKit repo layout): owner, child components and `$store` resolve inside the nearest `project.yml` only. Pinned in Task 6 (`testDuplicateShortNamesStayInTheirApp`).
5. **CRLF line endings and tab indentation**: directives after `\r\n` + tabs are still directives. Pinned in Task 2 (`testCrlfAndTabsBeforeDirective`).

---

## File Structure

```
settings.gradle.kts, build.gradle.kts, gradle.properties, gradlew*, gradle/wrapper/*
LICENSE, README.md, .gitignore
src/main/resources/META-INF/plugin.xml, META-INF/pluginIcon.svg
src/main/resources/icons/rk.svg
src/main/resources/ragekit/builtins.json          built-in (compiler-handled) elements
src/main/resources/ragekit/style-properties.txt   style property names, one per line
src/main/resources/ragekit/material-kit.yml       fallback copy of kits/material/kit.yml
src/main/kotlin/dev/ragekit/phpstorm/
  lang/        RkLanguage, RkFileType, RkIcons
  lang/lexer/  RkTokenTypes, RkLexer
  lang/parser/ RkElementTypes, RkParser, RkParserDefinition
  lang/psi/    RkFile, RkTag, RkAttribute, RkAttributeValue, RkHandler, RkStyleDirective,
               RkIfBlock, RkBranch, RkForeachBlock, RkExpressions.kt (all expression classes)
  editor/      RkSyntaxHighlighter(+Factory), RkColorSettingsPage, RkBraceMatcher, RkCommenter,
               RkFoldingBuilder, RkPairHighlighterFactory
  model/       RkProject, RkProjects, PropSpec/ElementSpec/ElementCatalog (KitModel.kt),
               KitLoader, Builtins, StyleProperties, RageKitVersion
  php/         OwnerResolver, RkPhp, TemplatePathReferenceContributor
  resolve/     RkScope, RkReferences.kt (all PsiReference classes), RkReferencesSearch
  navigation/  RkLineMarkerProvider, PhpTemplateLineMarkerProvider
  completion/  RkCompletionContributor
  inspections/ RkElementInspection, RkAttributeInspection, RkReferenceInspection,
               RkTextAndDirectiveInspection, RkTemplatePathInspection, RkQuickFixes
src/test/kotlin/dev/ragekit/phpstorm/...          one test class per task area
src/test/testData/
  ragekit/src/{Component,Screen,Window,App,Store,RootStore,Collection}.php   copied from RageKit
  demo/            copies of ~/projects/ragekit/demo/* (project.yml, src/, templates/, kits/)
  ragekit/kits/{material,shadcn}/kit.yml
  lexer/, parser/  .rk inputs + expected .txt dumps
```

---

### Task 1: Gradle project, plugin skeleton, `.rk` file type

**Files:**
- Create: `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, wrapper, `.gitignore`, `LICENSE`, `src/main/resources/META-INF/plugin.xml`, `META-INF/pluginIcon.svg`, `icons/rk.svg`
- Create: `lang/RkLanguage.kt`, `lang/RkFileType.kt`, `lang/RkIcons.kt`
- Test: `src/test/kotlin/dev/ragekit/phpstorm/lang/RkFileTypeTest.kt`

**Interfaces:**
- Produces: `object RkLanguage : Language("Rk")`; `object RkFileType : LanguageFileType(RkLanguage)` with name `"RageKit Template"`, default extension `"rk"`, icon `RkIcons.FILE`; registered via `<fileType name="RageKit Template" extensions="rk" .../>`.

- [x] **Step 1: Generate the Gradle wrapper and build files.** `gradle.properties`: `kotlin.stdlib.default.dependency=false`, `org.gradle.jvmargs=-Xmx3g`. `build.gradle.kts`: plugins `org.jetbrains.kotlin.jvm` 2.4.21 and `org.jetbrains.intellij.platform` 2.19.0; repositories `mavenCentral()` + `intellijPlatform { defaultRepositories() }`; dependencies: PhpStorm `2025.1.4.1`, `bundledPlugin("com.jetbrains.php")`, `testFramework(TestFrameworkType.Platform)`, `implementation("org.snakeyaml:snakeyaml-engine:2.9")`, `testImplementation("junit:junit:4.13.2")`, `testImplementation("org.opentest4j:opentest4j:1.3.0")`; `kotlin { jvmToolchain(21) }` with `apiVersion`/`languageVersion` `KOTLIN_2_1`; `intellijPlatform.pluginConfiguration.ideaVersion { sinceBuild = "251"; untilBuild = provider { null } }`; `pluginVerification.ides { create(PhpStorm, "2025.1.4.1"); recommended() }`. Register `intellijPlatformTesting.runIde` task `runLocalPhpStorm` with `localPath` = the local PhpStorm path from Global Constraints. If the Gradle version the wrapper picks is rejected by 2.19.0, pin the newest wrapper version that 2.19.0 accepts.

- [x] **Step 2: Write the failing test**

```kotlin
class RkFileTypeTest : BasePlatformTestCase() {
    fun testRkFilesUseRkFileType() {
        val file = myFixture.configureByText("CounterScreen.rk", "<VStack />")
        assertEquals(RkFileType, file.virtualFile.fileType)
        assertEquals(RkLanguage, file.language)
    }
}
```

- [x] **Step 3: Run it:** `./gradlew test --tests '*RkFileTypeTest'`. Expected: FAIL (compilation: `RkFileType` unresolved).

- [x] **Step 4: Implement** `RkLanguage`, `RkFileType`, `RkIcons` (`IconLoader.getIcon("/icons/rk.svg", ...)`, 16×16 SVG), and `plugin.xml` (id, name, vendor, description, depends, `fileType`). Until Task 3 registers a parser definition, `file.language` is `RkLanguage` through the file type. If the test fixture needs a parser to create a PsiFile, add a minimal `RkParserDefinition` here that Task 3 replaces.

- [x] **Step 5: Run** `./gradlew test --tests '*RkFileTypeTest'` → PASS, then `./gradlew buildPlugin` → `build/distributions/ragekit-phpstorm-*.zip` exists.

- [x] **Step 6: Commit** `feat: plugin skeleton and .rk file type`.

---

### Task 2: Lexer

Mirrors `~/projects/ragekit/src/Cli/Rageblade/Directives.php` (states and rules) and `Parser.php` (expression tokens). Read both first.

**Files:**
- Create: `lang/lexer/RkTokenTypes.kt`, `lang/lexer/RkLexer.kt`
- Test: `src/test/kotlin/.../lexer/RkLexerTest.kt`, `src/test/testData/lexer/*.rk` + `*.txt`

**Interfaces:**
- Produces: `class RkLexer : LexerBase` (restartable: `getState()` encodes the state below so incremental re-lexing works). `object RkTokenTypes` with `IElementType`s (debug names in parentheses are what the `.txt` dumps show):
  - Markup: `COMMENT`, `TAG_OPEN` (`<`), `END_TAG_OPEN` (`</`), `TAG_NAME` (whole name incl. prefix, `ui:ImageButton`), `ATTR_NAME`, `EQ`, `QUOTE`, `ATTR_TEXT`, `TAG_CLOSE` (`>`), `EMPTY_TAG_CLOSE` (`/>`), `TEXT`, `WHITE_SPACE` (= `TokenType.WHITE_SPACE`), `BAD_CHARACTER`.
  - Rageblade: `EXPR_OPEN` (`{{`), `EXPR_CLOSE` (`}}`), `DIRECTIVE` (`@if` `@elseif` `@else` `@endif` `@foreach` `@endforeach`), `STYLE_DIRECTIVE` (`@style`), `AS` (`as` inside `@foreach (…)` only).
  - Expression: `VARIABLE` (`$name`), `IDENT`, `INT`, `FLOAT`, `STRING` (`'…'`/`"…"` incl. quotes), `LPAREN`, `RPAREN`, `LBRACKET`, `RBRACKET`, `COMMA`, `ARROW` (`->`), `DOUBLE_COLON`, `FAT_ARROW` (`=>`), `QUESTION`, `COLON`, `OP` (any of `|| && === !== == != < <= > >= . + - * / % !`).
  - Sets: `COMMENTS`, `WHITESPACES`, `STRINGS`, `EXPRESSION_TOKENS`.

Rules (each from `Directives.php`):
- **Content**: `<!--…-->` is one `COMMENT` (unterminated → to EOF). `<` + letter starts a tag; `</` starts an end tag; any other `<` is `TEXT`. `{{` starts an expression anywhere in content. Everything else up to the next `<` / `{{` / line-start directive is `TEXT` (whitespace-only runs are `WHITE_SPACE`).
- **Line start**: after `\n` (or file start), skipping spaces/tabs, outside a tag, `@(foreach|endforeach|if|elseif|else|endif)\b` is a `DIRECTIVE`. For `if`/`elseif`/`foreach`, optional spaces, then if `(` follows, lex its arguments as expression tokens until the matching `)` on the same line (respecting quotes and `(`/`[` nesting); a `\n` ends the arguments unclosed. In `foreach` arguments the identifier `as` is `AS`. An `@` that isn't at line start, or not one of these words, is `TEXT`.
- **In tag**: `TAG_NAME` after `<`/`</`; then `ATTR_NAME` (`[A-Za-z_:][-\w:.]*`), `EQ`, `QUOTE`, `TAG_CLOSE`, `EMPTY_TAG_CLOSE`, `WHITE_SPACE`; `@style` followed by `(` is `STYLE_DIRECTIVE` and its `(…)` is lexed as expression tokens.
- **Attribute value** (between `QUOTE`s, `"` or `'`): if the attribute name matches `^on[A-Z]`, the whole value is lexed as **expression tokens** (a handler: `increment`, `press('x')`, `$store->session->signIn($name)`). Otherwise the value is `ATTR_TEXT` with embedded `{{ … }}` expressions. Legacy `{name}` stays `ATTR_TEXT`. A raw `<` or `&` inside a value is part of the value, not a new tag.
- **Expression** (`{{ … }}`): the close is the first `}}` outside a quoted string. Unterminated → expression tokens to EOF (or, inside an attribute value, to the closing quote).

- [x] **Step 1: Write the failing tests** (`RkLexerTest : LexerTestCase`, `getDirPath() = "src/test/testData/lexer"`, `createLexer() = RkLexer()`). Each test lexes `<name>.rk` and compares with `<name>.txt` (`doFileTest("rk")`):
  - `testCounterScreen`: copy of `demo/counter-slint/templates/CounterScreen.rk`.
  - `testHandlerWithRawLessThan`: `<Button text="x" onClick="pick($a < 3 && $ok)" />`. Expect `VARIABLE('$a') OP('<') INT('3') OP('&&') VARIABLE('$ok')`, no `TAG_OPEN`.
  - `testStyleDirectiveInTag`: `<View style="row" @style(['selected' => $task === $selectedTask])>`.
  - `testForeachWithIndex`: `@foreach ($files as $i => $file)` → `DIRECTIVE LPAREN VARIABLE AS VARIABLE FAT_ARROW VARIABLE RPAREN`.
  - `testAtSignMidLineIsText`: `<Text>mail me @if you like</Text>` → no `DIRECTIVE`.
  - `testTextWithLessThanAndAmpersand`: `<Text>Score < 10 & Rock</Text>` → `TEXT` tokens only between the tags.
  - `testExpressionWithBracesInString`: `<Label text="{{ '}}' . $x }}" />`, where the first `}}` is inside a string.
  - `testCommentHidesDirectives`: `<!--\n@if ($x)\n-->` is one `COMMENT`.
  - `testCrlfAndTabsBeforeDirective`: `"<VStack>\r\n\t@if ($ok)\r\n\t\t<Label />\r\n\t@endif\r\n</VStack>"` gives 2 `DIRECTIVE` tokens.
  - `testEveryPrefixOfDemoTemplatesLexes` (plain assertion, no `.txt`): for every `.rk` under `src/test/testData/demo`, and every prefix length `0..len`, lexing completes, token ranges are contiguous and cover the prefix exactly, and no exception is thrown.
  - `testRestartFromStateMatchesFullLex`: for each demo template, restarting the lexer at every token start with its recorded state produces the same tokens as the full lex (this is what incremental highlighting relies on).

- [x] **Step 2: Copy test data.** Copy `~/projects/ragekit/demo/*` (only `project.yml`, `main.php`, `src/`, `templates/`, `kits/`, recursively) into `src/test/testData/demo/`. Copy `~/projects/ragekit/src/{Component,Screen,Window,App,Store,RootStore,Collection,Navigator}.php` into `src/test/testData/ragekit/src/` and `kits/{material,shadcn}/kit.yml` into `src/test/testData/ragekit/kits/`. Write expected `.txt` files by hand for the small cases. For `testCounterScreen`, generate it once, review it by eye against the rules above, then keep it.

- [x] **Step 3: Run** `./gradlew test --tests '*RkLexerTest'` → FAIL.

- [x] **Step 4: Implement `RkLexer`** as an explicit state machine (states: CONTENT, LINE_START, TAG, ATTR_VALUE(quote, isHandler), EXPR(inAttr, quote), DIRECTIVE_ARGS(depth, isForeach), STYLE_ARGS(depth)). Encode the state in an `Int` for `getState()`. Expression sub-lexing (variables, numbers, strings, multi-char operators longest-first) is one shared function used by EXPR, DIRECTIVE_ARGS, STYLE_ARGS and handler values.

- [x] **Step 5: Run** `./gradlew test --tests '*RkLexerTest'` → PASS.

- [x] **Step 6: Commit** `feat: .rk lexer mirroring Rageblade's rules`.

---

### Task 3: Parser and PSI

**Files:**
- Create: `lang/parser/RkElementTypes.kt`, `lang/parser/RkParser.kt`, `lang/parser/RkParserDefinition.kt`, `lang/psi/*.kt`
- Test: `src/test/kotlin/.../parser/RkParserTest.kt`, `src/test/testData/parser/*.rk` + `*.txt`

**Interfaces:**
- Consumes: `RkLexer`, `RkTokenTypes` (Task 2).
- Produces (all PSI extend `ASTWrapperPsiElement` unless stated; `RkFile : PsiFileBase`):
  - `RkTag`: `val name: String` (full, `ui:ImageButton`), `val prefix: String?`, `val localName: String`, `val nameElement: PsiElement?` (start `TAG_NAME`), `val endNameElement: PsiElement?`, `val attributes: List<RkAttribute>`, `fun attribute(name: String): RkAttribute?`, `val subTags: List<RkTag>` (tags nested directly or through directive blocks), `val styleDirective: RkStyleDirective?`, `val parentTag: RkTag?`.
  - `RkAttribute`: `val name: String`, `val nameElement: PsiElement`, `val value: RkAttributeValue?`, `val handler: RkHandler?` (non-null for `on[A-Z]*` attributes).
  - `RkAttributeValue`: `val literalText: String` (value without quotes), `val expressions: List<RkExpressionHolder>`.
  - `RkExpressionHolder` (the `{{ … }}` node in attribute values and content): `val expression: RkExpr?`.
  - `RkHandler`: `val expression: RkExpr?` (a bare `IDENT` parses as `RkCallExpr` with `hasParens = false`).
  - `RkStyleDirective`: `val array: RkArrayExpr?`.
  - `RkIfBlock`: `val branches: List<RkBranch>`, `val endDirective: PsiElement?`. `RkBranch`: `val directive: PsiElement` (the `@if`/`@elseif`/`@else` token), `val condition: RkExpr?`.
  - `RkForeachBlock`: `val directive: PsiElement`, `val source: RkExpr?`, `val itemVariable: RkVariableDecl?`, `val indexVariable: RkVariableDecl?`, `val endDirective: PsiElement?`. `RkVariableDecl : PsiNameIdentifierOwner` (`name` without `$`).
  - Text content node `RkText` (one per run of `TEXT` / expression holders inside an element).
  - Expressions (`RkExpressions.kt`), all `sealed interface RkExpr : PsiElement`:
    `RkVariableExpr(name)`, `RkMemberExpr(qualifier: RkVariableExpr, memberName, memberElement, isCall, args)` (`$item->x`, `$item->x()`, `$this->m()`, `$context->m()`), `RkStoreExpr(storeName, storeElement, memberName?, memberElement?, isCall, args)`, `RkAssetsExpr(group, groupElement, image?, imageElement?)`, `RkCallExpr(name, nameElement, hasParens, args)`, `RkConstExpr(name, nameElement)` (`self::X`/`static::X`), `RkLiteralExpr`, `RkBinaryExpr`, `RkUnaryExpr`, `RkTernaryExpr`, `RkParenExpr`, `RkArrayExpr(items: List<RkArrayItem(key: RkExpr?, value: RkExpr?)>)`.

Parser rules:
- Tags and directive blocks nest freely: a directive block may contain tags, and a tag may contain blocks. `</X>` closes the nearest open `X`. A mismatched close tag is an error on that token, and recovery pops to the matching open tag if one exists.
- Error messages mirror RageKit's wording: `@if is never closed with @endif`, `@endforeach closes @if (line N); expected @endif`, `@else without @if`, `{{ is never closed with }}`, `@foreach must look like @foreach ($items as $item) or @foreach ($items as $i => $item)`.
- Expression precedence is copied from `Parser.php` `BINARY` (`||` 10, `&&` 20, equality 30, comparison 40, `.` 50, `+ -` 60, `* / %` 70; unary `!` and `-`; ternary at the lowest level).
- `$store` chains build `RkStoreExpr`, `$assets` chains build `RkAssetsExpr`, `$this->`/`$context->` build `RkMemberExpr`. Anything RageKit's parser rejects (`$x[...]`, `null`, `$a->b->c`) still parses into the closest node plus a parse error with RageKit's message, so the tree stays usable.

- [x] **Step 1: Write the failing tests** (`RkParserTest : ParsingTestCase("parser", "rk", RkParserDefinition())`, `getTestDataPath() = "src/test/testData"`; uses `doTest(true)`):
  - `testCounterScreen`, `testForeachWithIndex`, `testIfElseifElse`, `testStyleDirective`, `testHandlers` (`increment`, `press('x')`, `$store->session->signIn($name)`, `$context->refresh()`), `testStoreAndAssets`, `testTextContent`, `testNestedForeachInIf`.
  - Error cases, each with an expected dump containing the message: `testUnclosedIf`, `testWrongEndDirective`, `testMismatchedCloseTag`, `testUnclosedExpression`.
  - `testAllDemoTemplatesParseWithoutErrors` (assertion test): every `.rk` under `testData/demo` parses with `PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).isEmpty()`; on failure, print file and error text.
  - `testEveryPrefixParses`: for each demo template, every 7th prefix length (and the full length) parses without throwing, and the PSI text equals the input.

- [x] **Step 2: Run** `./gradlew test --tests '*RkParserTest'` → FAIL.

- [x] **Step 3: Implement** `RkElementTypes` (one `IElementType` per PSI class plus `FILE`), `RkParser : PsiParser` (recursive descent over `PsiBuilder`; Pratt loop for binaries), `RkParserDefinition` (`getWhitespaceTokens = WHITESPACES`, `getCommentTokens = COMMENTS`, `getStringLiteralElements = STRINGS`, `createElement` maps types to PSI classes), and register `<lang.parserDefinition language="Rk" .../>`. Remove Task 1's temporary parser definition if one was added.

- [x] **Step 4: Run** `./gradlew test --tests '*RkParserTest'` → PASS. Generate the expected `.txt` for the valid cases on first run, review them against the rules above, then keep them.

- [x] **Step 5: Commit** `feat: .rk parser and PSI`.

---

### Task 4: Editor basics: highlighting, colours, braces, comments, folding, pair highlighting

**Files:**
- Create: `editor/RkSyntaxHighlighter.kt` (+ factory), `editor/RkColorSettingsPage.kt`, `editor/RkBraceMatcher.kt`, `editor/RkCommenter.kt`, `editor/RkFoldingBuilder.kt`, `editor/RkPairHighlighterFactory.kt`
- Modify: `plugin.xml`
- Test: `src/test/kotlin/.../editor/RkEditorTest.kt`

**Interfaces:**
- Consumes: lexer tokens, `RkTag`, `RkIfBlock`, `RkBranch`, `RkForeachBlock`.
- Produces: `object RkColors` with `TextAttributesKey`s `RK_TAG_NAME`, `RK_ATTR_NAME`, `RK_ATTR_VALUE`, `RK_COMMENT` (falling back to `XmlHighlighterColors.XML_TAG_NAME`, `XML_ATTRIBUTE_NAME`, `XML_ATTRIBUTE_VALUE`, `XML_COMMENT`), `RK_DIRECTIVE` (← `KEYWORD`), `RK_EXPR_BRACES` (← `TEMPLATE_LANGUAGE_COLOR`), `RK_VARIABLE` (← `INSTANCE_FIELD`), `RK_IDENT` (← `FUNCTION_CALL`), `RK_NUMBER` (← `NUMBER`), `RK_STRING` (← `STRING`), `RK_OPERATOR` (← `OPERATION_SIGN`), `RK_TEXT` (← `HighlighterColors.TEXT`), `RK_BAD_CHAR` (← `HighlighterColors.BAD_CHARACTER`).

- [x] **Step 1: Write the failing tests** (`BasePlatformTestCase`):
  - `testHighlighterMapsTokens`: `RkSyntaxHighlighter().getTokenHighlights(RkTokenTypes.DIRECTIVE)` contains `RkColors.RK_DIRECTIVE`. Same for `TAG_NAME`, `VARIABLE`, `EXPR_OPEN`, `STRING`, `COMMENT`.
  - `testColorSettingsDemoTextLexesWithoutBadCharacters`: lexing `RkColorSettingsPage().demoText` yields no `BAD_CHARACTER`, and every `AttributesDescriptor` key appears at least once.
  - `testFoldsMultilineTagAndDirectiveBlocks`: on the CounterScreen demo, `CodeFoldingManager.buildInitialFoldings` produces a region for the root `<View>`, the `@if … @endif` block and the `@foreach … @endforeach` block, with placeholders `<View …>`, `@if (…)`, `@foreach (…)`.
  - `testCommenterTogglesXmlComment`: `myFixture.performEditorAction(IdeActions.ACTION_COMMENT_LINE)` on `<Label />` gives `<!--<Label />-->`.
  - `testBraceMatchingExpression`: caret on `{{` in `text="{{ $x }}"`. `BraceMatchingUtil.getMatchedBraceOffset` is the `}}` offset.
  - `testPairHighlightDirectives`: caret on `@if` → `myFixture.testHighlightUsages` style check (use `HighlightUsagesHandler.getHandler` → targets) includes `@else` and `@endif` of the same block, not those of a nested block. Same for an open tag name → its close tag name.

- [x] **Step 2: Run** `./gradlew test --tests '*RkEditorTest'` → FAIL.

- [x] **Step 3: Implement.** The brace matcher pairs `EXPR_OPEN/EXPR_CLOSE` (structural), `LPAREN/RPAREN`, `LBRACKET/RBRACKET`. The commenter uses block comments `<!--`/`-->` and no line comment. Folding: any `RkTag` spanning more than one line, `RkIfBlock` and `RkForeachBlock`; none collapsed by default. The pair highlighter (`HighlightUsagesHandlerFactoryBase`) handles a directive token → all directive tokens of its block, and a tag name → the other name of the same tag. The colour settings page demo text is a short screen template using every token kind. Register everything in `plugin.xml`.

- [x] **Step 4: Run** → PASS. **Commit** `feat: highlighting, colours, braces, comments, folding`.

---

### Task 5: RageKit project model and element catalog

Mirrors `src/Cli/Kits/{KitRegistry,Kit,ElementSpec,PropSpec}.php`, `src/Cli/Project/Project.php`, `src/Cli/Slint/StyleProperties.php`, `src/Cli/Slint/Elements/*Compiler.php` (`checkAttributes` calls).

**Files:**
- Create: `model/RkProject.kt`, `model/RkProjects.kt`, `model/KitModel.kt`, `model/KitLoader.kt`, `model/Builtins.kt`, `model/StyleProperties.kt`, `model/RageKitVersion.kt`
- Create: `src/main/resources/ragekit/builtins.json`, `style-properties.txt`, `material-kit.yml`
- Test: `src/test/kotlin/.../model/RkProjectModelTest.kt`

**Interfaces:**
- Produces:

```kotlin
data class RkProject(
    val root: VirtualFile,                 // folder holding project.yml
    val sources: List<VirtualFile>,        // `sources:` entries that exist (files or folders)
    val kitName: String,                   // ragekit.kit, default "material"
    val rageKitRoot: VirtualFile?,         // <root>/vendor/ragekit/ragekit, or the nearest ancestor whose composer.json name is "ragekit/ragekit"
)
object RkProjects {
    fun forFile(project: Project, file: VirtualFile): RkProject?   // nearest project.yml at or above file's folder; cached on the project.yml PsiFile
}

data class PropSpec(val name: String, val type: String, val enumValues: List<String>, val twoWay: Boolean)
enum class ElementSource { KIT, BUILTIN, COMPONENT }
data class ElementSpec(
    val name: String,
    val props: Map<String, PropSpec>,
    val events: Set<String>,
    val children: Boolean,
    val styled: Boolean,
    val extraAttributes: Set<String>,      // grow/when/each/ref/fallback/padded… per rules below
    val windowOnly: Boolean,
    val source: ElementSource,
) { fun allowedAttributes(): Set<String> }   // props + events + extraAttributes + (if styled: "style" + StyleProperties.names)

class ElementCatalog(
    val elements: Map<String, ElementSpec>,               // unprefixed tags: builtins + main kit (+ Material fallback) + components
    val kitsByName: Map<String, Map<String, ElementSpec>>,// every discovered kit, for xmlns prefixes
    val checkElements: Boolean,                           // false: kit not found OR RageKit newer than builtins.json
) {
    fun find(tag: RkTag): ElementSpec?                    // resolves prefix via the nearest xmlns:prefix="kit" attribute up the tree
}
object ElementCatalogs {
    fun forFile(file: PsiFile): ElementCatalog            // cached; depends on project.yml, kit.yml files, PHP structure (components)
}
object StyleProperties { val names: Set<String> }
object RageKitVersion {
    fun installed(rk: RkProject): String?                 // vendor/composer/installed.json "ragekit/ragekit" version (strip leading "v"); in the repo, the first "## [x.y.z]" in CHANGELOG.md
    fun isNewerThan(a: String, b: String): Boolean
}
```

Data rules:
- **Kit discovery** (as in `KitRegistry::discover`): `<rageKitRoot>/kits/*/kit.yml`, `<root>/kits/*/kit.yml`, and Composer packages with `extra.ragekit.kit` in `<root>/vendor/composer/installed.json`. Kits are keyed by their `name:`, not their folder.
- **Kit element** → `ElementSpec(source = KIT, styled = true, children = kit's "children")`, props from `props:` (a scalar is the type; a map gives `type`, `enum`, and `twoWay`, which is present or absent), events = keys of `events:`, extraAttributes = `grow, when, each` + `fallback` if any prop has type `image` + `ref` if `focus:` is set.
- **Main kit** elements first, then Material elements the main kit lacks (the fallback). If no Material kit is found on disk, use bundled `material-kit.yml`. If the main kit itself isn't found, use bundled Material and set `checkElements = false`.
- **builtins.json** overrides kit entries for the same tag. Exact content (attribute lists from the compilers' `checkAttributes`):

```json
{ "ragekitVersion": "0.8.1", "elements": {
  "VStack":      {"attributes": ["grow","padded","when","each"], "styled": true,  "children": true},
  "HStack":      {"attributes": ["grow","padded","when","each"], "styled": true,  "children": true},
  "View":        {"attributes": ["grow","when","each"], "events": ["onPress","onHoverIn","onHoverOut"], "styled": true, "children": true},
  "ScrollView":  {"attributes": ["grow","padded","stickToBottom","anchor","onTop","virtual","ref","keys","when","each"], "events": ["onTop"], "enums": {"anchor": ["top","bottom"]}, "styled": true, "children": true},
  "Shortcut":    {"attributes": ["keys","capture","enabled"], "events": ["onPress"]},
  "PasteImage":  {"events": ["onPaste"]},
  "Emoji":       {"attributes": ["text","size","grow"]},
  "ImageViewer": {"attributes": ["source","fallback","grow","when","each"], "styled": true},
  "Dialog":      {"attributes": ["open","title"], "events": ["onDismiss"], "children": true},
  "Tabs":        {"attributes": ["selected","grow","when","each"], "children": true},
  "Tab":         {"attributes": ["title"], "children": true},
  "Accordion":   {"attributes": ["open","grow","when","each"], "children": true},
  "Section":     {"attributes": ["title"], "children": true},
  "DropdownMenu":{"attributes": ["text","variant","grow","when","each"], "enums": {"variant": ["default","secondary","outline","ghost","destructive"]}, "styled": true, "children": true},
  "ContextMenu": {"children": true},
  "MenuItem":    {"attributes": ["text","variant"], "events": ["onClick"], "enums": {"variant": ["default","destructive"]}},
  "Content":        {"windowOnly": true},
  "WindowDrag":     {"attributes": ["grow","when"], "children": true, "windowOnly": true},
  "WindowControls": {"windowOnly": true}
}}
```

  Before committing, check each entry against the matching `*Compiler.php` `checkAttributes` call in `~/projects/ragekit/src/Cli/Slint/Elements/` and fix any mismatch. The compiler wins.
- **Child components** (added by Task 6's `RkPhp.childComponents`): `source = COMPONENT`, props = public non-static properties, `extraAttributes = grow, when, each`, `styled = true`, `children = false`. In this task, `ElementCatalogs` takes them through an injectable `(PsiFile) -> Map<String, ElementSpec>` that defaults to empty. Task 6 wires it.
- `style-properties.txt`: the 61 keys of `StyleProperties.php`'s table, one per line.
- `checkElements = false` also when `RageKitVersion.installed(rk)` is newer than `builtins.json`'s `ragekitVersion`, or when no `RkProject` is found.

- [x] **Step 1: Write the failing tests** (`BasePlatformTestCase`; copy fixture trees with `myFixture.copyDirectoryToProject`):
  - `testFindsNearestProjectYml`: `demo/navigator/templates/X.rk` → `RkProject.root` = `demo/navigator`, `kitName` = value in that `project.yml` or `"material"`.
  - `testKitElementSpecFromKitYml`: with `ragekit/kits/shadcn/kit.yml` and `kit: shadcn`, `Button` has props `text`, `variant` (enum `[default, secondary, outline, ghost, destructive]`), event `onClick`, and `allowedAttributes()` contains `grow`, `width`, `style`.
  - `testMaterialFallbackForMissingElement`: a custom kit `kits/tiny/kit.yml` defining only `Label`, with `kit: tiny`, still provides `Button` (from Material).
  - `testBuiltinsOverrideKit`: `Dialog.allowedAttributes()` == `{open, title, onDismiss}` (not styled).
  - `testPrefixedKitElement`: in `<VStack xmlns:ui="icons"><ui:ImageButton/></VStack>` with `kits/icons/kit.yml` (copy of `demo/kit-demo/kits/icons`), `find(tag)` returns the `ImageButton` spec.
  - `testMissingKitFallsBackAndIsNotConfident`: project.yml with `kit: nope`, no kits on disk → `Button` is still found (bundled Material), `checkElements == false`.
  - `testNewerRageKitDisablesChecks`: `vendor/composer/installed.json` listing `ragekit/ragekit` version `v0.9.0` → `checkElements == false`; `v0.8.1` → `true`.
  - `testNoProjectYml`: a lone `.rk` → `RkProjects.forFile` is null, `checkElements == false`.

- [x] **Step 2: Run** `./gradlew test --tests '*RkProjectModelTest'` → FAIL.

- [x] **Step 3: Implement** the files above. Parse YAML with snakeyaml-engine (`Load(LoadSettings.builder().build())`). Malformed YAML → treat as not found, never throw. Cache with `CachedValuesManager.getCachedValue(psiFile)` with dependencies on the `project.yml`/`kit.yml` `PsiFile`s or `VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS` plus `PsiModificationTracker.MODIFICATION_COUNT` for the component part.

- [x] **Step 4: Run** → PASS. **Commit** `feat: RageKit project model and element catalog`.

---

### Task 6: PHP model, owner resolution, gutter icons, `template()` path links

**Files:**
- Create: `php/OwnerResolver.kt`, `php/RkPhp.kt`, `php/TemplatePathReferenceContributor.kt`, `navigation/RkLineMarkerProvider.kt`, `navigation/PhpTemplateLineMarkerProvider.kt`
- Modify: `model/ElementCatalogs` (wire child components), `plugin.xml`
- Test: `src/test/kotlin/.../php/OwnerResolverTest.kt`, `.../navigation/LineMarkerTest.kt`

**Interfaces:**
- Consumes: `RkProjects.forFile`, `ElementSpec`.
- Produces:

```kotlin
enum class OwnerKind { SCREEN, WINDOW, COMPONENT }
data class TemplateOwner(val phpClass: PhpClass, val kind: OwnerKind)
object OwnerResolver {
    fun ownerOf(file: PsiFile): TemplateOwner?             // null when none or ambiguous
    fun templateOf(phpClass: PhpClass): PsiFile?
    fun templatePathLiteral(phpClass: PhpClass): StringLiteralExpression? // the literal in `return '…';` of static template()
}
object RkPhp {
    fun publicProperties(cls: PhpClass): List<Field>          // non-static, public, incl. inherited from non-RageKit parents
    fun publicMethods(cls: PhpClass, withoutRequiredParams: Boolean): List<Method> // non-static, excludes RageKit base-class methods except focus/back/canGoBack
    fun constants(cls: PhpClass): List<Field>
    fun styles(cls: PhpClass): Map<String, PsiElement>       // STYLES keys → key literal; follows `...Other::STYLES` spreads, cycle-safe
    fun collectionItemClass(type: PhpType, project: Project): PhpClass? // \RageKit\Collection subclass → class named by its OF constant
    fun rootStore(rk: RkProject, project: Project): PhpClass?
    fun assetGroups(rk: RkProject, project: Project): Map<String, PhpClass> // App subclass assets(): ['images' => Images::class]
    fun assetName(constant: String): String                  // "APP_LOGO" -> "appLogo"
    fun contextInterface(window: PhpClass): PhpClass?        // static context(): string returning X::class
    fun windowOf(screen: PhpClass): PhpClass?                // static window(): string returning X::class
    fun childComponents(rk: RkProject, project: Project): Map<String, PhpClass> // short name → Component subclass, not Screen/Window
    fun isInProject(element: PsiElement, rk: RkProject): Boolean // file under rk.root and inside one of rk.sources
}
```

Owner rules (spec "What RageKit already provides"):
- Candidates are non-abstract subclasses of `\RageKit\Component` (`PhpIndex.getAllSubclasses`) inside the template's `RkProject` (`isInProject`).
- Prefer a class whose own or inherited `static template()` is a single `return '<literal>';` that resolves (relative to `rk.root`, or absolute) to this file.
- Otherwise use the convention: a class at `<source>/A/B.php` owns `<rk.root>/templates/A/B.rk`, where `<source>` is the `sources:` folder that contains it.
- If no candidate matches, or more than one does, the owner is null.
- `kind`: subclass of `\RageKit\Screen` → `SCREEN`, of `\RageKit\Window` → `WINDOW`, else `COMPONENT`.

- [x] **Step 1: Write the failing tests** (fixtures: `testData/ragekit/src` stubs + demo copies, both copied into the light project; the stubs are copied under each demo's `vendor/ragekit/ragekit/src` so `rageKitRoot` resolves):
  - `testOwnerByTemplateLiteral`: `demo/counter-slint/templates/CounterScreen.rk` → `CounterScreen`, `SCREEN`.
  - `testOwnerByConvention`: a class at `src/Screens/LoginScreen.php` without `template()` owns `templates/Screens/LoginScreen.rk`.
  - `testWindowOwner`: `demo/titlebar`'s window template → `WINDOW`, and `contextInterface` is the interface named in `context()`.
  - `testDuplicateShortNamesStayInTheirApp`: two fixture apps `a/` and `b/`, each with `project.yml`, `src/HomeScreen.php` (same short name) and `templates/HomeScreen.rk` → each template's owner is in its own app. `childComponents` for `a` excludes `b`'s components.
  - `testStylesFollowSpread`: `STYLES = [...Theme::STYLES, 'card' => [...]]` → keys include Theme's keys and `card`.
  - `testCollectionItemClass`: `public Devices $devices` with `Devices::OF = Device::class` → `Device`.
  - `testAssetGroupsAndNames`: App `assets()` returns `['images' => Images::class]` → group `images` → `Images`. `assetName("APP_LOGO") == "appLogo"`.
  - `testTemplatePathLiteralNavigates`: caret inside `'templates/CounterScreen.rk'` in `template()` → `myFixture.elementAtCaret` / reference resolves to the `.rk` PsiFile.
  - `LineMarkerTest.testClassToTemplateAndBack`: `myFixture.findGuttersAtCaret()` on the class name has a gutter "Go to template" and on the template's first line a gutter "Go to PHP class". Navigation targets are the other file.

- [x] **Step 2: Run** `./gradlew test --tests '*OwnerResolverTest' --tests '*LineMarkerTest'` → FAIL.

- [x] **Step 3: Implement.** Cache `ownerOf` per template file (`PsiModificationTracker.MODIFICATION_COUNT`). The `template()` path reference is a `PsiReferenceContributor` registered for language PHP on `StringLiteralExpression` that is the returned value of a method named `template` in a `Component` subclass; it resolves through `rk.root`. Line markers: `RelatedItemLineMarkerProvider` on the PHP class name identifier, and on the `.rk` root tag's name.

- [x] **Step 4: Run** → PASS. **Commit** `feat: owner class resolution and template/class navigation`.

---

### Task 7: Expression scope and references (Ctrl+click)

**Files:**
- Create: `resolve/RkScope.kt`, `resolve/RkReferences.kt`
- Modify: PSI classes to return references (`getReferences()` via `ReferenceProvidersRegistry` or `getReference()` overrides)
- Test: `src/test/kotlin/.../resolve/RkResolveTest.kt`

**Interfaces:**
- Consumes: `OwnerResolver`, `RkPhp`, `ElementCatalogs`, PSI from Task 3.
- Produces:

```kotlin
sealed interface RkVarTarget {
    data class OwnerProperty(val field: Field) : RkVarTarget
    data class LoopItem(val decl: RkVariableDecl, val itemClass: PhpClass?) : RkVarTarget // itemClass null: list of strings / constant
    data class LoopIndex(val decl: RkVariableDecl) : RkVarTarget
    object Store : RkVarTarget; object Assets : RkVarTarget; object This : RkVarTarget; object Context : RkVarTarget
}
object RkScope {
    fun owner(element: PsiElement): TemplateOwner?
    fun resolveVariable(name: String, at: PsiElement): RkVarTarget?   // loop vars (innermost first) shadow owner properties
    fun visibleVariables(at: PsiElement): Map<String, RkVarTarget>
    fun storeClass(storeName: String, at: PsiElement): PhpClass?      // RootStore property type
    fun assetGroupClass(group: String, at: PsiElement): PhpClass?
    fun typeOfSource(source: RkExpr): PhpClass?                       // a Collection's item class, else null
}
class RkMemberReference(element: PsiElement, range: TextRange) : PsiPolyVariantReferenceBase<PsiElement> // and peers:
// RkVariableReference ($x → Field | RkVariableDecl), RkMethodReference (call/handler → Method),
// RkConstReference (self::X → class constant), RkStoreReference (store name → RootStore Field; member → Field/Method),
// RkAssetReference (group → assets() array key; image → class constant),
// RkStyleReference (style="a b" words and @style keys → STYLES key literal),
// RkTagReference (component tag → PhpClass), RkContextReference ($context->m() → interface Method)
```

Resolution rules:
- `$name`: loop variable, then owner public property. `$this->m()`: owner method. `$context->m()`: method of the window's context interface.
- `name(...)` in `{{ }}`: owner public method. `count` is built in and has no reference.
- A handler call (bare or with parens): owner public method, including `focus` (Screen) and `back` (Window) from the RageKit base classes.
- In a window template, names resolve against the window class.
- `$item->member`: member of the loop item's class.
- Each style word in `style="a b"` and each string key in `@style([...])` resolves to `RkPhp.styles(owner)`.
- A tag whose local name is a child component resolves to its class.
- Every reference returns `null` from `resolve()` when the owner is unknown. The inspection in Task 10 uses `RkScope.owner(...) == null` to stay silent.

- [x] **Step 1: Write the failing tests** (`myFixture.configureByText` / `copyDirectoryToProject` plus `<caret>`; `val target = myFixture.elementAtCaret`):
  - `testPropertyResolves`: `{{ $co<caret>unt }}` → `Field` `count` of `CounterScreen`.
  - `testComputedMethodResolves`: `{{ gree<caret>ting() }}` → `Method` `greeting`.
  - `testHandlerResolves`: `onClick="incr<caret>ement"` and `onClick="pr<caret>ess('x')"` → `Method`.
  - `testConstResolves`: `self::KEY<caret>PAD` → class constant.
  - `testLoopVariableShadowsProperty`: inside `@foreach ($items as $name)`, `$na<caret>me` → the `RkVariableDecl`, not the `$name` property.
  - `testCollectionMemberResolves`: `$device->lab<caret>el()` → `Device::label`.
  - `testStoreChainResolves`: `$store->ses<caret>sion->userName` → `AppStore::$session`, and `$store->session->user<caret>Name` → `Session::$userName` (copy of `demo/navigator`).
  - `testAssetResolves`: `$assets->images->lo<caret>go` → `Images::LOGO`.
  - `testStyleResolves`: `style="card ta<caret>gs"` → the `'tags'` key literal in `STYLES`. `@style(['sel<caret>ected' => $x])` → `'selected'`.
  - `testComponentTagResolves`: `<Hist<caret>ory entries="…"/>` → class `History`.
  - `testContextResolves`: window template `$context->tit<caret>le()` → interface method.
  - `testUnknownOwnerResolvesNothing`: orphan `.rk` → `myFixture.file.findReferenceAt(offset)?.resolve()` is null and no exception.

- [x] **Step 2: Run** `./gradlew test --tests '*RkResolveTest'` → FAIL.

- [x] **Step 3: Implement** `RkScope` and the reference classes. Each reference's range covers only the name (without the `$`). Implement `handleElementRename` on each reference so it rewrites only the name text (used in Task 9).

- [x] **Step 4: Run** → PASS. **Commit** `feat: template references to PHP`.

---

### Task 8: Completion

**Files:**
- Create: `completion/RkCompletionContributor.kt`
- Modify: `plugin.xml`
- Test: `src/test/kotlin/.../completion/RkCompletionTest.kt`

**Interfaces:**
- Consumes: `ElementCatalogs.forFile`, `ElementCatalog.find`, `RkScope`, `RkPhp`, `StyleProperties`.

Completion by position:

| Position | Offers |
|---|---|
| After `<` or in a `TAG_NAME` | `ElementCatalog.elements` keys, minus `windowOnly` ones unless the owner is a `WINDOW`. With a typed `prefix:`, the elements of the kit bound to that prefix. |
| Attribute name | `spec.allowedAttributes()` minus attributes already present. Choosing one inserts `=""` with the caret between the quotes. |
| Value of an enum prop or builtin enum | the enum values |
| `style="…"` word | `RkPhp.styles(owner)` keys |
| Handler value | the owner's public methods (any parameters; insert `name` for no params, `name()` with the caret inside otherwise), plus `$store->`/`$context->` chains |
| Inside `{{ }}`, `@if (…)`, `@foreach (…)`, `@style([…])` values | after `$`: `visibleVariables` + `store`, `assets`, `this`, and `context` (window only); bare identifier: public methods without required params + `count`; after `self::`: constants; after `$x->`: item class public properties + parameterless methods; after `$store->`: RootStore stores; after `$store->s->`: that store's public properties + methods; after `$assets->`: groups; after `$assets->g->`: `assetName` of each constant; after `$this->`/`$context->`: methods |
| After `@` at line start | `if`, `elseif`, `else`, `endif`, `foreach`, `endforeach` (live templates not required) |

Lookup elements show the PHP type as type text (`int`, `string`, `Device`…) and use the PHP member's icon.

- [x] **Step 1: Write the failing tests** (`myFixture.completeBasic()` then `myFixture.lookupElementStrings`), all on demo-copied fixtures:
  - `testElementNames`: `<VStack><Bu<caret>` contains `Button`; doesn't contain `Content` in a screen template; contains `Content` in a window template.
  - `testPrefixedKitElements`: `<VStack xmlns:ui="icons"><ui:<caret>` contains `ui:ImageButton` (or `ImageButton` with the prefix kept).
  - `testAttributeNames`: `<Button <caret> />` contains `text`, `variant`, `onClick`, `grow`, `width`, `style`. `<Dialog <caret>>` doesn't contain `width`.
  - `testEnumValues`: `<Button variant="<caret>" />` == `[default, secondary, outline, ghost, destructive]` (set equality).
  - `testStyleNames`: `<View style="<caret>">` contains every `STYLES` key of the owner.
  - `testHandlerMethods`: the fixture's `CounterScreen` gets an extra `private function secret(): void`. `onClick="<caret>"` contains `increment` and `greeting`, and not `secret`.
  - `testVariablesInExpression`: `{{ $<caret> }}` contains `count`, `name`, `history`, `store`, `assets`.
  - `testLoopItemMembers`: `{{ $device-><caret> }}` == members of `Device` (`name`, `image`, `battery`, `label`).
  - `testStoreChain`: `$store-><caret>` contains `session`, `settings`; `$store->session-><caret>` contains `userName`, `signedIn`, `signOut`.
  - `testSelfConstants`: `self::<caret>` contains `STYLES` and the fixture's constants.
  - `testDirectives`: line start `@<caret>` contains `if`, `foreach`, `endif`.
  - `testNoKitStillCompletesBuiltins`: with no kit found, `<Bu<caret>` contains `Button` (bundled Material), `<VSt<caret>` completes to `VStack`.

- [x] **Step 2: Run** `./gradlew test --tests '*RkCompletionTest'` → FAIL.

- [x] **Step 3: Implement** one `CompletionContributor` with `PlatformPatterns` per row. Add a `CompletionConfidence`/typed handler so completion pops up automatically after `<`, `$`, `->`, `::` and `@` at line start (`TypedHandlerDelegate.checkAutoPopup`).

- [x] **Step 4: Run** → PASS. **Commit** `feat: completion for elements, attributes, expressions, styles`.

---

### Task 9: Find usages and rename across PHP and templates

**Files:**
- Create: `resolve/RkReferencesSearch.kt`
- Modify: `plugin.xml` (`<referencesSearch implementation=…/>`)
- Test: `src/test/kotlin/.../resolve/RkRenameAndUsagesTest.kt`

**Interfaces:**
- Consumes: Task 7 references (with `handleElementRename`), `RkProjects`, `OwnerResolver`.
- Produces: `class RkReferencesSearch : QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters>(true)`. For a target `Field`, `Method`, `PhpClass` or class constant inside a RageKit project, it walks the `.rk` files of that project (`FileTypeIndex.getFiles(RkFileType, scope)` filtered by `RkProjects.forFile(...)?.root`). It collects references whose `isReferenceTo(target)` is true, after a cheap `text.contains(name)` pre-check per file. It respects `parameters.effectiveSearchScope`.

Style keys: they are array-key string literals, which PhpStorm can't rename. Ctrl+click from the template works (Task 7). Find Usages and Rename *starting from the PHP key* are **out of scope** for this release. Note this in the README.

- [x] **Step 1: Write the failing tests**:
  - `testRenamePropertyUpdatesTemplate`: in `CounterScreen.php`, caret on `$count`, `myFixture.renameElementAtCaret("total")` → the `.rk` text contains `{{ $total }}` and no `$count`.
  - `testRenameMethodUpdatesHandlerAndCall`: renaming `increment` → `bump` updates `onClick="bump"`. Renaming `greeting` → `welcome` turns `{{ greeting() }}` into `{{ welcome() }}`.
  - `testRenameComponentClassUpdatesTag`: renaming class `History` → `Log` updates `<History …/>` to `<Log …/>` (open and close tags).
  - `testFindUsagesIncludesTemplate`: `myFixture.findUsages(field)` includes a usage in the `.rk` file.
  - `testOtherAppNotSearched`: with the two-app fixture from Task 6, usages of `a`'s `HomeScreen::$title` don't include `b`'s template.

- [x] **Step 2: Run** → FAIL. **Step 3: Implement.** **Step 4: Run** → PASS.

- [x] **Step 5: Commit** `feat: rename and find usages reach templates`.

---

### Task 10: Inspections and quick fixes

Mirror RageKit's messages (`docs/templates.md` "Build errors" table and `src/Cli/Templates/Errors/*.php`).

**Files:**
- Create: `inspections/RkElementInspection.kt`, `RkAttributeInspection.kt`, `RkReferenceInspection.kt`, `RkTextAndDirectiveInspection.kt`, `RkTemplatePathInspection.kt`, `RkQuickFixes.kt`
- Modify: `plugin.xml` (`<localInspection language="Rk" groupName="RageKit" enabledByDefault="true" level="ERROR" …/>`; the PHP one `language="PHP"`)
- Test: `src/test/kotlin/.../inspections/RkInspectionsTest.kt`

| Inspection | Reports (message) | Silent when |
|---|---|---|
| Element | `unknown element <X>` (+ "kit elements need their prefix" when X exists in another kit); `<Content /> is only allowed in a Window's template` (also `WindowDrag`, `WindowControls`) | `!catalog.checkElements`; owner unknown for the window-only rule |
| Attribute | `<X> has no attribute 'y' (allowed: a, b, c)`; enum: `variant="z": expected one of …` | `!checkElements`; element unknown; `xmlns:*` attributes |
| Reference | `'x' is not a property, method or constant of Class`; `style 'x' isn't in Class::STYLES`; `$store->x: AppStore has no store 'x' (its stores: …)`; `$d->x: Device has no public property or method 'x' (it has: …)` | owner unknown; RootStore unknown for `$store`; item class unknown for `$item->`; any class in the chain unresolved |
| Text & directives | `text content isn't supported, use text="…"` (non-blank text outside `<Text>`); weak warning `@if here is plain text: directives must start a line` | element is `Text` or unknown |
| Template path (PHP) | in `template()`: `templates/X.rk doesn't exist` | not a literal; class not in a RageKit project |

Parse errors (unclosed `@if`, mismatched tags) already come from the parser (Task 3).

Quick fixes: for unknown names, "Change to 'closest'" when one candidate is within edit distance 2 (`RkQuickFixes.didYouMean(name, candidates)`); for a missing template, "Create templates/X.rk" (creates the file with `<VStack>\n</VStack>`).

- [x] **Step 1: Write the failing tests** (`myFixture.enableInspections(...)`, then `myFixture.testHighlighting(true, false, true, "…")` with `<error descr="…">` markup in fixture files under `testData/inspections/`):
  - `testUnknownElement`, `testUnknownAttributeListsAllowed`, `testBadEnumValue`, `testWindowOnlyElementInScreen`, `testUnknownProperty`, `testUnknownStyle`, `testUnknownStore`, `testUnknownItemMember`, `testTextContentOutsideText`, `testDirectiveMidLine`, `testMissingTemplatePath`.
  - `testDidYouMeanFix`: `{{ $cuont }}` → `myFixture.getAvailableIntention("Change to 'count'")` exists; applying it gives `{{ $count }}`.
  - `testCreateTemplateFix`: applying "Create templates/Missing.rk" creates the file.
  - `testNoKitNoElementErrors`: `kit: nope`, `<Wibble foo="1" />` → no highlights.
  - `testOrphanTemplateHasNoReferenceErrors`: an orphan `.rk` with `{{ $anything }}` and `style="x"` → no highlights.
  - `testNewerRageKitNoElementErrors`: installed `v0.9.0`, `<NewThing />` → no highlights.
  - **`testAllDemoTemplatesAreClean`**: for every demo app copied under `testData/demo` (each with RageKit stubs and kits under its `vendor/ragekit/ragekit`), every `.rk` file highlights with **zero** errors and warnings from all RageKit inspections plus parser errors. On failure, print file, line and message. This is the "never flag what builds" gate.

- [x] **Step 2: Run** `./gradlew test --tests '*RkInspectionsTest'` → FAIL.

- [x] **Step 3: Implement** the inspections as `LocalInspectionTool` + `PsiElementVisitor`. Fixes are `LocalQuickFix`. If `testAllDemoTemplatesAreClean` finds a real template the plugin flags, fix the plugin, never the fixture.

- [x] **Step 4: Run** → PASS, then the full suite `./gradlew test` → all PASS.

- [x] **Step 5: Commit** `feat: template inspections with quick fixes`.

---

### Task 11: Packaging, verification, README

**Files:**
- Modify: `plugin.xml` (description HTML: what it does, link to RageKit; `<change-notes>` "0.1.0: first release"), `build.gradle.kts` (version `0.1.0`)
- Create: `README.md`

- [x] **Step 1: Run** `./gradlew buildPlugin verifyPlugin`. Expected: the zip in `build/distributions/`. The verifier reports no compatibility problems against 2025.1.4.1 and the recommended 2025.2+ IDEs (deprecation warnings acceptable, listed in the README if any). Fix any internal/unstable API usage it reports.

- [x] **Step 2: Run** `./gradlew test` → all PASS.

- [x] **Step 3: Write README.md:** what it does, install from disk (`Settings → Plugins → ⚙ → Install Plugin from Disk…`, the zip), over Gateway (install on the **host**: `Settings → Plugins (Host)`), `./gradlew runLocalPhpStorm` (needs a desktop session), known limits (style keys can't be renamed/searched from PHP; built-in element data is for RageKit 0.8.1, and checks pause on newer RageKit), licence GPLv3.

- [x] **Step 4: Manual check list for the author** (in README, under "Trying it"): open `~/projects/ragekit` in `runLocalPhpStorm`; in `demo/kitchen-sink`, check colours, `Button` completion, Ctrl+click `{{ $… }}`, rename a property, and that no file is red. Then install the zip on a Gateway host and repeat on one template. Gateway is not automatable here; record the result in the README.

- [x] **Step 5: Commit** `chore: package 0.1.0, README`.
