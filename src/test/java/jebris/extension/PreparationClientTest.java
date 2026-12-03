package jebris.extension;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class PreparationClientTest {
    private static final String PLACEHOLDER = "PRQ-fixture-01";
    private static final String OWNER = "usr_fixture_owner";
    private static final String TOKEN = "a".repeat(40);
    private static final String RESULT = """
            {"schemaVersion":1,"requestId":"PRQ-fixture-01","taskId":"TSK-fixture","state":"proposal_ready",
             "updatedAt":"2026-12-03T00:00:00Z","proposalIds":["PRP-1111111111111111111111111111111111111111","PRP-2222222222222222222222222222222222222222"]}
            """;

    public static void main(String[] args) {
        checkComparison();
        checkDecision();
        checkPreparationDetails();
        String stable = PreparationClient.requestId(OWNER, "OPP/fixture", 1);
        check(stable.matches("PRQ-[a-f0-9]{64}"));
        check(stable.equals(PreparationClient.requestId(OWNER, "OPP/fixture", 1)));
        check(!stable.equals(PreparationClient.requestId("usr_fixture_other", "OPP/fixture", 1)));
        check(!stable.equals(PreparationClient.requestId(OWNER, "OPP/fixture", 2)));
        check(!stable.equals(PreparationClient.requestId(OWNER, "OPP/another", 1)));

        String id = PreparationClient.requestId(OWNER, "OPP-fixture", 1);
        AtomicReference<HttpRequest> sent = new AtomicReference<>();
        AtomicReference<String> payload = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger status = new AtomicInteger(201);
        PreparationClient client = new PreparationClient("https://backend.example.invalid/v1/", () -> TOKEN,
                member -> member == 17 ? OWNER : null, request -> {
                    sent.set(request);
                    payload.set(request.bodyPublisher().map(PreparationClientTest::body).orElse(null));
                    calls.incrementAndGet();
                    return CompletableFuture.completedFuture(new ExtensionTransport.Response(
                            status.get(), RESULT.replace(PLACEHOLDER, request.headers().firstValue("Idempotency-Key").orElse(id))));
                });

        var created = client.submit(17, "OPP-fixture", 1).join();
        check(created.status() == 201 && created.body().get("requestId").equals(id));
        check(sent.get().uri().toString().equals("https://backend.example.invalid/v1/prep-requests"));
        check(sent.get().headers().firstValue("Idempotency-Key").orElseThrow().equals(id));
        check(sent.get().headers().firstValue("Authorization").orElseThrow().equals("Bearer " + TOKEN));
        check(payload.get().contains("\"userRef\":\"usr_fixture_owner\""));
        check(payload.get().contains("\"minimalConditions\":{}"));
        check(!created.body().containsKey("userRef"));
        status.set(200);
        client.read(17, id).join();
        check(sent.get().method().equals("GET"));
        check(sent.get().uri().getRawQuery().equals("userRef=usr_fixture_owner"));
        check(client.lookup(17, "OPP-fixture", 1).join().body().get("requestId").equals(id));
        check(sent.get().method().equals("GET"));
        check(sent.get().uri().getPath().equals("/v1/prep-requests/" + id));
        check(sent.get().headers().firstValue("Idempotency-Key").isEmpty());
        rejected(() -> client.lookup(21, "OPP-fixture", 1).join());
        rejected(() -> client.lookup(17, "OPP-fixture", 0).join());
        rejected(() -> client.read(21, id).join());
        rejected(() -> client.read(17, "../x?userRef=usr_other").join());
        rejected(() -> client.submit(17, "OPP?bad", 1).join());
        rejected(() -> client.submit(17, "fixture@example.invalid", 1).join());
        rejected(() -> client.read(17, "PRQ-010-1234-5678").join());
        check(calls.get() == 3);
        check(client.submit(17, "OPP/path", 1).join().status() == 200);
        check(payload.get().contains("\"opportunityId\":\"OPP/path\""));

        for (int code : new int[]{400, 404, 409, 422}) {
            status.set(code);
            var error = client.read(17, id).join();
            check(error.status() == code && error.body().isEmpty());
        }
        for (int code : new int[]{307, 401, 403, 503}) {
            status.set(code);
            rejected(() -> client.read(17, id).join());
        }

        var disabled = PreparationClient.configured(name -> null);
        rejected(() -> disabled.read(17, id).join());
        for (var settings : List.of(
                Map.entry("http://backend.example.invalid/v1", TOKEN),
                Map.entry("https://backend.example.invalid/v1", "short"))) {
            var invalid = new PreparationClient(settings.getKey(), settings::getValue, member -> "usr_fixture_owner",
                    request -> { throw new AssertionError("unconfigured request reached transport"); });
            rejected(() -> invalid.read(17, id).join());
        }

        var unsafe = new PreparationClient("https://backend.example.invalid/v1", () -> TOKEN,
                member -> "usr_fixture_owner", request -> CompletableFuture.completedFuture(
                        new ExtensionTransport.Response(200, RESULT.replace(PLACEHOLDER, "PRQ-other-01"))));
        rejected(() -> unsafe.read(17, id).join());
    }

    private static void checkComparison() {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger mismatch = new AtomicInteger();
        String first = "PRP-" + "1".repeat(40);
        String second = "PRP-" + "2".repeat(40);
        PreparationClient client = new PreparationClient("https://backend.example.invalid/v1", () -> TOKEN,
                member -> member == 17 ? OWNER : member == 22 ? "usr_fixture_other" : null, request -> {
                    calls.incrementAndGet();
                    check(request.method().equals("GET"));
                    String path = request.uri().getPath();
                    if (request.uri().getRawQuery().equals("userRef=usr_fixture_other")) {
                        check(path.equals("/v1/prep-requests/" + PLACEHOLDER));
                        return CompletableFuture.completedFuture(new ExtensionTransport.Response(404, "{}"));
                    }
                    check(request.uri().getRawQuery().equals("userRef=" + OWNER));
                    String body = RESULT;
                    if (!path.equals("/v1/prep-requests/" + PLACEHOLDER)) {
                        check(path.equals("/v1/proposals/" + first) || path.equals("/v1/proposals/" + second));
                        String proposalId = path.endsWith(first) ? first : second;
                        body = """
                                {"schemaVersion":1,"proposalId":"%s","version":1,"opportunityRevision":%d,
                                 "digest":"sha256:%s","role":"지원 준비 담당자","goal":"지원","currentApproach":"직접 확인",
                                 "alternatives":[{"title":"%s","tradeoffs":"추가 확인"},{"title":"다른 안","tradeoffs":"비교"}],
                                 "trialSteps":[{"step":1,"description":"확인"},{"step":2,"description":"정리"}],
                                 "assumptions":["원문 재확인"],"evidence":[{"claim":"공식 확인","evidenceRefs":["SRC-001"]}]}
                                """.formatted(proposalId, proposalId.equals(second) && mismatch.get() == 1 ? 2 : 1,
                                        "a".repeat(64), proposalId.equals(first) ? "첫 안" : "둘째 안");
                    }
                    return CompletableFuture.completedFuture(new ExtensionTransport.Response(200, body));
                });
        var result = client.compare(17, PLACEHOLDER).join();
        check(result.status() == 200 && calls.get() == 3);
        check(result.body().get("revision").equals(1L));
        check(result.body().get("currentApproach").equals("직접 확인"));
        var drafts = (List<?>) result.body().get("proposals");
        check(drafts.size() == 2 && drafts.get(0) instanceof Map<?, ?>);
        var details = (Map<?, ?>) drafts.get(0);
        check(details.get("evidence").equals(List.of(Map.of("claim", "공식 확인", "evidenceRefs", List.of("SRC-001")))));
        check(details.get("assumptions").equals(List.of("원문 재확인")));
        rejected(() -> client.compare(21, PLACEHOLDER).join());
        check(calls.get() == 3);
        check(client.compare(22, PLACEHOLDER).join().status() == 404 && calls.get() == 4);
        mismatch.set(1);
        rejected(() -> client.compare(17, PLACEHOLDER).join());
    }

    private static void checkDecision() {
        AtomicReference<HttpRequest> sent = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        String draft = "PRP-" + "1".repeat(40);
        String digest = "sha256:" + "a".repeat(64);
        PreparationClient client = new PreparationClient("https://backend.example.invalid/v1", () -> TOKEN,
                member -> member == 17 ? OWNER : null, request -> {
                    sent.set(request);
                    calls.incrementAndGet();
                    return CompletableFuture.completedFuture(new ExtensionTransport.Response(201,
                            "{\"schemaVersion\":1,\"decisionId\":\"DEC-fixture\",\"createdTaskIds\":[\"TASK-00000000-0000-0000-0000-000000000001\"]}"));
                });
        rejected(() -> client.decide(21, draft, 1, digest, "approve").join());
        rejected(() -> client.decide(17, draft, 0, digest, "approve").join());
        rejected(() -> client.decide(17, draft, 1, digest, "submit").join());
        check(calls.get() == 0);
        var result = client.decide(17, draft, 1, digest, "approve").join();
        check(result.status() == 201);
        check(result.body().get("createdTaskIds").equals(List.of("TASK-00000000-0000-0000-0000-000000000001")));
        check(sent.get().uri().getPath().equals("/v1/decisions") && sent.get().method().equals("POST"));
        String first = sent.get().headers().firstValue("Idempotency-Key").orElseThrow();
        var json = (Map<?, ?>) jebris.util.Json.parse(body(sent.get().bodyPublisher().orElseThrow()));
        check(first.equals(json.get("idempotencyKey")) && OWNER.equals(json.get("userRef")));
        check("approve".equals(json.get("decision")) && digest.equals(json.get("digest")));
        client.decide(17, draft, 1, digest, "approve").join();
        check(sent.get().headers().firstValue("Idempotency-Key").orElseThrow().equals(first));
    }

    private static void checkPreparationDetails() {
        AtomicReference<HttpRequest> sent = new AtomicReference<>();
        String deadline = """
                {"deadlineId":"DL-application","type":"application","date":"2026-12-20","timezone":"Asia/Seoul","precision":"date"}
                """;
        String unknown = "{\"state\":\"unknown\"}";
        var client = new PreparationClient("https://backend.example.invalid/v1", () -> TOKEN,
                member -> member == 17 ? OWNER : null, request -> {
                    sent.set(request);
                    String path = request.uri().getPath();
                    String response = switch (path) {
                        case "/v1/opportunities/OPP-fixture" -> """
                                {"opportunityId":"OPP-fixture","revision":2,"state":"open","verifiedAt":"2026-12-03T00:00:00Z",
                                 "deadlines":[%s,{"state":"unknown"}],"personalNote":"ignored"}
                                """.formatted(deadline.replace("\"precision\":\"date\"", "\"state\":\"confirmed\",\"precision\":\"date\""));
                        case "/v1/opportunities/OPP-fixture/preparation-checklist" -> """
                                {"opportunityId":"OPP-fixture","revision":2,"items":[{"type":"certificate","status":"unknown",
                                 "evidenceRefs":[],"relatedDeadlines":[%s]}],"schoolNominationDeadlines":[%s]}
                                """.formatted(unknown, unknown);
                        case "/v1/opportunities/OPP-fixture/preparation-plan" -> """
                                {"opportunityId":"OPP-fixture","revision":2,"deadline":%s,"cutoffBasis":"start_of_deadline_date",
                                 "planningCutoffAt":"2026-12-19T15:00:00Z","stages":[
                                 {"id":"requirements","startsAt":"2026-12-19T13:30:00Z","endsAt":"2026-12-19T14:00:00Z"},
                                 {"id":"documents","startsAt":"2026-12-19T14:00:00Z","endsAt":"2026-12-19T14:30:00Z"},
                                 {"id":"review","startsAt":"2026-12-19T14:30:00Z","endsAt":"2026-12-19T15:00:00Z"}]}
                                """.formatted(deadline);
                        default -> throw new AssertionError(path);
                    };
                    return CompletableFuture.completedFuture(new ExtensionTransport.Response(200, response));
                });
        rejected(() -> client.checklist(21, "OPP-fixture", 2).join());
        check(sent.get() == null);
        check(client.deadlines(17, "OPP/fixture", 2).join().status() == 404 && sent.get() == null);
        var dates = client.deadlines(17, "OPP-fixture", 2).join();
        check(((List<?>) dates.body().get("deadlines")).size() == 1 && !dates.body().containsKey("personalNote"));
        var checklist = client.checklist(17, "OPP-fixture", 2).join();
        check(checklist.body().get("schoolNominationDeadlines").equals(List.of(Map.of("state", "unknown"))));
        check(client.checklist(17, "OPP-fixture", 1).join().status() == 409);
        check(client.deadlines(17, "OPP-fixture", 1).join().status() == 409);

        rejected(() -> client.plan(17, "OPP-fixture", 2, "DL-application", 0, 30, 30).join());
        check(client.plan(17, "OPP-fixture", 2, "DL-application", 30, 30, 30).join().status() == 200);
        HttpRequest plan = sent.get();
        String query = URLDecoder.decode(plan.uri().getRawQuery(), StandardCharsets.UTF_8);
        check(plan.method().equals("GET") && plan.bodyPublisher().isEmpty());
        check(query.startsWith("revision=2&deadlineId=DL-application&tasks=") && !query.contains(OWNER));
        Object tasks = jebris.util.Json.parse(query.substring(query.indexOf("tasks=") + 6));
        check(tasks.equals(List.of(
                Map.of("id", "requirements", "durationMinutes", 30L, "predecessors", List.of()),
                Map.of("id", "documents", "durationMinutes", 30L, "predecessors", List.of("requirements")),
                Map.of("id", "review", "durationMinutes", 30L, "predecessors", List.of("documents")))));
    }

    private static String body(HttpRequest.BodyPublisher publisher) {
        var bytes = new ByteArrayOutputStream();
        var response = new CompletableFuture<String>();
        publisher.subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer chunk) {
                byte[] copy = new byte[chunk.remaining()];
                chunk.get(copy);
                bytes.writeBytes(copy);
            }
            public void onError(Throwable error) { response.completeExceptionally(error); }
            public void onComplete() { response.complete(bytes.toString(StandardCharsets.UTF_8)); }
        });
        return response.join();
    }

    private static void rejected(Runnable operation) {
        try { operation.run(); }
        catch (RuntimeException e) { return; }
        throw new AssertionError("expected rejection");
    }

    private static void check(boolean valid) {
        if (!valid) throw new AssertionError("preparation client assertion");
    }
}
