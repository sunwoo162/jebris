package jebris.service;

import java.text.Normalizer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jebris.dto.Schedule;

/**
 * 일정 중복·시간 겹침 판단 (SCHED-01). 음성 등록과 일정 화면이 같은 규칙을 쓴다.
 * 중복: 같은 날, 이름이 같은 예정 일정 (띄어쓰기·대소문자 무시).
 * 겹침: 일정 길이를 1시간으로 보고 시작 시각 차이가 1시간 미만인 다른 예정 일정. 시간 미정 일정은 겹침에서 뺀다.
 */
public final class ScheduleClash {

    public static final int ASSUMED_MINUTES = 60;

    private ScheduleClash() {
    }

    public static boolean sameTitle(String a, String b) {
        return normalize(a).equals(normalize(b));
    }

    private static String normalize(String s) {
        return s == null ? "" : Normalizer.normalize(s, Normalizer.Form.NFC).replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }

    /** sameDay 중 target과 이름이 같은 다른 예정 일정 */
    public static List<Schedule> duplicates(Schedule target, List<Schedule> sameDay) {
        List<Schedule> result = new ArrayList<>();
        for (Schedule s : sameDay) {
            if (isOther(s, target) && planned(s) && sameTitle(s.getTitle(), target.getTitle())
                    && s.getStartAt().toLocalDate().equals(target.getStartAt().toLocalDate())) {
                result.add(s);
            }
        }
        return result;
    }

    /** sameDay 중 target과 시간이 겹치는 다른 예정 일정. 같은 시각의 같은 일정(중복)은 따로 알리므로 뺀다. */
    public static List<Schedule> conflicts(Schedule target, List<Schedule> sameDay) {
        List<Schedule> result = new ArrayList<>();
        for (Schedule s : sameDay) {
            if (!isOther(s, target) || !planned(s)) {
                continue;
            }
            if (sameTitle(s.getTitle(), target.getTitle()) && s.getStartAt().equals(target.getStartAt())) {
                continue;
            }
            if (overlaps(s, target)) {
                result.add(s);
            }
        }
        return result;
    }

    public static boolean overlaps(Schedule a, Schedule b) {
        if (a.isTimeUnset() || b.isTimeUnset()) {
            return false;
        }
        return Math.abs(Duration.between(a.getStartAt(), b.getStartAt()).toMinutes()) < ASSUMED_MINUTES;
    }

    /**
     * 목록 표시용. 예정 일정마다 '중복' 또는 '시간 겹침' 라벨 (중복이 우선).
     * 라벨이 없는 일정은 맵에 넣지 않는다.
     */
    public static Map<Long, String> labels(List<Schedule> schedules) {
        Map<Long, String> labels = new LinkedHashMap<>();
        for (Schedule s : schedules) {
            if (!planned(s)) {
                continue;
            }
            if (!duplicates(s, schedules).isEmpty()) {
                labels.put(s.getScheduleId(), "중복");
            } else if (!conflicts(s, schedules).isEmpty()) {
                labels.put(s.getScheduleId(), "시간 겹침");
            }
        }
        return labels;
    }

    private static boolean planned(Schedule s) {
        return s.getStatus() == null || "PLANNED".equals(s.getStatus());
    }

    /** 수정 중인 일정 자신은 빼고 본다. 새 일정(id 0)은 모두 다른 일정이다. */
    private static boolean isOther(Schedule s, Schedule target) {
        return s != target && (target.getScheduleId() == 0 || s.getScheduleId() != target.getScheduleId());
    }
}
