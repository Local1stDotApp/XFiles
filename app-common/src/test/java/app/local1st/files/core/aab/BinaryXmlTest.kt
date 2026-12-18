package app.local1st.files.core.aab

import app.local1st.files.core.aab.BinaryResources.Attribute
import app.local1st.files.core.aab.BinaryResources.Characters
import app.local1st.files.core.aab.BinaryResources.End
import app.local1st.files.core.aab.BinaryResources.Namespace
import app.local1st.files.core.aab.BinaryResources.Simple
import app.local1st.files.core.aab.BinaryResources.Start
import app.local1st.files.core.aab.BinaryResources.Text
import app.local1st.files.core.aab.BundleFixture.Companion.attribute
import app.local1st.files.core.aab.BundleFixture.Companion.decimal
import app.local1st.files.core.aab.BundleFixture.Companion.element
import app.local1st.files.core.aab.BundleFixture.Companion.item
import app.local1st.files.core.aab.BundleFixture.Companion.text
import com.android.aapt.Resources
import com.android.tools.build.bundletool.androidtools.Aapt2Command
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BinaryXmlTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val android = Resources.XmlNamespace.newBuilder().setPrefix("android").setUri(XmlElement.ANDROID)
        .setSource(Resources.SourcePosition.newBuilder().setLineNumber(2)).build()

    @Test
    fun elementsAndAttributesSurvive_inBothEncodings() {
        val source = element(
            "shape",
            android,
            attribute("name", "🙂"),
            element("item", attribute("color", 0x010101A5, item { primBuilder.colorArgb8Value = -1 })),
        )
        for (utf16 in listOf(true, false)) {
            val nodes = convert(source, utf16)
            assertEquals(
                listOf(
                    Namespace(true, 2, "android", XmlElement.ANDROID),
                    Start(7, null, "shape", listOf(0, 0, 0), listOf(Attribute(null, "name", 0, "🙂", Text("🙂", emptyList())))),
                    Start(7, null, "item", listOf(0, 0, 0), listOf(Attribute(XmlElement.ANDROID, "color", 0x010101A5, null, Simple(0x1C, -1)))),
                    End(7, null, "item"),
                    End(7, null, "shape"),
                    Namespace(false, 2, "android", XmlElement.ANDROID),
                ),
                nodes,
            )
        }
    }

    @Test
    fun attributesAreInTheOrderAndroidLooksThemUpIn() {
        val start = convert(
            element(
                "View",
                attribute("style", "x"),
                attribute("app", 0x7F010001, decimal(1)),
                attribute("feature", 0x80010001.toInt(), decimal(2)),
                attribute("zeta", "z"),
                attribute("library", 0x00010001, decimal(3)),
                attribute("id", 0x010100D0, decimal(4)),
                attribute("alpha", "a"),
            ),
        ).filterIsInstance<Start>().single()
        assertEquals(listOf("id", "library", "app", "feature", "alpha", "style", "zeta"), start.attributes.map { it.name })
        assertEquals(listOf(1, 0, 6), start.special)
    }

    @Test
    fun sameNamesWithDifferentIdsStayApart() {
        val start = convert(
            element(
                "View",
                attribute("color", 0x010101A5, decimal(1)),
                attribute("color", 0x7F010001, decimal(2)),
                attribute("color", "3"),
            ),
        ).filterIsInstance<Start>().single()
        assertEquals(listOf(0x010101A5, 0x7F010001, 0), start.attributes.map { it.id })
        assertEquals(listOf("color", "color", "color"), start.attributes.map { it.name })
    }

    @Test
    fun compiledTextIsTheValue_andTheSourceOnlyWithout() {
        val start = convert(
            element(
                "a",
                attribute("compiled", 0x7F010001, text("escaped")),
                attribute("plain", "as written", 0x7F010002),
            ),
        ).filterIsInstance<Start>().single()
        assertEquals(listOf("escaped", "as written"), start.attributes.map { (it.value as Text).text })
    }

    @Test
    fun whiteSpaceAroundTextIsOneBlank() {
        val nodes = convert(element("a", "\n   ", element("b"), "\n  two\n words \t", "\u00A0"))
        assertEquals(listOf(" two\n words ", "\u00A0"), nodes.filterIsInstance<Characters>().map { it.text })
    }

    @Test
    fun escapesInTextThatIsNotCompiledAreResolved() {
        fun value(source: String) =
            (convert(element("a", attribute("a", source))).filterIsInstance<Start>().single().attributes.single().value as Text).text
        assertEquals(""".*\.godot""", value(""".*\\.godot"""))
        assertEquals("one\ntwo\tthree", value("""one\ntwo\tthree"""))
        assertEquals("It's \"é\" \\ @x #y ?z end", value("""It\'s "\u00e9" \\ \@x \#y \?z \end\"""))
        assertEquals("  blanks  ", value("  blanks  "))
        assertEquals("cut", value("""cut\u00g0 off"""))
    }

    @Test
    fun onlyTheRealIdClassAndStyleAreSpecial() {
        fun special(vararg attributes: Resources.XmlAttribute) =
            convert(element("View", *attributes)).filterIsInstance<Start>().single().special
        val app = "http://schemas.android.com/apk/res-auto"
        assertEquals(listOf(0, 0, 0), special(attribute("id", "a"), attribute("class", "b", 0x7F010001, app), attribute("style", "c", 0x7F010002, app)))
        assertEquals(listOf(1, 2, 3), special(attribute("style", "c"), attribute("class", "b"), attribute("id", "a", 0x010100D0)))
    }

    @Test
    fun aFileCanHaveManyAttributes() {
        for (count in listOf(126, 127, 128, 129, 3000)) {
            val attributes = Array(count) { attribute("a$it", "$it", 0x7F010000 + it) }
            val start = convert(element("a", *attributes)).filterIsInstance<Start>().single()
            assertEquals(List(count) { Triple("a$it", 0x7F010000 + it, Text("$it", emptyList())) }, start.attributes.map { Triple(it.name, it.id, it.value) })
        }
    }

    @Test
    fun filesThatWouldUseUpTheStackAreRefused() {
        fun nested(depth: Int) = (2..depth).fold(element("a")) { inner, _ -> element("a", inner) }
        assertEquals(50, convert(nested(50)).filterIsInstance<Start>().size)
        // protobuf's own classes can write this, but not read it.
        assertThrows(IOException::class.java) { convert(nested(1000)) }
    }

    @Test
    fun filesAreTheOnesAapt2Makes() {
        val path = System.getProperty("xfiles.aapt2")
        assumeTrue("Needs aapt2 from the SDK's build tools", path != null)
        val app = "http://schemas.android.com/apk/res-auto"
        val tools = "http://schemas.android.com/tools"
        val source = element(
            "manifest",
            android,
            Resources.XmlNamespace.newBuilder().setPrefix("tools").setUri(tools).build(),
            attribute("package", "com.example"),
            attribute("ignore", "x", namespace = tools),
            attribute("label", """Line 1\nLine\t2 It\'s "\u00e9" \\ \@x \end\""", 0x01010001),
            attribute("cut", """cut\u00g0 off"""),
            element("data", attribute("pathPattern", """.*\\..*\\.mhtml""", 0x0101002C)),
            element("a", attribute("id", "a"), attribute("class", "b", namespace = app), attribute("style", "c", 0x7F010002, app)),
            element("a", attribute("id", 0x010100D0, decimal(4)), attribute("style", "c"), attribute("class", "b"), attribute("label", 0x01010001, text("as \\n is"))),
            element("text", " one \\n two\n  "),
            element("many", *Array(200) { attribute("a$it", "$it", 0x7F010100 + it) }),
        )
        val proto = folder.root.resolve("proto.apk")
        val binary = folder.root.resolve("binary.apk")
        BundleFixture.zip(proto, mapOf("AndroidManifest.xml" to source.toByteArray(), "resources.pb" to ByteArray(0)))
        Aapt2Command.createFromExecutablePath(File(path!!).toPath())
            .convertApkProtoToBinary(proto.toPath(), binary.toPath(), Aapt2Command.ConvertOptions.builder().build())
        val expected = ZipFile(binary).use { it.getInputStream(it.getEntry("AndroidManifest.xml")).readBytes() }
        assertEquals(BinaryResources.xml(expected), convert(source, utf16 = true))
    }

    private fun convert(source: Resources.XmlNode, utf16: Boolean = false): List<BinaryResources.Node> =
        BinaryResources.xml(BinaryXml.encode(XmlElement.parse(ProtoMessage(source.toByteArray())), utf16))
}
