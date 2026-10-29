package dev.ragekit.phpstorm.editor

import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import dev.ragekit.phpstorm.lang.RkIcons
import javax.swing.Icon

class RkColorSettingsPage : ColorSettingsPage {
    private val descriptors = arrayOf(
        AttributesDescriptor("Tag name", RkColors.RK_TAG_NAME),
        AttributesDescriptor("Attribute name", RkColors.RK_ATTR_NAME),
        AttributesDescriptor("Attribute value", RkColors.RK_ATTR_VALUE),
        AttributesDescriptor("Comment", RkColors.RK_COMMENT),
        AttributesDescriptor("Directive", RkColors.RK_DIRECTIVE),
        AttributesDescriptor("Expression braces", RkColors.RK_EXPR_BRACES),
        AttributesDescriptor("Variable", RkColors.RK_VARIABLE),
        AttributesDescriptor("Identifier", RkColors.RK_IDENT),
        AttributesDescriptor("Number", RkColors.RK_NUMBER),
        AttributesDescriptor("String", RkColors.RK_STRING),
        AttributesDescriptor("Operator", RkColors.RK_OPERATOR),
        AttributesDescriptor("Text", RkColors.RK_TEXT),
    )

    override fun getDisplayName(): String = "RageKit Template"
    override fun getIcon(): Icon? = RkIcons.FILE
    override fun getAttributeDescriptors(): Array<AttributesDescriptor> = descriptors
    override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
    override fun getHighlighter(): SyntaxHighlighter = RkSyntaxHighlighter()
    override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null

    override fun getDemoText(): String = """
<!-- Counter screen -->
<VStack>
    <Label text="Count: {{ ${'$'}count }}" />
    <Button text="Add" onClick="increment" grow="true" />
    @if (${'$'}count > 10 && greeting() != 'hi')
        <Label text="{{ ${'$'}count * 2.5 }}" />
    @else
        Plain text
    @endif
    @foreach (${'$'}history as ${'$'}i => ${'$'}entry)
        <Label text="{{ ${'$'}entry->title ? ${'$'}i : 'none' }}" />
    @endforeach
</VStack>
""".trimStart()
}
