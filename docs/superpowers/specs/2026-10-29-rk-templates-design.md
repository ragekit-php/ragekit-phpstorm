# RageKit for PhpStorm: `.rk` template support (design)

Date: 2026-10-29 · Status: awaiting approval

## Why

[RageKit](../../../../ragekit) (`~/projects/ragekit`) builds desktop apps from PHP classes plus `.rk`
templates written in **Rageblade**: XML elements, Blade-style `{{ }}` expressions and `@if`/`@foreach`/
`@style` directives, compiled ahead of time to Slint. Today PhpStorm treats `.rk` files as plain text:
no colours, no completion, no way to jump from a template to the PHP it uses, and mistakes only show
up when `ragekit build` (slow) or `ragekit dev` fails.

The author mostly directs an AI assistant to write RageKit code rather than writing templates by
hand. So the plugin's value is in **reading, navigating and checking** templates as much as in typing
them: make a template legible at a glance, make it one click from `{{ $count }}` to `public int $count`,
and flag a misspelled property or a wrong attribute before a build does.

## Goals (first release)

The first release is about `.rk` templates only.

1. **A real language for `.rk`.** File type and icon; syntax highlighting for XML elements and
   attributes, `{{ }}` expressions (variables, `$store->…`, method calls, `self::CONST`, strings,
   numbers, operators) and directives; matching of tags, `{{ }}` and `@if`/`@elseif`/`@else`/`@endif`
   and `@foreach`/`@endforeach`; folding of directive blocks and elements; Ctrl+/ comments
   (`<!-- -->`); a colour settings page.
2. **Completion that knows the owning PHP class.**
   - Element names: the kit's elements, RageKit's built-in elements, the app's child components (by
     short class name), and `prefix:Element` for kit namespaces (`xmlns:ui="icons"`).
   - Attribute names allowed on each element, and literal values for enum attributes
     (`variant`, `size`).
   - Inside `{{ }}` and directive arguments: the owning class's public properties, public methods
     without required parameters, constants (`self::X`), `@foreach` loop variables, collection item
     members (`$device->name`, `$device->label()`), `$store->…` paths through the app's `RootStore`,
     `$assets->…` paths, and `$context->…` in window templates.
   - Event attributes (`onClick`, `onPress`, `onSubmit`, …): the class's public methods.
   - `style="…"` and `@style([...])` keys: names from the class's `STYLES` constant (including spread
     `...Theme::STYLES`).
3. **Navigation.**
   - Ctrl+click from any reference in a template (property, method, constant, style name, store
     member, child component tag) to its PHP declaration.
   - Gutter icons: PHP class → its template, template → its PHP class.
   - Ctrl+click on the string in `template(): string { return 'templates/X.rk'; }` opens the file.
   - Find Usages and Rename on a PHP property/method/style include template references, so a rename
     in PHP updates the templates.
4. **Errors in the editor.** The plugin's own fast checks, matching the build's wording where it can:
   unknown element, unknown attribute (with the allowed list), unknown property/method/style,
   `@if`/`@foreach` not closed, a directive not at the start of a line, an unresolved template path in
   `template()`. Each comes with a quick-fix where an obvious one exists (e.g. "did you mean …").
5. **Works over JetBrains Gateway.** All of the above run on the IDE backend, so they work when the
   plugin is installed on the remote host.

## Later (not in the first release, design should not block them)

- Running RageKit's real compiler on save so editor errors match `ragekit build` exactly. This needs
  a new command in RageKit (see Settled with the author).
- Help writing the PHP side: completion of React Native style property names and values inside
  `STYLES`, colour swatches in the gutter.
- Warnings for PHP that works in `ragekit dev` but fails in TypePHP (a `switch` case without `break`,
  a variable that changes type).
