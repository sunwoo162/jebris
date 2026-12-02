package jebris.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;

import jebris.dto.InterestSettings;
import jebris.dto.Notification;
import jebris.service.BriefingPolicy.Priority;
import jebris.service.BriefingPolicy.QuietHours;

/** Pure rules: importance, quiet hours [start, end) across midnight, briefing time per Seoul day. */
public class BriefingPolicyTest {

    public static void main(String[] args) {
        importanceIsExplicit();
        quietHoursAcrossMidnight();
        quietHoursWithinOneDay();
        briefingInsideQuietHoursMovesToQuietEnd();
        exactlyOneBriefingPerDay();
        seoulHasNoDaylightSaving();
        System.out.println("BriefingPolicyTest passed");
    }

    static Instant kst(String localDateTime) {
        return ZonedDateTime.of(LocalDateTime.parse(localDateTime), BriefingPolicy.KST).toInstant();
    }

    static Notification notice(String kind, String deadlineAt, String previousDeadlineAt) {
        Notification n = new Notification();
        n.setKind(kind);
        n.setDeadlineAt(deadlineAt);
        n.setPreviousDeadlineAt(previousDeadlineAt);
        return n;
    }

    private static void importanceIsExplicit() {
        Instant now = kst("2026-12-10T09:00");
        expect(Priority.ROUTINE, BriefingPolicy.priority(notice("NEW_MATCH", "2026-12-20", null), now), "new match");
        expect(Priority.ROUTINE, BriefingPolicy.priority(notice("RECONFIRMED", null, null), now), "reconfirmed");
        expect(Priority.IMPORTANT, BriefingPolicy.priority(notice("NEEDS_REVIEW", null, null), now), "needs review");
        expect(Priority.CRITICAL, BriefingPolicy.priority(notice("CANCELLED", null, null), now), "cancelled");
        // deadline moved earlier → critical; later or same → important (separate, not bundled)
        expect(Priority.CRITICAL, BriefingPolicy.priority(
                notice("DEADLINE_CHANGED", "2026-12-15", "2026-12-20"), now), "moved earlier");
        expect(Priority.CRITICAL, BriefingPolicy.priority(
                notice("DEADLINE_CHANGED", "2026-12-20T09:00", "2026-12-20"), now), "date → earlier time same day");
        expect(Priority.IMPORTANT, BriefingPolicy.priority(
                notice("DEADLINE_CHANGED", "2026-12-25", "2026-12-20"), now), "moved later");
        expect(Priority.IMPORTANT, BriefingPolicy.priority(
                notice("DEADLINE_CHANGED", "2026-12-20T18:00", "2026-12-20T09:00"), now), "later time");
        expect(Priority.CRITICAL, BriefingPolicy.priority(
                notice("DEADLINE_CHANGED", "2026-12-20", null), now), "unknown previous → fail safe");
        expect(Priority.CRITICAL, BriefingPolicy.priority(
                notice("DEADLINE_CHANGED", "garbage", "2026-12-20"), now), "unreadable → fail safe");
        // reminders: today → critical, later → routine, already past → expired
        expect(Priority.CRITICAL, BriefingPolicy.priority(notice("DEADLINE_APPROACHING", "2026-12-10", null), now),
                "deadline today (date)");
        expect(Priority.CRITICAL, BriefingPolicy.priority(
                notice("DEADLINE_APPROACHING", "2026-12-10T18:00", null), now), "deadline today (time)");
        expect(Priority.EXPIRED, BriefingPolicy.priority(
                notice("DEADLINE_APPROACHING", "2026-12-10T08:59", null), now), "deadline passed this morning");
        expect(Priority.EXPIRED, BriefingPolicy.priority(notice("DEADLINE_APPROACHING", "2026-12-09", null), now),
                "deadline yesterday");
        expect(Priority.ROUTINE, BriefingPolicy.priority(notice("DEADLINE_APPROACHING", "2026-12-11", null), now),
                "deadline tomorrow");
        expect(Priority.CRITICAL, BriefingPolicy.priority(notice("DEADLINE_APPROACHING", "2026-12-10", null),
                kst("2026-12-10T23:59:59")), "date deadline valid through the whole Seoul day");
        expect(Priority.EXPIRED, BriefingPolicy.priority(notice("DEADLINE_APPROACHING", "2026-12-10", null),
                kst("2026-12-11T00:00")), "date deadline over at Seoul midnight");
        expect(Priority.CRITICAL, BriefingPolicy.priority(notice("SOMETHING_NEW", null, null), now),
                "unknown kind → fail safe");
        expect(Priority.CRITICAL, BriefingPolicy.priority(notice(null, null, null), now), "missing kind → fail safe");
        // the instant is interpreted in Seoul: 2026-12-09T15:00Z is already 12-10 00:00 KST
        expect(Priority.CRITICAL, BriefingPolicy.priority(notice("DEADLINE_APPROACHING", "2026-12-10", null),
                Instant.parse("2026-12-09T15:00:00Z")), "UTC instant mapped to Seoul date");
    }

