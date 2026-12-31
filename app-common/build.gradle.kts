import java.util.Properties
import javax.inject.Inject
import org.gradle.api.attributes.java.TargetJvmEnvironment
import org.gradle.api.tasks.testing.Test
import org.gradle.process.ExecOperations

/** The SDK's CMake package for libxfarchive; AGP installs it on first build. */
val CMAKE_VERSION = "3.31.6"

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.androidx.baselineprofile)
}

// The shared core: file systems, operations, archives (libxfarchive), viewers and the UI. The Free
// shell in :app ships it, and so does XFiles Pro, which adds its network backends through
// app.local1st.files.product.Edition without this module knowing about them.
android {
    namespace = "app.local1st.files"
    compileSdk = 37
    // Compose 1.13 (BOM 2026.11 and later) requires 37.1 or later. AGP installs the platform if missing.
    compileSdkMinor = 2
    // libxfarchive, the native archive reader (src/main/cpp). F-Droid's recipe pins the same NDK.
    ndkVersion = "29.0.14206865"

    defaultConfig {
        minSdk = 26
        // Keep rules for this module's code and libraries, applied to every app that ships it.
        consumerProguardFiles("proguard-rules.pro")
    }

    // F-Droid ships only free software and counts junrar's UnRAR licence as non-free. Both
    // flavors read archives natively; the full flavor also keeps junrar for what libarchive
    // can't read, archives made by RAR 1.x. GitHub releases and Google Play ship the full
    // flavor. See docs/fdroid.md.
    flavorDimensions += "distribution"
    productFlavors {
        create("full") {
            dimension = "distribution"
            isDefault = true
        }
        create("fdroid") {
            dimension = "distribution"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        aidl = true
        buildConfig = true
        compose = true
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = CMAKE_VERSION
        }
    }
}

// One Baseline Profile serves both flavors. Without this the plugin reads and regenerates one per
// variant under src/<variant>/generated, which no flavor has, so the profile would not ship.
// It lives here, so every app that ships this module gets it. Regenerate with
// :app-common:generateBaselineProfile.
baselineProfile {
    mergeIntoMain = true
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.icons.extended)
    debugImplementation(libs.compose.ui.tooling)

    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    // Coil and Media3 bring it along anyway.
    implementation(libs.androidx.exifinterface)

    // RAR 1.x archives only (see productFlavors above): junrar is pure Java but under the UnRAR
    // licence.
    "fullImplementation"(libs.junrar)

    implementation(libs.androidx.pdf.viewer)
    implementation(libs.androidx.pdf.document.service)

    implementation(libs.media3.exoplayer)
    // For the subtitles. Only Media3's own controls, which this app does not show, have lists in
    // them, and RecyclerView would keep itself in the APK by its ProGuard rules.
    implementation(libs.media3.ui) {
        exclude(group = "androidx.recyclerview")
    }

    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)

    // Installs the Baseline Profile on devices that don't get it from the store (sideloaded
    // APKs, Android 9-12); ART then compiles those paths ahead of time instead of running them
    // interpreted until the JIT catches up. Regenerate with :app-common:generateBaselineProfile.
    implementation(libs.androidx.profileinstaller)
    baselineProfile(project(":baselineprofile"))

    testImplementation("junit:junit:4.13.2")
    // Writes the archives the tests read back.
    testImplementation(libs.commons.compress)
    testImplementation(libs.xz)
    // Makes the app bundles the tests convert, and the APKs to compare the results with.
    testImplementation(libs.bundletool)
    testImplementation(libs.aapt2.proto)
    testImplementation(libs.protobuf.java)
}

// Media3 brings Guava for Android, which lacks what bundletool needs. The unit tests run on a desktop JVM.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    resolutionStrategy.dependencySubstitution {
        substitute(module("com.google.guava:guava")).using(
            variant(module(libs.guava.get().toString())) {
                attributes {
                    attribute(
                        TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
                        objects.named(TargetJvmEnvironment.STANDARD_JVM),
                    )
                }
            },
        )
    }
}

/**
 * Builds libxfarchive for the machine running the JVM unit tests, from the same CMake project as
 * the app's, so the tests exercise the native readers. CMake comes from the SDK (installed by the
 * Android build) or the PATH; jni.h comes from the NDK, whose copy stands alone on any host.
 */
