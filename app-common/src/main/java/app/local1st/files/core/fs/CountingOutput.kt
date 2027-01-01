package app.local1st.files.core.fs

import java.io.FilterOutputStream
import java.io.OutputStream

/** Tells [onWritten] how many bytes went out so far, after each write. What that throws stops the writing. */
internal class CountingOutput(out: OutputStream, private val onWritten: (Long) -> Unit) : FilterOutputStream(out) {

    private var written = 0L

    override fun write(b: Int) {
        out.write(b)
        onWritten(++written)
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        written += len
        onWritten(written)
    }
}
