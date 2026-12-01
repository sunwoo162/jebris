package jebris.service;

import java.lang.reflect.Method;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import static jebris.service.OpportunityBrief.*;

public final class OpportunityBriefTest {
    public static void main(String[] args) throws Exception {
        LocalDate today = LocalDate.of(2026, 12, 1);
        Opportunity old = new Opportunity("contest-1", 1, State.OPEN, today.plusDays(3));
        Opportunity sameDeadline = new Opportunity("contest-1", 2, State.OPEN, old.deadline());
        Opportunity corrected = new Opportunity("contest-1", 3, State.OPEN, today.plusDays(6));
        Opportunity unconfirmed = new Opportunity("contest-1", 4, State.NEEDS_REVIEW, null);
        Opportunity cancelled = new Opportunity("contest-1", 5, State.CANCELLED, null);

        check(change(null, old, today, Interest.MATCH_ONLY, true).orElseThrow().kind() == Kind.NEW_MATCH);
        check(change(null, old, today, Interest.MATCH_ONLY, false).isEmpty());
        check(change(null, unconfirmed, today, Interest.MATCH_ONLY, true).isEmpty());
        check(change(old, sameDeadline, today, Interest.TRACKED, true).isEmpty());
        check(change(corrected, old, today, Interest.TRACKED, true).isEmpty());
        check(change(old, corrected, today, Interest.MATCH_ONLY, true).isEmpty());
        Notice change = change(old, corrected, today, Interest.TRACKED, true).orElseThrow();
        check(change.kind() == Kind.DEADLINE_CHANGED);
        check(change.previousDeadline().equals(old.deadline()));
        check(change.deadline().equals(corrected.deadline()));
        check(change(corrected, unconfirmed, today, Interest.TRACKED, true).orElseThrow().kind() == Kind.NEEDS_REVIEW);
        check(change(unconfirmed, cancelled, today, Interest.TRACKED, true).orElseThrow().kind() == Kind.CANCELLED);

        Notice before = reminder(old, today, 3, true).orElseThrow();
        check(before.kind() == Kind.DEADLINE_APPROACHING);
        check(before.deadline().equals(today.plusDays(3)));
        check(before.key().equals(reminder(sameDeadline, today, 3, true).orElseThrow().key()));
        check(before.key().equals(reminder(old, today.plusDays(1), 3, true).orElseThrow().key()));
        check(!before.key().equals(reminder(corrected, today.plusDays(3), 3, true).orElseThrow().key()));
        check(reminder(unconfirmed, today, 3, true).isEmpty());
        check(reminder(old, today.plusDays(4), 3, true).isEmpty());
        check(reminder(old, today, 3, false).isEmpty());
        multipleDeadlinesAndInterest(today);
        datetimePrecisionAndDeterminism(today);
        datetimeExpiresOnlyAfterCutoff();
        dateRemainsValidUntilSeoulMidnight();
        recommendationUsesActiveStudentApplications();
        System.out.println("OpportunityBriefTest passed");
    }

