package app.local1st.files.core.aab

import app.local1st.files.core.archive.NativeZip
import java.io.ByteArrayInputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.TreeSet
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.ZipEntry

/** The device that a bundle's APKs are for. */
internal class BundleDevice(
    val sdk: Int,
    /** The instruction sets, best first. */
    val abis: List<String>,
    /** The texture compression formats as bundles name them (astc, etc2 …), best first. */
    val textureFormats: () -> List<String>,
    val hasFeature: (name: String, version: Int) -> Boolean,
)

/**
 * An app bundle (.aab) and the APKs it makes for [device]: [apks], one for each module that is installed
 * with the app. Google Play would split these further, by language, screen density and processor. Here
 * an APK has all languages and densities, so the app can switch between them without a store to get
 * the rest from, and the code for the device's processor.
 *
 * The rules for what goes where are bundletool's, which the tests compare the APKs with. Nothing is
 * unpacked to disk: [Apk.write] streams from the bundle, and what is already compressed stays as it is.
 */
internal class AppBundle(file: File, private val device: BundleDevice) : Closeable {

    internal class Module(val name: String) {
        /** The files by their path in the module. */
        val files = LinkedHashMap<String, NativeZip.Entry>()
        lateinit var manifest: XmlElement
        var isAssetPack = false

        val abis by lazy { files.keys.mapNotNullTo(HashSet()) { folderOf(it, "lib/") } }
    }

    private val zip = NativeZip.open(file)
    private val channel = RandomAccessFile(file, "r").channel
    private val metadata = HashMap<String, NativeZip.Entry>()
    private val config: BundleConfig
    private val installed: List<Module>
    private val base: Module
    private val abi: String?
    private val storesLibraries: Boolean

    /** The languages of the modules' resources, by module. [base] is written last and lists them all. */
    private val languages = LinkedHashMap<String, Set<String>>()

    /** One APK of the app, called [name]. */
    inner class Apk internal constructor(private val module: Module) {
        val name: String get() = module.name

        private val plan: List<Planned> by lazy { plan(module) }

        /** About how many bytes [write] will write. */
        val size: Long by lazy {
            plan.sumOf { if (it.stored) it.entry.size else it.entry.compressedSize } +
                (module.files["resources.pb"]?.size ?: 0)
        }

        /**
         * Writes the APK into [out], signed by [signer]. [onBytes] gets how much was written since it was
         * last called. The base module's APK has to come last.
         */
        fun write(
            out: OutputStream,
            signer: ApkSigner,
            onBytes: (Int) -> Unit = {},
            isCancelled: () -> Boolean = { false },
        ) {
            val onChunk = { size: Int ->
                if (isCancelled()) throw CancellationException("Install cancelled")
                onBytes(size)
            }
            ApkWriter(out, signer, onChunk).use { writer ->
                writeModule(module, plan, writer)
                writer.finish()
            }
        }
    }

    /** The APKs to install together, the base module's last. */
    val apks: List<Apk>

