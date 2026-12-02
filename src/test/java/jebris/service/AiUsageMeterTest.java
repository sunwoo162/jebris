package jebris.service;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import jebris.util.Json;

/**
 * P4-C: 로컬 AI 사용량 계측, Seoul 날짜 한도, 한도 도달 시 차단/글만, 백엔드 보고 버퍼.
 * AI Hub는 가짜 전송 함수로 바꾼다 (네트워크·키·실제 AI 호출 없음).
 */
public class AiUsageMeterTest {

    /** 손으로 움직이는 시계 (UTC로 두어 Seoul 변환을 확인한다) */
    static final class MovableClock extends Clock {
        Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** AI Hub 대신 경로만 기록하고 정해진 본문을 돌려준다. */
    static final class FakeHub implements JebService.Transport {
        final List<String> paths = new ArrayList<>();
        final List<String> bodies = new ArrayList<>();
        String chatResponse = "{\"choices\":[{\"message\":{\"content\":\"안녕하세요\"}}],"
                + "\"usage\":{\"prompt_tokens\":1200,\"completion_tokens\":300}}";

        @Override
        public byte[] post(String path, String json, Duration timeout) {
            paths.add(path);
            bodies.add(json);
            if (path.equals("/audio/speech")) return new byte[] {1, 2, 3};
            return chatResponse.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }

        long count(String path) {
            return paths.stream().filter(path::equals).count();
        }
    }

    static Instant kst(String local) {
        return LocalDateTime.parse(local).atZone(AiUsageMeter.ZONE).toInstant();
    }

    static List<Map<String, Object>> messages(String text) {
        return List.of(Map.of("role", "user", "content", text));
    }

    public static void main(String[] args) throws Exception {
        recordsUsageFromResponse();
        estimatesWhenUsageMissing();
        chatBlocksAtDailyLimitUntilNextSeoulDay();
        speechDegradesToTextAtSecondsLimit();
        assistantShowsFriendlyLimitMessageAndTextOnly();
        reportsAreBufferedBoundedAndNotSentByDefault();
        enabledReporterRetriesWithSameKey();
        recordsCarryNoPromptText();
        System.out.println("AiUsageMeterTest passed");
    }

    private static void recordsUsageFromResponse() throws Exception {
        MovableClock clock = new MovableClock(kst("2026-12-02T09:00"));
        AiUsageMeter meter = new AiUsageMeter(clock);
        AiUsageReporter reporter = new AiUsageReporter(false, null);
        FakeHub hub = new FakeHub();
        JebService jeb = new JebService(hub, meter, reporter);
        check("안녕하세요".equals(jeb.chat(messages("hi"), 600)), "answer unchanged");
        expect(1500L, meter.creditsUsedToday(), "usage.prompt_tokens + completion_tokens (1 credit/token [가정])");
        hub.chatResponse = "{\"choices\":[{\"message\":{\"content\":\"네\"}}],"
                + "\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":2,\"credits\":7}}";
        jeb.chat(messages("hi"), 600);
        expect(1507L, meter.creditsUsedToday(), "reported credits win over the estimate");
        expect(2, reporter.size(), "both calls buffered for the backend");
        String body = AiUsageReporter.body(List.of(meter.recordChat("flash-next", 1, 1, 7, false)));
        Map<String, Object> parsed = Json.asMap(Json.parse(body));
        expect(1L, parsed.get("schemaVersion"), "schemaVersion");
        Map<String, Object> rec = Json.asMap(Json.asList(parsed.get("records")).get(0));
        expect("2026-12-02T09:00:00+09:00", rec.get("occurredAt"), "Seoul offset time");
        expect(7L, rec.get("credits"), "reported credits sent");
    }

    private static void estimatesWhenUsageMissing() throws Exception {
        AiUsageMeter meter = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")));
        FakeHub hub = new FakeHub();
        hub.chatResponse = "{\"choices\":[{\"message\":{\"content\":\"abcd\"}}]}";
        JebService jeb = new JebService(hub, meter, new AiUsageReporter(false, null));
        jeb.chat(messages("0123456789"), 600);
        expect(14L, meter.creditsUsedToday(), "no usage: prompt chars + answer chars [가정]");
        hub.chatResponse = "not json";
        try {
            jeb.chat(messages("0123456789"), 600);
            throw new AssertionError("unparseable answer must fail");
        } catch (JebException e) {
            expect(502, e.getStatus(), "parse failure status");
        }
        expect(24L, meter.creditsUsedToday(), "a made call is still counted even when its answer is unreadable");
    }

