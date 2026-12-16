// SPDX-License-Identifier: GPL-3.0-only
package heliboard.manifest;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class EnglishModelManifestTest {
    private static final String MODEL_HASH = "588f4caadd6c77a9c82887d7d36de81321c6cf174719a0d94fd550ff7a17c45c";
    private static final String F32_HASH = "8a3256c3ae6467f0e4b94544826a7c5cc7e06a80d9e21bb7fc36c60aad1005b0";
    private static final String JSON_HASH = "9e1dfeaf3a71b316d1152b69da0153b4fc734869630f34bf8fe9a388cc613d78";

    private static String manifest(String runLine, String files) {
        return "# test manifest\n" + runLine + "\n" + files;
    }

    private static String validFiles() {
        return "model-q6_k.gguf=" + MODEL_HASH + "\n"
                + "letter-embeddings.f32=" + F32_HASH + "\n"
                + "letter-embeddings.json=" + JSON_HASH + "\n";
    }

    @Test
    public void parsesValidManifest() {
        EnglishModelManifest manifest = EnglishModelManifest.parse(
                manifest("run=full-6h", validFiles())
        );
        assertEquals("full-6h", manifest.run);
        assertEquals(3, manifest.sha256.size());
        assertEquals(MODEL_HASH, manifest.sha256.get("model-q6_k.gguf"));
    }

    @Test
    public void rejectsDuplicateRunLine() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> EnglishModelManifest.parse(
                        manifest("run=full-6h\nrun=other", validFiles())
                )
        );
        assertTrue(error.getMessage().contains("duplicate run"));
    }

    @Test
    public void rejectsDuplicateFileLine() {
        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> EnglishModelManifest.parse(
                        manifest("run=full-6h", validFiles() + "model-q6_k.gguf=" + MODEL_HASH + "\n")
                )
        );
        assertTrue(error.getMessage().contains("duplicate English model file"));
    }

    @Test
    public void rejectsInvalidSha256() {
        assertThrows(
                IllegalArgumentException.class,
                () -> EnglishModelManifest.parse(
                        manifest("run=full-6h", "model-q6_k.gguf=not-a-hash\n" + validFiles())
                )
        );
    }
}