    private static void quietHoursAcrossMidnight() {
        QuietHours q = new QuietHours(LocalTime.of(22, 0), LocalTime.of(7, 0));
        check(q.crossesMidnight(), "22-07 crosses midnight");
        check(!q.contains(LocalTime.of(21, 59, 59)), "21:59:59 outside");
        check(q.contains(LocalTime.of(22, 0)), "start inclusive");
        check(q.contains(LocalTime.of(23, 30)), "23:30 inside");
        check(q.contains(LocalTime.MIDNIGHT), "00:00 inside");
        check(q.contains(LocalTime.of(6, 59, 59)), "06:59:59 inside");
        check(!q.contains(LocalTime.of(7, 0)), "end exclusive");
        check(!q.contains(LocalTime.NOON), "noon outside");
        // release: before midnight → next day 07:00; after midnight → same day 07:00
        expect(ZonedDateTime.of(LocalDate.of(2026, 12, 3), LocalTime.of(7, 0), BriefingPolicy.KST),
                q.releaseAt(kst("2026-12-02T23:00").atZone(BriefingPolicy.KST)), "23:00 released next morning");
        expect(ZonedDateTime.of(LocalDate.of(2026, 12, 3), LocalTime.of(7, 0), BriefingPolicy.KST),
                q.releaseAt(kst("2026-12-03T00:00").atZone(BriefingPolicy.KST)), "00:00 released same morning");
        expect(ZonedDateTime.of(LocalDate.of(2026, 12, 3), LocalTime.of(9, 0), BriefingPolicy.KST),
                q.releaseAt(kst("2026-12-03T09:00").atZone(BriefingPolicy.KST)), "outside → unchanged");
        // year boundary
        expect(ZonedDateTime.of(LocalDate.of(2027, 1, 1), LocalTime.of(7, 0), BriefingPolicy.KST),
                q.releaseAt(kst("2026-12-31T22:00").atZone(BriefingPolicy.KST)), "new year's eve released 1/1 07:00");
        // instant given in UTC is evaluated in Seoul: 14:00Z = 23:00 KST
        check(q.contains(Instant.parse("2026-12-02T14:00:00Z")), "UTC instant in Seoul quiet hours");
        check(!q.contains(Instant.parse("2026-12-02T22:00:00Z")), "22:00Z = 07:00 KST outside");

        InterestSettings s = InterestSettings.defaults(1);
        expect(kst("2026-12-03T07:00"), BriefingPolicy.quietEndsAt(s, kst("2026-12-02T23:00")), "quiet end");
        check(BriefingPolicy.quietEndsAt(s, kst("2026-12-03T07:00")) == null, "not quiet at 07:00");
        s.setQuietOn(false);
        check(!BriefingPolicy.inQuietHours(s, kst("2026-12-02T23:00")), "quiet off");
        try {
            new QuietHours(LocalTime.of(7, 0), LocalTime.of(7, 0));
            throw new AssertionError("empty window must be rejected");
        } catch (IllegalArgumentException expected) {
            // ok
        }
    }

