package jebris.service;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * AI Hub 호출 1회의 사용량 (P4-C). 숫자·모델 이름·고정 값만 담는다: 프롬프트·답변·회원 정보는 없다.
 *
 * @param kind            "chat" 또는 "tts"
 * @param reportedCredits AI Hub가 응답에 알려 준 크레딧 (없으면 null)
 * @param credits         로컬 예산에 센 크레딧 (보고값, 없으면 추정값)
 * @param audioSeconds    음성 합성 추정 초 (chat은 0)
 */
public record AiUsageRecord(Instant occurredAt, String kind, String model, int promptTokens, int completionTokens,
        Integer reportedCredits, int credits, int audioSeconds, boolean cached) {

    private static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ssXXX")
            .withZone(ZoneId.of("Asia/Seoul"));

    /**
     * 구인윤 {@code POST /v1/ai-usage}의 records[] 한 항목. credits는 AI Hub가 알려 준 값만 보낸다
     * (추정은 백엔드가 자기 공식으로 한다).
     */
    public Map<String, Object> toReport() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("occurredAt", ISO.format(occurredAt.truncatedTo(ChronoUnit.SECONDS)));
        m.put("kind", kind);
        m.put("model", model);
        m.put("promptTokens", promptTokens);
        m.put("completionTokens", completionTokens);
        if (reportedCredits != null) m.put("credits", reportedCredits);
        if ("tts".equals(kind)) m.put("audioSeconds", audioSeconds);
        m.put("cached", cached);
        return m;
    }
}
