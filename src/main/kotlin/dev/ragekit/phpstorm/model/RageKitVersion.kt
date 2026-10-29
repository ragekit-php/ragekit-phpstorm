package dev.ragekit.phpstorm.model

import com.intellij.openapi.vfs.VirtualFile

object RageKitVersion {
    private val RELEASE_HEADING = Regex("""^## \[(\d+(?:\.\d+)*[^\]]*)]""", RegexOption.MULTILINE)
    private val UNRELEASED_HEADING = Regex("""^## \[Unreleased]""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))

    /** Composer's record of installed packages, if the app has one. */
    fun installedJson(rk: RkProject): VirtualFile? = rk.root.findFileByRelativePath("vendor/composer/installed.json")

    /** The RageKit repo's CHANGELOG.md (used when RageKit isn't installed through Composer). */
    fun changelog(rk: RkProject): VirtualFile? = rk.rageKitRoot?.findChild("CHANGELOG.md")

    /**
     * The RageKit version the app uses: `ragekit/ragekit` in vendor/composer/installed.json (leading "v" stripped),
     * else the first released `## [x.y.z]` heading of the RageKit repo's CHANGELOG.md; null when neither says. A repo
     * whose `## [Unreleased]` section has entries is ahead of that release, so its version is unknown (null) too.
     */
    fun installed(rk: RkProject): String? {
        val installed = installedJson(rk)
        if (installed != null) {
            val pkg = KitLoader.installedPackages(installed).firstOrNull { it["name"] == "ragekit/ragekit" }
            pkg?.get("version")?.toString()?.removePrefix("v")?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        val changelog = changelog(rk)?.takeIf { !it.isDirectory } ?: return null
        val text = KitLoader.readText(changelog) ?: return null
        val release = RELEASE_HEADING.find(text) ?: return null
        val unreleased = UNRELEASED_HEADING.find(text)
        if (unreleased != null && unreleased.range.first < release.range.first) {
            if (text.substring(unreleased.range.last + 1, release.range.first).isNotBlank()) return null
        }
        return release.groupValues[1]
    }

    /**
     * Whether version [a] is newer than [b], comparing the leading dotted numbers (`0.8.10` > `0.8.9`; a suffix like
     * `-beta` is ignored). A version without any number (`dev-main`) counts as newer: it can't be trusted to match.
     */
    fun isNewerThan(a: String, b: String): Boolean {
        val left = numbers(a) ?: return true
        val right = numbers(b) ?: return false
        for (i in 0 until maxOf(left.size, right.size)) {
            val x = left.getOrElse(i) { 0 }
            val y = right.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun numbers(version: String): List<Int>? {
        val match = Regex("""^v?(\d+(?:\.\d+)*)""").find(version.trim()) ?: return null
        return match.groupValues[1].split('.').map { it.toIntOrNull() ?: Int.MAX_VALUE }
    }
}
