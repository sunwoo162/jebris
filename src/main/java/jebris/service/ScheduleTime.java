package jebris.service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.TemporalAdjusters;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 한국어 발화에서 날짜·시각 표현을 규칙으로 읽는다. DB·네트워크를 쓰지 않는 순수 클래스다 (ADR-014).
 * 일정 수정·취소·완료와 저장 전 확인에서 쓴다. 새 일정 등록의 날짜 계산은 지금처럼 flash-next가 맡는다.
 */
final class ScheduleTime {

    /** 발화의 시각. meridiemKnown이 false면 "8시"처럼 오전·오후를 말하지 않은 것이다. */
    record Time(int hour, int minute, boolean meridiemKnown) {

        /** 오전·오후를 말하지 않았으면 원래 시각에 더 가까운 쪽을 고른다 (저녁 6시 축구 → "8시로" = 20시). */
        LocalTime near(LocalTime original) {
            if (meridiemKnown || hour >= 12 || hour == 0) {
                return LocalTime.of(hour % 24, minute);
            }
            int am = hour * 60 + minute;
            int pm = am + 12 * 60;
            int base = original.getHour() * 60 + original.getMinute();
            return Math.abs(pm - base) < Math.abs(am - base) ? LocalTime.of(hour + 12, minute) : LocalTime.of(hour, minute);
        }

        /** 기준 시각이 없을 때: 1~6시는 오후, 나머지는 말한 그대로 본다. */
        LocalTime guess() {
            if (!meridiemKnown && hour >= 1 && hour <= 6) {
                return LocalTime.of(hour + 12, minute);
            }
            return LocalTime.of(hour % 24, minute);
        }

        boolean matches(LocalTime t) {
            if (meridiemKnown || hour >= 12 || hour == 0) {
                return t.getHour() == hour % 24 && (minute == 0 || t.getMinute() == minute);
            }
            return (t.getHour() == hour || t.getHour() == hour + 12) && (minute == 0 || t.getMinute() == minute);
        }
    }

    /** 날짜 범위 [from, to). 하루면 exact. vague는 "다음 주"처럼 날을 특정하지 않은 표현이다. */
    record DateRange(LocalDate from, LocalDate to, boolean vague) {
        boolean exact() {
            return to.equals(from.plusDays(1));
        }

        boolean contains(LocalDate d) {
            return !d.isBefore(from) && d.isBefore(to);
        }
    }

    private static final String KOREAN_NUM = "(열한|열두|다섯|여섯|일곱|여덟|아홉|한|두|세|네|열)";
    private static final String MERIDIEM = "(오전|오후|아침|저녁|밤|새벽|낮)";
    private static final String WEEK = "(이번|다음|다다음|담|저번|지난)\\s*주";
    private static final String DAY = "(월|화|수|목|금|토|일)(?:요일|욜)";

    static final String TIME_RE = "(?:" + MERIDIEM + "\\s*)?"
            + "(?:(?<!\\d)(\\d{1,2})|(?:(?<=^|[^가-힣])|(?<=오전|오후|아침|저녁|새벽|밤|낮))" + KOREAN_NUM + ")"
            + "\\s*시(?![간작적험])"
            + "(?:\\s*(반|(\\d{1,2})\\s*분))?"
            + "|(?<!\\d)(\\d{1,2})\\s*:\\s*(\\d{2})"
            + "|정오";
    static final String DATE_RE = "오늘|내일|모레|글피"
            + "|(?:" + WEEK + "\\s*|(?<![가-힣]))" + DAY
            + "|(?<!\\d)(\\d{1,2})\\s*월\\s*(\\d{1,2})\\s*일"
            + "|(?<![\\d월])(\\d{1,2})\\s*일(?!\\s*(?:뒤|후|전|간|동안))"
            + "|(\\d{1,3})\\s*일\\s*(?:뒤|후)"
            + "|" + WEEK + "|주말|(?:이번|다음)\\s*달";

    static final Pattern TIME = Pattern.compile(TIME_RE);
    static final Pattern DATE = Pattern.compile(DATE_RE);
    private static final Pattern TOKEN = Pattern.compile("(?:" + DATE_RE + "|" + TIME_RE + ")");
    /** 문장 끝에 붙은 날짜·시각 묶음 ("다음 주 토요일 오후 3시") */
    private static final Pattern TRAILING_RUN = Pattern.compile(
            "(?:" + DATE_RE + "|" + TIME_RE + ")(?:\\s*(?:" + DATE_RE + "|" + TIME_RE + "))*\\s*$");
    private static final Pattern VAGUE = Pattern.compile(
            "쯤|즈음|무렵|언젠가|아무\\s*때|중에|정도에|초에|말에|중순|초순|하순|나중에");
    private static final Pattern PART_OF_DAY = Pattern.compile("아침|점심|저녁|밤|새벽|오전|오후|정오|낮");
    private static final List<String> KOREAN_NUMS = List.of(
            "한", "두", "세", "네", "다섯", "여섯", "일곱", "여덟", "아홉", "열", "열한", "열두");

    private ScheduleTime() {
    }

