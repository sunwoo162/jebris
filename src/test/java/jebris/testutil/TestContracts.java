package jebris.testutil;

import java.nio.file.Files;
import java.nio.file.Path;

/** Test-only contract source. Explicit integration paths fail closed; standalone CI uses pinned snapshots. */
public final class TestContracts {
    private TestContracts() {}
    public static Path bundled() { return Path.of("src/test/resources/contracts/v1"); }
    public static Path root() {
        String configured = System.getenv("JEBRIS_CONTRACTS_DIR");
        Path root = configured == null ? bundled() : Path.of(configured);
        if (!Files.isDirectory(root)) throw new AssertionError("Test contract directory is unavailable");
        return root;
    }
}
