package jebris.extension.portfolio;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import jebris.util.Json;

/** Direct loopback-only Studio adapter. Never routes private content via Career-on. */
public final class PortfolioClient {
    public record Response(int status, String body) {}
    public interface Exchange { CompletableFuture<Response> send(HttpRequest request); }
    private final URI base;
    private final long member;
    private final Supplier<String> token;
    private final Exchange exchange;

    public PortfolioClient(String base, long member, Supplier<String> token, Exchange exchange) {
        URI uri = URI.create(base);
        if (!"http".equals(uri.getScheme()) || !"127.0.0.1".equals(uri.getHost())
                || uri.getPort() < 1 || uri.getPort() > 65535 || !"".equals(uri.getRawPath())
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || member <= 0) throw new IllegalArgumentException("Invalid local Studio binding");
        this.base = uri; this.member = member; this.token = token; this.exchange = exchange;
    }

    public CompletableFuture<String> call(long caller, String command, Map<String,Object> input) {
        if (caller != member) throw new IllegalArgumentException("Studio account unavailable");
        String path, method, key = null;
        Map<String,Object> body;
        switch (command) {
            case "portfolio.experience_search" -> {
                if (!Set.of("query").equals(input.keySet()) || !(input.get("query") instanceof String query)
                        || query.length() > 200) throw new IllegalArgumentException();
                path = "/api/v1/experiences/search"; method = "POST";
                body = Map.of("schemaVersion",1,"query",query,"limit",10);
            }
            case "portfolio.preview" -> {
                if (!Set.of("documentId").equals(input.keySet())) throw new IllegalArgumentException();
                path = "/api/v1/documents/" + identifier(input.get("documentId")) + "/preview";
                method = "GET"; body = Map.of();
            }
            case "portfolio.build" -> {
                var fields = new java.util.LinkedHashMap<String,Object>(input);fields.remove("idempotencyKey");
                validateDraftInput(fields);
                if (!input.containsKey("idempotencyKey")) throw new IllegalArgumentException();
                key = identifier(input.get("idempotencyKey"));
                if (!key.matches("[A-Za-z0-9_-]{8,80}")) throw new IllegalArgumentException();
                var payload = new java.util.LinkedHashMap<String,Object>(input); payload.put("schemaVersion",1);
                path = "/api/v1/drafts"; method = "POST"; body = payload;
            }
            default -> throw new IllegalArgumentException("Unsupported Studio command");
        }
        String access = token.get();
        if (access == null || !access.matches("[A-Za-z0-9_-]{32,256}")) throw new IllegalArgumentException("Studio credential unavailable");
        var builder = HttpRequest.newBuilder(base.resolve(path)).timeout(Duration.ofSeconds(3))
                .header("Accept","application/json").header("Authorization","Bearer "+access);
        if (key != null) builder.header("Idempotency-Key",key);
        if (method.equals("GET")) builder.GET();
        else builder.header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(Json.stringify(body)));
        var source = exchange.send(builder.build());
        var result = source.thenApply(response -> project(command, response, access));
        result.whenComplete((ignored,error) -> { if (result.isCancelled()) source.cancel(true); });
        return result;
    }

    /** Allowlisted aggregate speech only: private experience, text, URLs and errors never escape. */
    private static String project(String command, Response response, String access) {
        if (response.status()!=200 || response.body()==null || response.body().length()>65536 || response.body().contains(access)) throw new IllegalArgumentException();
        var envelope = Json.asMap(Json.parse(response.body()));
        if (envelope==null || !Long.valueOf(1).equals(envelope.get("schemaVersion"))
                || !List.of("review","ok").contains(envelope.get("status"))) throw new IllegalArgumentException();
        var data = Json.asMap(envelope.get("data")); if (data==null) throw new IllegalArgumentException();
        if (command.equals("portfolio.experience_search")) {
            if (!(data.get("items") instanceof List<?> items) || items.size()>10) throw new IllegalArgumentException();
            return "Studio 검색 결과 "+items.size()+"건이에요. 경험 내용과 근거는 로컬 Studio에서 확인해 주세요.";
        }
        if (!"DRAFT".equals(data.get("state")) || !"private".equals(data.get("visibility"))
                || !(envelope.get("revision") instanceof Long revision) || revision<1) throw new IllegalArgumentException();
        identifier(data.get(command.equals("portfolio.build")?"draftId":"documentId"));
        return command.equals("portfolio.build") ? "비공개 초안을 저장했어요. 공고·양식·판단은 검수 전이에요. 로컬 Studio에서 확인해 주세요."
                : "비공개 초안 미리보기를 확인했어요. 내용과 검수 항목은 로컬 Studio에서 확인해 주세요. 공개·제출 승인이 아니에요.";
    }

    private static String identifier(Object value) {
        if (!(value instanceof String text) || !text.matches("[A-Za-z0-9][A-Za-z0-9._:@-]{0,159}")) throw new IllegalArgumentException();
        return text;
    }

    static void validateDraftInput(Map<String,Object> input) {
        if (!Set.of("postingId","postingVersion","templateId","templateVersion").equals(input.keySet())) throw new IllegalArgumentException();
        for (String field : List.of("postingId","templateId"))
            if (!(input.get(field) instanceof String s) || !s.matches("[A-Za-z0-9][A-Za-z0-9._:@/-]{0,159}")) throw new IllegalArgumentException();
        for (String field : List.of("postingVersion","templateVersion"))
            if (!(input.get(field) instanceof String s) || s.isEmpty() || s.length()>64) throw new IllegalArgumentException();
    }

    public static Exchange production() { return request -> {
        var source = Holder.CLIENT.sendAsync(request, ignored -> {
            var out = new ByteArrayOutputStream();
            var subscriber = HttpResponse.BodySubscribers.ofByteArrayConsumer(chunk -> chunk.ifPresent(bytes -> {
                if (bytes.length > 65536-out.size()) throw new IllegalArgumentException("Studio response too large");
                out.writeBytes(bytes);
            }));
            return HttpResponse.BodySubscribers.mapping(subscriber, ignoredBody -> out.toString(StandardCharsets.UTF_8));
        });
        var result = source.thenApply(response -> new Response(response.statusCode(),response.body()));
        result.whenComplete((ignored,error) -> {if(result.isCancelled()) source.cancel(true);});
        return result;
    }; }
    private static final class Holder {
        private static final HttpClient CLIENT = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
                .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build();
    }
}
