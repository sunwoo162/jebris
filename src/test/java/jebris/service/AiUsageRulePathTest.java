package jebris.service;

import static jebris.service.AiUsageMeterTest.check;
import static jebris.service.AiUsageMeterTest.expect;
import static jebris.service.AiUsageMeterTest.kst;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import jebris.dto.InterestSettings;
import jebris.service.AiUsageMeterTest.FakeHub;
import jebris.service.AiUsageMeterTest.MovableClock;
import jebris.service.InterestService.Action;

/**
 * P4-C 규칙 경로 AI 0회 회귀 (ADR-014, REQ-NFR-012): 아침 브리핑·관심 결정·공고 알림 판단은 대화 모델
 * (flash-next)을 부르지 않는다.
 *  1) 실행: 규칙 경로를 가짜 AI Hub를 단 계측기와 함께 돌려 /chat/completions 0회, 크레딧 0을 확인한다.
 *  2) 원본: 규칙 경로 파일에 대화 모델로 가는 길(JebService 생성, .chat(, AssistantService …)이 없다.
 */
public class AiUsageRulePathTest {
    private static final long A = 1;

    /** 대화 모델로 가는 길. 음성 합성은 {@code JebService()::speak} 메서드 참조로만 허용한다. */
    static final Pattern CHAT_PATH = Pattern.compile(
            "\\.chat\\s*\\(|::chat\\b|new\\s+AssistantService\\b|\\bAssistantService\\s+\\w+\\s*[=;]|PromptBuilder|chat/completions|flash-next|chatModel"
                    + "|new\\s+JebService\\s*\\(\\s*\\)(?!\\s*::\\s*speak\\b)");

    /** 규칙만 쓰는 경로 (브리핑, 관심 결정, 공고 알림 판단, 받은 알림함) */
    static final List<String> RULE_GLOBS = List.of(
            "src/main/java/jebris/service/Briefing", "src/main/java/jebris/service/Interest",
            "src/main/java/jebris/service/OpportunityBrief", "src/main/java/jebris/extension/opportunity/",
            "src/main/java/jebris/controller/Briefing", "src/main/java/jebris/controller/Inbox",
            "src/main/java/jebris/controller/Today", "src/main/java/jebris/dao/Interest",
            "src/main/java/jebris/dao/Notification");

    public static void main(String[] args) throws Exception {
        detectorCatchesChatPaths();
        int scanned = ruleSourcesNeverReachChat();
        briefingAndDecisionsMakeZeroChatCalls();
        System.out.println("AiUsageRulePathTest passed (" + scanned + " rule-path files scanned)");
    }

    private static void detectorCatchesChatPaths() {
        check(CHAT_PATH.matcher("jeb.chat(messages, 600)").find(), "direct chat call");
        check(CHAT_PATH.matcher("new AssistantService()").find(), "assistant");
        check(CHAT_PATH.matcher("private final AssistantService assistant = x;").find(), "assistant field");
        check(!CHAT_PATH.matcher("LocalDate.now(AssistantService.ZONE)").find(), "the shared time zone constant is not a call");
        check(CHAT_PATH.matcher("JebService j = new JebService();").find(), "a full client instance");
        check(!CHAT_PATH.matcher("new BriefingSpeech(new JebService()::speak)").find(), "speech-only reference allowed");
        check(!CHAT_PATH.matcher("BriefingService.summary(counts)").find(), "rule code passes");
    }

    private static int ruleSourcesNeverReachChat() throws IOException {
        List<String> offenders = new ArrayList<>();
        int scanned = 0;
        try (Stream<Path> files = Files.walk(Paths.get("src/main/java/jebris"))) {
            for (Path p : (Iterable<Path>) files.filter(f -> f.toString().endsWith(".java"))::iterator) {
                String unix = p.toString().replace('\\', '/');
                if (RULE_GLOBS.stream().noneMatch(unix::startsWith)) continue;
                scanned++;
                String source = Files.readString(p, StandardCharsets.UTF_8);
                if (CHAT_PATH.matcher(source).find()) offenders.add(unix);
            }
        }
        check(scanned >= 15, "rule-path files found (" + scanned + ")");
        check(offenders.isEmpty(), "rule paths reference the chat model: " + offenders);
        return scanned;
    }

    private static void briefingAndDecisionsMakeZeroChatCalls() throws Exception {
        MovableClock clock = new MovableClock(kst("2026-12-02T07:05"));
        AiUsageMeter meter = new AiUsageMeter(clock);
        FakeHub hub = new FakeHub();
        JebService jeb = new JebService(hub, meter, new AiUsageReporter(false, null));

        // Opportunity decisions (interest actions) are pure rules over storage.
        InterestMemoryDAO interests = new InterestMemoryDAO();
        InterestService decisions = new InterestService(interests);
        for (Action action : Action.values()) decisions.apply(A, "OPP-1", action);
        InterestSettings settings = InterestSettings.defaults(A);
        settings.setVoiceOn(true);
        interests.saveSettings(settings);

        // Morning briefing: dispatch, today's briefing, status.
        BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
        for (int i = 1; i <= 5; i++) notifications.add(A, "OPP-" + i, "NEW_MATCH", "2026-12-20", null);
        notifications.add(A, "OPP-9", "CANCELLED", null, null);
        BriefingService briefings = new BriefingService(notifications, interests, clock);
        BriefingService.Dispatch dispatch = briefings.dispatch(A);
        check(dispatch.briefing() != null, "briefing generated");
        briefings.today(A);
        briefings.status(A);

        // Voice briefing uses the real JebService, but only its speak method.
        BriefingSpeech speech = new BriefingSpeech(jeb::speak);
        BriefingSpeech.Result spoken = speech.speak(A, settings, briefings.todayBriefing(A), "M1", clock.instant());
        check(spoken.audio() != null, "voice briefing produced");

        expect(0L, hub.count("/chat/completions"), "rule paths never call the chat model");
        expect(0, meter.chatCalls(), "no chat recorded");
        expect(0L, meter.creditsUsedToday(), "no chat credits spent");
        expect(1L, hub.count("/audio/speech"), "exactly one opt-in speech synthesis");
    }
}
