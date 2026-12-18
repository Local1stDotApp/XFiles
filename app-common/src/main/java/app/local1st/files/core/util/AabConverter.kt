package app.local1st.files.core.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import app.local1st.files.core.aab.ApkSigner
import app.local1st.files.core.aab.AppBundle
import app.local1st.files.core.aab.BundleDevice
import app.local1st.files.core.aab.TextureFormats
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Date

/**
 * Installs an app bundle (.aab): [AppBundle] makes the APKs for this device, which go straight into the
 * install session, signed with a key that this app generates and keeps.
 */
object AabConverter {

    fun install(
        context: Context,
        bundle: File,
        label: String,
        progress: InstallProgress = InstallProgress(),
        onResult: ((success: Boolean) -> Unit)? = null,
        onSigningKeyRegenerated: (() -> Unit)? = null,
    ): Int {
        val app = context.applicationContext
        progress.onPhase(InstallPhase.BUILDING_APKS)
        // Up to 1.7.0 bundles were unpacked here, and stayed if the app ran out of memory over that.
        app.cacheDir.listFiles { file -> file.name.startsWith("aab-install-") }?.forEach { it.deleteRecursively() }
        return inMemory { AppBundle(bundle, deviceOf(app)) }.use { converter ->
            val (signer, regenerated) = signer(app)
            if (regenerated) onSigningKeyRegenerated?.invoke()
            ApkInstaller.install(app, label, converter.apks.map { ConvertedApk(it, signer) }, progress, onResult)
        }
    }

    /** Resources are converted in memory. A huge app fails to install then, but doesn't take this one down. */
    private inline fun <T> inMemory(convert: () -> T): T = try {
        convert()
    } catch (e: OutOfMemoryError) {
        throw IllegalStateException("The app is too large to convert on this device", e)
    }

    private class ConvertedApk(private val apk: AppBundle.Apk, private val signer: ApkSigner) :
        ApkInstaller.ApkSource("${apk.name}.apk", size = -1, open = { throw UnsupportedOperationException() }) {

        override val expectedSize: Long get() = apk.size

        override fun writeTo(out: OutputStream, progress: InstallProgress, done: Long, total: Long): Long {
            var written = done
            inMemory {
                apk.write(
                    out,
                    signer,
                    onBytes = {
                        written += it
                        progress.onBytes(minOf(written, total), total)
                    },
                    isCancelled = progress.isCancelled,
                )
            }
            // The sizes were estimates; the next APK starts where this one was expected to end.
            return done + expectedSize
        }
    }

    private fun deviceOf(app: Context): BundleDevice {
        val glVersion = app.getSystemService(ActivityManager::class.java).deviceConfigurationInfo.reqGlEsVersion
        return BundleDevice(
            sdk = Build.VERSION.SDK_INT,
            abis = Build.SUPPORTED_ABIS.toList(),
            textureFormats = { TextureFormats.supported(glVersion) },
            hasFeature = { name, version ->
                // Bundles write a required OpenGL ES version as if it were a feature.
                if (name == "android.hardware.opengles.version") {
                    glVersion >= version
                } else {
                    app.packageManager.hasSystemFeature(name, version)
                }
            },
        )
    }

    /** The key for converted APKs, and whether it had to be made anew because the old one was unreadable. */
    @Synchronized
    private fun signer(context: Context): Pair<ApkSigner, Boolean> {
        val storeFile = File(context.filesDir, SIGNING_KEY_FILE)
        var regenerated = false
        if (storeFile.isFile) {
            try {
                return loadSigningKey(storeFile) to false
            } catch (_: Exception) {
                if (!storeFile.delete()) throw IllegalStateException("Cannot replace the invalid bundle signing key")
                regenerated = true
            }
        }

        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val now = System.currentTimeMillis()
        val certificate = SelfSignedCertificate.create(
            keyPair = keyPair,
            commonName = "XFiles AAB Installer",
            notBefore = Date(now - DAY_MILLIS),
            notAfter = Date(now + CERT_VALIDITY_MILLIS),
            serial = BigInteger(159, SecureRandom()).setBit(158),
        )
        val temp = File(context.filesDir, "$SIGNING_KEY_FILE.tmp")
        DataOutputStream(FileOutputStream(temp).buffered()).use { output ->
            output.writeInt(KEY_FILE_VERSION)
            output.writeInt(keyPair.private.encoded.size)
            output.write(keyPair.private.encoded)
            output.writeInt(certificate.encoded.size)
            output.write(certificate.encoded)
        }
        if (!temp.renameTo(storeFile)) {
            temp.delete()
            throw IllegalStateException("Cannot save the bundle signing key")
        }
        return ApkSigner(keyPair.private, certificate) to regenerated
    }

    // The stored form is standard PKCS#8 + DER, so keys written by earlier releases (which used
    // BouncyCastle) still load through the platform providers.
    private fun loadSigningKey(file: File): ApkSigner = DataInputStream(FileInputStream(file).buffered()).use { input ->
        if (input.readInt() != KEY_FILE_VERSION) throw IllegalStateException("Unknown bundle signing key format")
        val keyBytes = ByteArray(input.readInt().takeIf { it in 1..MAX_KEY_BYTES }
            ?: throw IllegalStateException("Invalid bundle signing key"))
        input.readFully(keyBytes)
        val certificateBytes = ByteArray(input.readInt().takeIf { it in 1..MAX_KEY_BYTES }
            ?: throw IllegalStateException("Invalid bundle signing certificate"))
        input.readFully(certificateBytes)
        val privateKey = KeyFactory.getInstance("RSA")
            .generatePrivate(PKCS8EncodedKeySpec(keyBytes))
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(certificateBytes.inputStream()) as X509Certificate
        ApkSigner(privateKey, certificate)
    }

    private const val SIGNING_KEY_FILE = "aab-signing-key.bin"
    private const val KEY_FILE_VERSION = 1
    private const val MAX_KEY_BYTES = 1024 * 1024
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000
    private const val CERT_VALIDITY_MILLIS = 100L * 365 * DAY_MILLIS
}
