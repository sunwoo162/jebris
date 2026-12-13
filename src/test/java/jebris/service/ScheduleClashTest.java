package jebris.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import jebris.dto.Schedule;

/** 일정 중복·시간 겹침 규칙 (SCHED-01). 합성 데이터만 쓴다. */
public class ScheduleClashTest {

    public static void main(String[] args) {
        Schedule soccer = row(1, "축구", LocalDateTime.of(2026, 12, 18, 18, 0), "PLANNED");
        Schedule study = row(2, "스터디", LocalDateTime.of(2026, 12, 18, 18, 30), "PLANNED");
        Schedule dinner = row(3, "저녁 약속", LocalDateTime.of(2026, 12, 18, 19, 0), "PLANNED");
        Schedule unset = row(4, "영화", Schedule.unsetOn(LocalDate.of(2026, 12, 18)), "PLANNED");
        Schedule done = row(5, "산책", LocalDateTime.of(2026, 12, 18, 18, 10), "DONE");
        List<Schedule> day = List.of(soccer, study, dinner, unset, done);

        Schedule again = row(0, " 축 구 ", LocalDateTime.of(2026, 12, 18, 9, 0), null);
        check(ScheduleClash.duplicates(again, day).equals(List.of(soccer)), "same name same day is a duplicate, spaces ignored");
        check(ScheduleClash.conflicts(again, day).isEmpty(), "9 o'clock overlaps nothing");

        Schedule clash = row(0, "회의", LocalDateTime.of(2026, 12, 18, 18, 20), null);
        check(ScheduleClash.conflicts(clash, day).equals(List.of(soccer, study, dinner)), "within an hour overlaps, done is ignored");
        check(ScheduleClash.conflicts(dinner, day).equals(List.of(study)), "editing skips itself; exactly an hour apart is fine");

        Schedule sameSlot = row(0, "축구", LocalDateTime.of(2026, 12, 18, 18, 0), null);
        check(ScheduleClash.conflicts(sameSlot, day).equals(List.of(study)), "exact duplicate is reported as a duplicate, not a clash");
        check(ScheduleClash.conflicts(row(0, "독서", Schedule.unsetOn(LocalDate.of(2026, 12, 18)), null), day).isEmpty(),
                "time unset never overlaps");
        check(ScheduleClash.duplicates(row(1, "축구", LocalDateTime.of(2026, 12, 18, 20, 0), "PLANNED"), day).isEmpty(),
                "moving a schedule is not a duplicate of itself");
        check(ScheduleClash.duplicates(row(0, "축구", LocalDateTime.of(2026, 12, 19, 18, 0), null), day).isEmpty(),
                "another day is not a duplicate");

        Schedule twin = row(6, "스터디", LocalDateTime.of(2026, 12, 18, 21, 0), "PLANNED");
        Map<Long, String> labels = ScheduleClash.labels(List.of(soccer, study, dinner, unset, done, twin));
        check("시간 겹침".equals(labels.get(1L)) && "중복".equals(labels.get(2L)) && "중복".equals(labels.get(6L)),
                "list labels: " + labels);
        check("시간 겹침".equals(labels.get(3L)) && !labels.containsKey(4L) && !labels.containsKey(5L), "unset and done get no label");
        System.out.println("ScheduleClashTest passed");
    }

    private static Schedule row(long id, String title, LocalDateTime at, String status) {
        Schedule s = new Schedule();
        s.setScheduleId(id);
        s.setMemberId(7);
        s.setTitle(title);
        s.setStartAt(at);
        s.setStatus(status);
        return s;
    }

    static void check(boolean condition, String reason) {
        if (!condition) {
            throw new AssertionError(reason);
        }
    }
}
