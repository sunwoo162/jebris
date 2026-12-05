package jebris.extension.portfolio;

import java.net.http.HttpRequest;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import jebris.util.Json;

public final class PortfolioCommandsTest {
    private static final String TOKEN="synthetic_studio_token_0000000000000000";
    private static int checks;
    private static void check(boolean b){if(!b)throw new AssertionError("check "+checks);checks++;}
    private static void rejects(Runnable r){boolean threw=false;try{r.run();}catch(RuntimeException e){threw=true;}check(threw);}
    private static String envelope(Map<String,Object> data){return Json.stringify(Map.of("schemaVersion",1,"status","review","revision",1,"data",data));}
    private static PortfolioClient.Response ok(Map<String,Object> data){return new PortfolioClient.Response(200,envelope(data));}
    public static void main(String[] args)throws Exception {
        AtomicInteger reads=new AtomicInteger();
        var disabled=PortfolioCommands.configured(k->{reads.incrementAndGet();if(!k.equals("JEBRIS_PORTFOLIO_ENABLED"))throw new AssertionError();return null;});
        check(reads.get()==1);check(disabled.answer("포트폴리오 만들어줘",1,"s").orElseThrow().contains("비활성"));
        check(disabled.answer("portfolio.experience_search x",1,"s").isPresent());check(disabled.answer("내일 일정",1,"s").isEmpty());
        for(String base:List.of("https://127.0.0.1:3000","http://localhost:3000","http://example.test:3000","http://127.0.0.1:3000/","http://127.0.0.1:3000?x=y","http://u@127.0.0.1:3000","http://127.0.0.1:3000#x"))
            rejects(()->new PortfolioClient(base,1,()->TOKEN,r->{throw new AssertionError();}));
        List<HttpRequest> requests=new ArrayList<>();
        var client=new PortfolioClient("http://127.0.0.1:3000",7,()->TOKEN,r->{requests.add(r);return CompletableFuture.completedFuture(
            r.uri().getPath().endsWith("search")?ok(Map.of("items",List.of(Map.of("title","PRIVATE_TITLE","sourceUrl","https://private.invalid")))):
            ok(Map.of("draftId","draft-test","documentId","doc-test","state","DRAFT","visibility","private","text","PRIVATE_TEXT")));});
        String search=client.call(7,"portfolio.experience_search",Map.of("query","java")).join();
        check(search.contains("1건")&&!search.contains("PRIVATE")&&!search.contains("http"));
        check(requests.get(0).method().equals("POST"));check(requests.get(0).headers().firstValue("Authorization").orElseThrow().equals("Bearer "+TOKEN));
        check(requests.get(0).timeout().orElseThrow().toMillis()==3000);
        rejects(()->client.call(8,"portfolio.experience_search",Map.of("query","java")));check(requests.size()==1);
        rejects(()->client.call(7,"portfolio.preview",Map.of("documentId","../secret")));
        rejects(()->client.call(7,"portfolio.experience_search",Map.of("query","x".repeat(201))));
        rejects(()->client.call(7,"portfolio.publish",Map.of()));
        rejects(()->client.call(7,"portfolio.preview",Map.of("documentId","doc-test","owner","other")));
        var clock=Clock.fixed(Instant.parse("2026-12-05T00:00:00Z"),ZoneOffset.UTC);
        var commands=new PortfolioCommands(client,clock);
        String build="portfolio.build {\"postingId\":\"posting-test\",\"postingVersion\":\"1\",\"templateId\":\"template-test\",\"templateVersion\":\"1\"}";
        check(commands.answer(build,7,"a").orElseThrow().contains("만들까요"));check(requests.size()==1);
        check(commands.answer("Studio 초안 확인",7,"b").orElseThrow().contains("없어요"));check(requests.size()==1);
        check(commands.answer("Studio 초안 확인",8,"a").orElseThrow().contains("없어요"));check(requests.size()==1);
        check(commands.answer("Studio 초안 확인",7,"a").orElseThrow().contains("저장"));check(requests.size()==2);
        check(requests.get(1).headers().firstValue("Idempotency-Key").orElseThrow().length()==36);
        check(commands.answer("Studio 초안 확인",7,"a").orElseThrow().contains("없어요"));check(requests.size()==2);
        check(commands.answer("portfolio.preview doc-test",7,"a").orElseThrow().contains("비공개"));check(requests.size()==3);
        check(commands.answer("포트폴리오 만들어줘",7,"a").isPresent());check(requests.size()==3);
        commands.answer(build,7,"a");commands.answer("Studio 취소",7,"a");commands.answer("Studio 초안 확인",7,"a");check(requests.size()==3);
        var maximum=Map.<String,Object>of("postingId","p/"+"x".repeat(158),"templateId","t/"+"y".repeat(158),"postingVersion","v1 beta "+"a".repeat(56),"templateVersion","v2 beta "+"b".repeat(56));
        String maximumCommand="portfolio.build "+Json.stringify(maximum);
        check(maximumCommand.length()>500);check(PortfolioCommands.acceptsChatLength(maximumCommand));
        check(!PortfolioCommands.acceptsChatLength("x".repeat(501)));check(!PortfolioCommands.acceptsChatLength("portfolio.build "+"x".repeat(2048)));
        check(commands.answer(maximumCommand,7,"max").orElseThrow().contains("만들까요"));check(requests.size()==3);
        check(commands.answer("Studio 초안 확인",7,"max").orElseThrow().contains("저장"));check(requests.size()==4);
        // The exact same key survives an uncertain result; there is never an automatic retry.
        List<HttpRequest> failed=new ArrayList<>();
        var uncertain=new PortfolioCommands(new PortfolioClient("http://127.0.0.1:3000",7,()->TOKEN,r->{failed.add(r);return CompletableFuture.failedFuture(new IllegalStateException("PRIVATE_ERROR"));}),clock);
        uncertain.answer(build,7,"s");check(failed.isEmpty());
        check(!uncertain.answer("Studio 초안 확인",7,"s").orElseThrow().contains("PRIVATE_ERROR"));check(failed.size()==1);
        uncertain.answer(build,7,"s");uncertain.answer("Studio 취소",7,"s");uncertain.answer("Studio 초안 확인",7,"s");check(failed.size()==1);
        uncertain.answer("Studio 다시 확인",7,"s");check(failed.size()==2);
        check(failed.get(0).headers().firstValue("Idempotency-Key").equals(failed.get(1).headers().firstValue("Idempotency-Key")));
        for(var response:List.of(new PortfolioClient.Response(302,"{}"),new PortfolioClient.Response(403,"PRIVATE_ERROR"),new PortfolioClient.Response(200,"x".repeat(65537)),new PortfolioClient.Response(200,TOKEN),new PortfolioClient.Response(200,"{}"),new PortfolioClient.Response(200,envelope(Map.of("state","PUBLISHED","visibility","public","documentId","doc-test"))))) {
            var invalid=new PortfolioClient("http://127.0.0.1:3000",7,()->TOKEN,r->CompletableFuture.completedFuture(response));
            rejects(()->invalid.call(7,"portfolio.preview",Map.of("documentId","doc-test")).join());
        }
        Path catalog=Path.of(System.getenv().getOrDefault("JEBRIS_CONTRACTS_DIR","../career-on-codex/contracts/v1")).resolve("commands/catalog.json");
        PortfolioManifest.validate(Path.of("config/portfolio-extension.json"),catalog);check(true);
        Path altered=Files.createTempFile("ps-i5-manifest-",".json");
        try {Files.writeString(altered,Files.readString(Path.of("config/portfolio-extension.json")).replace("\"defaultEnabled\": false","\"defaultEnabled\": true"));rejects(()->PortfolioManifest.validate(altered,catalog));}
        finally {Files.deleteIfExists(altered);}
        System.out.println("PortfolioCommandsTest checks="+checks);
    }
}
