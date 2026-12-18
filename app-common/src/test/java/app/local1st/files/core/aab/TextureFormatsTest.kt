package app.local1st.files.core.aab

import org.junit.Assert.assertEquals
import org.junit.Test

class TextureFormatsTest {

    @Test
    fun theBestFormatComesFirst() {
        val extensions = setOf("GL_OES_compressed_ETC1_RGB8_texture", "GL_KHR_texture_compression_astc_ldr", "GL_OES_EGL_image")
        assertEquals(listOf("astc", "etc2", "etc1"), TextureFormats.supported(0x30002, extensions))
        assertEquals(listOf("astc", "etc1"), TextureFormats.supported(0x20000, extensions))
        assertEquals(listOf("etc2"), TextureFormats.supported(0x30000, emptySet()))
        assertEquals(emptyList<String>(), TextureFormats.supported(0x20000, emptySet()))
    }
}
