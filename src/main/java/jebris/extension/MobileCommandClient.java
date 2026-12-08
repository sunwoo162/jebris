package jebris.extension;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;
import jebris.extension.MobileOperationsCommands.Port;
import jebris.util.Json;

/** Small authenticated client for the canonical mobile command entry. No socket is opened locally. */
final class MobileCommandClient implements Port {
    private final URI backend;
    private final Supplier<String> token;
    private final Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange;

    MobileCommandClient(String backend, Supplier<String> token,
            Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange) {
        this.backend = ExtensionTransport.backendUri(backend);
        this.token = token;
        this.exchange = exchange;
    }

    @Override
    public CompletableFuture<Map<String, Object>> submit(Map<String, Object> requestBody) {
        String requestId = Json.str(requestBody, "requestId");
        return send("POST", "/mobile/entry", Json.stringify(requestBody), 202)
                .thenApply(body -> {
                    if (!Long.valueOf(1).equals(body.get("schemaVersion"))
                            || !requestId.equals(body.get("requestId"))
                            || !(body.get("command") instanceof String)
                            || !(body.get("status") instanceof String)
                            || !(body.get("catalogVersion") instanceof Number)) {
                        throw new IllegalStateException("Invalid mobile command response");
                    }
                    return body;
                });
    }

    @Override
    public CompletableFuture<Map<String, Object>> get(String commandId) {
        if (commandId == null || !commandId.matches("[A-Za-z0-9._:-]{1,120}")) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Invalid command ID"));
        }
        return send("GET", "/mobile/commands/" + commandId, null, 200)
                .thenApply(body -> {
                    if (!commandId.equals(body.get("id")) || !(body.get("status") instanceof String)) {
                        throw new IllegalStateException("Invalid mobile command status");
                    }
                    return body;
                });
    }

    private CompletableFuture<Map<String, Object>> send(String method, String path, String body, int expectedStatus) {
        String access = token.get();
        if (backend == null || access == null || !access.matches("[A-Za-z0-9_-]{16,256}")) {
            return CompletableFuture.failedFuture(new IllegalStateException("Mobile command service unavailable"));
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(backend.resolve("/v1" + path))
                .timeout(Duration.ofSeconds(5))
                .header("Accept", "application/json")
                .header("Authorization", "Bearer " + access);
        if (body == null) builder.GET();
        else builder.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
        return exchange.apply(builder.build()).thenApply(response -> {
            if (response.status() != expectedStatus || response.body() == null || response.body().length() > 16_384
                    || response.body().contains(access)) {
                throw new IllegalStateException("Mobile command service unavailable");
            }
            Map<String, Object> parsed = Json.asMap(Json.parse(response.body()));
            if (parsed == null) throw new IllegalStateException("Invalid mobile command response");
            if (parsed.containsKey("error")) throw new IllegalStateException("Mobile command request refused");
            return parsed;
        });
    }
}
