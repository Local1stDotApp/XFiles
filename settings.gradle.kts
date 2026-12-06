pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "XFiles"
// The shared core (fs, ops, archives, viewers, UI), which XFiles Pro also builds on.
include(":app-common")
// The Free app: app.local1st.files, no INTERNET.
include(":app")
include(":baselineprofile")
include(":vendor:bundletool-shaded")
