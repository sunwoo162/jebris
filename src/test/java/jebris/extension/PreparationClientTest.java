package jebris.extension;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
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
        rejected(() -> client.read(21, id).join());
        rejected(() -> client.read(17, "../x?userRef=usr_other").join());
        rejected(() -> client.submit(17, "OPP?bad", 1).join());
        rejected(() -> client.submit(17, "fixture@example.invalid", 1).join());
        rejected(() -> client.read(17, "PRQ-010-1234-5678").join());
        check(calls.get() == 2);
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
