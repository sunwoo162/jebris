package jebris.extension;

import java.net.http.HttpRequest;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import jebris.util.Json;

public final class MobileCommandClientTest {
    public static void main(String[] args) {
        AtomicReference<HttpRequest> captured = new AtomicReference<>();
        String token = "synthetic-mobile-token-000000000000";
        MobileCommandClient client = new MobileCommandClient("https://workspace.invalid/v1", () -> token, request -> {
            captured.set(request);
            return CompletableFuture.completedFuture(new ExtensionTransport.Response(202, Json.stringify(Map.of(
                    "schemaVersion", 1, "requestId", "request-0001", "commandId", "remote-1",
                    "command", "factory.status", "catalogVersion", 1, "status", "queued", "requiresConfirmation", false))));
        });
        Map<String, Object> request = Map.of("schemaVersion", 1, "requestId", "request-0001", "idempotencyKey", "request-0001",
                "command", "factory.status", "payload", Map.of(), "issuedAt", 10_000, "ttlMs", 60_000);
        Map<String, Object> result = client.submit(request).join();
        HttpRequest sent = captured.get();
        check(sent.uri().toString().equals("https://workspace.invalid/v1/mobile/entry"), "posts only to the fixed canonical route");
        check(("Bearer " + token).equals(sent.headers().firstValue("Authorization").orElse("")), "token is sent only as authorization");
        check("factory.status".equals(result.get("command")), "valid response is normalized");

        MobileCommandClient insecure = new MobileCommandClient("http://workspace.invalid/v1", () -> token,
                ignored -> { throw new AssertionError("insecure HTTP must never be called"); });
        boolean rejected = false;
        try { insecure.submit(request).join(); } catch (RuntimeException expected) { rejected = true; }
        check(rejected, "non-HTTPS endpoint is rejected");
        System.out.println("MobileCommandClientTest passed (fixed HTTPS path, bearer boundary, response validation)");
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }
}
