package jebris.service;

import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;

public final class NeisTransport {
    private NeisTransport() {}
    public static String fetch(Map<String, String> parameters) {
        String query = parameters.entrySet().stream()
                .map(entry -> entry.getKey() + "=" + URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8))
                .collect(java.util.stream.Collectors.joining("&"));
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create("https://open.neis.go.kr/hub/SchoolSchedule?" + query))
                .timeout(Duration.ofSeconds(10)).GET().build();
        try {
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            var timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor();
            var deadline = timer.schedule(() -> {
                try { response.body().close(); } catch (Exception ignored) {}
            }, 10, java.util.concurrent.TimeUnit.SECONDS);
            try (InputStream body = response.body()) {
                byte[] bytes = body.readNBytes(1_048_577);
                if (response.statusCode() != 200 || bytes.length > 1_048_576) throw new IllegalStateException();
                return new String(bytes, StandardCharsets.UTF_8);
            } finally {
                deadline.cancel(false);
                timer.shutdownNow();
            }
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            // URL에는 인증키가 있으므로 원래 예외를 전파하거나 기록하지 않는다.
            throw new IllegalStateException("School calendar unavailable");
        }
    }
}
