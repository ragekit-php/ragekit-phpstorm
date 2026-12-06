package dev.ragekit.phpstorm.model

import com.intellij.openapi.vfs.VirtualFile

/** One RageKit app: the folder holding `project.yml` (mirrors `Project.php`). */
data class RkProject(
    /** The folder holding project.yml. */
    val root: VirtualFile,
    /** The `sources:` entries that exist (files or folders). */
    val sources: List<VirtualFile>,
    /** `ragekit.kit`, default "material". */
    val kitName: String,
    /** `<root>/vendor/ragekit/ragekit`, or the nearest ancestor whose composer.json is named "ragekit/ragekit". */
    val rageKitRoot: VirtualFile?,
)
