package jebris.service;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import jebris.dto.InterestSettings;
import jebris.service.BriefingService.Briefing;

/**
 * 아침 브리핑을 음성(mp3)으로 바꿀지 정하고, 바꿀 때만 음성 합성(supertonic)을 부른다 (F-17, REQ-JEB-017).
 *
 * <p>읽는 글은 {@link BriefingService#summary}가 만든 규칙 문장 그대로다. 대화용 언어 모델은 쓰지 않는다
 * (ADR-014). 이 클래스가 받는 것은 음성 합성 함수 하나뿐이라 대화 모델을 부를 길이 없다.
 *
 * <p>음성 합성은 회원이 "음성으로 읽기"를 켰고(REQ-NOTI-014, 기본 꺼짐) 지금이 조용한 시간이 아닐 때만
 * 한다(REQ-NOTI-012). 같은 회원·같은 날·같은 문장·같은 목소리는 한 번만 합성하고 메모리에 둔 결과를
 * 다시 쓴다(REQ-JEB-017 "TTS 1회"). 보관 수는 {@link #MAX_CACHED}개로 묶는다.
 */
public final class BriefingSpeech {
    public static final int MAX_CACHED = 256;

    /** 음성 합성 함수. 운영에서는 {@code new JebService()::speak} */
    @FunctionalInterface
    public interface Tts {
        byte[] speak(String text, String voice) throws JebException;
    }

    /** 음성으로 읽어도 되는지. ALLOWED일 때만 음성 합성을 부른다. */
    public enum Gate {
        ALLOWED(""),
        NO_BRIEFING("오늘 브리핑이 아직 없어요."),
        VOICE_OFF("음성으로 읽기가 꺼져 있어요. 브리핑 설정에서 켤 수 있어요."),
        QUIET("지금은 조용한 시간이라 소리를 내지 않아요.");

        public final String message;

        Gate(String message) {
            this.message = message;
        }
    }

    /** audio는 gate가 ALLOWED일 때만 있다. cached는 이번에 합성하지 않고 보관본을 썼는지 */
    public record Result(Gate gate, byte[] audio, boolean cached) {}

    private final Tts tts;
    private final int maxCached;
    private final Map<String, byte[]> cache;

    public BriefingSpeech(Tts tts) {
        this(tts, MAX_CACHED);
    }

    BriefingSpeech(Tts tts, int maxCached) {
        this.tts = Objects.requireNonNull(tts);
        if (maxCached < 1) throw new IllegalArgumentException("Invalid cache size");
        this.maxCached = maxCached;
        this.cache = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
                return size() > BriefingSpeech.this.maxCached;
            }
        };
    }

    /** 규칙만 본다 (저장소·네트워크 없음). settings가 null이면 기본값(음성 꺼짐)으로 본다. */
    public static Gate gate(InterestSettings settings, Briefing briefing, Instant now) {
        Objects.requireNonNull(now);
        if (briefing == null) return Gate.NO_BRIEFING;
        if (settings == null || !settings.isVoiceOn()) return Gate.VOICE_OFF;
        if (BriefingPolicy.inQuietHours(settings, now)) return Gate.QUIET;
        return Gate.ALLOWED;
    }

    /** 화면에 "읽어 주기" 버튼을 켤지. 버튼을 눌러도 서버가 {@link #speak}에서 다시 검사한다. */
    public static boolean canSpeak(InterestSettings settings, Briefing briefing, Instant now) {
        return gate(settings, briefing, now) == Gate.ALLOWED;
    }

    /**
     * gate가 ALLOWED일 때만 음성 합성을 부른다. 아니면 합성 0회로 사유만 돌려준다.
     * 합성 실패(JebException)는 보관하지 않으므로 다음 요청에서 다시 시도한다.
     */
    public Result speak(long memberId, InterestSettings settings, Briefing briefing, String voice, Instant now)
            throws JebException {
        InterestService.requireMember(memberId);
        Gate gate = gate(settings, briefing, now);
        if (gate != Gate.ALLOWED) return new Result(gate, null, false);
        if (settings.getMemberId() != memberId) return new Result(Gate.VOICE_OFF, null, false);
        String text = text(briefing);
        String key = memberId + "|" + briefing.date() + "|" + voice + "|" + text;
        synchronized (cache) {
            byte[] hit = cache.get(key);
            if (hit != null) return new Result(Gate.ALLOWED, hit, true);
        }
        byte[] audio = tts.speak(text, voice);
        if (audio == null || audio.length == 0) throw new JebException(502, "음성을 만들지 못했어요.");
        synchronized (cache) {
            cache.put(key, audio);
        }
        return new Result(Gate.ALLOWED, audio, false);
    }

    /** 읽을 글: 브리핑의 규칙 문장(해요체) 그대로 */
    public static String text(Briefing briefing) {
        return briefing.summary();
    }

    int cachedCount() {
        synchronized (cache) {
            return cache.size();
        }
    }
}
