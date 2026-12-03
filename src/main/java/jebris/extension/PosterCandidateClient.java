package jebris.extension;

import java.net.URI;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import jebris.util.Json;

/** 기기에서 읽은 링크만 후보로 전달한다. 사진·추출 문구는 받지 않는다. */
public final class PosterCandidateClient {
    private final URI backend;
    private final String token;
    private final Set<String> hosts;
    private final Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange;

    PosterCandidateClient(String backend, String token, Set<String> hosts,
            Function<HttpRequest, CompletableFuture<ExtensionTransport.Response>> exchange) {
        this.backend = ExtensionTransport.backendUri(backend);
        this.token = token;
        this.hosts = Set.copyOf(hosts);
        this.exchange = exchange;
    }

    public static PosterCandidateClient production() {
        String configured = System.getenv("JEBRIS_POSTER_OFFICIAL_HOSTS");
        Set<String> hosts = configured == null || configured.isBlank() ? Set.of()
                : Set.of(configured.toLowerCase(java.util.Locale.ROOT).split(","));
        return new PosterCandidateClient(System.getenv("CAREERON_API"), System.getenv("JEBRIS_CAREERON_SERVICE_TOKEN"),
                hosts, ExtensionTransport::sendRequest);
    }

    public CompletableFuture<Boolean> submit(String rawUrl, String observedAt) {
        if (backend == null || token == null || token.isBlank() || hosts.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException("Poster intake is unconfigured"));
        }
        try {
            URI url = URI.create(rawUrl);
            if (rawUrl.length() > 1500 || !"https".equals(url.getScheme()) || !hosts.contains(url.getHost())
                    || url.getRawUserInfo() != null || url.getPort() != -1 || url.getRawFragment() != null
                    || url.getRawQuery() != null || !rawUrl.matches("[\\x21-\\x7E]+")
                    || url.getRawPath().contains("%") || rawUrl.contains("@")) {
                throw new IllegalArgumentException("Reviewed public notice URL required");
            }
            Instant observed = Instant.parse(observedAt);
            if (observed.isAfter(Instant.now().plusSeconds(60)) || observed.isBefore(Instant.now().minusSeconds(86400))) {
                throw new IllegalArgumentException("Recent observation required");
            }
            String identity = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((rawUrl + "\n" + observedAt).getBytes(StandardCharsets.UTF_8)));
            String batchId = "POSTER-" + identity;
            String body = Json.stringify(Map.of("schemaVersion", 1, "batchId", batchId, "producer", "jebris.poster",
                    "observedAt", observedAt, "sourceHealth", "partial", "candidates", List.of(Map.of(
                            "listingId", "poster:" + identity, "title", "포스터에서 찾은 공고 후보",
                            "sourceUrl", rawUrl, "attachments", List.of(), "evidenceRefs", List.of()))));
            HttpRequest request = HttpRequest.newBuilder(backend.resolve("/v1/candidates/batches"))
                    .timeout(Duration.ofSeconds(10)).header("Authorization", "Bearer " + token)
                    .header("Content-Type", "application/json").header("Idempotency-Key", batchId)
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            return exchange.apply(request).thenApply(response -> response.status() == 200 || response.status() == 201);
        } catch (Exception e) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Poster URL rejected"));
        }
    }
}
