package app.local1st.files.core.aab

import com.android.aapt.ConfigurationOuterClass.Configuration
import com.android.aapt.Resources
import com.android.bundle.Config.BundleConfig
import com.android.tools.build.bundletool.commands.BuildBundleCommand
import com.google.common.collect.ImmutableList
import com.google.protobuf.ByteString
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Makes app bundles the way build tools do: modules from protobuf messages and files, put together by bundletool. */
internal class BundleFixture(private val folder: File) {

    private val modules = LinkedHashMap<String, LinkedHashMap<String, ByteArray>>()

    fun module(name: String, manifest: Resources.XmlNode, table: Resources.ResourceTable? = null, vararg files: Pair<String, ByteArray>) {
        val module = modules.getOrPut(name) { LinkedHashMap() }
        module["manifest/AndroidManifest.xml"] = manifest.toByteArray()
        table?.let { module["resources.pb"] = it.toByteArray() }
        module += files
    }

    fun build(config: BundleConfig = BundleConfig.getDefaultInstance(), metadata: Map<String, ByteArray> = emptyMap()): File {
        val zips = modules.map { (name, files) -> folder.resolve("$name.zip").also { zip(it, files) }.toPath() }
        val bundle = folder.resolve("app.aab")
        val command = BuildBundleCommand.builder()
            .setModulesPaths(ImmutableList.copyOf(zips))
            .setBundleConfig(config)
            .setOverwriteOutput(true)
            .setOutputPath(bundle.toPath())
        for ((path, bytes) in metadata) {
            val file = folder.resolve(path.substringAfterLast('/')).apply { writeBytes(bytes) }
            command.addMetadataFile(path.substringBeforeLast('/'), file.name, file.toPath())
        }
        command.build().execute()
        return bundle
    }

    companion object {
        /** A module's name for people, which is the first string of the base module. */
        const val TITLE = "@string/title"
        const val DIST = "http://schemas.android.com/apk/distribution"

        fun zip(to: File, files: Map<String, ByteArray>) = ZipOutputStream(to.outputStream()).use { zip ->
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }

        // ---- XML ------------------------------------------------------------------------------

        fun element(name: String, vararg parts: Any): Resources.XmlNode {
            val element = Resources.XmlElement.newBuilder().setName(name)
            for (part in parts) when (part) {
                is Resources.XmlAttribute -> element.addAttribute(part)
                is Resources.XmlNode -> element.addChild(part)
                is Resources.XmlNamespace -> element.addNamespaceDeclaration(part)
                is String -> element.addChild(Resources.XmlNode.newBuilder().setText(part))
                else -> error("$part")
            }
            return Resources.XmlNode.newBuilder().setElement(element).setSource(Resources.SourcePosition.newBuilder().setLineNumber(7)).build()
        }

        fun dist(name: String, vararg parts: Any): Resources.XmlNode =
            element(name, *parts).toBuilder().apply { elementBuilder.namespaceUri = DIST }.build()

        fun attribute(name: String, value: String, id: Int = 0, namespace: String = if (id != 0) XmlElement.ANDROID else ""): Resources.XmlAttribute =
            Resources.XmlAttribute.newBuilder().setName(name).setValue(value).setResourceId(id).setNamespaceUri(namespace).apply {
                // aapt2 goes by the looks of values whose attribute it doesn't know.
                if (namespace == DIST) {
                    value.toBooleanStrictOrNull()?.let { compiledItem = item { primBuilder.booleanValue = it } }
                    value.toIntOrNull()?.let { compiledItem = decimal(it) }
                    if (value == TITLE) compiledItem = reference(0x7F010000)
                }
            }.build()

        fun attribute(name: String, id: Int, item: Resources.Item): Resources.XmlAttribute =
            attribute(name, if (item.prim.oneofValueCase == Resources.Primitive.OneofValueCase.INT_DECIMAL_VALUE) "${item.prim.intDecimalValue}" else "as written", id)
                .toBuilder().setCompiledItem(item).build()

        fun manifest(vararg parts: Any, versionCode: Int? = 7, minSdk: Int = 24): Resources.XmlNode {
            val all = ArrayList<Any>()
            all += Resources.XmlNamespace.newBuilder().setPrefix("android").setUri(XmlElement.ANDROID).build()
            all += attribute("package", "com.example.app")
            versionCode?.let { all += attribute("versionCode", 0x0101021B, decimal(it)) }
            all += element("uses-sdk", attribute("minSdkVersion", 0x0101020C, decimal(minSdk)))
            all.addAll(parts)
            return element("manifest", *all.toTypedArray())
        }

        fun delivery(vararg parts: Resources.XmlNode, type: String? = null): Resources.XmlNode = dist(
            "module",
            *listOfNotNull(type?.let { attribute("type", it, namespace = DIST) }).toTypedArray(),
            attribute("title", TITLE, namespace = DIST),
            dist("delivery", *parts),
            dist("fusing", attribute("include", "true", namespace = DIST)),
        )

        fun installTime(vararg conditions: Resources.XmlNode): Resources.XmlNode =
            if (conditions.isEmpty()) dist("install-time") else dist("install-time", dist("conditions", *conditions))

        // ---- resources ------------------------------------------------------------------------

        fun item(fill: Resources.Item.Builder.() -> Unit): Resources.Item = Resources.Item.newBuilder().apply(fill).build()
        fun decimal(value: Int) = item { primBuilder.intDecimalValue = value }
        fun text(value: String) = item { strBuilder.value = value }
        fun reference(id: Int) = item { refBuilder.id = id }
        fun file(path: String, type: Resources.FileReference.Type = Resources.FileReference.Type.PNG) = item { fileBuilder.setPath(path).type = type }
        fun styled(value: String, vararg spans: Triple<String, Int, Int>) = item {
            styledStrBuilder.value = value
            for ((tag, first, last) in spans) styledStrBuilder.addSpanBuilder().setTag(tag).setFirstChar(first).lastChar = last
        }

        fun value(item: Resources.Item): Resources.Value = Resources.Value.newBuilder().setItem(item).build()
        fun value(fill: Resources.CompoundValue.Builder.() -> Unit): Resources.Value =
            Resources.Value.newBuilder().setCompoundValue(Resources.CompoundValue.newBuilder().apply(fill)).build()

        fun config(fill: Configuration.Builder.() -> Unit): Configuration = Configuration.newBuilder().apply(fill).build()
        val DEFAULT: Configuration = Configuration.getDefaultInstance()

        class Entry(val id: Int, val name: String, vararg val values: Pair<Configuration, Resources.Value>, val isPublic: Boolean = false)

        fun table(packageId: Int, name: String, vararg types: Triple<Int, String, List<Entry>>): Resources.ResourceTable {
            val table = Resources.ResourceTable.newBuilder()
            table.sourcePoolBuilder.data = ByteString.EMPTY
            val pkg = table.addPackageBuilder().setPackageName(name)
            pkg.packageIdBuilder.id = packageId
            for ((typeId, typeName, entries) in types) {
                val type = pkg.addTypeBuilder().setName(typeName)
                type.typeIdBuilder.id = typeId
                for (entry in entries) {
                    val builder = type.addEntryBuilder().setName(entry.name)
                    builder.entryIdBuilder.id = entry.id
                    if (entry.isPublic) builder.visibilityBuilder.level = Resources.Visibility.Level.PUBLIC
                    for ((config, value) in entry.values) builder.addConfigValueBuilder().setConfig(config).value = value
                }
            }
            return table.build()
        }
    }
}
