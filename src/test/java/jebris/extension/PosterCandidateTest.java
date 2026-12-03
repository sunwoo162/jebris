package jebris.extension;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import jebris.util.Json;

public final class PosterCandidateTest {
    public static void main(String[] args) {
        List<HttpRequest> sent = new ArrayList<>();
        PosterCandidateClient client = new PosterCandidateClient("https://backend.example.invalid/v1", "synthetic-token",
                Set.of("official.example.invalid"), request -> {
                    sent.add(request);
                    return CompletableFuture.completedFuture(new ExtensionTransport.Response(201, "{}"));
                });
        String at = Instant.now().toString();
        check(client.submit("https://official.example.invalid/notice/1", at).join(), "candidate accepted");
        check(client.submit("https://official.example.invalid/notice/1", at).join(), "retry accepted");
        check(sent.get(0).headers().firstValue("Idempotency-Key").equals(sent.get(1).headers().firstValue("Idempotency-Key")),
                "same observation has the same receipt identity");
        StringBuilder body = new StringBuilder();
        sent.get(0).bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer buffer) { body.append(StandardCharsets.UTF_8.decode(buffer)); }
            public void onError(Throwable error) { throw new AssertionError(error); }
            public void onComplete() {}
        });
        Map<String, Object> batch = Json.asMap(Json.parse(body.toString()));
        check("partial".equals(batch.get("sourceHealth")), "candidate remains unverified");
        check(!body.toString().contains("image") && !body.toString().contains("member"), "minimal public URL payload");
        for (String url : List.of("https://other.example.invalid/notice", "https://official.example.invalid/?name=x",
                "https://member@official.example.invalid/notice", "https://official.example.invalid/%61")) {
            try { client.submit(url, at).join(); throw new AssertionError("rejected link accepted"); }
            catch (java.util.concurrent.CompletionException expected) {}
        }
        check(sent.size() == 2, "invalid URL never reaches backend");
        System.out.println("PosterCandidateTest passed");
    }
    private static void check(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
}
