package dev.ragekit.phpstorm.testutil

import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.fixtures.CodeInsightTestFixture
import java.io.File

/**
 * Builds the two fixture layouts of Ruling R1 inside a (light) test fixture's temp dir.
 *
 * - [repoLayout]: the RageKit repository itself: `composer.json` named `ragekit/ragekit`, `src/` (class stubs),
 *   `kits/` (material, shadcn) and `demo/<app>` (copied from `src/test/testData/demo`).
 * - [app]: an app using RageKit through Composer: `<app>/project.yml`, `<app>/vendor/ragekit/ragekit/{src,kits}`
 *   and, when a version is given, `<app>/vendor/composer/installed.json`.
 *
 * Paths are relative to the fixture's temp dir root.
 */
object RkFixtures {
    /** Absolute path of `src/test/testData`. */
    val testDataPath: String = File("src/test/testData").absolutePath

    val ALL_DEMOS = listOf("calculator", "counter-slint", "fetch", "kitchen-sink", "kit-demo", "navigator", "player", "titlebar")
    val BUNDLED_KITS = listOf("material", "shadcn")

    /** Copies `src/test/testData/<from>` (a directory) to `<to>` in the fixture. */
    fun copyDir(fixture: CodeInsightTestFixture, from: String, to: String): VirtualFile =
        fixture.tempDirFixture.copyAll("$testDataPath/$from", to)

    /** Creates (or overwrites) a file with [text] at [path] in the fixture. */
    fun file(fixture: CodeInsightTestFixture, path: String, text: String): VirtualFile =
        fixture.tempDirFixture.createFile(path, text)

    /**
     * The RageKit-repo layout at [base] (`""` = fixture root). Returns the RageKit root.
     * [changelogVersion] writes a `CHANGELOG.md` whose first release heading is that version (as the real repo has;
     * defaults to the version builtins.json targets, so checks are confident); null leaves the version unknown.
     */
    fun repoLayout(
        fixture: CodeInsightTestFixture,
        demos: Collection<String> = ALL_DEMOS,
        kits: Collection<String> = BUNDLED_KITS,
        changelogVersion: String? = "0.8.1",
        base: String = "",
    ): VirtualFile {
        val prefix = if (base.isEmpty()) "" else "$base/"
        val root = file(fixture, "${prefix}composer.json", """{"name": "ragekit/ragekit", "type": "library"}""").parent
        copyDir(fixture, "ragekit/src", "${prefix}src")
        for (kit in kits) copyDir(fixture, "ragekit/kits/$kit", "${prefix}kits/$kit")
        for (demo in demos) copyDir(fixture, "demo/$demo", "${prefix}demo/$demo")
        if (changelogVersion != null) {
            file(fixture, "${prefix}CHANGELOG.md", "# Changelog\n\n## [Unreleased]\n\n## [$changelogVersion] - 2026-10-29\n\n- things\n")
        }
        return root
    }

    /**
     * An app at [dir] with its `project.yml` ([projectYml]), RageKit under `vendor/ragekit/ragekit` (unless
     * [rageKit] is false) with the given bundled [kits], `vendor/composer/installed.json` when [rageKitVersion]
     * or [packages] is given, and any extra [files] (paths relative to the app). Returns the app folder.
     */
    fun app(
        fixture: CodeInsightTestFixture,
        dir: String = "app",
        projectYml: String = "name: app\nsources:\n  - main.php\n  - src\n",
        rageKit: Boolean = true,
        kits: Collection<String> = BUNDLED_KITS,
        rageKitVersion: String? = null,
        packages: List<String> = emptyList(),
        files: Map<String, String> = emptyMap(),
    ): VirtualFile {
        val root = file(fixture, "$dir/project.yml", projectYml).parent
        if (rageKit) {
            file(fixture, "$dir/vendor/ragekit/ragekit/composer.json", """{"name": "ragekit/ragekit"}""")
            copyDir(fixture, "ragekit/src", "$dir/vendor/ragekit/ragekit/src")
            for (kit in kits) copyDir(fixture, "ragekit/kits/$kit", "$dir/vendor/ragekit/ragekit/kits/$kit")
        }
        if (rageKitVersion != null || packages.isNotEmpty()) {
            val all = listOfNotNull(rageKitVersion?.let { rageKitPackage(it) }) + packages
            file(fixture, "$dir/vendor/composer/installed.json", installedJson(all))
        }
        for ((path, text) in files) file(fixture, "$dir/$path", text)
        return root
    }

    /** A Composer 2 `installed.json` with the given package objects (JSON text each). */
    fun installedJson(packages: List<String>): String =
        """{"packages": [${packages.joinToString(",\n")}], "dev": true, "dev-package-names": []}"""

    /** The `ragekit/ragekit` entry of `installed.json`. */
    fun rageKitPackage(version: String): String =
        """{"name": "ragekit/ragekit", "version": "$version", "type": "library", "install-path": "../ragekit/ragekit"}"""

    /** A Composer package shipping a kit (`extra.ragekit.kit`), installed at `vendor/<name>`. */
    fun kitPackage(name: String, kitYmlPath: String = "kit.yml"): String =
        """{"name": "$name", "version": "1.0.0", "type": "library", "install-path": "../$name", "extra": {"ragekit": {"kit": "$kitYmlPath"}}}"""
}