- Run configurations for `ragekit dev` / `build` / `run`; disabled for dev/run when the IDE is a
  Gateway backend (the app's window would open on the remote machine), with build still allowed.
- "New → RageKit Screen/Window/Component…" wired to `ragekit make:`.
- `project.yml` schema/completion.

## Non-goals

- Previewing the rendered UI inside the IDE.
- Supporting the older pre-Rageblade syntax (`{name}`, `each=`, `when=`) beyond not breaking on it:
  it should highlight without errors, nothing more.
- Other JetBrains IDEs without PHP support (the plugin depends on PhpStorm's PHP engine).
- Publishing to the JetBrains Marketplace now. It should be publishable later without rework
  (proper plugin id, description, icon, licence), but release is a separate decision.

## Anti-goals (would make it a failure even if it "works")

- **False errors.** A template that `ragekit build` accepts must not be painted red. When the plugin
  isn't sure (unresolvable class, unknown kit, unusual setup), it stays quiet instead of guessing.
  Unknown is not wrong.
- **A second, drifting copy of RageKit's rules.** Element and attribute lists must come from the
  project's own kit files where they exist, not from a table baked into the plugin, so a RageKit
  update or an ejected kit is picked up without a plugin release.
- **Slowing the editor down.** Typing in a large template or a PHP class must stay instant; nothing
  runs PHP or shells out on the typing path.

## Constraints

- **Target IDE:** PhpStorm, minimum **2025.1** (build 251, the author's local install is 2025.1.4.1),
  compatible with 2025.2 and later (Gateway hosts). No upper bound pinned unless the platform forces it.
- **Toolchain:** JDK 21 (installed), Gradle via wrapper, Kotlin, IntelliJ Platform Gradle Plugin 2.x.
  `runIde` should use the local PhpStorm at
  `~/.cache/JetBrains/RemoteDev/dist/41fd4f3c7755d_PhpStorm-2025.1.4.1` rather than downloading one.
- **Depends on** the bundled PHP plugin (`com.jetbrains.php`) for PHP classes, references and
  rename.
- **Location:** this folder, `~/projects/ragekit-phpstorm`, separate from the RageKit repo.
- **Licence:** GPLv3, like RageKit.

## What RageKit already provides (source of truth)

Researched in `~/projects/ragekit`:

- **Kit elements:** each kit has a `kit.yml` with `elements:` → per element its `props` (type, `enum`
  values, `twoWay`), `events` (`onClick: clicked`, …), `children: true`, `focus`. See
  `kits/shadcn/kit.yml`, `kits/material/kit.yml`, and the parser in `src/Cli/Kits/ElementSpec.php`,
  `PropSpec.php`, `KitRegistry.php`. The app's kit comes from `project.yml` (`ragekit: kit:`), may be
  ejected into the app (`ragekit eject`), and missing elements fall back to Material's.
- **Built-in elements** handled by the compiler rather than a kit: `VStack`, `HStack`, `View`,
  `Text`, `ScrollView`, `Shortcut`, `PasteImage`, `Emoji`, `ImageViewer`, `Dialog`, `Tabs`/`Tab`,
  `Accordion`/`Section`, `DropdownMenu`, `ContextMenu`, `MenuItem`, and window-only `Content`,
  `WindowDrag`, `WindowControls`; plus child components by class name. See
  `src/Cli/Slint/Elements/*Compiler.php` and `docs/templates.md`. These have no data file, so the
  plugin carries a description of them; that list is the one place drift is accepted, and it should be
  one small, clearly marked file.
- **Style properties:** `src/Cli/Slint/StyleProperties.php` and the table in `docs/templates.md`.
- **Rageblade syntax:** `src/Cli/Rageblade/Directives.php` (directives, start-of-line rule,
  one-line arguments) and `Parser.php` (expressions). `docs/templates.md` is the user-facing spec,
  including what expressions may and may not contain.
- **Template ↔ class:** a class's `template()` returns a path relative to the folder with
  `project.yml` (or absolute); without it, `src/A/B.php` ↔ `templates/A/B.rk` by convention
  (`docs/make.md`). Owning classes extend `RageKit\Screen`, `RageKit\Window` or `RageKit\Component`.
- **No "check only" command exists.** `ragekit build` runs the whole pipeline
  (`src/Cli/Build/Steps/GenerateViews.php` is the template step); there is no JSON or templates-only
  mode today.

## Decided

- First release = `.rk` templates (goals 1–5). Everything else is later.
- PhpStorm plugin in Kotlin, in this folder.
- Must work over Gateway when installed on the host; run/dev actions (later) are disabled remotely.

## My calls (the author can overrule)

- **Language architecture:** `.rk` is **one custom language with its own lexer and parser**
  covering elements, attributes, `{{ }}`, directives, `@style(...)` and comments. (An earlier draft
  layered it over PhpStorm's XML support, like Blade over HTML. Reading RageKit's
  `Rageblade/Directives.php` ruled that out: `.rk` is deliberately not XML. Handler values may contain
  raw `<` and `&&` (`onClick="pick($a < 3 && $ok)"`), `<Text>Score < 10</Text>` is text, a bare `&`
  is allowed, and `@style([...])` sits inside a tag. The XML parser would paint all of those red,
  breaking the "no false errors" rule.) The lexer mirrors `Directives.php`'s rules, so
  its idea of what is an expression, a directive or text is the compiler's. Rageblade expressions
  get their own small PSI (not PHP injection), because `$count` in a template means `$this->count`.
- **Element data:** read the project's `kit.yml` files at runtime (cached, refreshed when they
  change), plus the bundled built-in element description. If no kit can be found, fall back to a
  bundled copy of the Material kit's element list (Material is RageKit's default kit and the one
  missing elements fall back to) and suppress "unknown attribute" errors.
- **Owning class:** resolved through PhpStorm's PHP index: classes extending Screen/Window/Component
  whose `template()` string resolves to this file, else the path convention. With no owner, offer
  only element/attribute completion and report no reference errors.
- **Plugin id** `dev.ragekit.phpstorm` (placeholder), name "RageKit".
- **Trying it:** the author sits at this machine (a local PhpStorm 2025.1.4.1 from Toolbox, whose
  files happen to live in the RemoteDev cache) and runs `./gradlew runIde` from the GNOME desktop.
  No split-mode `runIde` is needed for development.
- **One plugin module, not a frontend/backend split.** Over Gateway the plugin is installed on the
  host; highlighting, completion, navigation and inspections are computed there. If testing over
  Gateway shows client-side gaps (file icon, colour settings page), the fix is either installing the
  plugin on the client as well or splitting modules later; that does not block the first release.
- **RageKit version:** targets RageKit **0.8.x** (0.8.1 at the time of writing) and only the current
  `kit.yml` schema. The bundled built-in element description records the RageKit version it was
  written for. When the project's installed RageKit (`vendor/composer/installed.json`, or the
  repo's own version inside the RageKit repo) is newer, "unknown element/attribute" checks on
  built-in elements are switched off rather than risk false errors; completion still works.
- **Both app projects and the RageKit repo itself.** Most `.rk` files today are in the RageKit repo
  (`demo/*`, 8 apps, each with its own `project.yml`), so that is a primary case, not an edge case.
  Every lookup (owning class, child components by short name, RootStore/`$store`, assets, kit) is
  scoped to the nearest `project.yml` above the template and that project's `sources:`. Kits come
  from the app's own `kits/` (ejected or custom), then RageKit's `kits/` (`vendor/ragekit/ragekit/kits`
  in an app, `kits/` at the root inside the repo). Test fixtures include a two-app setup with a
  repeated short class name.
- **Tests** with the IntelliJ test framework (headless, fixture projects that copy small pieces of
  RageKit's demos): lexer/parser tests, completion, navigation, inspections, rename.

## Left to the builder

- Exact PSI structure, token sets, colour defaults.
- How to cache and invalidate kit data and class lookups.
- Which build error messages to mirror word for word vs. paraphrase.
- Whether folding/brace matching need anything beyond what the XML layer gives.

## Settled with the author

- **`ragekit check --json`** (compiler-on-save): later, not in the first release. The first release
  keeps its own checks and must not make that later addition awkward (errors from an external
  source should be able to sit alongside its own, de-duplicated).
- **Licence: GPLv3**, matching RageKit. Test fixtures may be copied from RageKit's demos, and the
  Material element list may be bundled as the fallback.
