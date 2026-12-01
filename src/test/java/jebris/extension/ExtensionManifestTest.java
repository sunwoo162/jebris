package jebris.extension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jebris.util.Json;

public class ExtensionManifestTest {
    public static void main(String[] args) throws Exception {
        Path fixture = Path.of("extensions/devlog.json");
        String valid = Files.readString(fixture);
        ExtensionManifest manifest = ExtensionManifest.parse("devlog.json", valid);
        check(manifest.id().equals("devlog"), "loads a v1 manifest");

        Map<String, Object> original = Json.asMap(Json.parse(valid));
        for (String key : original.keySet()) {
            Map<String, Object> changed = Json.asMap(Json.parse(valid));
            changed.remove(key);
            rejects("devlog.json", Json.stringify(changed));
        }
        rejects("wrong.json", valid);
        rejects("devlog.json", "{not JSON}");
        rejectsEdit(valid, "schemaVersion", 2);
        rejectsEdit(valid, "version", "v1");
        rejectsEdit(valid, "displayName", 1);
        rejectsEdit(valid, "keywords", List.of("PR", "PR"));
        rejectsEdit(valid, "intents", List.of());
        rejectsEdit(valid, "intents", List.of("contains spaces"));
        rejectsEdit(valid, "permissions", List.of("project:*"));
        rejectsEdit(valid, "endpoint", "http://api.example.invalid/ext/devlog");
        rejectsEdit(valid, "endpoint", "https://");
        rejectsEdit(valid, "auth", "none");
        rejectsEdit(valid, "outputs", List.of("audio"));
        rejectsEdit(valid, "ai", Map.of("use", "summary_only"));
        rejectsEdit(valid, "ai", Map.of("use", "summary_only", "cacheKey", List.of()));
        rejectsEdit(valid, "ai", Map.of("use", "none", "extra", true));
        rejectsEdit(valid, "timeoutMs", 0);
        rejectsEdit(valid, "timeoutMs", 3001);
        rejectsEdit(valid, "timeoutMs", 100.5);
        rejectsEdit(valid, "unknown", true);

        Path directory = Files.createTempDirectory("jebris-extension-fixtures");
        try {
            Files.writeString(directory.resolve("devlog.json"), valid);
            Files.writeString(directory.resolve("wrong.json"), valid);
            Files.writeString(directory.resolve("bad.json"), "{");
            Files.writeString(directory.resolve("unrelated.txt"), "{");
            List<String> warnings = new ArrayList<>();
            check(ExtensionManifest.load(directory, warnings::add).stream().map(ExtensionManifest::id)
                            .toList().equals(List.of(manifest.id())),
                    "one bad file cannot disable another extension");
            check(warnings.size() == 2, "each rejected file produces one warning");
        } finally {
            try (var files = Files.list(directory)) {
                for (Path file : files.toList()) {
                    Files.delete(file);
                }
            }
            Files.delete(directory);
        }
        System.out.println("ExtensionManifestTest passed");
    }

    private static void rejectsEdit(String valid, String field, Object value) {
        Map<String, Object> changed = Json.asMap(Json.parse(valid));
        changed.put(field, value);
        rejects("devlog.json", Json.stringify(changed));
    }

    private static void rejects(String fileName, String json) {
        try {
            ExtensionManifest.parse(fileName, json);
            throw new AssertionError("accepted invalid " + fileName);
        } catch (IllegalArgumentException expected) {
            // Invalid data is handled by the directory loader.
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
