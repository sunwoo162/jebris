package jebris.extension.portfolio;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import jebris.util.Json;

/** Rule-only Studio entry before AI/history. Explicit draft confirmation stays session-bound. */
public final class PortfolioCommands {
    private static final String UNAVAILABLE = "포트폴리오 연결은 기본 비활성이에요. 로컬 Studio에서 작업해 주세요.";
    private record Pending(Map<String,Object> input, long expires, boolean uncertain) {}
    private final Map<String,Pending> pending = new LinkedHashMap<>();
    private final PortfolioClient client;
    private final Clock clock;
    public PortfolioCommands(PortfolioClient client, Clock clock) {this.client=client;this.clock=clock;}
    public static PortfolioCommands disabled() {return new PortfolioCommands(null,Clock.systemUTC());}
    public static boolean acceptsChatLength(String text) {
        return text!=null && text.length()<=(text.strip().startsWith("portfolio.build ")?2048:500);
    }
    public static PortfolioCommands configured() {return configured(System::getenv);}
    public static PortfolioCommands configured(Function<String,String> env) {
        if (!"true".equals(env.apply("JEBRIS_PORTFOLIO_ENABLED"))) return disabled();
        try {
            PortfolioManifest.validate(java.nio.file.Path.of(env.apply("JEBRIS_PORTFOLIO_MANIFEST")),
                    java.nio.file.Path.of(env.apply("JEBRIS_WORKSPACE_COMMAND_CATALOG")));
            return new PortfolioCommands(new PortfolioClient(env.apply("JEBRIS_STUDIO_API"),
                    Long.parseLong(env.apply("JEBRIS_STUDIO_MEMBER_ID")),()->env.apply("JEBRIS_STUDIO_SCOPED_TOKEN"),
                    PortfolioClient.production()),Clock.systemUTC());
        } catch (RuntimeException e) {return disabled();}
    }

    public synchronized Optional<String> answer(String raw, long member, String session) {
        if (raw==null) return Optional.empty();
        String text=raw.strip();
        boolean recognized=text.startsWith("portfolio.") || text.contains("포트폴리오") || text.startsWith("경험 검색");
        String key=member+":"+session;
        boolean confirmation=text.equals("Studio 초안 확인") || text.equals("Studio 다시 확인");
        boolean cancel=text.equals("Studio 취소");
        if (!recognized && !confirmation && !cancel) return Optional.empty();
        if (client==null) return Optional.of(UNAVAILABLE);
        if (member<=0 || session==null || session.isBlank() || session.length()>160 || text.length()>2048)
            return Optional.of("로그인한 대화에서 명령을 다시 확인해 주세요.");
        Pending saved=pending.get(key);
        if (confirmation || cancel) {
            if (saved==null) return Optional.of("이 대화에서 확인할 Studio 요청이 없어요.");
            if (cancel) {
                if (saved.uncertain) return Optional.of("이전 결과가 미확인이에요. Studio에서 확인하거나 Studio 다시 확인을 요청해 주세요.");
                pending.remove(key); return Optional.of("Studio 초안 요청을 취소했어요.");
            }
            if (!saved.uncertain && clock.millis()>saved.expires) {pending.remove(key);return Optional.of("확인 시간이 지났어요. 새로 요청해 주세요.");}
            if (saved.uncertain && !text.equals("Studio 다시 확인")) return Optional.of("이전 결과가 미확인이에요. Studio 다시 확인은 같은 멱등키만 사용해요.");
            try {String answer=call(member,"portfolio.build",saved.input);pending.remove(key);return Optional.of(answer);}
            catch (Exception e) {pending.put(key,new Pending(saved.input,saved.expires,true));return Optional.of("초안 저장 결과를 확인하지 못했어요. 자동 재전송하지 않아요. Studio에서 확인하거나 Studio 다시 확인을 요청해 주세요.");}
        }
        try {
            if (text.startsWith("portfolio.build ")) {
                if (saved!=null && saved.uncertain) return Optional.of("이전 미확인 초안을 먼저 확인해 주세요.");
                var input=Json.asMap(Json.parse(text.substring("portfolio.build ".length())));
                // Use the same shared-contract validation before confirmation and before HTTP.
                if(input==null)throw new IllegalArgumentException();
                PortfolioClient.validateDraftInput(input);
                pending.entrySet().removeIf(e -> !e.getValue().uncertain && e.getValue().expires<clock.millis());
                if (pending.size()>=128 && !pending.containsKey(key)) return Optional.of("Studio 확인 요청이 많아요. 기존 요청을 먼저 확인해 주세요.");
                var snapshot=new LinkedHashMap<String,Object>(input);snapshot.put("idempotencyKey",UUID.randomUUID().toString());
                pending.put(key,new Pending(Map.copyOf(snapshot),clock.millis()+300000,false));
                return Optional.of("공고/양식 고정 입력 "+Json.stringify(input)+"의 비공개 빈 초안을 만들까요? 검수 전이며 게시·제출하지 않아요. Studio 초안 확인 또는 Studio 취소라고 말씀해 주세요.");
            }
            if (text.startsWith("portfolio.experience_search ") || text.startsWith("경험 검색 ")) {
                String query=text.substring(text.startsWith("portfolio.")?"portfolio.experience_search ".length():"경험 검색 ".length());
                return Optional.of(call(member,"portfolio.experience_search",Map.of("query",query)));
            }
            if (text.startsWith("portfolio.preview ")) return Optional.of(call(member,"portfolio.preview",Map.of("documentId",text.substring("portfolio.preview ".length()))));
            return Optional.of("로컬 Studio에서 공고·양식을 선택해 주세요. portfolio.build는 postingId/postingVersion/templateId/templateVersion JSON과 확인이 필요해요. 경험 검색 또는 portfolio.preview 문서식별자도 사용할 수 있어요.");
        } catch (Exception e) {return Optional.of("Studio 명령을 처리하지 못했어요. 입력·연결·권한을 로컬 Studio에서 확인해 주세요.");}
    }
    private String call(long member,String command,Map<String,Object> input)throws Exception {
        var future=client.call(member,command,input);
        try {return future.get(3500,TimeUnit.MILLISECONDS);}
        catch (InterruptedException e) {future.cancel(true);Thread.currentThread().interrupt();throw e;}
        catch (java.util.concurrent.TimeoutException e) {future.cancel(true);throw e;}
    }
}
