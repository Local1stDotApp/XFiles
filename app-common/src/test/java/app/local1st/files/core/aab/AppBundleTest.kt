package app.local1st.files.core.aab

import app.local1st.files.core.aab.BinaryResources.Start
import app.local1st.files.core.aab.BinaryResources.Text
import app.local1st.files.core.aab.BundleFixture.Companion.DEFAULT
import app.local1st.files.core.aab.BundleFixture.Companion.DIST
import app.local1st.files.core.aab.BundleFixture.Companion.TITLE
import app.local1st.files.core.aab.BundleFixture.Companion.Entry
import app.local1st.files.core.aab.BundleFixture.Companion.attribute
import app.local1st.files.core.aab.BundleFixture.Companion.config
import app.local1st.files.core.aab.BundleFixture.Companion.decimal
import app.local1st.files.core.aab.BundleFixture.Companion.delivery
import app.local1st.files.core.aab.BundleFixture.Companion.dist
import app.local1st.files.core.aab.BundleFixture.Companion.element
import app.local1st.files.core.aab.BundleFixture.Companion.file
import app.local1st.files.core.aab.BundleFixture.Companion.installTime
import app.local1st.files.core.aab.BundleFixture.Companion.manifest
import app.local1st.files.core.aab.BundleFixture.Companion.table
import app.local1st.files.core.aab.BundleFixture.Companion.text
import app.local1st.files.core.aab.BundleFixture.Companion.value
import app.local1st.files.core.archive.NativeZip
import com.android.aapt.Resources
import com.android.bundle.Config
import com.android.bundle.Config.BundleConfig
import com.android.bundle.Config.SplitDimension
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import org.apache.commons.compress.archivers.zip.Zip64Mode
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppBundleTest {

    @get:Rule
    val folder = TemporaryFolder()

    // ---- against bundletool -------------------------------------------------------------------

    @Test
    fun theDeviceGetsTheFilesThatBundletoolPicks() {
        val configs = listOf(
            "defaults" to BundleConfig.getDefaultInstance(),
            "stored" to bundleConfig {
                optimizationsBuilder.uncompressNativeLibrariesBuilder.setEnabled(true).alignment =
                    Config.UncompressNativeLibraries.PageAlignment.PAGE_ALIGNMENT_16K
                optimizationsBuilder.uncompressDexFilesBuilder.setEnabled(true).uncompressedDexTargetSdk =
                    Config.UncompressDexFiles.UncompressedDexTargetSdk.SDK_31
                compressionBuilder.addUncompressedGlob("**.[tT][xX][tT]").addUncompressedGlob("res/raw/*").addUncompressedGlob("root.bin")
            },
            "packed" to bundleConfig {
                optimizationsBuilder.uncompressNativeLibrariesBuilder.enabled = false
                optimizationsBuilder.uncompressDexFilesBuilder.enabled = false
                compressionBuilder.installTimeAssetModuleDefaultCompression = Config.Compression.AssetModuleCompression.COMPRESSED
            },
            "stripped" to bundleConfig { split(SplitDimension.Value.TEXTURE_COMPRESSION_FORMAT) { setEnabled(true).defaultSuffix = "etc2" } },
            "unsplit" to bundleConfig {
                optimizationsBuilder.splitsConfigBuilder.addSplitDimensionBuilder()
                    .setValue(SplitDimension.Value.TEXTURE_COMPRESSION_FORMAT).negate = true
            },
        )
        for ((label, config) in configs) {
            val built = fixture(config)
            for (version in listOf("1.18.3", "1.16.0", "1.11.3", "1.0.0", "0.7.0", "0.5.0")) {
                val bundle = withVersion(built, version)
                for (device in listOf(
                    Device(26, listOf("arm64-v8a", "armeabi-v7a"), gl = listOf("astc", "etc2")),
                    Device(28, listOf("armeabi-v7a"), gl = listOf("etc2"), features = setOf("com.example.pen")),
                    Device(30, listOf("x86_64", "x86", "arm64-v8a"), gl = listOf("astc")),
                    Device(36, listOf("arm64-v8a"), gl = listOf("astc", "etc2"), features = setOf("com.example.pen")),
                )) {
                    val name = "$label, built by $version, on $device"
                    val expected = Contents(BundletoolApks.build(bundle, device.sdk, device.abis, device.gl, device.features, folder.newFolder()))
                    val actual = Contents(convert(bundle, device))
                    assertEquals(name, expected.dex, actual.dex)
                    assertEquals(name, expected.files.keys, actual.files.keys)
                    for ((path, found) in expected.files) assertEquals("$path, $name", found, actual.files[path])
                }
            }
        }
    }

    /** What a set of APKs has in it, by the path and without saying in which APK. */
    private class Contents(apks: List<File>) {
        /** Content and compression method. XML files have another form here, so for those it is only that they exist. */
        val files = sortedMapOf<String, Pair<String, Int>>()

        /** bundletool renumbers these when it merges modules. */
        val dex = ArrayList<Pair<String, Int>>()

        init {
            for (apk in apks) ZipFile(apk).use { zip ->
                for (entry in zip.entries()) {
                    val name = entry.name
                    if (name == "AndroidManifest.xml" || name == "resources.arsc" || name.startsWith("res/xml/splits")) continue
                    val content = zip.getInputStream(entry).readBytes().toString(Charsets.ISO_8859_1) to entry.method
                    if (name.endsWith(".dex")) dex += content else files[name] = if (name.startsWith("res/layout")) "" to 0 else content
                }
            }
            dex.sortBy { it.first }
        }
    }

    @Test
    fun theApksAreSignedAndAligned() {
        val apks = convert(fixture(), Device(36))
        assertEquals(listOf("allthetime.apk", "removable.apk", "since30.apk", "legacy.apk", "pack.apk", "base.apk"), apks.map { it.name })
        for (apk in apks) {
            assertEquals(emptyList<String>(), BundletoolApks.signatureErrors(apk))
            val bytes = apk.readBytes()
            ZipFile(apk).use { zip ->
                for (entry in zip.entries()) if (entry.method == ZipEntry.STORED) {
                    val alignment = if (entry.name.endsWith(".so")) 16384 else 4
                    assertEquals("${apk.name} ${entry.name}", 0, offsetOf(bytes, entry) % alignment)
                }
            }
        }
    }

    /** Stored entries hold their content as it is, and the fixture's files differ from each other. */
    private fun offsetOf(apk: ByteArray, entry: ZipEntry): Int {
        val name = entry.name.toByteArray()
        var at = 0
        while (true) {
            fun u16(offset: Int) = (apk[at + offset].toInt() and 0xFF) or (apk[at + offset + 1].toInt() and 0xFF shl 8)
            val isHeader = apk[at] == 'P'.code.toByte() && apk[at + 1] == 'K'.code.toByte() && u16(2) == 0x0403
            if (isHeader && u16(26) == name.size && name.indices.all { apk[at + 30 + it] == name[it] }) return at + 30 + name.size + u16(28)
            at++
        }
    }

    @Test
    fun librariesAlignedTo64KbStayReadable_whereverTheyStart() {
        val library = library("a")
        fun packed(path: String, size: Int, alignment: Int, bytes: ByteArray) =
            PackedFile(path, ZipEntry.STORED, CRC32().apply { update(bytes) }.value, size.toLong(), size.toLong(), alignment)
        // Around where what is needed to align the library is a little more or less than an extra field can hold.
        for (size in 65440..65490) {
            val before = ByteArray(size)
            val apk = folder.root.resolve("aligned.apk")
            apk.outputStream().use { out ->
                ApkWriter(out, BundletoolApks.signer).use { writer ->
                    writer.add(packed("a", size, 4, before), before.inputStream()::read)
                    writer.add(packed("lib/arm64-v8a/liba.so", library.size, 65536, library), library.inputStream()::read)
                    writer.finish()
                }
            }
            ZipFile(apk).use { zip ->
                val entry = zip.getEntry("lib/arm64-v8a/liba.so")
                assertTrue("$size", library.contentEquals(zip.getInputStream(entry).readBytes()))
                assertEquals("$size", 0, offsetOf(apk.readBytes(), entry) % 65536)
            }
        }
    }

    // ---- modules and manifests ----------------------------------------------------------------

    @Test
    fun onlyModulesForThisDeviceComeAlong() {
        val bundle = fixture()
        fun modules(device: Device) = open(bundle, device).use { it.apks.map(AppBundle.Apk::name) }
        assertEquals(listOf("allthetime", "removable", "legacy", "pack", "base"), modules(Device(29)))
        assertEquals(
            listOf("allthetime", "removable", "since30", "pen", "legacy", "pack", "base"),
            modules(Device(30, features = setOf("com.example.pen"))),
        )
    }

    @Test
    fun manifestsFitTogether() {
        val apks = convert(fixture(), Device(33)).associate { it.nameWithoutExtension to manifestOf(it) }
        val base = apks.getValue("base")
        assertNull(base.manifest["split"])
        assertEquals(7, base.manifest["versionCode"])
        assertEquals(0, base.application["extractNativeLibs"])
        // What says that a component is in a module that comes later would keep it from starting.
        assertFalse(base.nodes.filterIsInstance<Start>().any { start -> start.attributes.any { it.name == "splitName" } })

        val feature = apks.getValue("allthetime")
        assertEquals("allthetime", feature.manifest["split"])
        assertEquals(-1, feature.manifest["isFeatureSplit"])
        assertNull(feature.application["hasCode"])

        // An asset pack's manifest says little, but Android wants the same version everywhere.
        val pack = apks.getValue("pack")
        assertEquals("com.example.app", pack.manifest["package"])
        assertEquals(7, pack.manifest["versionCode"])
        assertEquals(0, pack.application["hasCode"])
    }

    @Test
    fun theAppCanAskWhichLanguagesAreThere() {
        val base = convert(fixture(), Device(33)).single { it.name == "base.apk" }
        val nodes = manifestOf(base).nodes.filterIsInstance<Start>()
        val data = nodes.single { start -> start.attributes.any { it.value == Text("com.android.vending.splits", emptyList()) } }
        val id = (data.attributes.single { it.name == "resource" }.value as BinaryResources.Simple).data
        val path = (tableOf(base).value(id) as Text).text
        val list = BinaryResources.xml(entry(base, path)!!).filterIsInstance<Start>()
        val languages = LinkedHashMap<String, List<String>>()
        var module = ""
        for (start in list) {
            fun text(name: String) = (start.attributes.single { it.name == name }.value as Text).text
            if (start.name == "module") module = text("name")
            if (start.name == "entry") {
                languages[module] = languages[module].orEmpty() + text("key")
                assertEquals(module, text("split"))
            }
        }
        assertEquals(mapOf("allthetime" to listOf("fr"), "" to listOf("de", "pt")), languages)
    }

    @Test
    fun aListOfLocalesIsMadeIfTheBundleAsksForOne() {
        val bundle = fixture(bundleConfig { localesBuilder.injectLocaleConfig = true })
        val base = convert(bundle, Device(33)).single { it.name == "base.apk" }
        val id = manifestOf(base).application["localeConfig"] as Int
        assertEquals(Text("res/xml/locales_config.xml", emptyList()), tableOf(base).value(id))
        val locales = BinaryResources.xml(entry(base, "res/xml/locales_config.xml")!!).filterIsInstance<Start>()
            .filter { it.name == "locale" }.map { (it.attributes.single().value as Text).text }
        assertEquals(listOf("de", "pt-BR"), locales)
    }

    // ---- choices bundletool leaves open, or makes otherwise ------------------------------------

    @Test
    fun texturesThatNoDeviceFormatFitsFallBackToTheDefault() {
        fun pack(default: String, vararg formats: String): File = BundleFixture(folder.newFolder()).apply {
            module("base", manifest(element("application")), strings(0x7F), "dex/classes.dex" to dex("base"))
            val files = formats.map { "assets/tex$it/t.bin" to "texture$it".toByteArray() }
            module("pack", assetPack("pack"), null, *files.toTypedArray())
        }.build(bundleConfig { split(SplitDimension.Value.TEXTURE_COMPRESSION_FORMAT) { setEnabled(true).defaultSuffix = default } })
        fun texture(bundle: File, vararg gl: String) =
            convert(bundle, Device(33, gl = gl.toList())).single { it.name == "pack.apk" }.let { entry(it, "assets/tex/t.bin")!!.decodeToString() }
        val both = pack("etc2", "#tcf_astc", "#tcf_etc2")
        assertEquals("texture#tcf_astc", texture(both, "astc", "etc2"))
        assertEquals("texture#tcf_etc2", texture(both, "etc2"))
        // bundletool installs no texture at all here.
        assertEquals("texture#tcf_etc2", texture(both))
        val withPlain = pack("", "", "#tcf_astc")
        assertEquals("texture#tcf_astc", texture(withPlain, "astc"))
        assertEquals("texture", texture(withPlain, "etc2"))
    }

    @Test
    fun tiersGroupsAndCountriesTakeTheDefault() {
        fun chosen(dimension: SplitDimension.Value, default: String, vararg folders: String): List<String> {
            val bundle = BundleFixture(folder.newFolder()).apply {
                module("base", manifest(element("application")), strings(0x7F), "dex/classes.dex" to dex("base"))
                val files = folders.map { "assets/$it/f.bin" to it.toByteArray() }
                module("pack", assetPack("pack"), null, *files.toTypedArray())
            }.build(bundleConfig { split(dimension) { setEnabled(true).defaultSuffix = default } })
            val apk = convert(bundle, Device(33)).single { it.name == "pack.apk" }
            return ZipFile(apk).use { zip ->
                zip.entries().asSequence().filter { it.name.startsWith("assets/") }
                    .map { "${it.name} ${zip.getInputStream(it).readBytes().decodeToString()}" }.toList()
            }
        }
        assertEquals(
            listOf("assets/img/f.bin img#tier_1"),
            chosen(SplitDimension.Value.DEVICE_TIER, "1", "img#tier_0", "img#tier_1", "img#tier_2"),
        )
        assertEquals(listOf("assets/img/f.bin img#tier_0"), chosen(SplitDimension.Value.DEVICE_TIER, "", "img#tier_0", "img#tier_1"))
        assertEquals(
            listOf("assets/img/f.bin img"),
            chosen(SplitDimension.Value.COUNTRY_SET, "", "img", "img#countries_latam", "img#countries_sea"),
        )
        assertEquals(
            listOf("assets/img/f.bin img#group_other"),
            chosen(SplitDimension.Value.DEVICE_GROUP, "other", "img#group_high", "img#group_other"),
        )
    }

    @Test
    fun theProcessorIsOneAllLibrariesAreFor() {
        fun libraries(bundle: File, vararg abis: String) = convert(bundle, Device(33, abis.toList()))
            .flatMap { apk -> ZipFile(apk).use { zip -> zip.entries().toList().map { it.name }.filter { it.startsWith("lib/") } } }.toSet()
        val bundle = fixture()
        assertEquals(setOf("lib/arm64-v8a/libbase.so", "lib/arm64-v8a/libfeature.so"), libraries(bundle, "arm64-v8a", "armeabi-v7a"))
        assertEquals(setOf("lib/armeabi-v7a/libbase.so", "lib/armeabi-v7a/libfeature.so"), libraries(bundle, "armeabi-v7a", "armeabi"))
        val error = assertThrows(IOException::class.java) { open(bundle, Device(33, listOf("riscv64"))) }
        assertEquals("The app has no code for this device's processor", error.message)

        // RenderScript code for 32 bits needs an app that runs as such.
        val script = BundleFixture(folder.newFolder()).apply {
            module(
                "base", manifest(element("application")), strings(0x7F), "dex/classes.dex" to dex("base"),
                "assets/script.bc" to ByteArray(9),
                "lib/arm64-v8a/liba.so" to library("a"), "lib/armeabi-v7a/liba.so" to library("b"),
            )
        }.build()
        assertEquals(setOf("lib/armeabi-v7a/liba.so"), libraries(script, "arm64-v8a", "armeabi-v7a"))
        assertEquals(setOf("lib/arm64-v8a/liba.so"), libraries(script, "arm64-v8a"))
    }

    @Test
    fun anAppWithoutResourcesNeedsNoTable() {
        val bundle = folder.newFile()
        BundleFixture.zip(
            bundle,
            mapOf(
                "BundleConfig.pb" to BundleConfig.getDefaultInstance().toByteArray(),
                "base/manifest/AndroidManifest.xml" to manifest(element("application")).toByteArray(),
                "base/resources.pb" to ByteArray(0),
                "base/dex/classes.dex" to dex("base"),
            ),
        )
        val apk = convert(bundle, Device(33)).single()
        assertNull(entry(apk, "resources.arsc"))
        assertNotNull(entry(apk, "classes.dex"))
        assertFalse(manifestOf(apk).nodes.filterIsInstance<Start>().any { it.name == "meta-data" })
    }

    // ---- what is refused, or goes wrong -------------------------------------------------------

    @Test
    fun whatIsNoAppBundleIsRefused() {
        fun message(files: Map<String, ByteArray>, device: Device = Device(33)): String? {
            val bundle = folder.newFile()
            BundleFixture.zip(bundle, files)
            return assertThrows(IOException::class.java) { open(bundle, device) }.message
        }
        val config = "BundleConfig.pb" to BundleConfig.getDefaultInstance().toByteArray()
        val base = "base/manifest/AndroidManifest.xml" to manifest(element("application")).toByteArray()
        assertEquals("Not an app bundle", message(mapOf("AndroidManifest.xml" to ByteArray(3))))
        assertEquals("Not an app bundle", message(mapOf(config)))
        assertEquals("Not an app bundle", message(mapOf(base)))
        assertEquals(
            "The bundle is not for an app",
            message(mapOf(base, "BundleConfig.pb" to bundleConfig { type = BundleConfig.BundleType.APEX }.toByteArray())),
        )
        assertEquals("The app needs a newer version of Android", message(mapOf(config, base), Device(23)))
        assertEquals(
            "The app needs SDKs that come separately, from Google Play",
            message(mapOf(config, base, "base/runtime_enabled_sdk_config.pb" to byteArrayOf(10, 0))),
        )
        // An empty list of them needs none.
        val none = folder.newFile()
        BundleFixture.zip(none, mapOf(config, base, "base/runtime_enabled_sdk_config.pb" to ByteArray(0)))
        open(none, Device(33)).close()
    }

    @Test
    fun aDamagedBundleIsNotInstalled() {
        val bundle = fixture()
        // In the middle of the base module's library, which the APK gets unpacked.
        val offset = NativeZip.open(bundle).use { zip ->
            zip.dataOffset(zip.entries.single { it.name == "base/lib/arm64-v8a/libbase.so" }.index)
        }
        RandomAccessFile(bundle, "rw").use {
            it.seek(offset + 40)
            val byte = it.read()
            it.seek(offset + 40)
            it.write(byte xor 0x55)
        }
        assertThrows(IOException::class.java) { convert(bundle, Device(33)) }
    }

    @Test
    fun cancellingStopsTheConversion() {
        val bundle = fixture()
        open(bundle, Device(33)).use { converter ->
            assertThrows(CancellationException::class.java) {
                converter.apks.first().write(ByteArrayOutputStream(), BundletoolApks.signer, isCancelled = { true })
            }
        }
    }

    @Test
    fun bundlesInZip64WorkToo() {
        val bundle = fixture()
        val zip64 = folder.newFile()
        ZipFile(bundle).use { source ->
            ZipArchiveOutputStream(zip64).use { out ->
                out.setUseZip64(Zip64Mode.Always)
                for (entry in source.entries()) {
                    out.putArchiveEntry(ZipArchiveEntry(entry.name))
                    source.getInputStream(entry).copyTo(out)
                    out.closeArchiveEntry()
                }
            }
        }
        val device = Device(33)
        assertEquals(Contents(convert(bundle, device)).files, Contents(convert(zip64, device)).files)
    }

    // ---- fixtures -----------------------------------------------------------------------------

    private data class Device(
        val sdk: Int,
        val abis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
        val gl: List<String> = emptyList(),
        val features: Set<String> = emptySet(),
    )

    private fun open(bundle: File, device: Device) =
        AppBundle(bundle, BundleDevice(device.sdk, device.abis, { device.gl }, { name, _ -> name in device.features }))

    private fun convert(bundle: File, device: Device): List<File> {
        val target = folder.newFolder()
        return open(bundle, device).use { converter ->
            converter.apks.map { apk ->
                target.resolve("${apk.name}.apk").also { file -> file.outputStream().use { apk.write(it, BundletoolApks.signer) } }
            }
        }
    }

    private fun bundleConfig(fill: BundleConfig.Builder.() -> Unit) = BundleConfig.newBuilder().apply(fill).build()

    private fun BundleConfig.Builder.split(dimension: SplitDimension.Value, strip: Config.SuffixStripping.Builder.() -> Unit) {
        optimizationsBuilder.splitsConfigBuilder.addSplitDimensionBuilder().setValue(dimension).suffixStrippingBuilder.strip()
    }

    /** The bundle as if [version] of bundletool had built it. */
    private fun withVersion(bundle: File, version: String): File {
        val result = folder.newFile()
        ZipFile(bundle).use { zip ->
            BundleFixture.zip(
                result,
                zip.entries().asSequence().associate { entry ->
                    val bytes = zip.getInputStream(entry).readBytes()
                    entry.name to if (entry.name == "BundleConfig.pb") {
                        BundleConfig.parseFrom(bytes).toBuilder().apply { bundletoolBuilder.version = version }.build().toByteArray()
                    } else {
                        bytes
                    }
                },
            )
        }
        return result
    }

    private fun dex(name: String) = "dex\n035 $name ".repeat(50).toByteArray()
    private fun library(name: String) = "library $name ".repeat(400).toByteArray()

    private fun strings(packageId: Int, vararg locales: String) = table(
        packageId, "com.example.app",
        Triple(
            1, "string",
            listOf(
                Entry(
                    0, "title", DEFAULT to value(text("Title")),
                    *locales.map { config { locale = it } to value(text("Title in $it")) }.toTypedArray(),
                ),
            ),
        ),
    )

    private fun assetPack(name: String) = element(
        "manifest",
        Resources.XmlNamespace.newBuilder().setPrefix("android").setUri(XmlElement.ANDROID).build(),
        attribute("package", "com.example.app"),
        attribute("split", name),
        dist(
            "module",
            attribute("type", "asset-pack", namespace = DIST),
            dist("delivery", installTime()),
            dist("fusing", attribute("include", "true", namespace = DIST)),
        ),
    )

    private fun fixture(config: BundleConfig = BundleConfig.getDefaultInstance()): File = BundleFixture(folder.newFolder()).apply {
        val layout = element("FrameLayout", Resources.XmlNamespace.newBuilder().setPrefix("android").setUri(XmlElement.ANDROID).build())
        val noise = java.util.Random(1).let { random -> ByteArray(300).also(random::nextBytes) }
        val table = table(
            0x7F, "com.example.app",
            Triple(
                1, "string",
                listOf(
                    Entry(
                        0, "title", DEFAULT to value(text("Title")), config { locale = "de" } to value(text("Titel")),
                        config { locale = "pt-BR" } to value(text("Título")),
                    ),
                ),
            ),
            Triple(2, "drawable", listOf(Entry(0, "icon", DEFAULT to value(file("res/drawable/icon.png"))))),
            Triple(3, "layout", listOf(Entry(0, "main", DEFAULT to value(file("res/layout/main.xml", Resources.FileReference.Type.PROTO_XML))))),
            Triple(4, "raw", listOf(Entry(0, "notes", DEFAULT to value(file("res/raw/notes.xml", Resources.FileReference.Type.UNKNOWN))))),
        )
        module(
            "base",
            manifest(
                element(
                    "application",
                    element("activity", attribute("name", "com.example.Main", NAME), attribute("splitName", "ondemand", 0x01010549)),
                ),
            ),
            table,
            "dex/classes.dex" to dex("base"),
            "dex/classes2.dex" to dex("base 2"),
            "lib/arm64-v8a/libbase.so" to library("base 64"),
            "lib/armeabi-v7a/libbase.so" to library("base 32"),
            "lib/x86_64/libbase.so" to library("base x64"),
            "res/drawable/icon.png" to noise,
            "res/layout/main.xml" to layout.toByteArray(),
            "res/raw/notes.xml" to "<notes>not compiled</notes>".repeat(9).toByteArray(),
            "root/root.bin" to ByteArray(500),
            "root/META-INF/services/example" to "com.example.Service".repeat(9).toByteArray(),
            "assets/plain.txt" to "plain ".repeat(90).toByteArray(),
            "assets/noise.mp3" to noise,
            "assets/empty.bin" to ByteArray(0),
            "assets/words#lang_de/list.txt" to "Wort ".repeat(90).toByteArray(),
            "assets/words#lang_en/list.txt" to "word ".repeat(90).toByteArray(),
        )
        fun feature(name: String, id: Int, delivery: Resources.XmlNode, vararg files: Pair<String, ByteArray>, locales: List<String> = emptyList()) =
            module(
                name, manifest(attribute("split", name), delivery, element("application")), strings(id, *locales.toTypedArray()),
                "dex/classes.dex" to dex(name), *files,
            )
        feature(
            "allthetime", 0x80, delivery(installTime()),
            "lib/arm64-v8a/libfeature.so" to library("feature 64"),
            "lib/armeabi-v7a/libfeature.so" to library("feature 32"),
            "lib/x86_64/libfeature.so" to library("feature x64"),
            "assets/feature.txt" to "feature ".repeat(90).toByteArray(),
            locales = listOf("fr"),
        )
        feature("removable", 0x81, delivery(dist("install-time", dist("removable", attribute("value", "true", namespace = DIST)))))
        feature("since30", 0x82, delivery(installTime(dist("min-sdk", attribute("value", "30", namespace = DIST)))))
        feature("pen", 0x83, delivery(installTime(dist("device-feature", attribute("name", "com.example.pen", namespace = DIST)))))
        feature("ondemand", 0x84, delivery(dist("on-demand")))
        feature(
            "legacy", 0x85,
            dist(
                "module", attribute("onDemand", "false", namespace = DIST), attribute("title", TITLE, namespace = DIST),
                dist("fusing", attribute("include", "true", namespace = DIST)),
            ),
        )
        module(
            "pack", assetPack("pack"), null,
            "assets/pack.bin" to "pack ".repeat(90).toByteArray(),
            "assets/tex#tcf_astc/t.bin" to "astc ".repeat(90).toByteArray(),
            "assets/tex#tcf_etc2/t.bin" to "etc2 ".repeat(90).toByteArray(),
            "assets/tex/t.bin" to "any ".repeat(90).toByteArray(),
        )
    }.build(
        config,
        mapOf(
            "com.android.tools.build.profiles/baseline.prof" to "profile".repeat(50).toByteArray(),
            "com.android.tools.build.profiles/baseline.profm" to "metadata".repeat(50).toByteArray(),
        ),
    )

    private class Manifest(val nodes: List<BinaryResources.Node>) {
        val manifest = attributes("manifest")
        val application = attributes("application")

        private fun attributes(element: String) = nodes.filterIsInstance<Start>().single { it.name == element }.attributes
            .associate { it.name to (it.value as? Text)?.text.let { text -> text ?: (it.value as BinaryResources.Simple).data } }
    }

    private fun entry(apk: File, name: String): ByteArray? =
        ZipFile(apk).use { zip -> zip.getEntry(name)?.let { zip.getInputStream(it).readBytes() } }

    private fun manifestOf(apk: File) = Manifest(BinaryResources.xml(assertExists(entry(apk, "AndroidManifest.xml"))))
    private fun tableOf(apk: File) = BinaryResources.table(assertExists(entry(apk, "resources.arsc"))).getValue(0x7F)
    private fun <T : Any> assertExists(value: T?): T = value.also(::assertNotNull)!!

    private companion object {
        const val NAME = 0x01010003
    }
}