    private static void multipleDeadlinesAndInterest(LocalDate today) {
        Deadline school = new Deadline(DeadlineKind.SCHOOL_NOMINATION, today.plusDays(1), 1);
        Deadline studentA = new Deadline(DeadlineKind.STUDENT_APPLICATION, today.plusDays(2), 1);
        Deadline studentB = new Deadline(DeadlineKind.STUDENT_APPLICATION, today.plusDays(4), 2);
        Deadline studentBack = new Deadline(DeadlineKind.STUDENT_APPLICATION, studentA.date(), 3);
        Opportunity initial = Opportunity.withDeadlines("scholarship", 1, State.OPEN, List.of(school, studentA));
        Opportunity moved = Opportunity.withDeadlines("scholarship", 2, State.OPEN, List.of(studentB, school));
        Opportunity restored = Opportunity.withDeadlines("scholarship", 3, State.OPEN, List.of(school, studentBack));
        Opportunity review = Opportunity.withDeadlines("scholarship", 4, State.NEEDS_REVIEW, List.of());
        Opportunity verified = Opportunity.withDeadlines("scholarship", 5, State.OPEN, restored.deadlines());
        Opportunity cancelled = new Opportunity("scholarship", 6, State.CANCELLED, null);

        Notice match = change(null, initial, today, Interest.MATCH_ONLY, true).orElseThrow();
        check(match.deadlines().equals(List.of(school, studentA)));
        check(change(null, initial, today.plusDays(3), Interest.MATCH_ONLY, true).isEmpty());
        check(change(null, initial, studentA.date(), Interest.MATCH_ONLY, true).isPresent());
        check(change(null, cancelled, today, Interest.MATCH_ONLY, true).isEmpty());
        check(change(null, initial, today, Interest.fromPreferences(false, true, true, false), true).isEmpty());
        Opportunity expiredApplication = Opportunity.withDeadlines("expired", 1, State.OPEN, List.of(
                school, new Deadline(DeadlineKind.STUDENT_APPLICATION, today.minusDays(1), 1)));
        check(change(null, expiredApplication, today, Interest.MATCH_ONLY, true).isEmpty());
        Notice reconfirmed = change(review, restored, verified, today, Interest.SAVED, true).orElseThrow();
        check(reconfirmed.kind() == Kind.RECONFIRMED);
        check(reconfirmed.key().equals("scholarship:RECONFIRMED:5"));
        check(reconfirmed.deadlines().equals(verified.deadlines()) && reconfirmed.previousDeadlines().isEmpty());
        check(change(review, verified, today, Interest.SAVED, true).orElseThrow().kind() == Kind.RECONFIRMED);
        check(change(review, restored, verified, today, Interest.DISMISSED, true).isEmpty());
        check(change(review, restored, verified, today, Interest.MATCH_ONLY, false).isEmpty());
        check(change(review, restored, Opportunity.withDeadlines("scholarship", 5, State.OPEN,
                List.of(school, new Deadline(DeadlineKind.STUDENT_APPLICATION, studentB.date(), 5))),
                today, Interest.SAVED, true).orElseThrow().kind() == Kind.DEADLINE_CHANGED);

        Notice first = change(initial, moved, today, Interest.fromPreferences(false, true, true, false), true).orElseThrow();
        Notice second = change(moved, restored, today, Interest.SAVED, true).orElseThrow();
        check(first.kind() == Kind.DEADLINE_CHANGED && second.kind() == Kind.DEADLINE_CHANGED);
        check(!first.key().equals(second.key()));
        check(second.key().equals(change(moved, restored, today, Interest.SAVED, true).orElseThrow().key()));
        check(change(restored, restored, today, Interest.SAVED, true).isEmpty());
        check(change(initial, moved, today, Interest.DISMISSED, true).isEmpty());
        check(change(verified, cancelled, today, Interest.DISMISSED, true).isEmpty());
        check(change(verified, cancelled, today, Interest.fromPreferences(false, true, false, true), false).orElseThrow().kind() == Kind.CANCELLED);

        List<Notice> initialReminders = reminders(initial, today, 5, Interest.SAVED);
        List<Notice> restoredReminders = reminders(restored, today, 5, Interest.SAVED);
        check(initialReminders.size() == 2 && restoredReminders.size() == 2);
        check(initialReminders.get(0).key().equals(restoredReminders.get(0).key()));
        check(!initialReminders.get(1).key().equals(restoredReminders.get(1).key()));
        check(restoredReminders.equals(reminders(verified, today, 5, Interest.SAVED)));
        check(reminders(restored, today, 5, Interest.DISMISSED).isEmpty());

        Deadline finals = new Deadline("finals", DeadlineKind.FINAL_ROUND, today.plusDays(4), 1);
        Deadline secondApplication = new Deadline("second-application", DeadlineKind.STUDENT_APPLICATION, today.plusDays(2), 1);
        var more = Opportunity.withDeadlines("scholarship", 1, State.OPEN, List.of(school, studentA, finals, secondApplication));
        check(change(null, more, today, Interest.MATCH_ONLY, true).orElseThrow().deadlines().size() == 4);
        check(reminders(more, today, 5, Interest.SAVED).stream().map(Notice::key).distinct().count() == 4);
    }

    private static void datetimePrecisionAndDeterminism(LocalDate today) throws Exception {
        Deadline dateOnly = new Deadline(DeadlineKind.SCHOOL_NOMINATION, today.plusDays(1), 1);
        check(dateOnly.precision() == Precision.DATE && dateOnly.time() == null && dateOnly.dateTime() == null);
        check(dateOnly.timezone().equals(ZoneId.of("Asia/Seoul")));

        Deadline at18 = new Deadline("submit", DeadlineKind.STUDENT_APPLICATION, today.plusDays(2), LocalTime.of(18, 0), 1);
        check(at18.precision() == Precision.DATETIME);
        check(at18.dateTime().equals(ZonedDateTime.of(today.plusDays(2), LocalTime.of(18, 0), ZoneId.of("Asia/Seoul"))));
        Deadline at17 = new Deadline("submit", DeadlineKind.STUDENT_APPLICATION, today.plusDays(2), LocalTime.of(17, 0), 2);

        Opportunity v1 = Opportunity.withDeadlines("timed", 1, State.OPEN, List.of(dateOnly, at18));
        Opportunity v2 = Opportunity.withDeadlines("timed", 2, State.OPEN, List.of(dateOnly, at17));
        Notice moved = change(v1, v2, today, Interest.TRACKED, true).orElseThrow();
        check(moved.kind() == Kind.DEADLINE_CHANGED);
        check(moved.previousDeadlines().contains(at18) && moved.deadlines().contains(at17));

        List<Notice> timed = reminders(v1, today, 3, Interest.TRACKED);
        check(timed.size() == 2);
        check(timed.stream().anyMatch(n -> n.key().equals("timed:DEADLINE_APPROACHING:submit:1:" + today.plusDays(2) + "T18:00:3")));
        check(timed.stream().anyMatch(n -> n.key().equals("timed:DEADLINE_APPROACHING:SCHOOL_NOMINATION:1:" + today.plusDays(1) + ":3")));

        // Notice decisions require an explicit evaluation date or instant.
        for (Method method : OpportunityBrief.class.getMethods()) {
            if (List.of("change", "reminder", "reminders").contains(method.getName())) {
                List<Class<?>> parameters = List.of(method.getParameterTypes());
                check(parameters.contains(LocalDate.class) || parameters.contains(Instant.class));
            }
        }
    }

