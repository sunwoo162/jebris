package jebris.extension;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.LongFunction;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import jebris.util.Json;

/** Service-to-service preparation API. The caller supplies the member ID from its login session. */
public final class PreparationClient {
    private static final Set<String> RESULT_KEYS =
            Set.of("schemaVersion", "requestId", "taskId", "state", "updatedAt", "proposalIds");
    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[A-Za-z]{2,}");
    private static final Pattern PHONE = Pattern.compile(
            "(?<![0-9])01[016789][-. ]\\d{3,4}[-. ]\\d{4}(?![0-9])|^01[016789]\\d{7,8}$");
    private final URI backend;
    private final Supplier<String> token;
    private final LongFunction<String> userRefs;
    private final Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange;

    PreparationClient(String backend, Supplier<String> token, LongFunction<String> userRefs,
            Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange) {
        this.backend = ExtensionTransport.backendUri(backend);
        this.token = token;
        this.userRefs = userRefs;
        this.exchange = exchange;
    }

    static PreparationClient configured(Function<String, String> env) {
        return new PreparationClient(env.apply("CAREERON_API"), () -> env.apply("JEBRIS_CAREERON_SERVICE_TOKEN"),
                ExtensionTransport.linkedUserRefs(env), ExtensionTransport::sendRequest);
    }

    public static PreparationClient production() {
        return configured(System::getenv);
    }

    public CompletableFuture<Result> submit(long memberId, String opportunityId, long revision) {
        checkOpportunity(opportunityId, revision);
        String ref = linkedRef(memberId);
        String requestId = requestId(ref, opportunityId, revision);
        String body = Json.stringify(Map.of("schemaVersion", 1, "requestId", requestId,
                "opportunityId", opportunityId, "revision", revision, "userRef", ref,
                "minimalConditions", Map.of(), "requestedAction", "draft_proposal"));
        return send(request("/v1/prep-requests").header("Idempotency-Key", requestId)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)),
                requestId, true);
    }

    /** All UI entry points share a request key for the same member, opportunity and revision. */
    static String requestId(String userRef, String opportunityId, long revision) {
        byte[] key = Json.stringify(List.of(userRef, opportunityId, revision)).getBytes(StandardCharsets.UTF_8);
        try {
            return "PRQ-" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }

    private static void checkOpportunity(String opportunityId, long revision) {
        if (!validOpportunity(opportunityId, revision)) throw new IllegalArgumentException("Invalid opportunity reference");
    }

    public static boolean validOpportunity(String opportunityId, long revision) {
        return opportunityId != null && opportunityId.matches("[A-Za-z0-9][A-Za-z0-9._:@/-]{0,159}")
                && !looksLikeContact(opportunityId) && revision > 0 && revision <= 9007199254740991L;
    }

    public CompletableFuture<Result> read(long memberId, String requestId) {
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{8,80}") || looksLikeContact(requestId)) {
            throw new IllegalArgumentException("Invalid preparation request ID");
        }
        String ref = linkedRef(memberId);
        return send(request("/v1/prep-requests/" + requestId + "?userRef=" + ref).GET(), requestId, false);
    }

    private String linkedRef(long memberId) {
        String ref = memberId > 0 ? userRefs.apply(memberId) : null;
        if (!ExtensionAccountLinks.valid(ref) || looksLikeContact(ref)) throw new Unavailable();
        return ref;
    }

    private static boolean looksLikeContact(String value) {
        return EMAIL.matcher(value).find() || PHONE.matcher(value).find();
    }

    private HttpRequest.Builder request(String path) {
        String access = token.get();
        if (backend == null || access == null || !access.matches("[A-Za-z0-9_-]{32,256}")) throw new Unavailable();
        return HttpRequest.newBuilder(backend.resolve(path)).timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json").header("Authorization", "Bearer " + access);
    }

    private CompletableFuture<Result> send(HttpRequest.Builder builder, String requestId, boolean post) {
        return exchange.apply(builder.build()).thenApply(response -> {
            int status = response.status();
            if (status == 200 || (post && status == 201)) {
                return new Result(status, validatedResult(response.body(), requestId));
            }
            if (status == 400 || status == 404 || status == 409 || status == 422) {
                return new Result(status, Map.of());
            }
            throw new Unavailable();
        });
    }

    private static Map<String, Object> validatedResult(String body, String requestId) {
        if (!(Json.parse(body) instanceof Map<?, ?> object) || !object.keySet().equals(RESULT_KEYS)
                || !Long.valueOf(1).equals(object.get("schemaVersion")) || !requestId.equals(object.get("requestId"))
                || !"proposal_ready".equals(object.get("state"))
                || !(object.get("taskId") instanceof String task) || !task.matches("TSK-[A-Za-z0-9_-]{1,80}")
                || !(object.get("updatedAt") instanceof String updatedAt)
                || !(object.get("proposalIds") instanceof List<?> proposals) || proposals.size() < 2 || proposals.size() > 3
                || !proposals.stream().allMatch(id -> id instanceof String value && value.matches("PRP-[a-f0-9]{40}"))
                || proposals.stream().distinct().count() != proposals.size()) {
            throw new IllegalArgumentException("Invalid preparation response");
        }
        Instant.parse(updatedAt);
        return Map.of("schemaVersion", 1, "requestId", requestId, "taskId", task, "state", "proposal_ready",
                "updatedAt", updatedAt, "proposalIds", List.copyOf(proposals));
    }

    public record Result(int status, Map<String, Object> body) {}

    public static final class Unavailable extends IllegalStateException {
        private static final long serialVersionUID = 1L;
    }
}
