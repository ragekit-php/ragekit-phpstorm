package dev.ragekit.phpstorm.model

import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.ragekit.phpstorm.lang.psi.RkTag
import dev.ragekit.phpstorm.testutil.RkFixtures

class RkProjectModelTest : BasePlatformTestCase() {

    private fun rk(path: String, text: String = "<VStack/>"): PsiFile = myFixture.addFileToProject(path, text)

    private fun catalog(file: PsiFile): ElementCatalog = ElementCatalogs.forFile(file)

    private fun tag(file: PsiFile, name: String): RkTag =
        PsiTreeUtil.findChildrenOfType(file, RkTag::class.java).first { it.name == name }

    fun testFindsNearestProjectYml() {
        val rageKitRoot = RkFixtures.repoLayout(myFixture, demos = listOf("navigator", "counter-slint"))
        val file = rk("demo/navigator/templates/X.rk")
        val rkProject = RkProjects.forFile(project, file.virtualFile)!!
        assertEquals("navigator", rkProject.root.name)
        assertEquals("demo", rkProject.root.parent.name)
        assertEquals("shadcn", rkProject.kitName)
        assertEquals(rageKitRoot, rkProject.rageKitRoot)
        assertEquals(setOf("main.php", "src"), rkProject.sources.map { it.name }.toSet())

        val counter = RkProjects.forFile(project, rk("demo/counter-slint/templates/Deep/Y.rk").virtualFile)!!
        assertEquals("counter-slint", counter.root.name)
        assertEquals("material", counter.kitName)
    }

    fun testAppLayoutRageKitRoot() {
        val app = RkFixtures.app(myFixture)
        val rkProject = RkProjects.forFile(project, rk("app/templates/A.rk").virtualFile)!!
        assertEquals(app, rkProject.root)
        assertEquals(app.findFileByRelativePath("vendor/ragekit/ragekit"), rkProject.rageKitRoot)
        assertEquals("material", rkProject.kitName)
    }

    fun testKitElementSpecFromKitYml() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        val file = rk("demo/navigator/templates/X.rk")
        val c = catalog(file)
        assertSame("cached while nothing changes", c, catalog(file))
        assertTrue(c.checkElements)
        val button = c.elements["Button"]!!
        assertEquals(ElementSource.KIT, button.source)
        assertEquals(setOf("text", "variant"), button.props.keys)
        assertEquals(listOf("default", "secondary", "outline", "ghost", "destructive"), button.props["variant"]!!.enumValues)
        assertEquals(setOf("onClick"), button.events)
        assertTrue(button.styled)
        assertFalse(button.children)
        val allowed = button.allowedAttributes()
        for (name in listOf("text", "variant", "onClick", "grow", "when", "each", "width", "style")) assertTrue(name, name in allowed)
        assertFalse("ref" in allowed)

