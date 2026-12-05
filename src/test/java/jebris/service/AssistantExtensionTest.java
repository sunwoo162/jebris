package jebris.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import jebris.dao.ChatLogDAO;
import jebris.dao.ScheduleDAO;
import jebris.dto.ChatLog;
import jebris.dto.Member;
import jebris.dto.Schedule;
import jebris.extension.ExtensionManifest;
import jebris.extension.ExtensionRouter;
import jebris.extension.commands.WorkspaceCommands;
import jebris.extension.commands.WorkspaceCatalog;
import jebris.util.Json;

public class AssistantExtensionTest {
    private static final String INTENT = "devlog.pr_summary";
    private static final String USER_REF = "usr_synthetic-test";
    private static final String SPEECH = "검토 대기 중인 PR이 있어요.";
    private static final String UNAVAILABLE = "개발 기록 기능을 지금 불러오지 못했어요. 연결 설정을 확인한 뒤 같은 명령을 다시 요청해 주세요.";

    public static void main(String[] args) throws Exception {
        checkWorkspaceCoreIsolation();
        String manifestJson = Files.readString(Path.of("extensions/devlog.json"));
        ExtensionManifest manifest = ExtensionManifest.parse("devlog.json", manifestJson);
        String valid = Json.stringify(Map.of("schemaVersion", 1, "intent", INTENT, "speech", SPEECH));
        List<String> requests = new ArrayList<>();
        Fixture fixture = new Fixture(router(manifest, (target, body) -> {
            check(target.equals(manifest), "selects devlog");
            requests.add(body);
            return CompletableFuture.completedFuture(valid);
        }));
        for (String query : List.of("최근 PR 요약", "pr 보여줘", "오늘 PR 알려줘", "PR?", "PR을 읽어줘",
                "PR의 활동", "새 PR들", "PR을 보여줄래", "(PR) 재확인", "최근 PR#12 확인", "PR 목록",
                "커밋", "오늘 커밋만", "커밋이 뭐야", "커밋 기록", "직전 커밋점검", "커밋을 봐줘",
                "커밋 요약해줘", "커밋 목록 synthetic@example.invalid", INTENT)) {
            AssistantReply reply = fixture.assistant.handle(fixture.member, query, true);
            check(reply.isOk() && SPEECH.equals(reply.getAnswer()), "successful extension route: " + query);
        }
        check(requests.size() == 20, "one extension call per request");
        Map<String, Object> payload = Json.asMap(Json.parse(requests.get(19)));
        check(payload.equals(Map.of("schemaVersion", 1L, "intent", INTENT, "userRef", USER_REF, "slots", Map.of(),
                "locale", "ko-KR", "outputs", List.of("voice", "card"))), "request has only protocol fields");
        check(requests.stream().allMatch(requests.get(19)::equals), "no raw text or member data");
        fixture.expectNoCoreCalls();
        fixture.checkCoreSchedule();
        checkUnrelatedFollowUpFiltersScheduleTitle();
        Fixture falsePositive = new Fixture(router(manifest, (target, body) -> {
            throw new AssertionError("ASCII keyword must not match inside another word");
        }));
        falsePositive.assistant.handle(falsePositive.member, "preview the schedule", false);
        check(falsePositive.chatCount == 1, "non-matching word uses the core path");
        Fixture unlinked = new Fixture(new ExtensionRouter(List.of(manifest), id -> null, (target, body) -> {
            throw new AssertionError("unlinked accounts must not reach the transport");
        }));
        check(UNAVAILABLE.equals(unlinked.assistant.handle(unlinked.member, "최근 PR", false).getAnswer()),
                "unlinked accounts receive a local extension failure");
        unlinked.expectNoCoreCalls();

        for (String bad : List.of("malformed", "{\"schemaVersion\":2,\"intent\":\"devlog.pr_summary\",\"speech\":\"x\"}",
                "{\"schemaVersion\":1,\"intent\":\"query_schedule\",\"speech\":\"외부 오류\"}",
                "{\"schemaVersion\":1,\"intent\":\"devlog.pr_summary\",\"speech\":\"  \"}")) {
            assertUnavailable(manifest, CompletableFuture.completedFuture(bad));
        }
        assertUnavailable(manifest, CompletableFuture.failedFuture(new IllegalStateException("synthetic failure")));
        Fixture unavailable = new Fixture(router(manifest, (target, body) -> {
            throw new IllegalStateException("fixture transport failure");
        }));
        check(UNAVAILABLE.equals(unavailable.assistant.handle(unavailable.member, "최근 PR", true).getAnswer()),
                "synchronous transport failures stay isolated");
        unavailable.expectNoCoreCalls();
        unavailable.checkCoreSchedule();

        CompletableFuture<String> pending = new CompletableFuture<>();
        long before = System.nanoTime();
        assertUnavailable(manifest, pending);
        long millis = (System.nanoTime() - before) / 1_000_000;
        check(millis >= 2500 && millis < 3500, "3000 ms timeout, actual " + millis + " ms");
        check(pending.isCancelled(), "cancel timed-out exchange");
        System.out.println("AssistantExtensionTest passed (20 matched routes, 0 matched model calls)");
    }

