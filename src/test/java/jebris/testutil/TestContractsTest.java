package jebris.testutil;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import jebris.extension.commands.WorkspaceCatalog;
import jebris.util.Json;

/** Bundled fixtures are never substituted for a supplied shared source; compare their consumed fields. */
public final class TestContractsTest {
    static Map<String,Object> json(Path file) throws Exception { return Json.asMap(Json.parse(Files.readString(file))); }
    public static void main(String[] args) throws Exception {
        Path bundled = TestContracts.bundled(), actual = TestContracts.root();
        Map<String,Object> provenance = json(bundled.resolve("provenance.json"));
        if (!(provenance.get("commit") instanceof String sha) || !sha.matches("[a-f0-9]{40}")) throw new AssertionError("pinned provenance");
        if (WorkspaceCatalog.load(bundled.resolve("commands/catalog.json")).size() != 11) throw new AssertionError("eleven workspace commands consumed by the fixed adapter");
        Map<String,Object> snapshot = json(bundled.resolve("commands/catalog.json"));
        if (((List<?>) snapshot.get("commands")).size() != 15) throw new AssertionError("15-command standalone integration projection");
        Map<String,Object> source = json(actual.resolve("commands/catalog.json"));
        for (Object row : (List<?>)snapshot.get("commands")) {
            Map<String,Object> expected = Json.asMap(row);
            Map<String,Object> match = ((List<?>)source.get("commands")).stream().map(Json::asMap)
                    .filter(command -> expected.get("name").equals(command.get("name"))).findFirst().orElseThrow();
            for (String key : expected.keySet()) if (!expected.get(key).equals(match.get(key))) throw new AssertionError("shared catalog drift: " + key);
        }
        for (String fixture : List.of("command-io.schema.json", "fixtures/valid/opportunity/revision-1.json", "fixtures/valid/planning-kit/d26.json", "fixtures/valid/command-io/scrum-result.json")) {
            if (!json(bundled.resolve(fixture)).equals(json(actual.resolve(fixture)))) throw new AssertionError("shared fixture drift: " + fixture);
        }
        System.out.println("TestContractsTest passed (pinned standalone fixtures; shared-source parity=" + !bundled.equals(actual) + ")");
    }
}
