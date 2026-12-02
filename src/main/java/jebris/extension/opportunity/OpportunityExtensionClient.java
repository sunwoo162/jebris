package jebris.extension.opportunity;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.regex.Pattern;

import jebris.extension.ExtensionManifest;
import jebris.extension.ExtensionRouter;
import jebris.extension.ExtensionTransport;
import jebris.util.Json;

/**
 * Reads v1 opportunities through the "opportunity" extension (POST /v1/ext/opportunity).
 *
 * <p>Uses the P2-B model: the request carries only the backend-provisioned opaque userRef
 * (never the Jebris member id, name or profile) and is sent through an
 * {@link ExtensionRouter.Transport}, which pins the endpoint and adds the per-extension token.
 * Disabled unless JEBRIS_OPPORTUNITY_INBOX_ENABLED=true and a valid opportunity.json manifest exists.
 *
 * <p>Request: {schemaVersion:1, intent, userRef, slots, locale:"ko-KR", outputs}.
 * Response: {schemaVersion:1, intent, data:{items:[v1 opportunity...]}}. Invalid items are skipped
 * and counted; an invalid envelope makes the whole call unavailable.
 */
public final class OpportunityExtensionClient {
    public static final String EXTENSION_ID = "opportunity";
    public static final String LIST_INTENT = "opportunity.list";
    public static final String GET_INTENT = "opportunity.get";
    static final int MAX_ITEMS = 200;
    private static final System.Logger LOG = System.getLogger(OpportunityExtensionClient.class.getName());
    private static final Pattern USER_REF = Pattern.compile("usr_[A-Za-z0-9_-]{4,76}");

    private final ExtensionManifest manifest;
    private final LongFunction<String> userRefs;
    private final ExtensionRouter.Transport transport;

    public OpportunityExtensionClient(ExtensionManifest manifest, LongFunction<String> userRefs,
                                      ExtensionRouter.Transport transport) {
        if (manifest != null && !EXTENSION_ID.equals(manifest.id())) {
            throw new IllegalArgumentException("Not the opportunity extension manifest");
        }
        this.manifest = manifest;
        this.userRefs = userRefs;
        this.transport = transport;
    }

    public static OpportunityExtensionClient disabled() {
        return new OpportunityExtensionClient(null, id -> null, null);
    }

    /**
     * Production wiring (P2-C2): the real HTTPS {@link ExtensionTransport} and the account-link file from the
     * process environment. Still disabled by default: without JEBRIS_OPPORTUNITY_INBOX_ENABLED=true and a
     * valid manifest no request is built, and without CAREERON_API or the extension token nothing is sent.
     */
    public static OpportunityExtensionClient fromEnvironment() {
        return fromEnvironment(System::getenv);
    }

    static OpportunityExtensionClient fromEnvironment(Function<String, String> env) {
        if (!"true".equalsIgnoreCase(env.apply("JEBRIS_OPPORTUNITY_INBOX_ENABLED"))) {
            return disabled();
        }
        return configured(env, ExtensionTransport.linkedUserRefs(env), ExtensionTransport.production(env));
    }

    /**
     * Enabled only with JEBRIS_OPPORTUNITY_INBOX_ENABLED=true and a valid
     * JEBRIS_EXTENSION_DIR/opportunity.json (default directory "extensions").
     */
    public static OpportunityExtensionClient configured(Function<String, String> env, LongFunction<String> userRefs,
                                                        ExtensionRouter.Transport transport) {
        if (!"true".equalsIgnoreCase(env.apply("JEBRIS_OPPORTUNITY_INBOX_ENABLED")) || transport == null) {
            return disabled();
        }
        String directory = env.apply("JEBRIS_EXTENSION_DIR");
        try {
            Path file = Path.of(directory == null ? "extensions" : directory, EXTENSION_ID + ".json");
            return new OpportunityExtensionClient(
                    ExtensionManifest.parse(EXTENSION_ID + ".json", Files.readString(file)), userRefs, transport);
        } catch (IOException | SecurityException | IllegalArgumentException e) {
            LOG.log(System.Logger.Level.WARNING, "공고 확장 manifest를 읽지 못해 알림함 동기화를 끕니다.");
            return disabled();
        }
    }

