# RageKit for PhpStorm

Support for [RageKit](https://github.com/ragekit-php/ragekit) `.rk` templates (Rageblade: XML elements,
`{{ }}` expressions, `@if` / `@foreach` / `@style`) in PhpStorm. Version 0.1.0.

## What it does

- **Language support**: file type and icon, syntax highlighting, tag / `{{ }}` / directive matching,
  folding, `Ctrl+/` comments, colour settings page.
- **Completion** that knows the owning PHP class: elements (kit, built-in, child components,
  `prefix:Element`), attributes and enum values, public properties, methods and constants, `@foreach`
  variables, collection item members, `$store`, `$assets`, `$context`, event handlers, and `STYLES` keys.
- **Navigation**: Ctrl+click from a template reference to the PHP declaration; Ctrl+click on a tag goes to
  the child component's class, RageKit's compiler for a built-in (`<View>` → `ViewCompiler`) or the kit
  element's entry in `kit.yml` (`<Button>`); gutter icons between a class and its template; Ctrl+click on
  the path in `template()`.
- **Find Usages / Rename** of PHP properties, methods and `STYLES` keys reach templates (a key in a shared
  `Theme::STYLES` reaches every template whose class spreads it in).
- **Editor checks** with quick-fixes: unknown element, attribute, property, method or style, unclosed or
  misplaced directives, text content where not allowed, missing template file. The checks are designed
  to stay quiet when the plugin is unsure (unknown owner class, kit or RageKit version), so they aim never
  to flag what `ragekit build` accepts.

Everything runs on the IDE backend: nothing runs PHP or spawns a process while typing.

## Install

Build the zip (`./gradlew buildPlugin`, output in `build/distributions/`), then:

- **Locally**: `Settings → Plugins → ⚙ → Install Plugin from Disk…` and pick the zip.
- **Over JetBrains Gateway**: install on the **host**, not the client:
  `Settings → Plugins (Host)` → ⚙ → Install Plugin from Disk…, then restart the backend.
- **Sandbox IDE**: `./gradlew runLocalPhpStorm` starts the local PhpStorm whose path is set in
  `build.gradle.kts` (`runLocalPhpStorm` → `localPath`) with the plugin (needs a desktop session).

Requires PhpStorm 2025.1 or newer (build 251+).

## Development

```
./gradlew test            # unit and fixture tests
./gradlew buildPlugin     # zip in build/distributions/
./gradlew verifyPlugin    # Plugin Verifier against PhpStorm 2025.1.4.1 and 2025.2.x
```

## RageKit data

The plugin bundles what RageKit's compiler accepts, in `src/main/resources/ragekit/`: `builtins.json`
(built-in elements, their attributes, the kit core list, the RageKit version it targets),
`style-properties.txt` and `material-kit.yml` (a copy of RageKit's `kits/material/kit.yml`, used when no kit
is found on disk).

`RageKitDataDriftTest` compares these with a RageKit checkout: `$RAGEKIT_SRC`, else `../ragekit` next to
this project (without one it does nothing). After a RageKit release, run `./gradlew test`; if it fails,
its message names what changed. Update the files to match, then set `ragekitVersion` in `builtins.json` to
the release.

## Known limits

- Find Usages on RageKit base-class members (e.g. `Window::back`) does not list template handlers.
- Renaming an asset group key or a `@foreach` loop variable is not supported.
- Some checks stay silent rather than guess: `$assets` names, `self::X` constants, `$context->m()`,
  an unknown `xmlns` kit, and members of legacy `each=` items.
- Built-in element and attribute data is for RageKit 0.10. Element and attribute checks pause when the
  RageKit version cannot be determined or is a newer minor release (0.11+); 0.10.x patch releases, and a
  RageKit checkout whose CHANGELOG `[Unreleased]` section only lists fixes, keep them on.
- The pre-Rageblade syntax (`{name}`, `each=`, `when=`) is highlighted without errors, nothing more.

## Plugin Verifier

`./gradlew verifyPlugin` checks PhpStorm 2025.1.4.1, 2025.1.7.2, 2025.2.6.2, 2025.3.6.1, 2026.1.5,
2026.2.3 and 263.x: all Compatible, with no deprecated, internal, experimental or unstable API usage
reported.

## Plugin id

The plugin id is `io.github.ragekitphp.ragekit`. It is permanent: the Marketplace treats a plugin with another
id as a different plugin, and its users would stop getting updates. Keep it even after RageKit has its own
domain; change the vendor URL and the listing's links instead. (The Kotlin package `dev.ragekit.phpstorm` is
separate from the id and never shown to users.)

## Trying it

Manual check list for the author (not automated here):

1. `./gradlew runLocalPhpStorm`, open `~/projects/ragekit`.
2. In `demo/kitchen-sink`: colours look right; `Button` completes; Ctrl+click on `{{ $… }}` jumps to the
   PHP property; rename a property in PHP and see the template update; no file is red.
3. Install the zip on a Gateway host (`Settings → Plugins (Host)`) and repeat on one template.

Results:

- runLocalPhpStorm check: passed (2026-12-06, PhpStorm 2025.1.4.1 on `~/projects/ragekit`). A sweep of all
  45 templates in the RageKit repo with every check on (RageKit 0.10) reported nothing.
- Gateway check: passed (2026-12-06, PhpStorm over JetBrains Gateway, plugin installed on the host).
- Windows: installed from the zip and used in PhpStorm (2026-12-06), works.

## Licence

GPLv3, see [LICENSE](LICENSE).