    private static void datetimeExpiresOnlyAfterCutoff() {
        LocalDate dec2 = LocalDate.of(2026, 12, 2);
        Deadline application = new Deadline("submit", DeadlineKind.STUDENT_APPLICATION, dec2, LocalTime.of(0, 30), 1);
        Opportunity open = Opportunity.withDeadlines("early", 1, State.OPEN, List.of(application));
        Instant cutoff = Instant.parse("2026-12-01T15:30:00Z"); // December 2, 00:30 in Seoul.
        Instant before = cutoff.minusNanos(1);
        Instant after = cutoff.plusNanos(1);

        check(change(null, open, before, Interest.MATCH_ONLY, true).orElseThrow().kind() == Kind.NEW_MATCH);
        check(change(null, open, cutoff, Interest.MATCH_ONLY, true).isPresent());
        check(change(null, open, after, Interest.MATCH_ONLY, true).isEmpty());

        Notice upcoming = reminders(open, before, 0, Interest.TRACKED).get(0);
        check(upcoming.key().equals("early:DEADLINE_APPROACHING:submit:1:2026-12-02T00:30:0"));
        check(reminder(open, cutoff, 0, true).orElseThrow().equals(upcoming));
        check(reminder(open, after, 0, true).isEmpty());
        check(reminders(open, after, 0, Interest.TRACKED).isEmpty());

        Opportunity review = new Opportunity("early", 2, State.NEEDS_REVIEW, null);
        Opportunity confirmed = Opportunity.withDeadlines("early", 3, State.OPEN, List.of(application));
        check(change(review, open, confirmed, after, Interest.TRACKED, true).orElseThrow().kind() == Kind.RECONFIRMED);
        check(change(review, open, confirmed, after, Interest.MATCH_ONLY, true).isEmpty());
        check(change(null, open, dec2, Interest.MATCH_ONLY, true).isPresent());
        check(reminder(open, dec2, 0, true).orElseThrow().equals(upcoming));
    }

    private static void dateRemainsValidUntilSeoulMidnight() {
        Opportunity open = new Opportunity("date-only", 1, State.OPEN, LocalDate.of(2026, 12, 2));
        Instant startOfDay = Instant.parse("2026-12-01T15:00:00Z");
        Instant nextDay = Instant.parse("2026-12-02T15:00:00Z");

        check(reminders(open, startOfDay.minusNanos(1), 0, Interest.TRACKED).isEmpty());
        check(reminders(open, startOfDay.minusNanos(1), 1, Interest.TRACKED).size() == 1);
        check(reminders(open, startOfDay, 0, Interest.TRACKED).size() == 1);
        check(change(null, open, nextDay.minusNanos(1), Interest.MATCH_ONLY, true).isPresent());
        check(reminders(open, nextDay.minusNanos(1), 0, Interest.TRACKED).size() == 1);
        check(change(null, open, nextDay, Interest.MATCH_ONLY, true).isEmpty());
        check(reminders(open, nextDay, 0, Interest.TRACKED).isEmpty());
    }

    private static void recommendationUsesActiveStudentApplications() {
        LocalDate dec2 = LocalDate.of(2026, 12, 2);
        Deadline early = new Deadline("early", DeadlineKind.STUDENT_APPLICATION, dec2, LocalTime.of(10, 0), 1);
        Deadline late = new Deadline("late", DeadlineKind.STUDENT_APPLICATION, dec2, LocalTime.of(18, 0), 1);
        Deadline finals = new Deadline("finals", DeadlineKind.FINAL_ROUND, dec2.plusDays(1), 1);
        Opportunity open = Opportunity.withDeadlines("rounds", 1, State.OPEN, List.of(early, late, finals));
        Opportunity finalsOnly = Opportunity.withDeadlines("finals-only", 1, State.OPEN, List.of(finals));
        Instant noon = Instant.parse("2026-12-02T03:00:00Z");
        Instant evening = Instant.parse("2026-12-02T10:00:00Z");

        check(change(null, open, noon, Interest.MATCH_ONLY, true).orElseThrow().kind() == Kind.NEW_MATCH);
        check(change(null, open, evening, Interest.MATCH_ONLY, true).isEmpty());
        check(change(null, finalsOnly, evening, Interest.MATCH_ONLY, true).isPresent());
        check(reminders(open, noon, 1, Interest.TRACKED).stream().map(n -> n.deadlines().get(0)).toList()
                .equals(List.of(late, finals)));
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Unexpected opportunity notice");
    }
}