    /** 첫 시각 표현. 없으면 null. */
    static Time findTime(String text) {
        Matcher m = TIME.matcher(text);
        if (!m.find()) {
            return null;
        }
        if (m.group().equals("정오")) {
            return new Time(12, 0, true);
        }
        if (m.group(6) != null) {
            int h = Integer.parseInt(m.group(6));
            int min = Integer.parseInt(m.group(7));
            if (h > 23 || min > 59) {
                return null;
            }
            return new Time(h, min, h >= 13 || h == 0);
        }
        int h = number(m.group(2) != null ? m.group(2) : m.group(3));
        int min = m.group(4) == null ? 0 : "반".equals(m.group(4)) ? 30 : Integer.parseInt(m.group(5));
        if (h < 0 || h > 24 || min > 59) {
            return null;
        }
        String mer = m.group(1);
        if (mer == null) {
            return new Time(h == 24 ? 0 : h, min, h >= 13 || h == 24);
        }
        boolean pm = switch (mer) {
            case "오후", "저녁", "밤" -> true;
            case "낮" -> h <= 6 || h == 12;
            default -> false;
        };
        if (pm) {
            return new Time(h == 12 ? 12 : (h % 12) + 12, min, true);
        }
        return new Time(h == 12 ? 0 : h, min, true);
    }

    /** 첫 날짜 표현. 없으면 null. */
    static DateRange findDate(String text, LocalDate today) {
        Matcher m = DATE.matcher(text);
        while (m.find()) {
            DateRange r = toRange(m, today);
            if (r != null) {
                return r;
            }
        }
        return null;
    }

    private static DateRange toRange(Matcher m, LocalDate today) {
        String g = m.group().replaceAll("\\s+", "");
        switch (g) {
            case "오늘": return day(today);
            case "내일": return day(today.plusDays(1));
            case "모레": return day(today.plusDays(2));
            case "글피": return day(today.plusDays(3));
            case "주말": {
                LocalDate sat = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY));
                return new DateRange(sat, sat.plusDays(2), true);
            }
            case "이번달": return new DateRange(today.withDayOfMonth(1), today.withDayOfMonth(1).plusMonths(1), true);
            case "다음달": {
                LocalDate first = today.withDayOfMonth(1).plusMonths(1);
                return new DateRange(first, first.plusMonths(1), true);
            }
            default: break;
        }
        LocalDate monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        if (m.group(2) != null) { // 요일
            DayOfWeek dow = dayOfWeek(m.group(2));
            if (m.group(1) == null) {
                return day(today.with(TemporalAdjusters.nextOrSame(dow)));
            }
            return day(monday.plusWeeks(weekOffset(m.group(1))).with(TemporalAdjusters.nextOrSame(dow)));
        }
        try {
            if (m.group(3) != null) { // N월 N일
                LocalDate d = LocalDate.of(today.getYear(), Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)));
                return day(d.isBefore(today.minusDays(7)) ? d.plusYears(1) : d);
            }
            if (m.group(5) != null) { // N일
                int dom = Integer.parseInt(m.group(5));
                LocalDate d = today.withDayOfMonth(Math.min(dom, today.lengthOfMonth()));
                if (dom < today.getDayOfMonth()) {
                    LocalDate next = today.withDayOfMonth(1).plusMonths(1);
                    d = next.withDayOfMonth(Math.min(dom, next.lengthOfMonth()));
                }
                return day(d);
            }
        } catch (java.time.DateTimeException e) {
            return null;
        }
        if (m.group(6) != null) { // N일 뒤
            return day(today.plusDays(Integer.parseInt(m.group(6))));
        }
        if (m.group(7) != null) { // 다음 주 (요일 없음)
            LocalDate from = monday.plusWeeks(weekOffset(m.group(7)));
            return new DateRange(from, from.plusDays(7), true);
        }
        return null;
    }

    /** "다음 주쯤", "다음 달 중에"처럼 날짜나 시각이 흐릿한 표현인가. */
    static boolean isVague(String text, LocalDate today) {
        if (VAGUE.matcher(text).find()) {
            return true;
        }
        DateRange r = findDate(text, today);
        return r != null && r.vague();
    }

    /** 시각을 말하지 않았나 (아침·저녁 같은 때 표현도 없음). */
    static boolean lacksTime(String text) {
        return findTime(text) == null && !PART_OF_DAY.matcher(text).find();
    }

    static boolean hasDateOrTime(String text) {
        return TOKEN.matcher(text).find();
    }

    /** 문장 끝의 날짜·시각 묶음. 없으면 null. */
    static Matcher trailingRun(String text) {
        Matcher m = TRAILING_RUN.matcher(text);
        return m.find() ? m : null;
    }

    /** 날짜·시각 표현을 지운 문장 (일정 이름을 찾는 데 쓴다). */
    static String withoutDateTime(String text) {
        return TOKEN.matcher(text).replaceAll(" ");
    }

    private static DateRange day(LocalDate d) {
        return new DateRange(d, d.plusDays(1), false);
    }

    private static int weekOffset(String word) {
        return switch (word) {
            case "다음", "담" -> 1;
            case "다다음" -> 2;
            case "저번", "지난" -> -1;
            default -> 0;
        };
    }

    private static DayOfWeek dayOfWeek(String c) {
        return switch (c) {
            case "월" -> DayOfWeek.MONDAY;
            case "화" -> DayOfWeek.TUESDAY;
            case "수" -> DayOfWeek.WEDNESDAY;
            case "목" -> DayOfWeek.THURSDAY;
            case "금" -> DayOfWeek.FRIDAY;
            case "토" -> DayOfWeek.SATURDAY;
            default -> DayOfWeek.SUNDAY;
        };
    }

    static int number(String s) {
        if (s.chars().allMatch(Character::isDigit)) {
            return Integer.parseInt(s);
        }
        int i = KOREAN_NUMS.indexOf(s);
        return i < 0 ? -1 : i + 1;
    }
}
