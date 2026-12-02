package jebris.service;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

import jebris.dto.InterestSettings;

/**
 * 브리핑 설정 폼(F-17) 값을 {@link InterestSettings}로 바꾸는 규칙. 서블릿 없이 테스트한다.
 *
 * <p>폼이 다루는 것은 브리핑 켜기·시각, 조용한 시간 켜기·시작·끝, 음성으로 읽기뿐이다. 나머지 설정
 * (새 추천 받기, 급한 알림은 조용한 시간에도)은 지금 값을 그대로 둔다. 체크박스는 값이 "on"일 때만 켜짐이다.
 * 회원 id는 폼에서 받지 않는다. 저장은 {@link InterestService#updateSettings}가 세션 회원 id로 한다.
 */
public final class BriefingForm {
    private static final Pattern HH_MM = Pattern.compile("([01][0-9]|2[0-3]):[0-5][0-9]");

    private BriefingForm() {}

    /** current를 복사해 폼 값을 덮어쓴다. 잘못된 값이면 해요체 메시지의 IllegalArgumentException */
    public static InterestSettings apply(InterestSettings current, Map<String, String> form) {
        Objects.requireNonNull(current);
        Objects.requireNonNull(form);
        InterestSettings next = current.copy();
        next.setBriefingOn(checked(form.get("briefingOn")));
        next.setBriefingMinute(minute(form.get("briefingTime"), "브리핑 시각"));
        next.setQuietOn(checked(form.get("quietOn")));
        next.setQuietStartMinute(minute(form.get("quietStart"), "조용한 시간 시작"));
        next.setQuietEndMinute(minute(form.get("quietEnd"), "조용한 시간 끝"));
        next.setVoiceOn(checked(form.get("voiceOn")));
        if (next.isQuietOn() && next.getQuietStartMinute() == next.getQuietEndMinute()) {
            throw new IllegalArgumentException("조용한 시간의 시작과 끝을 다르게 정해 주세요.");
        }
        return next;
    }

    public static boolean checked(String value) {
        return "on".equals(value);
    }

    /** "07:30" → 450. 비었거나 형식이 다르면 IllegalArgumentException */
    public static int minute(String value, String name) {
        if (value == null || !HH_MM.matcher(value).matches()) {
            throw new IllegalArgumentException(name + "을 00:00~23:59 형식으로 입력해 주세요.");
        }
        return Integer.parseInt(value.substring(0, 2)) * 60 + Integer.parseInt(value.substring(3));
    }

    /** 450 → "07:30" (input type=time 값) */
    public static String hhmm(int minute) {
        if (minute < 0 || minute >= 24 * 60) throw new IllegalArgumentException("Invalid minute");
        return String.format("%02d:%02d", minute / 60, minute % 60);
    }
}
