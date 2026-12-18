package app.local1st.files.core.aab

import app.local1st.files.core.aab.BinaryResources.Bag
import app.local1st.files.core.aab.BinaryResources.Simple
import app.local1st.files.core.aab.BinaryResources.Span
import app.local1st.files.core.aab.BinaryResources.Text
import app.local1st.files.core.aab.BundleFixture.Companion.DEFAULT
import app.local1st.files.core.aab.BundleFixture.Companion.Entry
import app.local1st.files.core.aab.BundleFixture.Companion.config
import app.local1st.files.core.aab.BundleFixture.Companion.decimal
import app.local1st.files.core.aab.BundleFixture.Companion.file
import app.local1st.files.core.aab.BundleFixture.Companion.item
import app.local1st.files.core.aab.BundleFixture.Companion.reference
import app.local1st.files.core.aab.BundleFixture.Companion.styled
import app.local1st.files.core.aab.BundleFixture.Companion.table
import app.local1st.files.core.aab.BundleFixture.Companion.text
import app.local1st.files.core.aab.BundleFixture.Companion.value
import com.android.aapt.ConfigurationOuterClass.Configuration
import com.android.aapt.Resources
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ResourceTableTest {

    @Test
    fun simpleValuesKeepTheirTypeAndData() {
        val values = listOf(
            text("plain") to Text("plain", emptyList()),
            text("") to Text("", emptyList()),
            item { rawStrBuilder.value = "raw" } to Text("raw", emptyList()),
            file("res/a.png") to Text("res/a.png", emptyList()),
            reference(0x7F010002) to Simple(1, 0x7F010002),
            item { refBuilder.setId(0x01010001).type = Resources.Reference.Type.ATTRIBUTE } to Simple(2, 0x01010001),
            item { refBuilder.setId(0x00010001).isDynamicBuilder.value = true } to Simple(7, 0x00010001),
            item { refBuilder.setId(0x00010001).setType(Resources.Reference.Type.ATTRIBUTE).isDynamicBuilder.value = true } to
                Simple(8, 0x00010001),
            item { idBuilder } to Simple(0x12, 0),
            item { primBuilder.nullValueBuilder } to Simple(0, 0),
            item { primBuilder.emptyValueBuilder } to Simple(0, 1),
            item { primBuilder.floatValue = 1.5f } to Simple(4, 1.5f.toRawBits()),
            item { primBuilder.dimensionValue = 0x1001 } to Simple(5, 0x1001),
            item { primBuilder.fractionValue = 0x3201 } to Simple(6, 0x3201),
            decimal(-5) to Simple(0x10, -5),
            item { primBuilder.intHexadecimalValue = 0xCAFE } to Simple(0x11, 0xCAFE),
            item { primBuilder.booleanValue = true } to Simple(0x12, -1),
            item { primBuilder.booleanValue = false } to Simple(0x12, 0),
            item { primBuilder.colorArgb8Value = 0x80FF0000.toInt() } to Simple(0x1C, 0x80FF0000.toInt()),
            item { primBuilder.colorRgb8Value = -1 } to Simple(0x1D, -1),
            item { primBuilder.colorArgb4Value = 1 } to Simple(0x1E, 1),
            item { primBuilder.colorRgb4Value = 2 } to Simple(0x1F, 2),
        )
        val entries = values.mapIndexed { i, (item, _) -> Entry(i, "value$i", DEFAULT to value(item)) }
        val app = convert(table(0x7F, "com.example.app", Triple(1, "any", entries)))
        values.forEachIndexed { i, (_, expected) -> assertEquals("value$i", expected, app.value(0x7F010000 or i)) }
        assertEquals("com.example.app", app.name)
        assertEquals("value3", app.entries.keys.single { it.entry == 3 }.let { app.entries.getValue(it).name })
    }

    @Test
    fun stylesOfStringsStayWithTheirText() {
        val bold = styled("🙂 bold", Triple("b", 3, 6), Triple("font;color=red", 0, 1))
        val app = convert(
            table(
                0x7F, "app",
                Triple(
                    1, "string",
                    listOf(
                        Entry(0, "plain", DEFAULT to value(text("🙂 bold"))),
                        Entry(1, "bold", DEFAULT to value(bold)),
                        Entry(2, "again", DEFAULT to value(bold)),
                        Entry(3, "tag", DEFAULT to value(text("b"))),
                    ),
                ),
            ),
        )
        val expected = Text("🙂 bold", listOf(Span("b", 3, 6), Span("font;color=red", 0, 1)))
        assertEquals(Text("🙂 bold", emptyList()), app.value(0x7F010000))
        assertEquals(expected, app.value(0x7F010001))
        assertEquals(expected, app.value(0x7F010002))
        assertEquals(Text("b", emptyList()), app.value(0x7F010003))
    }

    @Test
    fun stringsTooLongForUtf8PoolsStayWhole() {
        val long = "Größe 🙂 ".repeat(6000)
        val app = convert(
            table(
                0x7F, "app",
                Triple(
                    1, "string",
                    listOf(
                        Entry(0, "long", DEFAULT to value(text(long))),
                        Entry(1, "short", DEFAULT to value(text("Größe 🙂"))),
                        Entry(2, "same", DEFAULT to value(text(long))),
                        Entry(3, "bold", DEFAULT to value(styled("fett 🙂", Triple("b", 0, 3)))),
                        Entry(4, "medium", DEFAULT to value(text("x".repeat(300)))),
                    ),
                ),
            ),
        )
        assertEquals(Text(long, emptyList()), app.value(0x7F010000))
        assertEquals(Text("Größe 🙂", emptyList()), app.value(0x7F010001))
        assertEquals(Text(long, emptyList()), app.value(0x7F010002))
        assertEquals(Text("fett 🙂", listOf(Span("b", 0, 3))), app.value(0x7F010003))
        assertEquals(Text("x".repeat(300), emptyList()), app.value(0x7F010004))
    }

    @Test
    fun compoundValuesBecomeMaps() {
        fun named(id: Int) = Resources.Reference.newBuilder().setId(id)
        val style = value {
            styleBuilder.parentBuilder.id = 0x01030005
            // Android needs these in order: the framework's, a library's (package 0), then other packages as
            // unsigned numbers, up to a feature module's.
            for (key in listOf(0x80010000.toInt(), 0x7F010003, 0x00010002, 0x010100D4)) {
                styleBuilder.addEntryBuilder().setKey(named(key)).item = decimal(1)
            }
        }
        val attr = value {
            attrBuilder.setFormatFlags(0x10004).setMinInt(1).maxInt = Int.MAX_VALUE
            attrBuilder.addSymbolBuilder().setName(named(0x7F020009)).value = 9
            attrBuilder.addSymbolBuilder().setName(named(0x7F020001)).setValue(0x10).type = 0x11
        }
        val array = value { for (text in listOf("a", "b")) arrayBuilder.addElementBuilder().item = text(text) }
        val plural = value {
            for ((arity, text) in listOf(Resources.Plural.Arity.ONE to "one", Resources.Plural.Arity.OTHER to "other")) {
                pluralBuilder.addEntryBuilder().setArity(arity).item = text(text)
            }
        }
        val app = convert(
            table(
                0x7F, "app",
                Triple(1, "attr", listOf(Entry(0, "kind", DEFAULT to attr))),
                Triple(3, "style", listOf(Entry(0, "Theme", DEFAULT to style))),
                Triple(4, "styleable", listOf(Entry(0, "View", DEFAULT to value { styleableBuilder }))),
                Triple(5, "array", listOf(Entry(0, "letters", DEFAULT to array))),
                Triple(6, "plurals", listOf(Entry(0, "numbers", DEFAULT to plural))),
            ),
        )
        assertEquals(
            Bag(0x01030005, listOf(0x010100D4, 0x00010002, 0x7F010003, 0x80010000.toInt()).map { it to Simple(0x10, 1) }),
            app.value(0x7F030000),
        )
        assertEquals(
            Bag(
                0,
                listOf(
                    0x01000000 to Simple(0x10, 0x10004),
                    0x01000001 to Simple(0x10, 1),
                    0x7F020009 to Simple(0x10, 9),
                    0x7F020001 to Simple(0x11, 0x10),
                ),
            ),
            app.value(0x7F010000),
        )
        assertEquals(
            Bag(0, listOf(0x01000001 to Text("a", emptyList()), 0x01000002 to Text("b", emptyList()))),
            app.value(0x7F050000),
        )
        assertEquals(
            Bag(0, listOf(0x01000006 to Text("one", emptyList()), 0x01000004 to Text("other", emptyList()))),
            app.value(0x7F060000),
        )
        // Only builds use these, and the number of a type that isn't there stays free.
        assertEquals(setOf(1, 3, 5, 6), app.types.keys)
    }

    @Test
    fun qualifiersAreEncodedAsAndroidHasThem() {
        // Offsets count from behind the structure's size.
        val qualifiers = listOf(
            config { setMcc(310).mnc = 4 } to mapOf(0 to 0x36, 1 to 0x01, 2 to 4),
            config { locale = "de" } to mapOf(4 to 'd'.code, 5 to 'e'.code),
            config { locale = "pt-BR" } to mapOf(4 to 'p'.code, 5 to 't'.code, 6 to 'B'.code, 7 to 'R'.code),
            config { locale = "es-419" } to mapOf(4 to 'e'.code, 5 to 's'.code, 6 to 0xA4, 7 to 0x24),
            config { locale = "fil" } to mapOf(4 to 0xAD, 5 to 0x05),
            config { locale = "sr-Latn-RS" } to "srRS".mapIndexed { i, c -> 4 + i to c.code }.toMap() +
                "Latn".mapIndexed { i, c -> 32 + i to c.code },
            config { locale = "ca-valencia" } to mapOf(4 to 'c'.code, 5 to 'a'.code) +
                "valencia".mapIndexed { i, c -> 36 + i to c.code },
            config { orientation = Configuration.Orientation.ORIENTATION_LAND } to mapOf(8 to 2),
            config { density = 480 } to mapOf(10 to 0xE0, 11 to 1),
            config { density = 0xFFFE } to mapOf(10 to 0xFE, 11 to 0xFF),
            config { sdkVersion = 31 } to mapOf(20 to 31),
            config { layoutDirection = Configuration.LayoutDirection.LAYOUT_DIRECTION_RTL } to mapOf(24 to 0x80),
            config {
                screenLayoutSize = Configuration.ScreenLayoutSize.SCREEN_LAYOUT_SIZE_XLARGE
                screenLayoutLong = Configuration.ScreenLayoutLong.SCREEN_LAYOUT_LONG_LONG
            } to mapOf(24 to 0x24),
            config {
                uiModeType = Configuration.UiModeType.UI_MODE_TYPE_TELEVISION
                uiModeNight = Configuration.UiModeNight.UI_MODE_NIGHT_NIGHT
            } to mapOf(25 to 0x24),
            config { setSmallestScreenWidthDp(600).setScreenWidthDp(720).screenHeightDp = 480 } to
                mapOf(26 to 0x58, 27 to 2, 28 to 0xD0, 29 to 2, 30 to 0xE0, 31 to 1),
            config {
                screenRound = Configuration.ScreenRound.SCREEN_ROUND_ROUND
                hdr = Configuration.Hdr.HDR_HIGHDR
                wideColorGamut = Configuration.WideColorGamut.WIDE_COLOR_GAMUT_NOWIDECG
            } to mapOf(44 to 2, 45 to 0x09),
        )
        for ((config, expected) in qualifiers) {
            val app = convert(table(0x7F, "app", Triple(1, "string", listOf(Entry(0, "a", config to value(text("x")))))))
            val bytes = app.entries.keys.single().config.bytes
            val found = bytes.indices.filter { bytes[it].toInt() != 0 }.associateWith { bytes[it].toInt() and 0xFF }
            assertEquals("$config", expected, found)
        }
    }

    @Test
    fun theKindsOfVariantsAreListedForEachResource() {
        val german = config { locale = "de" }
        val night = config { uiModeNight = Configuration.UiModeNight.UI_MODE_NIGHT_NIGHT }
        val app = convert(
            table(
                0x7F, "app",
                Triple(
                    1, "string",
                    listOf(
                        Entry(0, "alone", DEFAULT to value(text("a"))),
                        Entry(1, "both", DEFAULT to value(text("a")), german to value(text("b")), night to value(text("c")), isPublic = true),
                    ),
                ),
            ),
        )
        assertEquals(listOf(0, 0x40000000 or 0x4 or 0x1000), app.types.getValue(1).flags)
        val flags = app.entries.filterKeys { it.entry == 1 }.values.map { it.flags }
        assertEquals(listOf(2, 2, 2), flags)
    }

    @Test
    fun aListThatIsMostlyEmptyIsPacked_whereAndroidReadsThat() {
        val german = config { locale = "de" }
        val entries = List(100) { i ->
            val inEnglish = DEFAULT to value(text("text $i"))
            if (i % 10 == 3) Entry(i, "name$i", inEnglish, german to value(text("Text $i"))) else Entry(i, "name$i", inEnglish)
        }
        val proto = table(0x7F, "app", Triple(1, "string", entries))
        val packed = convert(proto, sparse = true)
        val plain = convert(proto, sparse = false)
        assertEquals(1, packed.sparseLists)
        assertEquals(0, plain.sparseLists)
        assertEquals(plain.entries, packed.entries)
    }

    @Test
    fun filesAreAddedBehindTheOthersOfTheirType() {
        val files = listOf(Entry(0, "paths", DEFAULT to value(file("res/xml/paths.xml", Resources.FileReference.Type.PROTO_XML))))
        val table = ResourceTable(sparse = false)
        table.convert(ProtoMessage(table(0x7F, "app", Triple(2, "xml", files)).toByteArray()), listOf("splits0", "locales_config"))
        assertEquals(listOf(0x7F020001, 0x7F020002), table.addedIds)
        assertEquals(setOf("res/xml/paths.xml"), table.protoXmlFiles)
        val app = read(table)
        assertEquals(Text("res/xml/splits0.xml", emptyList()), app.value(0x7F020001))
        assertEquals(Text("res/xml/locales_config.xml", emptyList()), app.value(0x7F020002))

        // Without a type for them there is a new one.
        val strings = ResourceTable(sparse = false)
        val proto = table(0x7F, "app", Triple(4, "string", listOf(Entry(0, "a", DEFAULT to value(text("x"))))))
        strings.convert(ProtoMessage(proto.toByteArray()), listOf("splits0"))
        assertEquals(listOf(0x7F050000), strings.addedIds)
        assertEquals("xml", read(strings).types.getValue(5).name)
    }

    @Test
    fun aFeatureModulesPackageSaysItsNumber() {
        val proto = table(0x80, "com.example.app.feature", Triple(1, "string", listOf(Entry(0, "a", DEFAULT to value(text("x"))))))
        assertEquals(mapOf(0x80 to "com.example.app.feature"), convert(proto, id = 0x80).libraries)
    }

    @Test
    fun damagedTablesAndUnknownQualifiersAreRefused() {
        val bytes = table(0x7F, "app", Triple(1, "string", listOf(Entry(0, "a", DEFAULT to value(text("x")))))).toByteArray()
        assertThrows(IOException::class.java) {
            ResourceTable(sparse = false).convert(ProtoMessage(bytes.copyOf(bytes.size - 3)))
        }
        // Field 99, which no version of aapt2 knows yet, with the value 1.
        val unknown = Configuration.parseFrom(byteArrayOf(0x98.toByte(), 0x06, 0x01))
        val proto = table(0x7F, "app", Triple(1, "string", listOf(Entry(0, "a", unknown to value(text("x"))))))
        assertThrows(UnsupportedOperationException::class.java) { convert(proto) }
    }

    @Test
    fun aTableWithoutPackagesIsEmpty() {
        val table = ResourceTable(sparse = false)
        table.convert(ProtoMessage(Resources.ResourceTable.getDefaultInstance().toByteArray()))
        assertTrue(table.isEmpty)
    }

    private fun convert(proto: Resources.ResourceTable, sparse: Boolean = false, id: Int = 0x7F): BinaryResources.Package {
        val table = ResourceTable(sparse)
        table.convert(ProtoMessage(proto.toByteArray()))
        return read(table, id)
    }

    private fun read(table: ResourceTable, id: Int = 0x7F): BinaryResources.Package {
        val bytes = ByteArrayOutputStream().also(table.file::writeTo).toByteArray()
        assertEquals(bytes.size.toLong(), table.file.size)
        return BinaryResources.table(bytes).getValue(id)
    }
}