    private static void chatBlocksAtDailyLimitUntilNextSeoulDay() throws Exception {
        MovableClock clock = new MovableClock(kst("2026-12-02T09:00"));
        AiUsageMeter meter = new AiUsageMeter(clock, 3000, 600, 0, 1000, 1000, 5);
        FakeHub hub = new FakeHub();
        JebService jeb = new JebService(hub, meter, new AiUsageReporter(false, null));
        jeb.chat(messages("a"), 600);
        jeb.chat(messages("b"), 600);
        expect(3000L, meter.creditsUsedToday(), "limit reached");
        try {
            jeb.chat(messages("c"), 600);
            throw new AssertionError("chat must be blocked at the limit");
        } catch (JebException e) {
            expect(429, e.getStatus(), "limit status");
            check(e.getMessage().startsWith("오늘은 AI 사용 한도에 도달했어요"), "friendly limit message");
        }
        expect(2L, hub.count("/chat/completions"), "blocked chat never reaches AI Hub");
        expect(1, meter.blockedChats(), "blocked count");
        clock.now = kst("2026-12-02T23:59:59");
        check(!meter.canChat(), "still blocked one second before midnight KST");
        clock.now = kst("2026-12-03T00:00");
        jeb.chat(messages("d"), 600);
        expect(3L, hub.count("/chat/completions"), "next Seoul day resumes");
        expect(1500L, meter.creditsUsedToday(), "counter reset at 00:00 KST");
    }

    private static void speechDegradesToTextAtSecondsLimit() throws Exception {
        AiUsageMeter meter = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")), 10000, 10, 0, 1000, 1000, 5);
        FakeHub hub = new FakeHub();
        JebService jeb = new JebService(hub, meter, new AiUsageReporter(false, null));
        jeb.speak("가나다라마바사아자차", "M1");
        expect(2L, meter.ttsSecondsUsedToday(), "10 chars / 5 per second");
        jeb.speak("가".repeat(40), "M1");
        expect(10L, meter.ttsSecondsUsedToday(), "at the seconds limit");
        try {
            jeb.speak("가", "M1");
            throw new AssertionError("speech must be blocked");
        } catch (JebException e) {
            expect(429, e.getStatus(), "limit status");
            check(e.getMessage().contains("음성 사용 한도"), "speech limit message");
        }
        expect(2L, hub.count("/audio/speech"), "blocked speech never reaches AI Hub");
        expect(0L, meter.creditsUsedToday(), "speech is budgeted in seconds, not chat credits");
    }

    private static void assistantShowsFriendlyLimitMessageAndTextOnly() throws Exception {
        // Through the existing AssistantService error handling (not modified): the limit message is the reply,
        // and a speech limit leaves the text answer with a TTS error instead of audio.
        AiUsageMeter exhausted = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")), 1, 1, 0, 1000, 1000, 5);
        exhausted.recordChat("flash-next", 5, 0, null, false);
        FakeHub hub = new FakeHub();
        AssistantReply blocked = assistant(new JebService(hub, exhausted, new AiUsageReporter(false, null)))
                .handle(member(), "안녕", true);
        check(!blocked.isOk(), "blocked chat is an error reply");
        check(blocked.getAnswer().startsWith("오늘은 AI 사용 한도에 도달했어요"), "friendly limit message shown");

        AiUsageMeter ttsOnlyOut = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")), 10000, 1, 0, 1000, 1000, 5);
        ttsOnlyOut.recordSpeech("supertonic", 5);
        FakeHub hub2 = new FakeHub();
        hub2.chatResponse = "{\"choices\":[{\"message\":{\"content\":\"{\\\"intent\\\":\\\"chat\\\",\\\"answer\\\":\\\"좋은 아침이에요.\\\"}\"}}]}";
        AssistantReply textOnly = assistant(new JebService(hub2, ttsOnlyOut, new AiUsageReporter(false, null)))
                .handle(member(), "안녕", true);
        check(textOnly.isOk(), "chat still answers");
        expect("좋은 아침이에요.", textOnly.getAnswer(), "text answer kept");
        Map<String, Object> view = textOnly.toMap();
        check(view.get("audio") == null, "no audio");
        check(String.valueOf(view.get("ttsError")).contains("음성 사용 한도"), "speech limit explained, text only");
        expect(0L, hub2.count("/audio/speech"), "speech never called");

        AiUsageMeter speechOut = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")), 10000, 1, 0, 1000, 1000, 5);
        speechOut.recordSpeech("supertonic", 5);
        BriefingSpeech speech = new BriefingSpeech(new JebService(hub, speechOut, new AiUsageReporter(false, null))::speak);
        jebris.dto.InterestSettings settings = jebris.dto.InterestSettings.defaults(1);
        settings.setVoiceOn(true);
        BriefingService.Briefing briefing = new BriefingService.Briefing(java.time.LocalDate.of(2026, 12, 2), List.of(),
                Map.of("NEW_MATCH", 1), BriefingService.summary(Map.of("NEW_MATCH", 1)), true);
        try {
            speech.speak(1, settings, briefing, "M1", kst("2026-12-02T09:00"));
            throw new AssertionError("speech limit must surface");
        } catch (JebException e) {
            check(e.getMessage().contains("글로 확인"), "briefing falls back to text");
        }
        expect(0L, hub.count("/audio/speech") + hub.count("/chat/completions"), "no AI Hub call while exhausted");
    }

