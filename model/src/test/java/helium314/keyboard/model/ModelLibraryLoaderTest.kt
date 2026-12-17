// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ModelLibraryLoaderTest {
    private fun loader(
        cpuCheck: () -> Boolean,
        events: MutableList<String>,
        hostPath: String? = null,
    ) = ModelLibraryLoader(
        hasRequiredCpuFeatures = cpuCheck,
        loadNamedLibrary = { events += "load:$it" },
        loadHostLibrary = { events += "host:$it" },
        hostLibraryPath = { hostPath },
    )

    @Test fun cpuCheckResultIsUsedBeforeModelLibraryLoad() {
        val events = mutableListOf<String>()
        val loader = loader(
            cpuCheck = {
                events += "check"
                true
            },
            events = events,
        )

        loader.load()

        assertEquals(listOf("check", "load:latinime_model"), events)
        loader.load()
        assertEquals(
            listOf("check", "load:latinime_model"),
            events,
            "the model library was loaded more than once",
        )
    }

    @Test fun noDotprodFallsBackWithoutLoadingModelLibrary() {
        val original = NativeLibrary.loader
        var loads = 0
        NativeLibrary.loader = ModelLibraryLoader(
            hasRequiredCpuFeatures = { false },
            loadNamedLibrary = { loads++ },
            loadHostLibrary = { loads++ },
            hostLibraryPath = { null },
        )
        try {
            assertFailsWith<UnsatisfiedLinkError> {
                EnglishModel("/nonexistent/model-q6_k.gguf")
            }
            assertEquals(0, loads, "the model library was loaded without dotprod/fp16")
        } finally {
            NativeLibrary.loader = original
        }
    }

    @Test fun explicitHostLibrarySkipsCpuCheck() {
        val events = mutableListOf<String>()
        val loader = loader(
            cpuCheck = { error("a host library must not run the Android CPU check") },
            events = events,
            hostPath = "/tmp/liblatinime_model.so",
        )

        loader.load()

        assertEquals(listOf("host:/tmp/liblatinime_model.so"), events)
    }
}
