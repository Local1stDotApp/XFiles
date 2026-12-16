import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // App target for :baselineprofile; the profile itself is recorded into :app-common.
    alias(libs.plugins.androidx.baselineprofile)
}

// The Free app, app.local1st.files: a shell around :app-common with no INTERNET permission.
//
// versionName and versionCode are human-set in version.properties, so building a release tag
// reproduces that release's versionCode — which is how F-Droid builds it. CI passes -PbuildNumber
// for the rolling prerelease builds in between (see .github/workflows/release.yml). The file is
// read beside this module, so the build stays right when XFiles Pro includes this repository.
val versionProperties = Properties().apply {
    file("../version.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}
val appVersionName = versionProperties.getProperty("versionName", "1.0")
val appBuildNumber = (project.findProperty("buildNumber") as String?)?.toIntOrNull()
    ?: versionProperties.getProperty("versionCode")?.toIntOrNull()
    ?: 1

// Release signing comes from env (CI injects it from GitHub secrets). Absent locally → unsigned.
val ciKeystore: String? = System.getenv("XFILES_KEYSTORE")

android {
    namespace = "app.local1st.files.free"
    compileSdk = 37
    compileSdkMinor = 2
    // Strips the debug symbols of :app-common's libxfarchive when packaging; F-Droid's recipe pins
    // the same NDK.
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "app.local1st.files"
        minSdk = 26
        targetSdk = 37
        versionCode = appBuildNumber
        versionName = appVersionName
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

    signingConfigs {
        if (ciKeystore != null) {
            create("release") {
                storeFile = file(ciKeystore)
                storePassword = System.getenv("XFILES_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("XFILES_KEY_ALIAS")
                keyPassword = System.getenv("XFILES_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // They keep what PlayerView looks up by reflection, and the app has a view of its own.
            optimization { keepRules { ignoreFrom("androidx.media3:media3-ui") } }
            if (ciKeystore != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Generate Android 13+ "App language" settings from the locales that this app ships.
    androidResources {
        generateLocaleConfig = true
        localeFilters += listOf(
            "en", "ar", "de", "es", "fr", "hi", "in", "it", "ja", "ko",
            "nl", "pl", "pt-rBR", "ru", "tr", "vi", "zh-rCN", "zh-rTW",
        )
    }

    // Google Play reads the list of dependencies from the bundle. In an APK it is a block beside the
    // signature, encrypted for Google, which nobody else can read.
    dependenciesInfo {
        includeInApk = false
    }

    packaging {
        // Only DataStore's multi-process mode loads it, which the app doesn't use.
        jniLibs.excludes += "**/libdatastore_shared_counter.so"
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1,LICENSE.md}"
            // Payloads no code can read — resource shrinking only covers res/, so these ride
            // along dead: ARSCLib's bundled framework tables (we drive its chunk classes
            // directly, never its decoder), the API-level database belonging to the R8
            // internals the vendored bundletool drops, bundletool's AndroidX migration map,
            // and the .proto sources that protobuf and bundletool ship for reference — the
            // runtime reads descriptors compiled into the generated classes instead.
            excludes += listOf(
                "/frameworks/**",
                "/api_database/**",
                "/shadow/bundletool/com/android/support/migrateToAndroidx/**",
                "**/*.proto",
                "/*.proto",
                // Kotlin's declarations for kotlin-reflect, which the app doesn't ship.
                "**/*.kotlin_builtins",
                // The coroutine debugger's agent, for desktop JVMs.
                "/DebugProbesKt.bin",
                // Versions of vendored libraries, for tools.
                "/arsclib.properties",
                "/shadow/bundletool/com/android/version.properties",
                // Pictures for archived apps, which AabConverter never builds.
                "/com/android/tools/build/bundletool/archive/**",
                // Seven copies of the Apache licence. The one under androidx/annotation stays, and so
                // does protobuf's own licence.
                "/META-INF/androidx/{collection,lifecycle}/**/LICENSE.txt",
                "/META-INF/androidx/datastore/datastore-{core-okio,preferences-proto}/LICENSE.txt",
            )
        }
    }
}

androidComponents {
    // GitHub and F-Droid ship one APK with libxfarchive for four ABIs; compressed, they cost
    // half as much to download. Installing extracts just the device's own ABI.
    onVariants { variant ->
        variant.packaging.jniLibs.useLegacyPackaging.set(true)
    }
    // Names and versions of the AndroidX libraries. Android Studio's Layout Inspector needs them in a
    // debug build.
    onVariants(selector().withBuildType("release")) { variant ->
        variant.packaging.resources.excludes.add("/META-INF/*.version")
    }
}

dependencies {
    implementation(project(":app-common"))
}
