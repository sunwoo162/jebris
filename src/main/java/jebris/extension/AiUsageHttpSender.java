package jebris.extension;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import jebris.service.AiUsageReporter;

/**
 * Sends AI usage batches to career-on {@code POST /v1/ai-usage} (P4-C).
 *
 * <p>Same P2-B rules as {@link ExtensionTransport}: only an https backend whose path is exactly {@code /v1},
 * a fixed target path, no redirects, a 64KB response cap and a token read on each send and never stored in
 * code or written to logs or exception messages. Built only by {@link #fromEnvironment} when
 * JEBRIS_AI_USAGE_REPORT_ENABLED=true, CAREERON_API is valid and JEBRIS_EXTENSION_TOKEN_AI_USAGE is set.
 *
 * <p>Status handling: 200/202 sent; 408, 429 and 5xx (and network errors or timeouts) are retryable
 * {@link IOException}s; any other status is a {@link AiUsageReporter.RejectedException}, so the reporter drops
 * that batch instead of retrying a request the backend will never accept.
 */
public final class AiUsageHttpSender implements AiUsageReporter.Sender {
    public static final String ENABLED_KEY = "JEBRIS_AI_USAGE_REPORT_ENABLED";
    public static final String TOKEN_KEY = "JEBRIS_EXTENSION_TOKEN_AI_USAGE";
    static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{8,80}");

    private final URI endpoint;
    private final Supplier<String> token;
    private final Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange;

    AiUsageHttpSender(String backend, Supplier<String> token,
            Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange) {
        URI base = ExtensionTransport.backendUri(backend);
        if (base == null) {
            throw new IllegalArgumentException("CAREERON_API must be an https .../v1 URL");
        }
        this.endpoint = base.resolve("/v1/ai-usage");
        this.token = token;
        this.exchange = exchange;
    }

    /**
     * The production sender, or null (reporting stays off) unless enabled and fully configured.
     * {@code env} is a name lookup: environment variable first, then config.properties (see AppConfig).
     */
    public static AiUsageReporter.Sender fromEnvironment(Function<String, String> env) {
        return configured(env, ExtensionTransport::sendRequest);
    }

    static AiUsageReporter.Sender configured(Function<String, String> env,
            Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange) {
        if (!"true".equalsIgnoreCase(trim(env.apply(ENABLED_KEY)))) {
            return null;
        }
        String token = trim(env.apply(TOKEN_KEY));
        if (token == null || ExtensionTransport.backendUri(trim(env.apply("CAREERON_API"))) == null) {
            return null;
        }
        return new AiUsageHttpSender(trim(env.apply("CAREERON_API")), () -> trim(env.apply(TOKEN_KEY)), exchange);
    }

    private static String trim(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    URI endpoint() {
        return endpoint;
    }

    @Override
    public void send(String jsonBody, String idempotencyKey) throws IOException {
        if (idempotencyKey == null || !KEY.matcher(idempotencyKey).matches()) {
            throw new AiUsageReporter.RejectedException("Invalid Idempotency-Key");
        }
        String accessToken = token.get();
        if (accessToken == null || accessToken.isBlank()) {
            throw new IOException("AI usage token is unconfigured");
        }
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + accessToken)
                .header("Idempotency-Key", idempotencyKey)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                .build();
        CompletableFuture<ExtensionTransport.Response> response = null;
        int status;
        try {
            response = exchange.apply(request);
            status = response.get(TIMEOUT.toMillis() + 1000, TimeUnit.MILLISECONDS).status();
        } catch (InterruptedException e) {
            response.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("AI usage report interrupted");
        } catch (TimeoutException e) {
            response.cancel(true);
            throw new IOException("AI usage report timed out");
        } catch (ExecutionException | RuntimeException e) {
            Throwable cause = e instanceof ExecutionException && e.getCause() != null ? e.getCause() : e;
            // Only the exception type: messages may echo the request target or upstream text.
            throw new IOException("AI usage report failed: " + cause.getClass().getSimpleName());
        }
        if (status == 200 || status == 202) {
            return;
        }
        if (status == 408 || status == 429 || status >= 500) {
            throw new IOException("AI usage report HTTP " + status);
        }
        throw new AiUsageReporter.RejectedException("AI usage report rejected: HTTP " + status);
    }
}
