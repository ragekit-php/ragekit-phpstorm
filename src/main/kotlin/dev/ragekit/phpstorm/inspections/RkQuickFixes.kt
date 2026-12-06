package dev.ragekit.phpstorm.inspections

import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo
import com.intellij.codeInspection.LocalQuickFix
import com.intellij.codeInspection.ProblemDescriptor
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import dev.ragekit.phpstorm.lang.RkFileType
import dev.ragekit.phpstorm.lang.psi.RkTag
import dev.ragekit.phpstorm.php.RkPhp

object RkQuickFixes {
    /** What a new template created by [CreateTemplateFix] holds. */
    const val NEW_TEMPLATE = "<VStack>\n</VStack>\n"

    /**
     * The one candidate closest to [name] within edit distance 2 (a typo), or null when there is none, [name] itself
     * is a candidate, or two candidates are equally close.
     */
    fun didYouMean(name: String, candidates: Collection<String>): String? {
        if (name.isEmpty() || name in candidates) return null
        val scored = candidates.distinct().map { it to distance(name, it) }.filter { it.second <= 2 }
        val best = scored.minOfOrNull { it.second } ?: return null
        return scored.filter { it.second == best }.singleOrNull()?.first
    }

    /** The "Change to 'x'" fix for [name] among [candidates], if one is close enough. */
    fun changeTo(name: String, candidates: Collection<String>, prefix: String = ""): Array<LocalQuickFix> =
        didYouMean(name, candidates)?.let { arrayOf<LocalQuickFix>(ChangeToFix(prefix + it)) } ?: LocalQuickFix.EMPTY_ARRAY

    /** Levenshtein distance. */
    private fun distance(a: String, b: String): Int {
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
            }
            previous = current
        }
        return previous[b.length]
    }
}

/**
 * Replaces the problem's range (a name) with [replacement]. On a tag's name it also renames the matching end tag,
 * so `<VStak>…</VStak>` becomes `<VStack>…</VStack>`.
 */
class ChangeToFix(private val replacement: String) : LocalQuickFix {
    override fun getName(): String = "Change to '$replacement'"

    override fun getFamilyName(): String = "Change to a similar name"

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val element = descriptor.psiElement ?: return
        val range = descriptor.textRangeInElement ?: TextRange(0, element.textLength)
        val document = PsiDocumentManager.getInstance(project).getDocument(element.containingFile) ?: return
        val base = element.textRange.startOffset
        val old = range.substring(element.text)
        val edits = mutableListOf(range.shiftRight(base))
        if (element is RkTag) {
            val end = element.endNameElement
            if (end != null && end.text == old && end != element.nameElement) edits += end.textRange
        }
        // Later offsets first, so earlier ones stay valid.
        for (edit in edits.sortedByDescending { it.startOffset }) document.replaceString(edit.startOffset, edit.endOffset, replacement)
        PsiDocumentManager.getInstance(project).commitDocument(document)
    }
}

/** Creates the missing template [path] (relative to the app folder) holding [RkQuickFixes.NEW_TEMPLATE]. */
class CreateTemplateFix(private val path: String) : LocalQuickFix {
    override fun getName(): String = "Create $path"

    override fun getFamilyName(): String = "Create the missing template"

    override fun startInWriteAction(): Boolean = false

    override fun generatePreview(project: Project, previewDescriptor: ProblemDescriptor): IntentionPreviewInfo =
        IntentionPreviewInfo.CustomDiff(RkFileType, path.substringAfterLast('/'), "", RkQuickFixes.NEW_TEMPLATE)

    override fun applyFix(project: Project, descriptor: ProblemDescriptor) {
        val element: PsiElement = descriptor.psiElement ?: return
        val rk = RkPhp.rkOf(element) ?: return
        val normalized = path.replace('\\', '/')
        val folder = normalized.substringBeforeLast('/', "")
        val fileName = normalized.substringAfterLast('/')
        val created = WriteCommandAction.writeCommandAction(project).withName(name).compute<com.intellij.openapi.vfs.VirtualFile?, Throwable> {
            val dir = if (folder.isEmpty()) rk.root else VfsUtil.createDirectoryIfMissing(rk.root, folder)
            if (dir == null || dir.findChild(fileName) != null) return@compute null
            val file = dir.createChildData(this, fileName)
            VfsUtil.saveText(file, RkQuickFixes.NEW_TEMPLATE)
            file
        } ?: return
        OpenFileDescriptor(project, created).navigate(true)
    }
}
