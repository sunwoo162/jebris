package jebris.service;

import java.time.LocalDate;
import java.time.LocalTime;

/** 일정 발화의 날짜·시각 규칙 (SCHED-01). 기준일 2026-12-14(월). */
public class ScheduleTimeTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 14);

    public static void main(String[] args) {
        time("8시로 옮겨줘", 8, 0, false);
        time("오후 3시 반", 15, 30, true);
        time("저녁 7시", 19, 0, true);
        time("19:30에", 19, 30, true);
        time("일곱 시", 7, 0, false);
        time("오전 12시", 0, 0, true);
        time("밤 11시 20분", 23, 20, true);
        time("정오에", 12, 0, true);
        time("축구를8시로", 8, 0, false);
        check(ScheduleTime.findTime("1시간 미뤄줘") == null, "duration is not a time");
        check(ScheduleTime.findTime("시험 일정 알려줘") == null, "시험 is not a time");
        check(ScheduleTime.findTime("다시 말해줘") == null, "다시 is not a time");

        ScheduleTime.Time eight = ScheduleTime.findTime("8시");
        check(eight.near(LocalTime.of(18, 0)).equals(LocalTime.of(20, 0)), "evening schedule keeps pm");
        check(eight.near(LocalTime.of(9, 0)).equals(LocalTime.of(8, 0)), "morning schedule keeps am");
        check(ScheduleTime.findTime("3시").guess().equals(LocalTime.of(15, 0)), "bare 1-6 o'clock guesses pm");
        check(eight.matches(LocalTime.of(20, 0)) && eight.matches(LocalTime.of(8, 0)), "bare hour matches both");

        date("오늘 일정", TODAY);
        date("내일 병원", TODAY.plusDays(1));
        date("모레", TODAY.plusDays(2));
        date("금요일 축구", LocalDate.of(2026, 12, 18));
        date("월요일", TODAY);
        date("다음 주 금요일", LocalDate.of(2026, 12, 25));
        date("다음주금요일", LocalDate.of(2026, 12, 25));
        date("이번 주 일요일", LocalDate.of(2026, 12, 20));
        date("12월 25일에", LocalDate.of(2026, 12, 25));
        date("1월 3일", LocalDate.of(2027, 1, 3));
        date("20일에", LocalDate.of(2026, 12, 20));
        date("5일", LocalDate.of(2027, 1, 5));
        date("3일 뒤", LocalDate.of(2026, 12, 17));
        check(ScheduleTime.findDate("일요일", TODAY).from().equals(LocalDate.of(2026, 12, 20)), "일요일 is a weekday, not a day of month");
        ScheduleTime.DateRange week = ScheduleTime.findDate("다음 주쯤", TODAY);
        check(week.vague() && week.from().equals(LocalDate.of(2026, 12, 21)) && week.to().equals(LocalDate.of(2026, 12, 28)),
                "next week is a vague range");

        check(ScheduleTime.isVague("다음 주쯤 치과 예약 잡아줘", TODAY), "다음 주쯤 is vague");
        check(ScheduleTime.isVague("다음 달 중에 면담", TODAY), "다음 달 중에 is vague");
        check(!ScheduleTime.isVague("다음 주 화요일 3시 치과", TODAY), "a weekday is specific");
        check(ScheduleTime.lacksTime("내일 도서관 가기 등록해줘"), "no time said");
        check(!ScheduleTime.lacksTime("내일 저녁 도서관"), "part of day counts as a time");

        check("8시".equals(ScheduleTime.trailingRun("금요일 축구를 8시").group().strip()), "trailing new time");
        check(ScheduleTime.trailingRun("금요일 축구를 다음 주 토요일 오후 3시").group().strip().equals("다음 주 토요일 오후 3시"),
                "trailing date and time run");
        System.out.println("ScheduleTimeTest passed");
    }

    private static void time(String text, int h, int m, boolean known) {
        ScheduleTime.Time t = ScheduleTime.findTime(text);
        check(t != null && t.hour() == h && t.minute() == m && t.meridiemKnown() == known, "time: " + text + " -> " + t);
    }

    private static void date(String text, LocalDate expected) {
        ScheduleTime.DateRange r = ScheduleTime.findDate(text, TODAY);
        check(r != null && r.exact() && r.from().equals(expected), "date: " + text + " -> " + r);
    }

    private static void check(boolean condition, String reason) {
        if (!condition) {
            throw new AssertionError(reason);
        }
    }
}
