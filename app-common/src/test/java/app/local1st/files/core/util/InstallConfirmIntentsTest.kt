package app.local1st.files.core.util

import android.content.pm.ApplicationInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InstallConfirmIntentsTest {

    private val us = "app.local1st.files"
    private val installer = "com.google.android.packageinstaller"

    @Test
    fun trustedTarget_acceptsSystemInstaller() {
        assertTrue(
            InstallConfirmIntents.trustedTarget(installer, us, ApplicationInfo.FLAG_SYSTEM),
        )
    }

    @Test
    fun trustedTarget_rejectsOwnPackageEvenIfSystem() {
        assertFalse(
            InstallConfirmIntents.trustedTarget(us, us, ApplicationInfo.FLAG_SYSTEM),
        )
    }

    @Test
    fun trustedTarget_rejectsNonSystemPackage() {
        assertFalse(InstallConfirmIntents.trustedTarget("com.evil.app", us, 0))
    }

    @Test
    fun trustedTarget_rejectsMissingPackage() {
        assertFalse(InstallConfirmIntents.trustedTarget(null, us, ApplicationInfo.FLAG_SYSTEM))
        assertFalse(InstallConfirmIntents.trustedTarget("", us, ApplicationInfo.FLAG_SYSTEM))
    }

    @Test
    fun uriGrantFlags_coverAllGrantBits() {
        val grants = InstallConfirmIntents.URI_GRANT_FLAGS
        assertTrue(grants and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertTrue(grants and android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        assertTrue(grants and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
        assertTrue(grants and android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION != 0)
        assertTrue(grants and android.content.Intent.FLAG_ACTIVITY_NEW_TASK == 0)
    }
}