    private static void checkWorkspaceCoreIsolation(){
        ExtensionRouter none=new ExtensionRouter(List.of(),id->null,(target,body)->{throw new AssertionError("no legacy extension call");});
        WorkspaceCatalog catalog=WorkspaceCatalog.load(Path.of(jebris.testutil.TestContracts.root().toString(),"commands","catalog.json"));
        WorkspaceCommands commands=new WorkspaceCommands(catalog,(c,m,i)->CompletableFuture.failedFuture(new IllegalStateException("synthetic backend offline")),java.time.Clock.systemUTC());
        Fixture f=new Fixture(none,commands);
        for(String query:List.of("포트폴리오 만들어줘","portfolio.experience_search synthetic","portfolio.preview synthetic","Studio 초안 확인")){
            AssistantReply reply=f.assistant.handle(f.member,query,true,"server-session");
            check(reply.getAnswer().contains("비활성"),"disabled Studio stays before model/history/voice");
        }
        f.expectNoCoreCalls();
        check(f.assistant.handle(f.member,"공고 찾아줘",true,"server-session").getAnswer().contains("처리하지 못"),"matched workspace failure remains local");f.expectNoCoreCalls();f.checkCoreSchedule();
    }

    private static void assertUnavailable(ExtensionManifest manifest, CompletableFuture<String> transportResult) {
        Fixture fixture = new Fixture(router(manifest, (target, body) -> transportResult));
        AssistantReply reply = fixture.assistant.handle(fixture.member, "최근 PR", true);
        check(reply.isOk() && UNAVAILABLE.equals(reply.getAnswer()), "unavailable only for this extension");
        fixture.expectNoCoreCalls();
        fixture.checkCoreSchedule();
    }

    private static ExtensionRouter router(ExtensionManifest manifest, ExtensionRouter.Transport transport) {
        return new ExtensionRouter(List.of(manifest), id -> id == 314 ? USER_REF : null, transport);
    }