    init {
        try {
            val modules = LinkedHashMap<String, Module>()
            for (entry in zip.entries) {
                if (entry.isDirectory) continue
                val folder = entry.name.substringBefore('/', "")
                if (folder.isEmpty() || folder == "BUNDLE-METADATA" || folder == "META-INF") {
                    metadata[entry.name] = entry
                } else {
                    modules.getOrPut(folder) { Module(folder) }.files[entry.name.substring(folder.length + 1)] = entry
                }
            }
            config = BundleConfig(ProtoMessage(read(metadata["BundleConfig.pb"] ?: throw notABundle())))
            base = modules["base"] ?: throw notABundle()
            if (!config.isApp) throw IOException("The bundle is not for an app")
            modules.values.removeAll { MANIFEST !in it.files }
            if (base.name !in modules) throw notABundle()
            // Their code is in bundles of their own, so the app would install without them and fail later.
            if (modules.values.any { (it.files["runtime_enabled_sdk_config.pb"]?.size ?: 0) > 0 }) {
                throw IOException("The app needs SDKs that come separately, from Google Play")
            }
            for (module in modules.values) {
                module.manifest = XmlElement.parse(ProtoMessage(read(module.files.getValue(MANIFEST))))
            }
            val minSdk = base.manifest.child("uses-sdk")?.attribute(MIN_SDK)?.int ?: 0
            if (minSdk > device.sdk) throw IOException("The app needs a newer version of Android")
            installed = modules.values.filter { it !== base && comesWithTheApp(it) } + base
            abi = chooseAbi()
            // Android 8 can't load uncompressed libraries from an SD card, where such apps may be moved.
            val location = base.manifest.attribute(INSTALL_LOCATION)?.int
            storesLibraries = config.storesNativeLibraries(device.sdk, location != 0 && location != 2)
            apks = installed.map { Apk(it) }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    override fun close() {
        zip.close()
        channel.close()
    }

    private fun notABundle() = IOException("Not an app bundle")

    // ---- which modules, and for which processor -----------------------------------------------

    /** Whether [module] is installed together with the app, going by its `dist:module` element. */
    private fun comesWithTheApp(module: Module): Boolean {
        val declaration = module.manifest.child("module") ?: return true
        module.isAssetPack = declaration.attribute("type")?.text in ASSET_PACKS
        val delivery = declaration.child("delivery") ?: return declaration.attribute("onDemand")?.isTrue != true
        val installTime = delivery.child("install-time") ?: return false
        val conditions = installTime.child("conditions")?.elements.orEmpty()
        return conditions.all { condition ->
            val value = condition.attribute("value")?.int
            when (condition.name) {
                "min-sdk" -> value == null || device.sdk >= value
                "max-sdk" -> value == null || device.sdk <= value
                "device-feature" -> {
                    val name = condition.attribute("name")?.text.orEmpty()
                    device.hasFeature(name, condition.attribute("version")?.int ?: 0)
                }
                // Groups are defined in the Play Console, and this device is in none.
                "device-groups" -> false
                // The user's country is nothing to guess, so the module comes along.
                else -> true
            }
        }
    }

    /** The processor type whose libraries the app gets; null if it has none for any. */
    private fun chooseAbi(): String? {
        val withLibraries = installed.filter { it.abis.isNotEmpty() }
        if (withLibraries.isEmpty()) return null
        fun best(abis: List<String>) =
            abis.firstOrNull { abi -> withLibraries.all { abi in it.abis } }
                ?: abis.firstOrNull { abi -> withLibraries.any { abi in it.abis } }
        // RenderScript code that was compiled for 32 bits doesn't run in a 64-bit app.
        val needs32Bits = installed.any { module -> module.files.keys.any { it.endsWith(".bc") } }
        return (if (needs32Bits) best(device.abis.filter { "64" !in it }) else null)
            ?: best(device.abis)
            ?: throw IOException("The app has no code for this device's processor")
    }

    // ---- what goes into an APK ----------------------------------------------------------------

    /** A file of the APK: [entry] of the bundle, at [path]. */
    private class Planned(val path: String, val entry: NativeZip.Entry, val stored: Boolean)

    private fun plan(module: Module): List<Planned> {
        val planned = LinkedHashMap<String, Planned>()
        fun plan(path: String, entry: NativeZip.Entry, stored: Boolean) {
            val packed = entry.compressedSize
            // Like aapt2, resources are only compressed if that saves a tenth.
            val isCompressible = packed + (if (path.startsWith("res/")) packed / 10 else 0) < entry.size
            planned[path] = Planned(path, entry, stored || !isCompressible || config.storesPath(path))
        }

        val assets = TargetedFolders(module.files.keys, config, device)
        val storesDex = config.storesDex(device.sdk)
        val storesAssets = module.isAssetPack && config.storesAssetPacks
        for ((path, entry) in module.files) {
            val name = path.substringAfter('/', "")
            when (path.substringBefore('/', "")) {
                "dex" -> plan(name, entry, storesDex)
                // The two files that the APK gets in another form.
                "root" -> if (name != MANIFEST_IN_APK && name != TABLE_IN_APK) plan(name, entry, false)
                "res" -> plan(path, entry, false)
                "lib" -> if (abi != null && path.startsWith("lib/$abi/")) plan(path, entry, storesLibraries)
                "assets" -> assets.pathInApk(path)?.let { plan(it, entry, storesAssets) }
            }
        }
        if (module === base) for (profile in arrayOf("baseline.prof", "baseline.profm")) {
            val entry = metadata["BUNDLE-METADATA/com.android.tools.build.profiles/$profile"]
                ?: metadata["BUNDLE-METADATA/assets.dexopt/$profile"]
                ?: continue
            plan("assets/dexopt/$profile", entry, true)
        }
        return planned.values.toList()
    }

    // ---- writing it ---------------------------------------------------------------------------

    private fun writeModule(module: Module, plan: List<Planned>, writer: ApkWriter) {
        val protoXml = writeResources(module, plan, writer)
        val make = { index: Int, output: FilePipeline.Output ->
            val file = plan[index]
            if (file.path in protoXml) {
                val xml = BinaryXml.encode(XmlElement.parse(ProtoMessage(read(file.entry))))
                val (packed, bytes) = pack(file.path, xml)
                output.start(packed)
                output.add(bytes)
            } else {
                copy(file, output)
            }
        }
        FilePipeline(plan.size, make).use { pipeline ->
            for (index in plan.indices) pipeline.take(index) { file, read -> writer.add(file, read) }
        }
    }

    /** Writes the manifest and the resource table, and returns which of the other files need converting. */
    private fun writeResources(module: Module, plan: List<Planned>, writer: ApkWriter): Set<String> {
        val isBase = module === base
        val paths = plan.mapTo(HashSet()) { it.path }
        // Two files that bundletool adds to the base module as well.
        val splitsName = generateSequence(0) { it + 1 }.map { "splits$it" }.first { xmlPath(it) !in paths }
        val addsLocales = isBase && config.addsLocaleConfig && xmlPath(LOCALES_NAME) !in paths &&
            module.manifest.child("application")?.attribute(LOCALE_CONFIG) == null
        val table = module.files["resources.pb"]?.let { entry ->
            ResourceTable(config.usesSparseResources(device.sdk)).apply {
                val added = if (isBase) listOfNotNull(splitsName, LOCALES_NAME.takeIf { addsLocales }) else emptyList()
                convert(ProtoMessage(read(entry)), added)
            }
        }
        languages[if (isBase) "" else module.name] =
            table?.locales.orEmpty().mapTo(TreeSet()) { it.substringBefore('-') }

        val manifest = manifestFor(module)
        if (isBase && table != null && !table.isEmpty) {
            val application = manifest.childOrNew("application")
            application.children += XmlElement("", "meta-data").apply {
                attributeOrNew("name", NAME).set("com.android.vending.splits")
                attributeOrNew("resource", RESOURCE).set(ValueType.REFERENCE, table.addedIds[0])
            }
            addXml(writer, xmlPath(splitsName), languageList())
            if (addsLocales) {
                application.attributeOrNew("localeConfig", LOCALE_CONFIG).set(ValueType.REFERENCE, table.addedIds[1])
                addXml(writer, xmlPath(LOCALES_NAME), localeConfig(table.locales))
            }
        }
        addXml(writer, MANIFEST_IN_APK, manifest)
        // Android maps the table into memory, which takes one that is stored as it is.
        table?.file?.takeUnless { table.isEmpty }?.let {
            writer.add(PackedFile(TABLE_IN_APK, ZipEntry.STORED, it.crc, it.size, it.size), it.reader())
        }
        return table?.protoXmlFiles.orEmpty()
    }

    /** The manifest of [module], changed to what an APK's has to be. */
    private fun manifestFor(module: Module): XmlElement = module.manifest.also { manifest ->
        manifest.attributes.removeAll { it.name == "configForSplit" }
        if (module === base) {
            manifest.attributes.removeAll { it.name == "split" && it.id == 0 || it.id == IS_FEATURE_SPLIT }
        } else {
            manifest.attributeOrNew("split").set(module.name)
            manifest.attributeOrNew("isFeatureSplit", IS_FEATURE_SPLIT).set(true)
            // All APKs of an install have to agree on these, and asset packs come without.
            base.manifest.attribute("package")?.let { manifest.attributeOrNew("package").set(it) }
            base.manifest.attribute(VERSION_CODE)?.let { manifest.attributeOrNew("versionCode", VERSION_CODE).set(it) }
            base.manifest.attribute(VERSION_CODE_MAJOR)?.let {
                manifest.attributeOrNew("versionCodeMajor", VERSION_CODE_MAJOR).set(it)
            }
        }
        val application = manifest.childOrNew("application")
        for (component in application.elements) component.attributes.removeAll { it.id == SPLIT_NAME }
        // Android goes by the base module's attribute, also for libraries of the others.
        if (abi != null && (module === base || module.abis.isNotEmpty())) {
            application.attributeOrNew("extractNativeLibs", EXTRACT_NATIVE_LIBS).set(!storesLibraries)
        }
        if (module.isAssetPack) application.attributeOrNew("hasCode", HAS_CODE).set(false)
    }

    /**
     * Tells Google's Play Core library in the app which languages are installed, all of them in this case.
     * Apps with a language menu ask before they switch.
     */
    private fun languageList() = XmlElement("", "splits").apply {
        for ((module, codes) in languages) if (codes.isNotEmpty()) {
            val list = XmlElement("", "language")
            for (code in codes) {
                list.children += XmlElement("", "entry").apply {
                    attributeOrNew("key").set(code)
                    attributeOrNew("split").set(module)
                }
            }
            children += XmlElement("", "module").apply {
                attributeOrNew("name").set(module)
                children += list
            }
        }
    }

    /** What Android's own per-app language setting offers, if the bundle leaves making the list to bundletool. */
    private fun localeConfig(locales: Collection<String>) = XmlElement("", "locale-config").apply {
        namespaces += XmlElement.Namespace("android", XmlElement.ANDROID, 0)
        for (locale in locales) {
            children += XmlElement("", "locale").apply { attributeOrNew("name", NAME).set(locale) }
        }
    }

    private fun addXml(writer: ApkWriter, path: String, root: XmlElement) {
        // As aapt2 has it: UTF-16 for the manifest, UTF-8 for all others.
        val (file, packed) = pack(path, BinaryXml.encode(root, utf16 = path == MANIFEST_IN_APK))
        writer.add(file, ByteArrayInputStream(packed)::read)
    }

    /** A file that was made here, compressed if that is worth it. */
    private fun pack(path: String, bytes: ByteArray): Pair<PackedFile, ByteArray> {
        val crc = CRC32().apply { update(bytes) }.value
        val size = bytes.size.toLong()
        val packed = ByteArray(bytes.size)
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        val packedSize = try {
            deflater.setInput(bytes)
            deflater.finish()
            deflater.deflate(packed)
        } finally {
            deflater.end()
        }
        val isStored = path != MANIFEST_IN_APK && config.storesPath(path)
        return if (isStored || packedSize + packedSize / 10 >= bytes.size) {
            PackedFile(path, ZipEntry.STORED, crc, size, size) to bytes
        } else {
            PackedFile(path, ZipEntry.DEFLATED, crc, packedSize.toLong(), size) to packed.copyOf(packedSize)
        }
    }

    /** A file of the bundle, unpacked if the APK is to have it uncompressed. */
    private fun copy(file: Planned, output: FilePipeline.Output) {
        val entry = file.entry
        val alignment = if (file.path.endsWith(".so")) config.nativeLibraryAlignment else 4
        if (entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED && !file.stored) {
            output.start(PackedFile(file.path, entry.method, entry.crc, entry.compressedSize, entry.size, alignment))
            val start = zip.dataOffset(entry.index)
            var done = 0L
            while (done < entry.compressedSize) {
                val block = output.block(entry.compressedSize - done)
                val n = channel.read(ByteBuffer.wrap(block), start + done)
                if (n < 0) throw IOException("${entry.name} ends too early in the app bundle")
                output.add(block, n)
                done += n
            }
        } else {
            output.start(PackedFile(file.path, ZipEntry.STORED, entry.crc, entry.size, entry.size, alignment))
            zip.openEntry(entry.index).use { input ->
                var left = entry.size
                while (left > 0) {
                    val block = output.block(left)
                    fill(block, input, entry)
                    output.add(block)
                    left -= block.size
                }
                checkEnd(input, entry)
            }
        }
    }

    private fun read(entry: NativeZip.Entry): ByteArray {
        if (entry.size > MAX_IN_MEMORY) throw IOException("The app's resources are too large")
        val bytes = ByteArray(entry.size.toInt())
        zip.openEntry(entry.index).use { input ->
            fill(bytes, input, entry)
            checkEnd(input, entry)
        }
        return bytes
    }

    private fun fill(bytes: ByteArray, input: InputStream, entry: NativeZip.Entry) {
        var at = 0
        while (at < bytes.size) {
            val n = input.read(bytes, at, bytes.size - at)
            if (n < 0) throw IOException("${entry.name} ends too early in the app bundle")
            at += n
        }
    }

    /** The reader compares the file's checksum when it gets to the end. */
    private fun checkEnd(input: InputStream, entry: NativeZip.Entry) {
        if (input.read() >= 0) throw IOException("${entry.name} is larger than the app bundle says")
    }

    private companion object {
        const val MANIFEST = "manifest/AndroidManifest.xml"
        const val MANIFEST_IN_APK = "AndroidManifest.xml"
        const val TABLE_IN_APK = "resources.arsc"
        const val LOCALES_NAME = "locales_config"
        const val MAX_IN_MEMORY = 512L shl 20
        val ASSET_PACKS = setOf("asset-pack", "ai-pack")

        // Resource IDs of the framework's attributes. Android reads manifests by these.
        const val NAME = 0x01010003
        const val HAS_CODE = 0x0101000C
        const val RESOURCE = 0x01010025
        const val MIN_SDK = 0x0101020C
        const val VERSION_CODE = 0x0101021B
        const val INSTALL_LOCATION = 0x010102B7
        const val EXTRACT_NATIVE_LIBS = 0x010104EA
        const val SPLIT_NAME = 0x01010549
        const val IS_FEATURE_SPLIT = 0x0101055B
        const val VERSION_CODE_MAJOR = 0x01010576
        const val LOCALE_CONFIG = 0x0101065B

        fun xmlPath(name: String) = "${ResourceTable.ADDED_XML_PATH}$name.xml"

        /** The name of the folder right in [parent] that [path] is in, or null if it is in none. */
        fun folderOf(path: String, parent: String): String? =
            path.removePrefix(parent).takeIf { path.startsWith(parent) }?.substringBefore('/', "")?.ifEmpty { null }
    }
}