abstract class HostNativeBuild @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDir: DirectoryProperty

    @get:Internal
    abstract val sdkDir: DirectoryProperty

    @get:Input
    abstract val cmakeVersion: Property<String>

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val jniHeader: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun build() {
        val sdkCmake = sdkDir.get().asFile.resolve("cmake/${cmakeVersion.get()}/bin")
        val cmake = sdkCmake.resolve("cmake").takeIf { it.canExecute() }?.path ?: "cmake"
        val ninja = sdkCmake.resolve("ninja").takeIf { it.canExecute() }
        val work = temporaryDir
        val jniDir = work.resolve("jni").apply { mkdirs() }
        jniHeader.get().asFile.copyTo(jniDir.resolve("jni.h"), overwrite = true)
        val buildDir = work.resolve("build")
        exec.exec {
            commandLine(
                buildList {
                    add(cmake)
                    // --fresh: the cache remembers the host SDK path, which an Xcode update removes.
                    addAll(listOf("--fresh", "-S", sourceDir.get().asFile.path, "-B", buildDir.path))
                    if (ninja != null) addAll(listOf("-G", "Ninja", "-DCMAKE_MAKE_PROGRAM=${ninja.path}"))
                    add("-DCMAKE_BUILD_TYPE=Release")
                    add("-DXF_HOST_BUILD=ON")
                    add("-DXF_JNI_INCLUDE_DIRS=${jniDir.path}")
                },
            )
        }
        exec.exec { commandLine(cmake, "--build", buildDir.path) }
        val out = outputDir.get().asFile
        out.listFiles()?.forEach { it.delete() }
        buildDir.listFiles { f -> f.name.startsWith("libxfarchive.") }?.forEach {
            it.copyTo(out.resolve(it.name), overwrite = true)
        }
    }
}

val hostNativeDir = layout.buildDirectory.dir("intermediates/hostNative")
val buildHostNative = tasks.register<HostNativeBuild>("buildHostNative") {
    sourceDir.set(layout.projectDirectory.dir("src/main/cpp"))
    sdkDir.set(androidComponents.sdkComponents.sdkDirectory)
    cmakeVersion.set(CMAKE_VERSION)
    jniHeader.set(
        androidComponents.sdkComponents.ndkDirectory.map { ndk ->
            // One prebuilt toolchain per NDK: darwin-x86_64, linux-x86_64 or windows-x86_64.
            val host = ndk.asFile.resolve("toolchains/llvm/prebuilt").listFiles()!!.first { it.isDirectory }
            ndk.file("toolchains/llvm/prebuilt/${host.name}/sysroot/usr/include/jni.h")
        },
    )
    outputDir.set(hostNativeDir)
}

tasks.withType<Test>().configureEach {
    dependsOn(buildHostNative)
    val nativeDir = hostNativeDir
    inputs.dir(nativeDir)
    jvmArgumentProviders += CommandLineArgumentProvider {
        listOf(
            "-Djava.library.path=${nativeDir.get().asFile.absolutePath}",
            "--enable-native-access=ALL-UNNAMED",
        )
    }
    // The repository holding this module: the root of XFiles, or the xfiles/ folder when XFiles Pro
    // includes it. Tests read the module's own files and the Free shell's outputs from there.
    systemProperty("xfiles.repo", projectDir.parentFile.absolutePath)
    val sdkDir = rootProject.file("local.properties").takeIf { it.exists() }?.let { propertiesFile ->
        Properties().apply { propertiesFile.inputStream().use { load(it) } }.getProperty("sdk.dir")
    }?.takeIf { it.isNotBlank() }
        ?: System.getenv("ANDROID_HOME")?.takeIf { it.isNotBlank() }
        ?: System.getenv("ANDROID_SDK_ROOT")?.takeIf { it.isNotBlank() }
    sdkDir?.let { File(it, "build-tools").listFiles() }
        ?.sortedDescending()
        ?.flatMap { buildTools -> listOf("aapt2", "aapt2.exe").map { File(buildTools, it) } }
        ?.firstOrNull { it.isFile }
        ?.let { systemProperty("xfiles.aapt2", it.absolutePath) }
    // Real app bundles for RealBundlesTest, which is skipped without.
    inputs.property("xfiles.bundles", providers.environmentVariable("XFILES_BUNDLES").orElse(""))
    testLogging.showStandardStreams = true
}
