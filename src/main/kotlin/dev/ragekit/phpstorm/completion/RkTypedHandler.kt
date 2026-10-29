package dev.ragekit.phpstorm.completion

import com.intellij.codeInsight.AutoPopupController
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import dev.ragekit.phpstorm.lang.psi.RkFile

/** Pops completion up after `<`, `$`, `->`, `::` and a line-start `@` in `.rk` templates. */
class RkTypedHandler : TypedHandlerDelegate() {
    override fun checkAutoPopup(charTyped: Char, project: Project, editor: Editor, file: PsiFile): Result {
        if (file !is RkFile) return Result.CONTINUE
        val text = editor.document.charsSequence
        val offset = editor.caretModel.offset
        val previous = if (offset > 0) text[offset - 1] else '\u0000'
        val popup = when (charTyped) {
            '<', '$' -> true
            '>' -> previous == '-'
            ':' -> previous == ':'
            '@' -> atLineStart(text, offset)
            else -> false
        }
        if (!popup) return Result.CONTINUE
        AutoPopupController.getInstance(project).scheduleAutoPopup(editor)
        return Result.STOP
    }

    private fun atLineStart(text: CharSequence, offset: Int): Boolean {
        var i = offset - 1
        while (i >= 0 && (text[i] == ' ' || text[i] == '\t')) i--
        return i < 0 || text[i] == '\n' || text[i] == '\r'
    }
}
