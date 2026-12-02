package jebris.extension;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.LongFunction;

/**
 * Sends v1 requests with an extension token only to the configured backend's matching endpoint.
 *
 * <p>The class is public only for {@link #production} and {@link #linkedUserRefs} (P2-C2), so callers outside
 * this package get the real HTTPS transport without seeing its constructor or test hooks. Nothing is sent
 * unless CAREERON_API is an https ".../v1" URL and JEBRIS_EXTENSION_TOKEN_&lt;ID&gt; is set; tokens are read from
 * the environment on each send and never stored in code.
 */
public final class ExtensionTransport implements ExtensionRouter.Transport {
    private static final System.Logger LOG = System.getLogger(ExtensionTransport.class.getName());
    private static final int MAX_BODY_BYTES = 64 * 1024;
    private final URI backend;
    private final Function<String, String> token;
    private final Function<HttpRequest, CompletableFuture<Response>> exchange;

    ExtensionTransport(String backend, Function<String, String> token,
            Function<HttpRequest, CompletableFuture<Response>> exchange) {
        this.backend = backendUri(backend);
        this.token = token;
        this.exchange = exchange;
    }

    static ExtensionTransport configured(Function<String, String> env) {
        return new ExtensionTransport(env.apply("CAREERON_API"),
                id -> env.apply("JEBRIS_EXTENSION_TOKEN_" + id.toUpperCase(Locale.ROOT).replace('-', '_')),
                ExtensionTransport::sendRequest);
    }

    /** The real HTTPS transport for the process environment (P2-C2). Fails closed while unconfigured. */
    public static ExtensionRouter.Transport production() {
        return production(System::getenv);
    }

    /** Same as {@link #production()} with an explicit environment (tests pass a map lookup). */
    public static ExtensionRouter.Transport production(Function<String, String> env) {
        return configured(env);
    }

    /**
     * Backend-provisioned userRefs from JEBRIS_EXTENSION_USER_REFS_FILE, the same file {@link ExtensionRouter}
     * uses. An unset, unreadable or invalid file links nobody, so every call stays unavailable.
     */
    public static LongFunction<String> linkedUserRefs(Function<String, String> env) {
        Map<Long, String> links = ExtensionAccountLinks.load(env.apply("JEBRIS_EXTENSION_USER_REFS_FILE"),
                warning -> LOG.log(System.Logger.Level.WARNING, warning));
        return links::get;
    }

    @Override
    public CompletableFuture<String> send(ExtensionManifest manifest, String body) {
        if (backend == null || !matchesEndpoint(manifest)) {
            return CompletableFuture.failedFuture(new IllegalStateException("Extension endpoint is unconfigured"));
        }
        String accessToken = token.apply(manifest.id());
        if (accessToken == null || accessToken.isBlank()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Extension token is unconfigured"));
        }
        URI endpoint = backend.resolve("/v1/ext/" + manifest.id());
        HttpRequest request = HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofMillis(manifest.timeoutMs()))
                .header("Authorization", "Bearer " + accessToken)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return mapResponse(exchange.apply(request), response -> {
            if (response.status() != 200) {
                throw new IllegalStateException("Extension HTTP " + response.status());
            }
            return response.body();
        });
    }

    private boolean matchesEndpoint(ExtensionManifest manifest) {
        String path = "/ext/" + manifest.id();
        if (manifest.endpoint().startsWith(ExtensionManifest.API_PLACEHOLDER)) {
            return (ExtensionManifest.API_PLACEHOLDER + path).equals(manifest.endpoint());
        }
        URI endpoint = URI.create(manifest.endpoint());
        return safeHttps(endpoint) && backend.getHost().equalsIgnoreCase(endpoint.getHost())
                && port(backend) == port(endpoint) && ("/v1" + path).equals(endpoint.getRawPath());
    }

    private static URI backendUri(String value) {
        try {
            URI candidate = value == null ? null : URI.create(value);
            return candidate != null && safeHttps(candidate)
                    && ("/v1".equals(candidate.getRawPath()) || "/v1/".equals(candidate.getRawPath()))
                    ? candidate : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static boolean safeHttps(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null && uri.getRawUserInfo() == null
                && port(uri) > 0 && port(uri) <= 65535 && uri.getRawQuery() == null && uri.getRawFragment() == null;
    }

    private static int port(URI uri) {
        return uri.getPort() == -1 ? 443 : uri.getPort();
    }

    private static CompletableFuture<Response> sendRequest(HttpRequest request) {
        return mapResponse(ClientHolder.CLIENT.sendAsync(request, ignored -> limitedBody()),
                response -> new Response(response.statusCode(), response.body()));
    }

    private static HttpResponse.BodySubscriber<String> limitedBody() {
        var body = new ByteArrayOutputStream();
        var subscriber = HttpResponse.BodySubscribers.ofByteArrayConsumer(chunk -> chunk.ifPresent(bytes -> {
            if (bytes.length > MAX_BODY_BYTES - body.size()) {
                throw new IllegalArgumentException("Extension response is too large");
            }
            body.writeBytes(bytes);
        }));
        return HttpResponse.BodySubscribers.mapping(subscriber, ignored -> body.toString(StandardCharsets.UTF_8));
    }

    private static <T, R> CompletableFuture<R> mapResponse(CompletableFuture<T> source, Function<T, R> map) {
        CompletableFuture<R> result = source.thenApply(map);
        result.whenComplete((ignored, error) -> {
            if (result.isCancelled()) {
                source.cancel(true);
            }
        });
        return result;
    }

    private static final class ClientHolder {
        private static final HttpClient CLIENT = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    record Response(int status, String body) {}
}
