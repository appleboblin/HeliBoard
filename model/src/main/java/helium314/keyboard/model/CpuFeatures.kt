// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

/**
 * Runtime check that this CPU supports the instructions the arm64
 * liblatinime_model.so build uses: dot product and FP16.
 *
 * The check lives in its own small native library built for baseline arm64,
 * so it runs before liblatinime_model.so is loaded.
 */
internal object CpuFeatures {
    @Volatile
    private var libraryLoaded = false

    @Synchronized
    fun hasRequiredFeatures(): Boolean {
        if (!libraryLoaded) {
            System.loadLibrary("latinime_cpu_features")
            libraryLoaded = true
        }
        return nativeHasRequiredFeatures()
    }

    private external fun nativeHasRequiredFeatures(): Boolean
}
