package jebris.service;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.regex.Pattern;

import jebris.util.AppConfig;

/**
 * 제브리스 로컬 AI Hub 일일 예산 (P4-C, REQ-CO-009, REQ-NFR-012).
 *
 * <p>하루는 Asia/Seoul 날짜다. 날짜가 바뀌면 카운터를 0으로 되돌린다 (메모리만, 서버 재시작 시 0부터:
 * 보수적이지 않으므로 백엔드 원장이 기준이다).
 *  - 대화(flash-next): 오늘 크레딧이 한도(기본 10,000)에 닿으면 {@link #canChat()}이 false.
 *  - 음성(supertonic): 이번 음성 추정 초를 더해 한도(기본 600초)를 넘으면 {@link #canSpeak(int)}이 false.
 *
 * <p>크레딧 공식 [가정]: AI Hub가 응답 usage에 크레딧을 주면 그 값을 쓰고, 없으면
 * {@code perCall + ceil(prompt*promptPer1k/1000 + completion*completionPer1k/1000)}, 기본 0/1000/1000
 * (토큰 1개 = 1크레딧, 일부러 넉넉히 센다). 응답에 usage가 없으면 토큰 수를 글자 수로 추정한다 [가정].
 * 음성 초 [가정]: 글자 {@link #DEFAULT_CHARS_PER_SECOND}자 = 1초로 올림.
 * 설정 키: jeb.dailyCreditLimit, jeb.ttsDailySeconds, jeb.creditPerCall, jeb.creditPromptPer1k,
 * jeb.creditCompletionPer1k, jeb.ttsCharsPerSecond.
 */
public final class AiUsageMeter {
    public static final ZoneId ZONE = ZoneId.of("Asia/Seoul");
    public static final int DEFAULT_DAILY_CREDITS = 10_000;
    public static final int DEFAULT_TTS_SECONDS = 600;
    public static final int DEFAULT_CHARS_PER_SECOND = 5;
    private static final Pattern MODEL = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._:-]{0,63}");

    private static AiUsageMeter shared;

    private final Clock clock;
    private final int dailyCredits;
    private final int dailyTtsSeconds;
    private final int perCall;
    private final int promptPer1k;
    private final int completionPer1k;
    private final int charsPerSecond;

    private LocalDate day;
    private long creditsUsed;
    private long ttsSecondsUsed;
    private int chatCalls;
    private int ttsCalls;
    private int blockedChats;
    private int blockedSpeech;

    public AiUsageMeter(Clock clock, int dailyCredits, int dailyTtsSeconds, int perCall, int promptPer1k,
            int completionPer1k, int charsPerSecond) {
        this.clock = Objects.requireNonNull(clock);
        if (dailyCredits < 1 || dailyTtsSeconds < 1 || perCall < 0 || promptPer1k < 0 || completionPer1k < 0
                || charsPerSecond < 1) {
            throw new IllegalArgumentException("Invalid AI usage budget");
        }
        this.dailyCredits = dailyCredits;
        this.dailyTtsSeconds = dailyTtsSeconds;
        this.perCall = perCall;
        this.promptPer1k = promptPer1k;
        this.completionPer1k = completionPer1k;
        this.charsPerSecond = charsPerSecond;
    }

    /** 기본값(10,000크레딧, 600초, 토큰 1개 = 1크레딧, 5자/초) */
    public AiUsageMeter(Clock clock) {
        this(clock, DEFAULT_DAILY_CREDITS, DEFAULT_TTS_SECONDS, 0, 1000, 1000, DEFAULT_CHARS_PER_SECOND);
    }

    /** 운영용 프로세스 공용 계측기. config.properties 값이 잘못되면 기본값을 쓴다. */
    public static synchronized AiUsageMeter shared() {
        if (shared == null) {
            shared = new AiUsageMeter(Clock.systemUTC(),
                    positive("jeb.dailyCreditLimit", DEFAULT_DAILY_CREDITS, 1),
                    positive("jeb.ttsDailySeconds", DEFAULT_TTS_SECONDS, 1),
                    positive("jeb.creditPerCall", 0, 0),
                    positive("jeb.creditPromptPer1k", 1000, 0),
                    positive("jeb.creditCompletionPer1k", 1000, 0),
                    positive("jeb.ttsCharsPerSecond", DEFAULT_CHARS_PER_SECOND, 1));
        }
        return shared;
    }

    private static int positive(String key, int fallback, int min) {
        try {
            int v = Integer.parseInt(AppConfig.get(key, String.valueOf(fallback)));
            return v >= min ? v : fallback;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private void roll() {
        LocalDate today = LocalDate.ofInstant(clock.instant(), ZONE);
        if (!today.equals(day)) {
            day = today;
            creditsUsed = 0;
            ttsSecondsUsed = 0;
        }
    }

    /** 오늘 대화 크레딧이 남았는지. false면 대화 모델을 부르지 않는다. */
    public synchronized boolean canChat() {
        roll();
        boolean ok = creditsUsed < dailyCredits;
        if (!ok) blockedChats++;
        return ok;
    }

    /** 이 길이의 음성을 합성해도 오늘 음성 한도를 넘지 않는지. */
    public synchronized boolean canSpeak(int seconds) {
        roll();
        boolean ok = ttsSecondsUsed + seconds <= dailyTtsSeconds;
        if (!ok) blockedSpeech++;
        return ok;
    }

    public int estimateCredits(int promptTokens, int completionTokens) {
        long c = perCall + (((long) promptTokens * promptPer1k + (long) completionTokens * completionPer1k) + 999) / 1000;
        return (int) Math.min(Integer.MAX_VALUE, c);
    }

    /** 글자 수 → 음성 추정 초 (올림, 최소 1초) */
    public int ttsSeconds(int chars) {
        return Math.max(1, (chars + charsPerSecond - 1) / charsPerSecond);
    }

    public synchronized AiUsageRecord recordChat(String model, int promptTokens, int completionTokens,
            Integer reportedCredits, boolean cached) {
        roll();
        int credits = cached ? 0 : reportedCredits != null ? reportedCredits
                : estimateCredits(promptTokens, completionTokens);
        creditsUsed += credits;
        chatCalls++;
        return new AiUsageRecord(clock.instant(), "chat", model(model), Math.max(0, promptTokens),
                Math.max(0, completionTokens), cached ? null : reportedCredits, credits, 0, cached);
    }

    public synchronized AiUsageRecord recordSpeech(String model, int chars) {
        roll();
        int seconds = ttsSeconds(chars);
        ttsSecondsUsed += seconds;
        ttsCalls++;
        return new AiUsageRecord(clock.instant(), "tts", model(model), 0, 0, null, 0, seconds, false);
    }

    private static String model(String model) {
        return model != null && MODEL.matcher(model).matches() ? model : "unknown";
    }

    public synchronized long creditsUsedToday() {
        roll();
        return creditsUsed;
    }

    public synchronized long ttsSecondsUsedToday() {
        roll();
        return ttsSecondsUsed;
    }

    public synchronized int chatCalls() {
        return chatCalls;
    }

    public synchronized int ttsCalls() {
        return ttsCalls;
    }

    public synchronized int blockedChats() {
        return blockedChats;
    }

    public synchronized int blockedSpeech() {
        return blockedSpeech;
    }
}
