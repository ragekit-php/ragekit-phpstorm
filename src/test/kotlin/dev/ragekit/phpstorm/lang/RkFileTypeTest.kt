package dev.ragekit.phpstorm.lang

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class RkFileTypeTest : BasePlatformTestCase() {
    fun testRkFilesUseRkFileType() {
        val file = myFixture.configureByText("CounterScreen.rk", "<VStack />")
        assertEquals(RkFileType, file.virtualFile.fileType)
        assertEquals(RkLanguage, file.language)
    }
}