    private static void checkUnrelatedFollowUpFiltersScheduleTitle() {
        Member member = new Member();
        member.setMemberId(314);
        List<ChatLog> turns = new ArrayList<>();
        for (String[] turn : new String[][] {
                {"그게 뭐였지?", "합성 세미나 ALPHA예요."},
                {"그 밖에는?", "BORROWED 제목은 다른 회원의 합성 일정이에요."},
                {"광합성이 뭐야?", "빛으로 양분을 만들어요."}
        }) {
            ChatLog log = new ChatLog();
            log.setQuestion(turn[0]);
            log.setAnswer(turn[1]);
            turns.add(log);
        }
        ScheduleDAO schedules = new ScheduleDAO() {
            @Override
            public List<String> findCurrentTitles(long memberId) {
                check(memberId == member.getMemberId(), "title lookup must be scoped to the signed-in member");
                return List.of("합성 세미나 alpha", "unused private title", " ");
            }

            @Override
            public List<Schedule> findBetween(long memberId, LocalDateTime from, LocalDateTime to) {
                throw new AssertionError("unrelated request must not load the schedule list");
            }
        };
        ChatLogDAO history = new ChatLogDAO() {
            @Override
            public List<ChatLog> findRecent(long memberId, int count) {
                return turns;
            }

            @Override
            public long insert(ChatLog log) {
                return 1;
            }
        };
        JebService model = new JebService() {
            @Override
            public String chat(List<Map<String, Object>> messages, int maxTokens) {
                String prompt = Json.stringify(messages);
                check(!prompt.contains("그게 뭐였지?") && !prompt.contains("합성 세미나")
                        && !prompt.contains("unused private title"), "local titles and the matching turn must stay local");
                check(prompt.contains("그 밖에는?") && prompt.contains("BORROWED")
                        && prompt.contains("빛으로 양분을 만들어요.") && prompt.contains("그거 다시 설명해줘"),
                        "other turns and the follow-up are retained");
                return "{\"intent\":\"chat\",\"answer\":\"다시 설명할게요.\"}";
            }
        };
        ExtensionRouter none = new ExtensionRouter(List.of(), id -> null, (target, body) -> {
            throw new AssertionError("no extension transport expected");
        });
        check(new AssistantService(none, model, schedules, history).handle(member, "그거 다시 설명해줘", false).isOk(),
                "follow-up proceeds to the synthetic model");
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    private static final class Fixture {
        private final Member member = new Member();
        private final AssistantService assistant;
        private int chatCount;
        private int ttsCount;
        private int scheduleReads;
        private int historyReads;
        private int historyWrites;

        Fixture(ExtensionRouter router) {this(router,WorkspaceCommands.disabled());}
        Fixture(ExtensionRouter router,WorkspaceCommands commands) {
            member.setMemberId(314);
            member.setMemberName("합성 회원");
            member.setLoginId("synthetic@example.invalid");
            JebService ai = new JebService() {
                @Override
                public String chat(List<Map<String, Object>> messages, int maxTokens) {
                    chatCount++;
                    return "{\"intent\":\"query_schedule\",\"answer\":\"개인 일정이에요.\"}";
                }

                @Override
                public byte[] speak(String text, String voice) {
                    ttsCount++;
                    return new byte[] {1};
                }
            };
            ScheduleDAO schedules = new ScheduleDAO() {
                @Override
                public List<Schedule> findBetween(long memberId, LocalDateTime from, LocalDateTime to) {
                    scheduleReads++;
                    return List.of();
                }
            };
            ChatLogDAO history = new ChatLogDAO() {
                @Override
                public List<ChatLog> findRecent(long memberId, int count) {
                    historyReads++;
                    return List.of();
                }

                @Override
                public long insert(ChatLog log) {
                    historyWrites++;
                    return 1;
                }
            };
            assistant = new AssistantService(router, ai, schedules, history,commands);
        }

        void expectNoCoreCalls() {
            check(chatCount == 0 && ttsCount == 0, "matched commands never reach AI Hub");
            check(scheduleReads == 0 && historyReads == 0 && historyWrites == 0,
                    "extension path does not access personal data or seed model history with extension output");
        }

        void checkCoreSchedule() {
            AssistantReply reply = assistant.handle(member, "오늘 일정 알려줘", false);
            check(reply.isOk() && "query_schedule".equals(reply.getIntent()), "base schedule handling survives");
            check(chatCount == 1 && scheduleReads == 1 && historyReads == 1 && historyWrites == 1,
                    "unmatched request uses the original handling path once");
        }
    }
}
