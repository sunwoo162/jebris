package jebris.extension.opportunity;

import static jebris.extension.opportunity.SyntheticV1.deadline;
import static jebris.extension.opportunity.SyntheticV1.opportunity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import jebris.extension.ExtensionRouter;
import jebris.util.Json;

public class OpportunityExtensionClientTest {
    private static final long MEMBER = 52;

    public static void main(String[] args) throws Exception {
        List<String> bodies = new ArrayList<>();
        List<String> responses = new ArrayList<>();
        ExtensionRouter.Transport stub = (manifest, body) -> {
            check("opportunity".equals(manifest.id()), "sends with the opportunity manifest");
            bodies.add(body);
            return CompletableFuture.completedFuture(responses.remove(0));
        };
        var client = new OpportunityExtensionClient(SyntheticV1.manifest(),
                id -> id == MEMBER ? "usr_fixture-52" : null, stub);
        check(client.enabled(), "explicit manifest enables the client");

        var valid = opportunity("OPP-1", 1, "open", "합성 공고",
                deadline("DL-app", "application", "2026-12-20", null, 1));
        var invalid = opportunity("OPP-2", 1, "open", "합성 공고",
                deadline("DL-app", "application", "2026-12-20", "2026-12-20T18:00:00", 1));
        responses.add(SyntheticV1.response("opportunity.list", List.of(valid, invalid, SyntheticV1.tombstone("OPP-3", 2))));
        var batch = client.list(MEMBER, Instant.parse("2026-12-01T00:00:00Z"));
        check(batch.items().size() == 2 && batch.rejected() == 1, "invalid items are skipped and counted");
        check(batch.items().get(0).id().equals("OPP-1") && batch.items().get(1).id().equals("OPP-3"), "order kept");

        Map<String, Object> request = SyntheticV1.parse(bodies.get(0));
        check(request.keySet().equals(Set.of("schemaVersion", "intent", "userRef", "slots", "locale", "outputs")),
                "request carries only the P2-B extension envelope");
        check("usr_fixture-52".equals(request.get("userRef")), "opaque userRef");
        check("opportunity.list".equals(request.get("intent")), "list intent");
        check(Map.of("updatedSince", "2026-12-01T00:00:00Z").equals(request.get("slots")), "only the filter slot");
        check(!bodies.get(0).replace("usr_fixture-52", "").contains("52") && !bodies.get(0).contains("member"),
                "no member id or member field leaves Jebris");

        responses.add(SyntheticV1.response("opportunity.get", List.of(opportunity("OPP-1", 2, "open", "합성 공고"))));
        var one = client.get(MEMBER, "OPP-1", 2);
        check(one.revision() == 2, "get returns the requested revision");
        check(Map.of("opportunityId", "OPP-1", "revision", 2L).equals(SyntheticV1.parse(bodies.get(1)).get("slots")),
                "get slots");

        int calls = bodies.size();
        unavailable(() -> client.list(53, null), "unlinked member");
        check(bodies.size() == calls, "an unlinked member never reaches the transport");

        responses.add(SyntheticV1.response("opportunity.get", List.of(opportunity("OPP-1", 3, "open", "합성 공고"))));
        unavailable(() -> client.get(MEMBER, "OPP-1", 2), "different revision");
        responses.add(SyntheticV1.response("opportunity.get", List.of(opportunity("OPP-9", 2, "open", "합성 공고"))));
        unavailable(() -> client.get(MEMBER, "OPP-1", 2), "different opportunity");
        responses.add(SyntheticV1.response("opportunity.get", List.of()));
        unavailable(() -> client.get(MEMBER, "OPP-1", 2), "no item");
        responses.add(SyntheticV1.response("opportunity.get", List.of(valid)));
        unavailable(() -> client.list(MEMBER, null), "intent echo mismatch");
        responses.add("{\"schemaVersion\":2,\"intent\":\"opportunity.list\",\"data\":{\"items\":[]}}");
        unavailable(() -> client.list(MEMBER, null), "schemaVersion");
        responses.add("{\"schemaVersion\":1,\"intent\":\"opportunity.list\"}");
        unavailable(() -> client.list(MEMBER, null), "missing data");
        responses.add("not json");
        unavailable(() -> client.list(MEMBER, null), "malformed body");
        responses.add(SyntheticV1.response("opportunity.list", Collections.nCopies(201, valid)));
        unavailable(() -> client.list(MEMBER, null), "too many items");

        var failing = new OpportunityExtensionClient(SyntheticV1.manifest(), id -> "usr_fixture-52",
                (manifest, body) -> CompletableFuture.failedFuture(new IllegalStateException("HTTP 503")));
        unavailable(() -> failing.list(MEMBER, null), "transport failure");
        var pending = new CompletableFuture<String>();
        var slow = new OpportunityExtensionClient(SyntheticV1.manifest(20, "opportunity.list"),
                id -> "usr_fixture-52", (manifest, body) -> pending);
        unavailable(() -> slow.list(MEMBER, null), "timeout");
        check(pending.isCancelled(), "timeout cancels the exchange");
        unavailable(() -> slow.get(MEMBER, "OPP-1", 1), "intent not declared by the manifest");
        var badRef = new OpportunityExtensionClient(SyntheticV1.manifest(), id -> "member-52", stub);
        unavailable(() -> badRef.list(MEMBER, null), "malformed userRef");

        // Default disabled
        ExtensionRouter.Transport forbidden = (manifest, body) -> {
            throw new AssertionError("disabled client must not call the transport");
        };
        unavailable(() -> OpportunityExtensionClient.disabled().list(MEMBER, null), "disabled");
        var off = OpportunityExtensionClient.configured(Map.<String, String>of()::get, id -> "usr_fixture-52", forbidden);
        check(!off.enabled(), "disabled without JEBRIS_OPPORTUNITY_INBOX_ENABLED");
        unavailable(() -> off.list(MEMBER, null), "disabled by default");

        Path dir = Files.createTempDirectory("jebris-opportunity-manifest");
        try {
            var missing = OpportunityExtensionClient.configured(Map.of("JEBRIS_OPPORTUNITY_INBOX_ENABLED", "true",
                    "JEBRIS_EXTENSION_DIR", dir.toString())::get, id -> "usr_fixture-52", forbidden);
            check(!missing.enabled(), "enabled flag without a manifest stays disabled");
            Map<String, Object> manifest = SyntheticV1.parse(Files.readString(Path.of("extensions/devlog.json")));
            manifest.put("id", "opportunity");
            manifest.put("intents", List.of("opportunity.list", "opportunity.get"));
            manifest.put("endpoint", "${CAREERON_API}/ext/opportunity");
            Files.writeString(dir.resolve("opportunity.json"), Json.stringify(manifest));
            var on = OpportunityExtensionClient.configured(Map.of("JEBRIS_OPPORTUNITY_INBOX_ENABLED", "true",
                    "JEBRIS_EXTENSION_DIR", dir.toString())::get, id -> "usr_fixture-52", forbidden);
            check(on.enabled(), "flag plus valid manifest enables");
            var noTransport = OpportunityExtensionClient.configured(Map.of("JEBRIS_OPPORTUNITY_INBOX_ENABLED", "true",
                    "JEBRIS_EXTENSION_DIR", dir.toString())::get, id -> "usr_fixture-52", null);
            check(!noTransport.enabled(), "no transport stays disabled");
        } finally {
            Files.deleteIfExists(dir.resolve("opportunity.json"));
            Files.delete(dir);
        }
        System.out.println("OpportunityExtensionClientTest passed");
    }

    private interface Call {
        void run() throws Exception;
    }

    private static void unavailable(Call call, String reason) throws Exception {
        try {
            call.run();
        } catch (OpportunityUnavailableException expected) {
            return;
        }
        throw new AssertionError("Expected unavailable: " + reason);
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
