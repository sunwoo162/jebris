package jebris.extension;

import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class ExtensionAccountLinksTest {
    public static void main(String[] args) throws Exception {
        var fixture = Files.createTempFile("jebris-extension-links", ".txt");
        try {
            List<String> warnings = new ArrayList<>();
            Files.writeString(fixture, "42=usr_synthetic-link\n11=usr_fixture-2\n");
            check(ExtensionAccountLinks.load(fixture, warnings::add)
                    .equals(Map.of(42L, "usr_synthetic-link", 11L, "usr_fixture-2")), "load explicit link");
            check(warnings.isEmpty(), "valid links do not log");
            for (String invalid : List.of(
                    "42=usr_synthetic-link\n11=person@example.invalid\n",
                    "42=usr_shared-synthetic\n11=usr_shared-synthetic\n",
                    "42=usr_\n11=usr_shared-synthetic\n",
                    "42=usr_synthetic-first\n42=usr_synthetic-second\n",
                    "042=usr_synthetic-link\n", "5=true\n", "0=usr_synthetic-link\n")) {
                Files.writeString(fixture, invalid);
                warnings.clear();
                check(ExtensionAccountLinks.load(fixture, warnings::add).isEmpty(), "invalid config is disabled");
                check(warnings.size() == 1 && !warnings.get(0).contains("synthetic"), "log no account data");
            }
        } finally {
            Files.delete(fixture);
        }
        System.out.println("ExtensionAccountLinksTest passed");
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
