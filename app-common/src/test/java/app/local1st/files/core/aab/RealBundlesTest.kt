package app.local1st.files.core.aab

import app.local1st.files.core.aab.BinaryResources.End
import app.local1st.files.core.aab.BinaryResources.Start
import app.local1st.files.core.aab.BinaryResources.Text
import com.android.tools.build.bundletool.androidtools.Aapt2Command
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Converts every app bundle in the folder that the environment variable `XFILES_BUNDLES` names, and
 * compares the APKs with what aapt2 and bundletool make of it. Projects that publish theirs on GitHub
 * include Bitwarden, Brave, Element X, Godot, Jellyfin, Luanti, MetaMask, WordPress and Zulip.
 */
class RealBundlesTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val bundles = System.getenv("XFILES_BUNDLES")?.let(::File)
        ?.listFiles { file -> file.extension == "aab" }.orEmpty().sorted()

    @Test
    fun resourcesAreTheOnesAapt2Makes() {
        val path = System.getProperty("xfiles.aapt2")
        assumeTrue("Needs XFILES_BUNDLES and aapt2 from the SDK's build tools", bundles.isNotEmpty() && path != null)
        val aapt2 = Aapt2Command.createFromExecutablePath(File(path!!).toPath())
        for (bundle in bundles) for ((module, apk) in convert(bundle, 36)) {
            val proto = folder.newFile()
            ZipFile(bundle).use { zip ->
                BundleFixture.zip(
                    proto,
                    zip.entries().asSequence().filter { !it.isDirectory }.mapNotNull { entry ->
                        val name = entry.name.removePrefix("$module/")
                        when {
                            name == entry.name -> null
                            name == "manifest/AndroidManifest.xml" -> "AndroidManifest.xml"
                            name == "resources.pb" || name.startsWith("res/") -> name
                            else -> null
                        }?.let { it to zip.getInputStream(entry).readBytes() }
                    }.toMap(),
                )
            }
            val binary = folder.root.resolve("binary.apk").also { it.delete() }
            aapt2.convertApkProtoToBinary(proto.toPath(), binary.toPath(), Aapt2Command.ConvertOptions.builder().build())
            ZipFile(binary).use { expected ->
                ZipFile(apk).use { actual ->
                    compareResources("${bundle.name} $module", expected, actual)
                    assertEquals("${bundle.name} $module", manifest(module, expected), manifest(module, actual))
                }
            }
            proto.delete()
        }
    }

    private fun ZipFile.bytes(name: String) = getEntry(name)?.let { getInputStream(it).readBytes() }

    /** [module]'s manifest, as its parser's events, without what has to differ from the one in the bundle. */
    private fun manifest(module: String, apk: ZipFile): List<BinaryResources.Node> {
        val changed = setOf("split", "configForSplit", "isFeatureSplit", "splitName", "extractNativeLibs", "localeConfig") +
            if (module == "base") emptySet() else setOf("package", "versionCode", "versionCodeMajor", "hasCode")
        val nodes = BinaryResources.xml(apk.bytes("AndroidManifest.xml")!!).mapTo(ArrayList()) { node ->
            if (node is Start) node.copy(attributes = node.attributes.filter { it.name !in changed }) else node
        }
        val languages = nodes.indexOfFirst { node -> node is Start && node.attributes.any { it.value == Text("com.android.vending.splits", emptyList()) } }
        if (languages >= 0) repeat(2) { nodes.removeAt(languages) }
        // Modules without code may have no such element, and get one.
        val application = nodes.indexOfFirst { it is Start && it.name == "application" }
        if (application >= 0 && nodes[application].let { it is Start && it.attributes.isEmpty() } && nodes[application + 1] is End) {
            repeat(2) { nodes.removeAt(application) }
        }
        return nodes
    }

    private fun compareResources(label: String, expected: ZipFile, actual: ZipFile) {
        val expectedTable = expected.bytes("resources.arsc")?.let(BinaryResources::table).orEmpty()
        val actualTable = actual.bytes("resources.arsc")?.let(BinaryResources::table).orEmpty()
        assertEquals(label, expectedTable.keys, actualTable.keys)
        for ((id, wanted) in expectedTable) {
            val found = actualTable.getValue(id)
            assertEquals("$label $id", wanted.name, found.name)
            assertEquals("$label $id", wanted.libraries, found.libraries)
            for ((key, entry) in wanted.entries) assertEquals("$label $id $key", entry, found.entries[key])
            val added = found.entries.filterKeys { it !in wanted.entries }.values.map { it.name }
            assertTrue("$label $id $added", added.all { it.startsWith("splits") || it == "locales_config" })
            for ((type, flags) in wanted.types) {
                assertEquals("$label $id $type", flags.name, found.types.getValue(type).name)
                assertEquals("$label $id ${flags.name}", flags.flags, found.types.getValue(type).flags.take(flags.flags.size))
            }
        }
        for (entry in expected.entries()) if (entry.name.startsWith("res/")) {
            val wanted = expected.bytes(entry.name)!!
            val found = actual.bytes(entry.name)
            assertTrue("$label ${entry.name} is missing", found != null)
            if (!wanted.contentEquals(found)) {
                assertEquals("$label ${entry.name}", BinaryResources.xml(wanted), BinaryResources.xml(found!!))
            }
        }
    }

    @Test
    fun filesAreTheOnesBundletoolPicks() {
        assumeTrue("Needs XFILES_BUNDLES", bundles.isNotEmpty())
        // Below 28, bundletool says that libraries are to be unpacked, but packs those of some apps uncompressed.
        for (bundle in bundles) for (sdk in listOf(28, 30, 36)) {
            val target = folder.newFolder()
            val actual = try {
                contents(convert(bundle, sdk).values)
            } catch (e: IOException) {
                if (e.message == "The app needs a newer version of Android") continue else throw e
            }
            val expected = contents(BundletoolApks.build(bundle, sdk, ABIS, listOf("astc", "etc2"), emptySet(), target))
            val label = "${bundle.name} on $sdk"
            for ((name, found) in expected) assertEquals("$label $name", found, actual[name])
            val added = actual.keys - expected.keys
            assertTrue("$label $added", added.all { it.startsWith("res/") || "#lang_" in it })
            target.deleteRecursively()
        }
    }

    /** Checksum and compression method of each file. bundletool renumbers dex files, so those go by their checksum. */
    private fun contents(apks: Collection<File>): Map<String, Pair<Long, Int>> {
        val contents = HashMap<String, Pair<Long, Int>>()
        for (apk in apks) ZipFile(apk).use { zip ->
            for (entry in zip.entries()) {
                val name = entry.name
                if (name == "AndroidManifest.xml" || name == "resources.arsc") continue
                // Compiled XML is not what this is about, and has another form on one side.
                if (name.startsWith("res/") && name.endsWith(".xml")) continue
                contents[if (name.endsWith(".dex") && '/' !in name) "dex ${entry.crc}" else name] = entry.crc to entry.method
            }
        }
        return contents
    }

    private fun convert(bundle: File, sdk: Int): Map<String, File> {
        val target = folder.newFolder()
        val device = BundleDevice(sdk, ABIS, { listOf("astc", "etc2") }, { _, _ -> false })
        return AppBundle(bundle, device).use { converter ->
            converter.apks.associate { apk ->
                val file = target.resolve("${apk.name}.apk")
                file.outputStream().use { apk.write(it, BundletoolApks.signer) }
                assertEquals(bundle.name, emptyList<String>(), BundletoolApks.signatureErrors(file))
                apk.name to file
            }
        }
    }

    private companion object {
        val ABIS = listOf("arm64-v8a", "armeabi-v7a", "armeabi")
    }
}