    private static void reportsAreBufferedBoundedAndNotSentByDefault() throws Exception {
        List<String> sent = new ArrayList<>();
        AiUsageReporter disabled = new AiUsageReporter(false, (body, key) -> sent.add(body));
        AiUsageMeter meter = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")));
        for (int i = 0; i < AiUsageReporter.MAX_BUFFER + 5; i++) {
            disabled.enqueue(meter.recordChat("flash-next", 1, 1, null, false));
        }
        expect(AiUsageReporter.MAX_BUFFER, disabled.size(), "buffer is bounded");
        expect(5, disabled.dropped(), "oldest dropped and counted");
        expect(0, disabled.flush(), "sending is disabled by default");
        check(sent.isEmpty(), "disabled reporter never calls the sender");
        check(!AiUsageReporter.shared().enabled(), "production reporter is disabled");
    }

    private static void enabledReporterRetriesWithSameKey() throws Exception {
        List<String> keys = new ArrayList<>();
        boolean[] fail = {true};
        AiUsageReporter reporter = new AiUsageReporter(true, (body, key) -> {
            keys.add(key);
            if (fail[0]) throw new IOException("synthetic");
        });
        AiUsageMeter meter = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")));
        for (int i = 0; i < 150; i++) reporter.enqueue(meter.recordChat("flash-next", 1, 1, null, false));
        try {
            reporter.flush();
            throw new AssertionError("failure propagates");
        } catch (IOException expected) {
            expect(150, reporter.size(), "nothing lost on failure");
        }
        fail[0] = false;
        expect(100, reporter.flush(), "one batch of at most 100");
        expect(keys.get(0), keys.get(1), "retry reuses the Idempotency-Key");
        check(keys.get(0).matches("[A-Za-z0-9_-]{8,80}"), "key fits the /v1 Idempotency-Key rule");
        expect(50, reporter.flush(), "rest");
        check(!keys.get(2).equals(keys.get(0)), "new batch, new key");
        expect(0, reporter.size(), "drained");
    }

    private static void recordsCarryNoPromptText() throws Exception {
        AiUsageMeter meter = new AiUsageMeter(new MovableClock(kst("2026-12-02T09:00")));
        AiUsageReporter reporter = new AiUsageReporter(true, (body, key) -> {
            if (body.contains("비밀 일정") || body.contains("합성 회원")) throw new AssertionError("prompt text leaked");
        });
        FakeHub hub = new FakeHub();
        JebService jeb = new JebService(hub, meter, reporter);
        jeb.chat(messages("합성 회원의 비밀 일정"), 600);
        jeb.speak("합성 회원의 비밀 일정", "F1");
        expect(2, reporter.flush(), "both reported");
        check(hub.bodies.get(0).contains("비밀 일정"), "prompt content itself is unchanged (P2-F)");
    }

    static jebris.dto.Member member() {
        jebris.dto.Member m = new jebris.dto.Member();
        m.setMemberId(314);
        m.setMemberName("합성 회원");
        return m;
    }

    static AssistantService assistant(JebService jeb) {
        jebris.extension.ExtensionRouter none = new jebris.extension.ExtensionRouter(List.of(), id -> null,
                (target, body) -> {
                    throw new AssertionError("no extension call");
                });
        jebris.dao.ScheduleDAO schedules = new jebris.dao.ScheduleDAO() {
            @Override
            public List<jebris.dto.Schedule> findBetween(long memberId, LocalDateTime from, LocalDateTime to) {
                return List.of();
            }
        };
        jebris.dao.ChatLogDAO history = new jebris.dao.ChatLogDAO() {
            @Override
            public List<jebris.dto.ChatLog> findRecent(long memberId, int count) {
                return List.of();
            }

            @Override
            public long insert(jebris.dto.ChatLog log) {
                return 1;
            }
        };
        return new AssistantService(none, jeb, schedules, history);
    }

    static void expect(Object expected, Object actual, String description) {
        if (!expected.equals(actual)) {
            throw new AssertionError(description + ": expected " + expected + " but was " + actual);
        }
    }

    static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
