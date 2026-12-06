package app.local1st.files.ui.dialogs

import app.local1st.files.core.fs.DeleteDisposition
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeleteConfirmationTest {

    @Test
    fun aMoveToTheBinAsksOnlyWhenTheUserWantsItTo() {
        assertFalse(deleteAsksFirst(DeleteDisposition.TRASH, confirmRecycleBin = false))
        assertTrue(deleteAsksFirst(DeleteDisposition.TRASH, confirmRecycleBin = true))
    }

    @Test
    fun anythingDeletedForGoodAlwaysAsks() {
        for (confirmRecycleBin in listOf(false, true)) {
            assertTrue(deleteAsksFirst(DeleteDisposition.PERMANENT, confirmRecycleBin))
            // Part of the selection has no bin to go to.
            assertTrue(deleteAsksFirst(DeleteDisposition.MIXED, confirmRecycleBin))
        }
    }
}