    private static void quietHoursWithinOneDay() {
        QuietHours q = new QuietHours(LocalTime.of(13, 0), LocalTime.of(15, 0));
        check(!q.crossesMidnight(), "13-15 same day");
        check(!q.contains(LocalTime.of(12, 59)), "before");
        check(q.contains(LocalTime.of(13, 0)), "start");
        check(!q.contains(LocalTime.of(15, 0)), "end");
        check(!q.contains(LocalTime.of(23, 0)), "night outside");
        expect(ZonedDateTime.of(LocalDate.of(2026, 12, 2), LocalTime.of(15, 0), BriefingPolicy.KST),
                q.releaseAt(kst("2026-12-02T14:00").atZone(BriefingPolicy.KST)), "release same day");
    }

    private static void briefingInsideQuietHoursMovesToQuietEnd() {
        InterestSettings s = InterestSettings.defaults(1); // briefing 07:00, quiet 22:00-07:00
        LocalDate day = LocalDate.of(2026, 12, 2);
        expect(kst("2026-12-02T07:00"), BriefingPolicy.briefingAt(s, day).toInstant(), "default 07:00");
        s.setBriefingMinute(6 * 60 + 30);
        expect(kst("2026-12-02T07:00"), BriefingPolicy.briefingAt(s, day).toInstant(), "06:30 waits for quiet end");
        s.setBriefingMinute(23 * 60);
        expect(kst("2026-12-02T07:00"), BriefingPolicy.briefingAt(s, day).toInstant(),
                "23:00 briefing of 12-01 is delivered 12-02 07:00");
        s.setBriefingMinute(8 * 60);
        expect(kst("2026-12-02T08:00"), BriefingPolicy.briefingAt(s, day).toInstant(), "08:00 unaffected");
        s.setBriefingOn(false);
        check(BriefingPolicy.briefingAt(s, day) == null, "briefing off");
        check(BriefingPolicy.nextBriefingAt(s, kst("2026-12-02T06:00"), false) == null, "no next when off");

        s.setBriefingOn(true);
        expect(kst("2026-12-02T08:00"), BriefingPolicy.nextBriefingAt(s, kst("2026-12-02T06:00"), false).toInstant(),
                "next today");
        expect(kst("2026-12-03T08:00"), BriefingPolicy.nextBriefingAt(s, kst("2026-12-02T06:00"), true).toInstant(),
                "next tomorrow when today done");
        expect(kst("2026-12-03T08:00"), BriefingPolicy.nextBriefingAt(s, kst("2026-12-02T08:00"), false).toInstant(),
                "strictly after now");
    }

    /** For every briefing time and several quiet windows, each Seoul day gets exactly one briefing slot. */
    private static void exactlyOneBriefingPerDay() {
        int[][] windows = {{22 * 60, 7 * 60}, {0, 6 * 60}, {13 * 60, 15 * 60}, {23 * 60 + 59, 0}, {1, 0}};
        for (int[] w : windows) {
            for (int minute = 0; minute < 24 * 60; minute += 15) {
                InterestSettings s = InterestSettings.defaults(1);
                s.setQuietStartMinute(w[0]);
                s.setQuietEndMinute(w[1]);
                s.setBriefingMinute(minute);
                s.validate();
                QuietHours q = QuietHours.of(s);
                ZonedDateTime previous = null;
                for (LocalDate day = LocalDate.of(2026, 12, 30); day.isBefore(LocalDate.of(2027, 1, 3));
                     day = day.plusDays(1)) {
                    ZonedDateTime at = BriefingPolicy.briefingAt(s, day);
                    check(at != null && at.toLocalDate().equals(day), "slot on " + day + " for " + minute);
                    check(!q.contains(at.toLocalTime()), "slot outside quiet hours " + at);
                    check(previous == null || at.isAfter(previous), "slots strictly increase");
                    previous = at;
                }
            }
        }
    }

    private static void seoulHasNoDaylightSaving() {
        var rules = BriefingPolicy.KST.getRules();
        Instant from = kst("2026-01-01T00:00");
        check(rules.nextTransition(from) == null, "no offset transition after 2026 in Asia/Seoul");
        check(rules.getOffset(kst("2026-07-01T12:00")).getTotalSeconds() == 9 * 3600, "summer +09:00");
        check(rules.getOffset(kst("2026-12-01T12:00")).getTotalSeconds() == 9 * 3600, "winter +09:00");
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
