package dev.ragekit.phpstorm.lang

import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object RkFileType : LanguageFileType(RkLanguage) {
    private fun readResolve(): Any = RkFileType

    override fun getName(): String = "RageKit Template"

    override fun getDescription(): String = "RageKit template"

    override fun getDefaultExtension(): String = "rk"

    override fun getIcon(): Icon = RkIcons.FILE
}
