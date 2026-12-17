// SPDX-License-Identifier: GPL-3.0-only
package heliboard.manifest;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The build-time English model manifest: the run and the sha256 of each model
 * file. Mirrors the app's runtime parser, including rejecting duplicate run
 * lines and duplicate files.
 */
public final class EnglishModelManifest {
    public static final String RUN_KEY = "run";
    public static final Set<String> REQUIRED_FILES = Collections.unmodifiableSet(
            new LinkedHashSet<>(Arrays.asList(
                    "model-q6_k.gguf",
                    "letter-embeddings.f32",
                    "letter-embeddings.json"
            ))
    );
    private static final Pattern SHA256 = Pattern.compile("[0-9a-fA-F]{64}");

    public final String run;
    public final Map<String, String> sha256;

    private EnglishModelManifest(String run, Map<String, String> sha256) {
        this.run = run;
        this.sha256 = Collections.unmodifiableMap(sha256);
    }

    public static EnglishModelManifest parse(String text) {
        String run = null;
        Map<String, String> hashes = new LinkedHashMap<>();
        for (String rawLine : text.split("\\r?\\n", -1)) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            int separator = line.indexOf('=');
            if (separator <= 0) {
                throw new IllegalArgumentException("invalid English model manifest line: " + rawLine);
            }
            String key = line.substring(0, separator).trim();
            String value = line.substring(separator + 1).trim();
            if (RUN_KEY.equals(key)) {
                if (run != null) {
                    throw new IllegalArgumentException("duplicate run in English model manifest");
                }
                run = value;
            } else {
                if (key.isEmpty() || !new File(key).getName().equals(key)) {
                    throw new IllegalArgumentException("invalid English model file name in manifest");
                }
                if (hashes.containsKey(key)) {
                    throw new IllegalArgumentException("duplicate English model file " + key + " in manifest");
                }
                if (!SHA256.matcher(value).matches()) {
                    throw new IllegalArgumentException("invalid sha256 for " + key + " in English model manifest");
                }
                hashes.put(key, value.toLowerCase(Locale.ROOT));
            }
        }
        if (run == null || run.trim().isEmpty()) {
            throw new IllegalArgumentException("English model manifest has no run");
        }
        Set<String> missing = new LinkedHashSet<>(REQUIRED_FILES);
        missing.removeAll(hashes.keySet());
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("English model manifest is missing " + missing);
        }
        return new EnglishModelManifest(run, hashes);
    }
}
