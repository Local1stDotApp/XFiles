package app.local1st.files.core.aab

import app.local1st.files.core.util.SelfSignedCertificate
import com.android.bundle.Devices.DeviceSpec
import com.android.tools.build.bundletool.androidtools.Aapt2Command
import com.android.tools.build.bundletool.commands.BuildApksCommand
import com.android.tools.build.bundletool.commands.ExtractApksCommand
import java.io.File
import java.math.BigInteger
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.util.Date
import java.util.zip.ZipFile
import shadow.bundletool.com.android.apksig.ApkVerifier

/** The APKs that bundletool makes of a bundle, to compare [AppBundle]'s with. */
internal object BundletoolApks {

    val signer: ApkSigner by lazy {
        val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        ApkSigner(keys.private, SelfSignedCertificate.create(keys, "Test", Date(0), Date(Long.MAX_VALUE / 100_000), BigInteger.ONE))
    }

    private val extensions = mapOf(
        "astc" to "GL_KHR_texture_compression_astc_ldr",
        "etc1" to "GL_OES_compressed_ETC1_RGB8_texture",
        "s3tc" to "GL_EXT_texture_compression_s3tc",
    )

    /** Builds them into [target] for a device that also speaks German, which is all languages of the fixtures' assets. */
    fun build(
        bundle: File,
        sdk: Int,
        abis: List<String>,
        gl: List<String>,
        features: Set<String>,
        target: File,
        aapt2: Aapt2Command = Unconverted,
    ): List<File> {
        val device = DeviceSpec.newBuilder()
            .setSdkVersion(sdk)
            .addAllSupportedAbis(abis)
            .setScreenDensity(480)
            .addAllSupportedLocales(listOf("en-US", "de-DE"))
            // bundletool takes an empty list for one that was not looked up.
            .addAllGlExtensions(gl.mapNotNull(extensions::get) + "GL_OES_texture_npot")
            .addDeviceFeatures(if ("etc2" in gl) "reqGlEsVersion=0x30000" else "reqGlEsVersion=0x20000")
            .addAllDeviceFeatures(features)
            .build()
        val apks = target.resolve("app.apks").toPath()
        BuildApksCommand.builder()
            .setBundlePath(bundle.toPath())
            .setOutputFile(apks)
            .setAapt2Command(aapt2)
            .setEnableSparseEncoding(false)
            .setInjectMinSdk(false)
            .setDeviceSpec(device)
            .build()
            .execute()
        return ExtractApksCommand.builder()
            .setApksArchivePath(apks)
            .setDeviceSpec(device)
            .setOutputDirectory(target.resolve("apks").toPath())
            .build()
            .execute()
            .map { it.toFile() }
    }

    /** Leaves the resources as they are, for comparisons that are not about those. */
    private object Unconverted : Aapt2Command {
        override fun convertApkProtoToBinary(protoApk: Path, binaryApk: Path, options: Aapt2Command.ConvertOptions) =
            ZipFile(protoApk.toFile()).use { zip ->
                val files = zip.entries().asSequence().associate {
                    it.name.replace("resources.pb", "resources.arsc") to zip.getInputStream(it).readBytes()
                }
                BundleFixture.zip(binaryApk.toFile(), files)
            }

        override fun optimizeToSparseResourceTables(originalApk: Path, outputApk: Path) = throw UnsupportedOperationException()
    }

    /** What Google's verifier has against [apk], for all Android versions that this app runs on. */
    fun signatureErrors(apk: File): List<String> {
        val result = ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(26).build().verify()
        check(result.isVerified == result.errors.isEmpty())
        return result.errors.map { "$it" } + if (result.isVerifiedUsingV2Scheme) emptyList() else listOf("not signed with v2")
    }
}
