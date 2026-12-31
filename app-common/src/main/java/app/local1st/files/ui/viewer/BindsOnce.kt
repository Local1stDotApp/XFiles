package app.local1st.files.ui.viewer

import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import java.io.Closeable

/**
 * What Jetpack's PDF loader binds its rendering process with: one binding at a time, and none left
 * over.
 *
 * When that process ends, Android starts it again for the binding there is. Jetpack PDF
 * 1.0.0-beta01 may bind a second time meanwhile; the second binding then takes the place of the one
 * the document was opened through, and every page stays blank until the file is opened anew. It also
 * keeps the process of a file it couldn't open.
 */
internal class BindsOnce(context: Context) : ContextWrapper(context.applicationContext), Closeable {
    private val bound = mutableSetOf<ServiceConnection>()

    /** The loader binds with the application's context, so that has to be this one. */
    override fun getApplicationContext(): Context = this

    override fun bindService(service: Intent, conn: ServiceConnection, flags: Int): Boolean =
        synchronized(bound) {
            if (conn in bound) return true
            super.bindService(service, conn, flags).also { if (it) bound += conn }
        }

    override fun unbindService(conn: ServiceConnection) = synchronized(bound) {
        // Closing the document and closing this can both ask for it.
        if (bound.remove(conn)) super.unbindService(conn)
    }

    override fun close() = synchronized(bound) { bound.toList().forEach(::unbindService) }
}
