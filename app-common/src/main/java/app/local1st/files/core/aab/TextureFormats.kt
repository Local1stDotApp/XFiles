package app.local1st.files.core.aab

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20

/** The texture compression formats of the device's graphics chip, by the names that app bundles use. */
internal object TextureFormats {

    /** Name to OpenGL extension, from the format a game would rather have to the one it would last. */
    private val EXTENSIONS = listOf(
        "astc" to "GL_KHR_texture_compression_astc_ldr",
        "pvrtc" to "GL_IMG_texture_compression_pvrtc",
        "s3tc" to "GL_EXT_texture_compression_s3tc",
        "dxt1" to "GL_EXT_texture_compression_dxt1",
        "latc" to "GL_EXT_texture_compression_latc",
        "atc" to "GL_AMD_compressed_ATC_texture",
        "3dc" to "GL_AMD_compressed_3DC_texture",
        "etc2" to "", // no extension, but a part of OpenGL ES 3.0
        "etc1" to "GL_OES_compressed_ETC1_RGB8_texture",
        "paletted" to "GL_OES_compressed_paletted_texture",
    )

    /** The supported ones, best first. [glVersion] is the version of OpenGL ES, 3.1 as 0x30001. */
    fun supported(glVersion: Int): List<String> {
        // Without an answer, what comes with the version is left.
        val extensions = runCatching { queryExtensions() }.getOrDefault(emptySet())
        return supported(glVersion, extensions)
    }

    internal fun supported(glVersion: Int, extensions: Set<String>): List<String> = EXTENSIONS
        .filter { (name, extension) -> if (name == "etc2") glVersion >= 0x30000 else extension in extensions }
        .map { it.first }

    /** Only a current context can be asked, so this makes one with a surface of a single pixel. */
    private fun queryExtensions(): Set<String> {
        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        // Not terminated afterwards: the display is one for the whole process, and the UI draws with it.
        check(EGL14.eglInitialize(display, version, 0, version, 1))
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE,
        )
        check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0)
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
        )
        try {
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
            return GLES20.glGetString(GLES20.GL_EXTENSIONS).orEmpty().split(' ').toSet()
        } finally {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
        }
    }
}
