package app.local1st.files.core.util

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalOpenRegistryTest {
    /**
     * Every Settings switch enables a component by class name. A name that is not declared in the
     * manifest makes PackageManager throw, which crashes a shell whose applicationId differs from
     * this library's namespace as soon as a switch is turned on.
     */
    @Test
    fun everyKind_namesAnAliasDeclaredInTheManifest() {
        val declared = declaredAliasClassNames()
        ExternalOpenKind.entries.forEach { kind ->
            val name = ExternalOpenRegistry.aliasClassName(kind)
            assertTrue("$name is not declared; declared: $declared", name in declared)
        }
    }

    private fun declaredAliasClassNames(): Set<String> {
        val manifest = File("src/main/AndroidManifest.xml")
        val document = DocumentBuilderFactory.newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(manifest)
        val aliases = document.getElementsByTagName("activity-alias")
        return (0 until aliases.length).map { index ->
            val name = aliases.item(index).attributes
                .getNamedItemNS(ANDROID_NS, "name").nodeValue
            // Relative names resolve against this library's namespace, whatever the shell's
            // applicationId is.
            if (name.startsWith(".")) "$NAMESPACE$name" else name
        }.toSet()
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val NAMESPACE = "app.local1st.files"
    }
}
