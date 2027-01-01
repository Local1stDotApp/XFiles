package app.local1st.files.core.prefs

/** One line for each extension that opens in another app, which is a flattened component name. */
internal fun encodeOpenWith(apps: Map<String, String>): Set<String> =
    apps.mapTo(LinkedHashSet()) { (extension, app) -> "$app:$extension" }

/** The choices [encodeOpenWith] wrote, by extension. One that cannot be read is left out. */
internal fun decodeOpenWith(saved: Set<String>?): Map<String, String> =
    saved.orEmpty().mapNotNull { line ->
        val (app, extension) = line.split(':', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        if ('/' !in app || extension.isEmpty()) null else extension to app
    }.toMap()
