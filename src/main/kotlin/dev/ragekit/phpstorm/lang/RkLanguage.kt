package dev.ragekit.phpstorm.lang

import com.intellij.lang.Language

object RkLanguage : Language("Rk") {
    private fun readResolve(): Any = RkLanguage

    override fun getDisplayName(): String = "RageKit Template"
}
