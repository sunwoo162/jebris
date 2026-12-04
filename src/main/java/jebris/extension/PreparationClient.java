package jebris.extension;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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
    private static final Set<String> DECISIONS = Set.of("approve", "rework", "reject", "defer");
    private static final String SHA256 = "sha256:[a-f0-9]{64}";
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
                true, response -> validatedResult(response, requestId));
    }

    /** All UI entry points share a request key for the same member, opportunity and revision. */
    static String requestId(String userRef, String opportunityId, long revision) {
        return opaqueKey("PRQ-", List.of(userRef, opportunityId, revision));
    }

    private static String opaqueKey(String prefix, List<?> parts) {
        byte[] key = Json.stringify(parts).getBytes(StandardCharsets.UTF_8);
        try {
            return prefix + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(key));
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
        checkRequestId(requestId);
        return readRequest(linkedRef(memberId), requestId);
    }

    public CompletableFuture<Result> lookup(long memberId, String opportunityId, long revision) {
        checkOpportunity(opportunityId, revision);
        String ref = linkedRef(memberId);
        return readRequest(ref, requestId(ref, opportunityId, revision));
    }

    public CompletableFuture<Result> deadlines(long memberId, String id, long revision) {
        return readOpportunity(memberId, id, revision, "", body -> PreparationDetails.deadlines(body, id));
    }

    public CompletableFuture<Result> checklist(long memberId, String id, long revision) {
        return readOpportunity(memberId, id, revision, "/preparation-checklist",
                body -> PreparationDetails.checklist(body, id));
    }

    public CompletableFuture<Result> plan(long memberId, String id, long revision, String deadlineId,
            long requirements, long documents, long review) {
        if (!PreparationDetails.validDeadlineId(deadlineId) || looksLikeContact(deadlineId)) {
            throw new IllegalArgumentException("Invalid preparation deadline");
        }
        String query = "?revision=" + revision + "&deadlineId=" + URLEncoder.encode(deadlineId, StandardCharsets.UTF_8)
                + "&tasks=" + URLEncoder.encode(Json.stringify(PreparationDetails.estimates(requirements, documents, review)),
                        StandardCharsets.UTF_8);
        return readOpportunity(memberId, id, revision, "/preparation-plan" + query,
                body -> PreparationDetails.plan(body, id, deadlineId));
    }

    private CompletableFuture<Result> readOpportunity(long memberId, String id, long revision, String suffix,
            Function<String, Map<String, Object>> validate) {
        checkOpportunity(id, revision);
        linkedRef(memberId);
        if (id.contains("/")) return CompletableFuture.completedFuture(new Result(404, Map.of()));
        return send(request("/v1/opportunities/" + id + suffix).GET(), false, validate)
                .thenApply(result -> result.status() == 200 && !Long.valueOf(revision).equals(result.body().get("revision"))
                        ? new Result(409, Map.of()) : result);
    }

    private static void checkRequestId(String requestId) {
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{8,80}") || looksLikeContact(requestId)) {
            throw new IllegalArgumentException("Invalid preparation request ID");
        }
    }

    private CompletableFuture<Result> readRequest(String ref, String requestId) {
        return send(request("/v1/prep-requests/" + requestId + "?userRef=" + ref).GET(),
                false, response -> validatedResult(response, requestId));
    }

    public CompletableFuture<Result> compare(long memberId, String requestId) {
        checkRequestId(requestId);
        String ref = linkedRef(memberId);
        return readRequest(ref, requestId).thenCompose(receipt -> {
            if (receipt.status() != 200) return CompletableFuture.completedFuture(receipt);
            var drafts = new ArrayList<CompletableFuture<ComparisonDraft>>();
            for (Object value : (List<?>) receipt.body().get("proposalIds")) {
                String id = (String) value; // IDs have already passed validatedResult.
                HttpRequest lookup = request("/v1/proposals/" + id + "?userRef=" + ref).GET().build();
                drafts.add(exchange.apply(lookup).thenApply(response -> {
                    if (response.status() != 200) throw new Unavailable();
                    return comparisonDraft(response.body(), id);
                }));
            }
            return CompletableFuture.allOf(drafts.toArray(CompletableFuture<?>[]::new)).thenApply(ignored -> {
                var values = drafts.stream().map(CompletableFuture::join).toList();
                ComparisonDraft first = values.get(0);
                if (values.stream().anyMatch(draft -> !draft.context().equals(first.context()))) {
                    throw new IllegalArgumentException("Proposals do not share a comparison context");
                }
                var context = first.context();
                return new Result(200, Map.of("requestId", requestId, "revision", context.revision(),
                        "role", context.role(), "goal", context.goal(), "currentApproach", context.current(),
                        "proposals", values.stream().map(ComparisonDraft::details).toList()));
            });
        });
    }

    public CompletableFuture<Result> decide(long memberId, String proposalId, long version, String digest, String decision) {
        if (proposalId == null || !proposalId.matches("PRP-[a-f0-9]{40}")
                || version < 1 || version > 9007199254740991L || digest == null || !digest.matches(SHA256)
                || decision == null || !DECISIONS.contains(decision)) {
            throw new IllegalArgumentException("Invalid proposal decision");
        }
        String ref = linkedRef(memberId);
        String key = opaqueKey("DEC-", List.of(ref, proposalId, version, digest, decision));
        String body = Json.stringify(Map.of("schemaVersion", 1, "proposalId", proposalId, "version", version,
                "scope", "development", "digest", digest, "decision", decision, "userRef", ref, "idempotencyKey", key));
        return send(request("/v1/decisions").header("Idempotency-Key", key)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)),
                true, PreparationClient::validatedDecision);
    }

    private static Map<String, Object> validatedDecision(String body) {
        if (!(Json.parse(body) instanceof Map<?, ?> result) || !Long.valueOf(1).equals(result.get("schemaVersion"))
                || !(result.get("decisionId") instanceof String id) || !id.matches("DEC-[a-zA-Z0-9_-]{1,80}")
                || !(result.get("createdTaskIds") instanceof List<?> tasks)
                || !tasks.stream().allMatch(task -> task instanceof String value && value.matches("TASK-[a-f0-9-]{36}"))) {
            throw new IllegalArgumentException("Invalid decision response");
        }
        if (result.containsKey("pendingWorkIntentId")) {
            if (!(result.get("pendingWorkIntentId") instanceof String intent) || !intent.matches("WINT-[a-zA-Z0-9_-]{1,80}")) {
                throw new IllegalArgumentException("Invalid work intent reference");
            }
            return Map.of("decisionId", id, "createdTaskIds", List.copyOf(tasks), "pendingWorkIntentId", intent);
        }
        return Map.of("decisionId", id, "createdTaskIds", List.copyOf(tasks));
    }

    private record ComparisonContext(long revision, String role, String goal, String current) {}
    private record ComparisonDraft(ComparisonContext context, Map<String, Object> details) {}

    private static ComparisonDraft comparisonDraft(String body, String proposalId) {
        if (!(Json.parse(body) instanceof Map<?, ?> draft) || !Long.valueOf(1).equals(draft.get("schemaVersion"))
                || !proposalId.equals(draft.get("proposalId")) || !(draft.get("version") instanceof Long version)
                || version < 1 || version > 9007199254740991L || !(draft.get("digest") instanceof String digest)
                || !digest.matches(SHA256) || !(draft.get("opportunityRevision") instanceof Long revision)
                || revision < 1 || revision > 9007199254740991L
                || !(draft.get("alternatives") instanceof List<?> alternatives)
                || alternatives.size() < 2 || alternatives.size() > 3
                || !(alternatives.get(0) instanceof Map<?, ?> selected)
                || !(draft.get("trialSteps") instanceof List<?> steps) || steps.size() < 2 || steps.size() > 3) {
            throw new IllegalArgumentException("Invalid proposal comparison data");
        }
        var descriptions = new ArrayList<String>();
        for (Object entry : steps) {
            if (!(entry instanceof Map<?, ?> step) || !Long.valueOf(descriptions.size() + 1L).equals(step.get("step"))) {
                throw new IllegalArgumentException("Invalid trial step order");
            }
            descriptions.add(comparisonText(step.get("description")));
        }
        var context = new ComparisonContext(revision, comparisonText(draft.get("role")),
                comparisonText(draft.get("goal")), comparisonText(draft.get("currentApproach")));
        Map<String,Object> details = new java.util.LinkedHashMap<>(Map.of("proposalId", proposalId, "version", version, "digest", digest, "title", comparisonText(selected.get("title")),
                "tradeoffs", comparisonText(selected.get("tradeoffs")), "steps", List.copyOf(descriptions),
                "evidence", comparisonEvidence(draft.get("evidence")),
                "assumptions", comparisonTexts(draft.get("assumptions"))));
        if (draft.containsKey("planningKit")) details.put("planningKit",PlanningKit.project(draft.get("planningKit")));
        return new ComparisonDraft(context,Map.copyOf(details));
    }

    private static List<Map<String, Object>> comparisonEvidence(Object value) {
        if (!(value instanceof List<?> facts)) throw new IllegalArgumentException("Invalid evidence");
        var evidence = new ArrayList<Map<String, Object>>();
        for (Object entry : facts) {
            if (!(entry instanceof Map<?, ?> fact)) throw new IllegalArgumentException("Invalid evidence item");
            var refs = comparisonTexts(fact.get("evidenceRefs"));
            if (refs.isEmpty()) throw new IllegalArgumentException("Missing evidence reference");
            evidence.add(Map.of("claim", comparisonText(fact.get("claim")), "evidenceRefs", refs));
        }
        return List.copyOf(evidence);
    }

    private static List<String> comparisonTexts(Object value) {
        if (!(value instanceof List<?> list)) throw new IllegalArgumentException("Invalid comparison list");
        return list.stream().map(PreparationClient::comparisonText).toList();
    }

    private static String comparisonText(Object value) {
        if (!(value instanceof String text) || text.isBlank() || text.length() > 12000) {
            throw new IllegalArgumentException("Invalid comparison text");
        }
        return text;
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

    private CompletableFuture<Result> send(HttpRequest.Builder builder, boolean post,
            Function<String, Map<String, Object>> validate) {
        return exchange.apply(builder.build()).thenApply(response -> {
            int status = response.status();
            if (status == 200 || (post && status == 201)) {
                return new Result(status, validate.apply(response.body()));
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