        val entry = c.elements["Entry"]!!
        assertTrue(entry.props["value"]!!.twoWay)
        assertTrue("ref" in entry.allowedAttributes())
        assertTrue("fallback" in c.elements["Image"]!!.allowedAttributes())
        assertTrue(c.elements["Card"]!!.children)
    }

    fun testOnlyCoreKitElementsAreUnprefixed() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        val file = rk("demo/navigator/templates/X.rk", "<VStack xmlns:m=\"material\"><TabBar/><m:TabBar/></VStack>")
        val c = catalog(file)
        assertNull(c.elements["TabBar"])
        assertNull(c.find(tag(file, "TabBar")))
        assertNotNull(c.find(tag(file, "m:TabBar")))
        assertEquals(setOf("material", "shadcn"), c.kitsByName.keys)
    }

    fun testMaterialFallbackForMissingElement() {
        RkFixtures.repoLayout(myFixture, demos = emptyList())
        RkFixtures.file(myFixture, "demo/tiny/project.yml", "name: tiny\nragekit:\n  kit: tiny\n")
        RkFixtures.file(
            myFixture, "demo/tiny/kits/tiny/kit.yml",
            "name: tiny\nentry: tiny.slint\nelements:\n  Label:\n    component: TinyLabel\n    props:\n      text: string\n",
        )
        val c = catalog(rk("demo/tiny/templates/T.rk"))
        assertTrue(c.checkElements)
        assertEquals(setOf("text"), c.elements["Label"]!!.props.keys)
        val button = c.elements["Button"]!!
        assertEquals(setOf("text", "variant"), button.props.keys)
        assertTrue("tiny" in c.kitsByName)
    }

    fun testBuiltinsOverrideKit() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        val c = catalog(rk("demo/navigator/templates/X.rk"))
        val dialog = c.elements["Dialog"]!!
        assertEquals(ElementSource.BUILTIN, dialog.source)
        assertEquals(setOf("open", "title", "onDismiss"), dialog.allowedAttributes())
        assertTrue(dialog.children)
        assertEquals(listOf("top", "bottom"), c.elements["ScrollView"]!!.props["anchor"]!!.enumValues)
        assertTrue(c.elements["Content"]!!.windowOnly)
        assertTrue("padded" in c.elements["VStack"]!!.allowedAttributes())
        assertTrue("gap" in c.elements["VStack"]!!.allowedAttributes())
    }

    fun testPrefixedKitElement() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kit-demo"))
        val file = rk(
            "demo/kit-demo/templates/T.rk",
            "<VStack xmlns:ui=\"icons\"><HStack><ui:ImageButton/></HStack><ui:Nope/></VStack>",
        )
        val c = catalog(file)
        val spec = c.find(tag(file, "ui:ImageButton"))!!
        assertEquals("ImageButton", spec.name)
        assertEquals(setOf("image", "text"), spec.props.keys)
        assertEquals(setOf("onClick"), spec.events)
        assertNull(c.find(tag(file, "ui:Nope")))
        assertNull(c.elements["ImageButton"])
        assertEquals(ElementSource.BUILTIN, c.find(tag(file, "VStack"))!!.source)
    }

    /**
     * A plain `xmlns="kit"` puts the tag and its unprefixed descendants in that kit, as the DOM does
     * (ElementDispatcher::bare sends every namespaced tag to the kit), until a nested `xmlns` changes it.
     */
    fun testDefaultNamespaceResolvesInKit() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kit-demo"))
        val file = rk(
            "demo/kit-demo/templates/T.rk",
            "<VStack><ImageButton xmlns=\"icons\"/><HStack xmlns=\"icons\"><Label/></HStack>" +
                "<View xmlns=\"nope\"><Button/></View><Card xmlns=\"icons\"><Tabs xmlns=\"\"/></Card></VStack>",
        )
        val c = catalog(file)
        assertEquals(ElementSource.KIT, c.find(tag(file, "ImageButton"))!!.source)
        assertEquals(setOf("image", "text"), c.find(tag(file, "ImageButton"))!!.props.keys)
        assertNull(c.find(tag(file, "HStack")))
        assertNull(c.find(tag(file, "Label")))
        assertNull(c.find(tag(file, "View")))
        assertNull(c.find(tag(file, "Button")))
        assertEquals(ElementSource.BUILTIN, c.find(tag(file, "Tabs"))!!.source)
        assertEquals("icons", ElementCatalog.defaultNamespaceOf(tag(file, "Label")))
        assertEquals("nope", ElementCatalog.defaultNamespaceOf(tag(file, "Button")))
        assertNull(ElementCatalog.defaultNamespaceOf(tag(file, "Tabs")))
        assertNull(ElementCatalog.defaultNamespaceOf(tag(file, "VStack")))
    }

    fun testUndeclaredPrefixFindsNothing() {
        RkFixtures.repoLayout(myFixture, demos = listOf("kit-demo"))
        val file = rk("demo/kit-demo/templates/T.rk", "<VStack><ui:ImageButton/></VStack>")
        assertNull(catalog(file).find(tag(file, "ui:ImageButton")))
    }

    fun testKitFromComposerPackage() {
        RkFixtures.app(
            myFixture,
            packages = listOf(RkFixtures.kitPackage("acme/charts", "kit/kit.yml")),
            files = mapOf(
                "vendor/acme/charts/kit/kit.yml" to
                    "name: charts\nentry: charts.slint\nelements:\n  Pie:\n    component: Pie\n    props:\n      values: list\n",
            ),
        )
        val file = rk("app/templates/A.rk", "<VStack xmlns:c=\"charts\"><c:Pie/></VStack>")
        val c = catalog(file)
        assertEquals(setOf("values"), c.find(tag(file, "c:Pie"))!!.props.keys)
    }

    fun testMissingKitFallsBackAndIsNotConfident() {
        RkFixtures.app(myFixture, projectYml = "name: app\nragekit:\n  kit: nope\n", rageKit = false)
        val c = catalog(rk("app/templates/A.rk"))
        assertNotNull(c.elements["Button"])
        assertNotNull(c.elements["VStack"])
        assertFalse(c.checkElements)
        assertTrue("material" in c.kitsByName)
    }

    fun testNewerRageKitDisablesChecks() {
        RkFixtures.app(myFixture, dir = "newer", rageKitVersion = "v0.11.0")
        RkFixtures.app(myFixture, dir = "same", rageKitVersion = "v0.10.0")
        RkFixtures.app(myFixture, dir = "patch", rageKitVersion = "v0.10.3")
        val newer = rk("newer/templates/A.rk")
        val same = rk("same/templates/A.rk")
        val patch = rk("patch/templates/A.rk")
        assertEquals("0.11.0", RageKitVersion.installed(RkProjects.forFile(project, newer.virtualFile)!!))
        assertFalse(catalog(newer).checkElements)
        assertTrue(catalog(same).checkElements)
        // A patch release only fixes things: the data still applies.
        assertTrue(catalog(patch).checkElements)
    }

    fun testVersionFromChangelogInRepo() {
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"), changelogVersion = "0.11.0")
        val file = rk("demo/navigator/templates/X.rk")
        assertEquals("0.11.0", RageKitVersion.installed(RkProjects.forFile(project, file.virtualFile)!!))
        assertFalse(catalog(file).checkElements)
    }

    /** In the RageKit repo, unreleased CHANGELOG entries mean the code is ahead of the last release: unknown. */
    fun testChangelogWithUnreleasedChangesIsUnknown() {
        val root = RkFixtures.repoLayout(myFixture, demos = listOf("navigator"))
        val file = rk("demo/navigator/templates/X.rk")
        val rk = RkProjects.forFile(project, file.virtualFile)!!
        assertEquals("0.8.1", RageKitVersion.installed(rk))
        assertTrue(catalog(file).checkElements)

        saveText(root.findChild("CHANGELOG.md")!!,
            "# Changelog\n\n## [Unreleased]\n\n  \n\n## [0.8.1] - 2026-10-29\n\n- things\n")
        assertEquals("0.8.1", RageKitVersion.installed(rk))

        saveText(root.findChild("CHANGELOG.md")!!,
            "# Changelog\n\n## [Unreleased]\n\n### Added\n- a new element\n\n## [0.8.1] - 2026-10-29\n\n- things\n")
        assertNull(RageKitVersion.installed(rk))
        assertFalse(catalog(file).checkElements)

        // Fixes alone are a patch release's worth: still that release.
        saveText(root.findChild("CHANGELOG.md")!!,
            "# Changelog\n\n## [Unreleased]\n\n### Fixed\n\n- a bug\n\n## [0.8.1] - 2026-10-29\n\n- things\n")
        assertEquals("0.8.1", RageKitVersion.installed(rk))
        assertTrue(catalog(file).checkElements)

        saveText(root.findChild("CHANGELOG.md")!!,
            "# Changelog\n\n## [Unreleased]\n\n### Fixed\n- a bug\n\n### Changed\n- a thing\n\n## [0.8.1] - 2026-10-29\n\n- things\n")
        assertNull(RageKitVersion.installed(rk))

        saveText(root.findChild("CHANGELOG.md")!!,
            "# Changelog\n\n## [Unreleased]\n\n- an entry without a heading\n\n### Fixed\n- a bug\n\n## [0.8.1] - 2026-10-29\n\n- things\n")
        assertNull(RageKitVersion.installed(rk))
    }

    private fun saveText(file: com.intellij.openapi.vfs.VirtualFile, text: String) =
        com.intellij.openapi.application.WriteAction.runAndWait<Throwable> { com.intellij.openapi.vfs.VfsUtil.saveText(file, text) }

    fun testUnknownVersionIsNotConfident() {
        // An app with its own kit and no vendor/: no RageKit root, so no version.
        RkFixtures.app(
            myFixture, projectYml = "name: app\nragekit:\n  kit: mykit\n", rageKit = false,
            files = mapOf("kits/mykit/kit.yml" to "name: mykit\nentry: k.slint\nelements:\n  Label:\n    component: L\n    props:\n      text: string\n"),
        )
        val file = rk("app/templates/A.rk")
        assertNull(RageKitVersion.installed(RkProjects.forFile(project, file.virtualFile)!!))
        val c = catalog(file)
        assertTrue("mykit" in c.kitsByName)
        assertFalse(c.checkElements)

        // The repo layout without a CHANGELOG: version unknown too.
        RkFixtures.repoLayout(myFixture, demos = listOf("navigator"), changelogVersion = null, base = "repo")
        assertFalse(catalog(rk("repo/demo/navigator/templates/X.rk")).checkElements)
    }

    fun testDropdownMenuVariantEnumComesFromKit() {
        RkFixtures.app(
            myFixture, projectYml = "name: app\nragekit:\n  kit: odd\n", rageKitVersion = "0.8.1",
            files = mapOf(
                "kits/odd/kit.yml" to "name: odd\nentry: k.slint\nelements:\n  DropdownMenu:\n    component: D\n" +
                    "    props:\n      text: string\n      variant: { type: string, enum: [plain, loud] }\n" +
                    "    events:\n      onSelect: { callback: selected, value: int }\n",
            ),
        )
        val dropdown = catalog(rk("app/templates/A.rk")).elements["DropdownMenu"]!!
        assertEquals(ElementSource.BUILTIN, dropdown.source)
        assertEquals(listOf("plain", "loud"), dropdown.props["variant"]!!.enumValues)

        // A kit without its own DropdownMenu gets Material's (CompileContext::coreSpec falls back to Material).
        RkFixtures.repoLayout(myFixture, demos = emptyList(), base = "repo")
        RkFixtures.file(myFixture, "repo/demo/tiny/project.yml", "name: tiny\nragekit:\n  kit: tiny\n")
        RkFixtures.file(myFixture, "repo/demo/tiny/kits/tiny/kit.yml", "name: tiny\nentry: t.slint\nelements: {}\n")
        assertEquals(
            listOf("default", "secondary", "outline", "ghost", "destructive"),
            catalog(rk("repo/demo/tiny/templates/T.rk")).elements["DropdownMenu"]!!.props["variant"]!!.enumValues,
        )
        assertEquals(listOf("default", "destructive"), Builtins.elements["MenuItem"]!!.props["variant"]!!.enumValues)
    }

    fun testVersionComparison() {
        assertTrue(RageKitVersion.isNewerThan("0.9.0", "0.8.1"))
        assertTrue(RageKitVersion.isNewerThan("0.8.10", "0.8.9"))
        assertTrue(RageKitVersion.isNewerThan("1.0", "0.8.1"))
        assertFalse(RageKitVersion.isNewerThan("0.8.1", "0.8.1"))
        assertFalse(RageKitVersion.isNewerThan("0.8.0", "0.8.1"))
        assertFalse(RageKitVersion.isNewerThan("0.8.1-beta", "0.8.1"))
        assertTrue(RageKitVersion.isNewerThan("dev-main", "0.8.1"))
        assertTrue(RageKitVersion.isNewerMinor("0.11.0", "0.10.0"))
        assertTrue(RageKitVersion.isNewerMinor("1.0", "0.10.0"))
        assertFalse(RageKitVersion.isNewerMinor("0.10.3", "0.10.0"))
        assertFalse(RageKitVersion.isNewerMinor("0.10", "0.10.0"))
        assertFalse(RageKitVersion.isNewerMinor("0.9.2", "0.10.0"))
        assertTrue(RageKitVersion.isNewerMinor("dev-main", "0.10.0"))
    }

    fun testNoProjectYml() {
        val file = rk("lonely/Lone.rk")
        assertNull(RkProjects.forFile(project, file.virtualFile))
        val c = catalog(file)
        assertFalse(c.checkElements)
        assertNotNull(c.elements["Button"])
        assertNotNull(c.elements["VStack"])
    }

    fun testMalformedYamlIsNotFound() {
        RkFixtures.file(myFixture, "bad/project.yml", "name: [unclosed\n  - : :")
        assertNull(RkProjects.forFile(project, rk("bad/templates/A.rk").virtualFile))

        RkFixtures.app(myFixture, projectYml = "ragekit:\n  kit: broken\n", rageKit = false,
            files = mapOf("kits/broken/kit.yml" to "name: broken\nelements: [\n"))
        val c = catalog(rk("app/templates/A.rk"))
        assertFalse(c.checkElements)
        assertNotNull(c.elements["Button"])
    }

    fun testEditingProjectYmlAndKitYmlIsPickedUp() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val file = rk("demo/counter-slint/templates/X.rk")
        assertEquals("material", RkProjects.forFile(project, file.virtualFile)!!.kitName)
        assertEquals(setOf("text", "size", "selectable", "overflow", "maxLines"), catalog(file).elements["Label"]!!.props.keys)

        editText("demo/counter-slint/project.yml", "name: counter-slint\nragekit:\n  kit: shadcn\n")
        assertEquals("shadcn", RkProjects.forFile(project, file.virtualFile)!!.kitName)

        val shadcn = myFixture.findFileInTempDir("kits/shadcn/kit.yml")
        val text = PsiManager.getInstance(project).findFile(shadcn)!!.text
        editText("kits/shadcn/kit.yml", text.replace("  Label:\n", "  Label:\n    focus: f\n"))
        assertTrue("ref" in catalog(file).elements["Label"]!!.allowedAttributes())
    }

    fun testComponentProviderAddsComponentsBelowBuiltins() {
        RkFixtures.repoLayout(myFixture, demos = listOf("counter-slint"))
        val file = rk("demo/counter-slint/templates/X.rk")
        val previous = ElementCatalogs.componentProvider
        try {
            ElementCatalogs.componentProvider = { _ ->
                mapOf(
                    "Counter" to component("Counter", "count"),
                    "Button" to component("Button", "label"),
                    "VStack" to component("VStack", "x"),
                )
            }
            val c = catalog(file)
            assertEquals(ElementSource.COMPONENT, c.elements["Counter"]!!.source)
            assertEquals(ElementSource.COMPONENT, c.elements["Button"]!!.source)
            assertEquals(ElementSource.BUILTIN, c.elements["VStack"]!!.source)
        } finally {
            ElementCatalogs.componentProvider = previous
        }
    }

    fun testStylePropertiesAndBuiltins() {
        assertEquals(50, StyleProperties.names.size)
        assertTrue("backgroundColor" in StyleProperties.names)
        assertEquals("0.10.0", Builtins.ragekitVersion)
        assertEquals(setOf("grow", "padded", "when", "each"), Builtins.elements["WindowDrag"]!!.let { it.props.keys + it.extraAttributes })
        assertEquals(setOf("grow", "when"), Builtins.elements["WindowControls"]!!.allowedAttributes())
    }

    private fun component(name: String, prop: String) = ElementSpec(
        name, mapOf(prop to PropSpec(prop, "string", emptyList(), false)), emptySet(),
        children = false, styled = true, extraAttributes = setOf("grow", "when", "each"), windowOnly = false,
        source = ElementSource.COMPONENT,
    )

    private fun editText(path: String, text: String) {
        val vf = myFixture.findFileInTempDir(path)
        val document = com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getDocument(vf)!!
        WriteCommandAction.runWriteCommandAction(project) { document.setText(text) }
        PsiDocumentManager.getInstance(project).commitAllDocuments()
    }
}
