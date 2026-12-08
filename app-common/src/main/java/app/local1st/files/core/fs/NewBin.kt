package app.local1st.files.core.fs

import android.content.SharedPreferences

/**
 * A Recycle Bin a delete would create: its folder is not there yet, and the person has not
 * said yes to a bin in that place. Nothing is made until they do.
 *
 * [binId] names the bin folder. [folder] is where it would be made, in the person's words:
 * a storage volume's label. [itemIds] would go into it.
 */
data class NewBin(
    val binId: String,
    val folder: String,
    val itemIds: Set<String>,
)

/** Bins the person said yes to, or found already there. Kept across launches. */
interface BinAnswers {
    fun agreed(binId: String): Boolean
    fun agree(binId: String)

    /** Kept for this run only: tests, and stores without preferences. */
    class InMemory : BinAnswers {
        private val ids = HashSet<String>()
        override fun agreed(binId: String): Boolean = synchronized(ids) { binId in ids }
        override fun agree(binId: String) {
            synchronized(ids) { ids += binId }
        }
    }
}

/** [BinAnswers] in shared preferences, under [key]. */
class PrefsBinAnswers(private val prefs: SharedPreferences, private val key: String = "agreed_bins") : BinAnswers {
    private val ids = HashSet<String>(prefs.getStringSet(key, null).orEmpty())

    override fun agreed(binId: String): Boolean = synchronized(ids) { binId in ids }

    override fun agree(binId: String) {
        val saved = synchronized(ids) { if (ids.add(binId)) HashSet(ids) else null } ?: return
        prefs.edit().putStringSet(key, saved).apply()
    }

    /** Forgets every answer: acceptance walks start from none. */
    fun forget() {
        synchronized(ids) { ids.clear() }
        prefs.edit().remove(key).apply()
    }
}
