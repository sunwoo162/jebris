package jebris.extension;

import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class ExtensionTransportTest {
    public static void main(String[] args) throws Exception {
        String json = Files.readString(Path.of("extensions/devlog.json"));
        ExtensionManifest manifest = ExtensionManifest.parse("devlog.json", json);
        List<HttpRequest> sent = new ArrayList<>();
        ExtensionTransport transport = new ExtensionTransport("https://backend.example.invalid/v1/",
                id -> "fixture-token-" + id,
                request -> {
                    sent.add(request);
                    return CompletableFuture.completedFuture(new ExtensionTransport.Response(200, "fixture"));
                });
        check("fixture".equals(transport.send(manifest, "{}").get()), "accepts a 200 response");
        HttpRequest request = sent.get(0);
        check("https://backend.example.invalid/v1/ext/devlog".equals(request.uri().toString()), "pinned target");
        check("POST".equals(request.method()), "POST");
        check("application/json".equals(request.headers().firstValue("Content-Type").orElseThrow()), "JSON");
        check("Bearer fixture-token-devlog".equals(request.headers().firstValue("Authorization").orElseThrow()),
                "extension-specific token");
        check(request.timeout().orElseThrow().toMillis() == manifest.timeoutMs(), "manifest timeout");

        String placeholder = "${CAREERON_API}/ext/devlog";
        ExtensionManifest trusted = ExtensionManifest.parse("devlog.json",
                json.replace(placeholder, "https://BACKEND.example.invalid:443/v1/ext/devlog"));
        check("fixture".equals(transport.send(trusted, "{}").get()), "accepts the exact pinned endpoint");
        for (String endpoint : List.of("https://other.example.invalid/v1/ext/devlog",
                "https://backend.example.invalid:8443/v1/ext/devlog",
                "https://backend.example.invalid/v1/ext/another",
                "https://user@backend.example.invalid/v1/ext/devlog",
                "https://backend.example.invalid/v1/ext/devlog?extra=true",
                "https://backend.example.invalid/v1/ext/devlog#extra",
                "${CAREERON_API}/ext/another")) {
            ExtensionManifest untrusted = ExtensionManifest.parse("devlog.json", json.replace(placeholder, endpoint));
            fails(transport, untrusted);
        }
        check(sent.size() == 2, "invalid targets cannot reach the HTTP boundary");
        fails(new ExtensionTransport("https://backend.example.invalid/v1", id -> "", http -> {
            throw new AssertionError("missing token must short-circuit");
        }), manifest);
        fails(new ExtensionTransport("http://backend.example.invalid/v1", id -> "fixture", http -> {
            throw new AssertionError("HTTP backend must short-circuit");
        }), manifest);
        fails(new ExtensionTransport("https://backend.example.invalid:65536/v1", id -> "fixture", http -> {
            throw new AssertionError("invalid port must short-circuit");
        }), manifest);
        fails(new ExtensionTransport("https://backend.example.invalid/v1", id -> "fixture",
                http -> CompletableFuture.completedFuture(new ExtensionTransport.Response(503, "body"))), manifest);
        fails(new ExtensionTransport("https://backend.example.invalid/v1", id -> "fixture",
                http -> CompletableFuture.completedFuture(new ExtensionTransport.Response(302, "body"))), manifest);
        var pending = new CompletableFuture<ExtensionTransport.Response>();
        var cancelable = new ExtensionTransport("https://backend.example.invalid/v1", id -> "fixture", http -> pending);
        cancelable.send(manifest, "{}").cancel(true);
        check(pending.isCancelled(), "cancels the underlying HTTP exchange");
        System.out.println("ExtensionTransportTest passed");
    }

    private static void fails(ExtensionTransport transport, ExtensionManifest manifest) {
        try {
            transport.send(manifest, "{}").join();
            throw new AssertionError("transport accepted invalid target, credentials, or status");
        } catch (java.util.concurrent.CompletionException expected) {
            // No upstream details are returned to callers.
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }
}