    public boolean enabled() {
        return manifest != null;
    }

    /** Opportunities for this member's linked account, optionally only those updated since an instant. */
    public Batch list(long memberId, Instant updatedSince) throws OpportunityUnavailableException {
        Map<String, Object> slots = new LinkedHashMap<>();
        if (updatedSince != null) {
            slots.put("updatedSince", updatedSince.toString());
        }
        return call(memberId, LIST_INTENT, slots);
    }

    /** Exactly the requested revision; anything else is unavailable. */
    public OpportunityDocument get(long memberId, String opportunityId, long revision)
            throws OpportunityUnavailableException {
        Map<String, Object> slots = new LinkedHashMap<>();
        slots.put("opportunityId", opportunityId);
        slots.put("revision", revision);
        Batch batch = call(memberId, GET_INTENT, slots);
        if (batch.items().size() != 1 || !batch.items().get(0).id().equals(opportunityId)
                || batch.items().get(0).revision() != revision) {
            throw new OpportunityUnavailableException("Requested opportunity revision was not returned");
        }
        return batch.items().get(0);
    }

    private Batch call(long memberId, String intent, Map<String, Object> slots)
            throws OpportunityUnavailableException {
        if (manifest == null || !manifest.intents().contains(intent)) {
            throw new OpportunityUnavailableException("Opportunity extension is disabled");
        }
        String userRef = userRefs.apply(memberId);
        if (userRef == null || !USER_REF.matcher(userRef).matches()) {
            throw new OpportunityUnavailableException("Account is not linked");
        }
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("schemaVersion", 1);
        request.put("intent", intent);
        request.put("userRef", userRef);
        request.put("slots", slots);
        request.put("locale", "ko-KR");
        request.put("outputs", manifest.outputs());
        CompletableFuture<String> response = null;
        try {
            response = transport.send(manifest, Json.stringify(request));
            return read(response.get(manifest.timeoutMs(), TimeUnit.MILLISECONDS), intent);
        } catch (InterruptedException e) {
            response.cancel(true);
            Thread.currentThread().interrupt();
        } catch (TimeoutException e) {
            response.cancel(true);
            LOG.log(System.Logger.Level.WARNING, "공고 확장 응답 시간 초과");
        } catch (ExecutionException | RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "공고 확장 응답 실패");
        }
        throw new OpportunityUnavailableException("Opportunity extension is unavailable");
    }

    private static Batch read(String json, String intent) {
        Map<String, Object> response = OpportunityDocument.object(Json.parse(json));
        OpportunityDocument.requireV1(response);
        if (!intent.equals(response.get("intent"))) {
            throw new IllegalArgumentException("Unexpected intent");
        }
        List<Object> items = OpportunityDocument.array(OpportunityDocument.object(response.get("data")), "items");
        if (items.size() > MAX_ITEMS) {
            throw new IllegalArgumentException("Too many items");
        }
        List<OpportunityDocument> documents = new ArrayList<>();
        int rejected = 0;
        for (Object item : items) {
            try {
                documents.add(OpportunityDocument.fromV1(OpportunityDocument.object(item)));
            } catch (IllegalArgumentException e) {
                rejected++;
            }
        }
        if (rejected > 0) {
            LOG.log(System.Logger.Level.WARNING, "공고 확장 응답에서 계약에 맞지 않는 항목 {0}개를 건너뜁니다.", rejected);
        }
        return new Batch(List.copyOf(documents), rejected);
    }

    /** Valid documents in response order and the number of items rejected by the v1 projection. */
    public record Batch(List<OpportunityDocument> items, int rejected) {}
}
