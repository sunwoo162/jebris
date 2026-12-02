package jebris.extension.opportunity;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

import jebris.extension.ExtensionRouter;
import jebris.extension.ExtensionTransport;
import jebris.util.Json;

/**
 * P2-C2 production wiring: public HTTPS transport factory and OpportunityExtensionClient.fromEnvironment.
 * Every case fails closed before any socket is opened (no CAREERON_API, plain http, or no token).
 */
public class InboxTransportWiringTest {
    private static final long MEMBER = 52;

    public static void main(String[] args) throws Exception {
        // Transport: unconfigured or unsafe backends fail immediately without sending.
        var manifest = SyntheticV1.manifest();
        for (Map<String, String> env : List.of(Map.<String, String>of(),
                Map.of("CAREERON_API", "http://backend.example.invalid/v1", "JEBRIS_EXTENSION_TOKEN_OPPORTUNITY", "t"),
                Map.of("CAREERON_API", "https://backend.example.invalid/v1"))) {
            ExtensionRouter.Transport transport = ExtensionTransport.production(env::get);
            var future = transport.send(manifest, "{}");
            check(future.isCompletedExceptionally(), "fails closed for " + env.keySet());
            try {
                future.get();
                throw new AssertionError("must not succeed");
            } catch (ExecutionException expected) {
                check(expected.getCause() instanceof IllegalStateException, "unconfigured error");
            }
        }

        Path dir = Files.createTempDirectory("jebris-p2c2-wiring");
        Path links = dir.resolve("links.txt");
        try {
            Files.writeString(links, MEMBER + "=usr_fixture-52\n");
            check("usr_fixture-52".equals(ExtensionTransport.linkedUserRefs(
                    Map.of("JEBRIS_EXTENSION_USER_REFS_FILE", links.toString())::get).apply(MEMBER)), "linked ref");
            check(ExtensionTransport.linkedUserRefs(Map.<String, String>of()::get).apply(MEMBER) == null,
                    "no links file links nobody");

            // Client: disabled by default, even with a manifest present.
            Map<String, Object> m = SyntheticV1.parse(Files.readString(Path.of("extensions/devlog.json")));
            m.put("id", "opportunity");
            m.put("intents", List.of("opportunity.list", "opportunity.get"));
            m.put("endpoint", "${CAREERON_API}/ext/opportunity");
            Files.writeString(dir.resolve("opportunity.json"), Json.stringify(m));
            Map<String, String> env = new HashMap<>();
            env.put("JEBRIS_EXTENSION_DIR", dir.toString());
            env.put("JEBRIS_EXTENSION_USER_REFS_FILE", links.toString());
            check(!OpportunityExtensionClient.fromEnvironment(env::get).enabled(), "off without the inbox flag");

            env.put("JEBRIS_OPPORTUNITY_INBOX_ENABLED", "true");
            var client = OpportunityExtensionClient.fromEnvironment(env::get);
            check(client.enabled(), "flag + manifest enables the real transport");
            unavailable(() -> client.list(MEMBER, null), "no CAREERON_API: unavailable, nothing sent");
            env.put("CAREERON_API", "https://backend.example.invalid/v1");
            unavailable(() -> OpportunityExtensionClient.fromEnvironment(env::get).list(MEMBER, null),
                    "no extension token: unavailable, nothing sent");
            unavailable(() -> OpportunityExtensionClient.fromEnvironment(env::get).list(53, null),
                    "unlinked member");

            // The inbox keeps working on stored data when the backend is unavailable.
            var dao = new InMemoryNotificationDAO();
            var inbox = new OpportunityInbox(dao, client, OpportunityPreferences.NONE);
            var result = inbox.sync(MEMBER, java.time.Instant.parse("2026-12-02T00:00:00Z"));
            check(!result.available() && result.received() == 0, "sync reports unavailable instead of throwing");
            check(inbox.list(MEMBER, false, 10).isEmpty() && inbox.unreadCount(MEMBER) == 0, "stored list still reads");
        } finally {
            Files.deleteIfExists(dir.resolve("opportunity.json"));
            Files.deleteIfExists(links);
            Files.delete(dir);
        }
        System.out.println("InboxTransportWiringTest passed");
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

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
