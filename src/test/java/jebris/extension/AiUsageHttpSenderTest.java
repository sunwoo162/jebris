package jebris.extension;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.function.Function;

import jebris.service.AiUsageRecord;
import jebris.service.AiUsageReporter;
import jebris.util.Json;

/**
 * P4-C: career-on POST /v1/ai-usage sender. The HTTP exchange is a fake function (no network, no real token):
 * the test inspects the built request and answers with fixed statuses.
 */
public class AiUsageHttpSenderTest {
    private static final String TOKEN = "fixture-usage-token";
    private static final String BACKEND = "https://backend.example.invalid/v1";

    public static void main(String[] args) throws Exception {
        disabledUnlessFullyConfigured();
        buildsPinnedRequestWithIdempotencyKey();
        classifiesStatuses();
        failuresNeverCarryTheToken();
        reporterRetriesThenDropsThroughSender();
        System.out.println("AiUsageHttpSenderTest passed");
    }

    private static Function<String, String> env(String... pairs) {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) values.put(pairs[i], pairs[i + 1]);
        return values::get;
    }

    private static Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> forbidden() {
        return request -> {
            throw new AssertionError("must not reach the HTTP boundary");
        };
    }

    private static void disabledUnlessFullyConfigured() {
        check(AiUsageHttpSender.configured(env(), forbidden()) == null, "off by default");
        check(AiUsageHttpSender.configured(env("CAREERON_API", BACKEND, AiUsageHttpSender.TOKEN_KEY, TOKEN),
                forbidden()) == null, "needs the explicit enable flag");
        check(AiUsageHttpSender.configured(env(AiUsageHttpSender.ENABLED_KEY, "true", "CAREERON_API", BACKEND),
                forbidden()) == null, "needs a token");
        check(AiUsageHttpSender.configured(env(AiUsageHttpSender.ENABLED_KEY, "true", "CAREERON_API", BACKEND,
                AiUsageHttpSender.TOKEN_KEY, "  "), forbidden()) == null, "blank token is no token");
        for (String backend : List.of("http://backend.example.invalid/v1", "https://backend.example.invalid/v2",
                "https://backend.example.invalid/v1/ai-usage", "https://user@backend.example.invalid/v1",
                "https://backend.example.invalid/v1?x=1", "https://backend.example.invalid:65536/v1", "not a url")) {
            check(AiUsageHttpSender.configured(env(AiUsageHttpSender.ENABLED_KEY, "true", "CAREERON_API", backend,
                    AiUsageHttpSender.TOKEN_KEY, TOKEN), forbidden()) == null, "rejects backend " + backend);
        }
        check(AiUsageHttpSender.configured(env(AiUsageHttpSender.ENABLED_KEY, "TRUE", "CAREERON_API", BACKEND + "/",
                AiUsageHttpSender.TOKEN_KEY, TOKEN), forbidden()) != null, "enabled when fully configured");
        check(AiUsageHttpSender.fromEnvironment(env()) == null, "production factory is off without settings");
    }

    private static void buildsPinnedRequestWithIdempotencyKey() throws Exception {
        List<HttpRequest> sent = new ArrayList<>();
        AiUsageReporter.Sender sender = AiUsageHttpSender.configured(
                env(AiUsageHttpSender.ENABLED_KEY, "true", "CAREERON_API", "https://BACKEND.example.invalid:443/v1/",
                        AiUsageHttpSender.TOKEN_KEY, TOKEN),
                request -> {
                    sent.add(request);
                    return CompletableFuture.completedFuture(new ExtensionTransport.Response(202, "{}"));
                });
        String body = AiUsageReporter.body(List.of(
                new AiUsageRecord(Instant.parse("2026-12-02T00:30:00Z"), "chat", "flash-next", 1200, 300, 7, 7, 0,
                        false),
                new AiUsageRecord(Instant.parse("2026-12-02T00:31:00Z"), "tts", "supertonic", 0, 0, null, 0, 4,
                        false)));
        sender.send(body, "jebris-usage-fixture-0001");
        HttpRequest request = sent.get(0);
        check("https://BACKEND.example.invalid:443/v1/ai-usage".equals(request.uri().toString()), "fixed /v1 path");
        check("POST".equals(request.method()), "POST");
        check(("Bearer " + TOKEN).equals(header(request, "Authorization")), "bearer token");
        check("jebris-usage-fixture-0001".equals(header(request, "Idempotency-Key")), "Idempotency-Key header");
        check("application/json".equals(header(request, "Content-Type")), "JSON");
        check(request.timeout().orElseThrow().equals(AiUsageHttpSender.TIMEOUT), "bounded timeout");
        String published = published(request);
        check(body.equals(published), "body sent as built");

        // The payload shape career-on validates (src/ai-usage-routes.mjs): only these keys, no text fields.
        Map<String, Object> json = Json.asMap(Json.parse(published));
        check(Set.of("schemaVersion", "records").equals(json.keySet()), "top-level keys");
        Set<String> allowed = Set.of("occurredAt", "kind", "model", "promptTokens", "completionTokens", "credits",
                "audioSeconds", "cached");
        List<Object> records = Json.asList(json.get("records"));
        check(records.size() == 2, "two records");
        for (Object item : records) {
            check(allowed.containsAll(Json.asMap(item).keySet()), "only allowed record keys: " + item);
        }
        Map<String, Object> chat = Json.asMap(records.get(0));
        check("2026-12-02T09:30:00+09:00".equals(chat.get("occurredAt")), "ISO time with Seoul offset");
        check("chat".equals(chat.get("kind")) && "flash-next".equals(chat.get("model")), "chat kind/model");
        check(!Json.asMap(records.get(1)).containsKey("credits"), "tts has no estimated credits");

        try {
            sender.send(body, "bad key!");
            throw new AssertionError("invalid key must be rejected");
        } catch (AiUsageReporter.RejectedException expected) {
            check(sent.size() == 1, "invalid key never reaches HTTP");
        }
    }

    private static void classifiesStatuses() throws Exception {
        for (int status : List.of(200, 202)) {
            fixed(status).send("{}", "jebris-usage-fixture-0002");
        }
        for (int status : List.of(408, 429, 500, 502, 503)) {
            try {
                fixed(status).send("{}", "jebris-usage-fixture-0002");
                throw new AssertionError("HTTP " + status + " must fail");
            } catch (AiUsageReporter.RejectedException e) {
                throw new AssertionError("HTTP " + status + " must be retryable");
            } catch (IOException expected) {
                check(expected.getMessage().contains(String.valueOf(status)), "status in message");
            }
        }
        for (int status : List.of(204, 302, 400, 401, 403, 404, 409, 413)) {
            try {
                fixed(status).send("{}", "jebris-usage-fixture-0002");
                throw new AssertionError("HTTP " + status + " must fail");
            } catch (AiUsageReporter.RejectedException expected) {
                // permanent: the reporter drops the batch
            }
        }
    }

    private static void failuresNeverCarryTheToken() {
        List<AiUsageReporter.Sender> senders = List.of(
                fixed(503), fixed(403),
                AiUsageHttpSender.configured(senderEnv(), request -> CompletableFuture.failedFuture(
                        new IOException("connect failed to " + request.uri() + " with " + TOKEN))),
                AiUsageHttpSender.configured(senderEnv(), request -> {
                    throw new IllegalStateException("boom " + TOKEN);
                }));
        for (AiUsageReporter.Sender sender : senders) {
            try {
                sender.send("{}", "jebris-usage-fixture-0003");
                throw new AssertionError("must fail");
            } catch (IOException e) {
                check(!String.valueOf(e.getMessage()).contains(TOKEN), "token not in message: " + e.getMessage());
                check(e.getCause() == null, "no upstream cause attached");
            }
        }
    }

    private static void reporterRetriesThenDropsThroughSender() throws Exception {
        List<String> keys = new ArrayList<>();
        int[] status = {503};
        AiUsageReporter.Sender sender = AiUsageHttpSender.configured(senderEnv(), request -> {
            keys.add(header(request, "Idempotency-Key"));
            return CompletableFuture.completedFuture(new ExtensionTransport.Response(status[0], ""));
        });
        AiUsageReporter reporter = new AiUsageReporter(true, sender);
        reporter.enqueue(new AiUsageRecord(Instant.parse("2026-12-02T00:30:00Z"), "chat", "flash-next", 1, 1, null,
                2, 0, false));
        check(reporter.drainQuietly() == 0, "503 sends nothing and does not throw");
        check(reporter.size() == 1, "kept for retry");
        status[0] = 202;
        check(reporter.drainQuietly() == 1, "retry succeeds");
        check(keys.size() == 2 && keys.get(0).equals(keys.get(1)), "retry reuses the Idempotency-Key");
        check(reporter.size() == 0 && reporter.dropped() == 0, "drained");
    }

    private static Function<String, String> senderEnv() {
        return env(AiUsageHttpSender.ENABLED_KEY, "true", "CAREERON_API", BACKEND, AiUsageHttpSender.TOKEN_KEY, TOKEN);
    }

    private static AiUsageReporter.Sender fixed(int status) {
        return AiUsageHttpSender.configured(senderEnv(),
                request -> CompletableFuture.completedFuture(new ExtensionTransport.Response(status, "x")));
    }

    private static String header(HttpRequest request, String name) {
        return request.headers().firstValue(name).orElse(null);
    }

    /** Reads the request body publisher in memory. */
    private static String published(HttpRequest request) throws Exception {
        HttpRequest.BodyPublisher publisher = request.bodyPublisher().orElseThrow();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        CompletableFuture<String> done = new CompletableFuture<>();
        publisher.subscribe(new Flow.Subscriber<ByteBuffer>() {
            @Override
            public void onSubscribe(Flow.Subscription subscription) {
                subscription.request(Long.MAX_VALUE);
            }

            @Override
            public void onNext(ByteBuffer item) {
                byte[] bytes = new byte[item.remaining()];
                item.get(bytes);
                out.writeBytes(bytes);
            }

            @Override
            public void onError(Throwable throwable) {
                done.completeExceptionally(throwable);
            }

            @Override
            public void onComplete() {
                done.complete(out.toString(StandardCharsets.UTF_8));
            }
        });
        return done.get();
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
