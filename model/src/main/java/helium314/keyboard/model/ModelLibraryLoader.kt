// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

/**
 * Loads the model library once, checking the CPU supports the instructions its
 * arm64 build was compiled for before calling
 * System.loadLibrary("latinime_model").
 *
 * Host tests set an explicit library path, which is loaded directly without the
 * Android CPU check.
 */
internal class ModelLibraryLoader(
    private val hasRequiredCpuFeatures: () -> Boolean,
    private val loadNamedLibrary: (String) -> Unit,
    private val loadHostLibrary: (String) -> Unit,
    private val hostLibraryPath: () -> String? = {
        System.getProperty(HOST_LIBRARY_PROPERTY) ?: System.getenv(HOST_LIBRARY_ENV)
    },
) {
    private var loaded = false

    @Synchronized
    fun load() {
        if (loaded) return
        val explicit = hostLibraryPath()
        if (explicit.isNullOrBlank()) {
            if (!hasRequiredCpuFeatures()) {
                throw UnsatisfiedLinkError(
                    "this CPU lacks the dot product or FP16 instructions required by lib$MODEL_LIBRARY"
                )
            }
            loadNamedLibrary(MODEL_LIBRARY)
        } else {
            loadHostLibrary(explicit)
        }
        loaded = true
    }

    companion object {
        const val MODEL_LIBRARY = "latinime_model"
        const val HOST_LIBRARY_PROPERTY = "englishModel.hostLibrary"
        const val HOST_LIBRARY_ENV = "ENGLISH_MODEL_HOST_LIBRARY"
    }
}
