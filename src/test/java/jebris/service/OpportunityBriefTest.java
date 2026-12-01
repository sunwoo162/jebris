package jebris.service;

import java.time.LocalDate;
import static jebris.service.OpportunityBrief.*;

public final class OpportunityBriefTest {
    public static void main(String[] args) {
        LocalDate today = LocalDate.of(2026, 12, 1);
        Opportunity old = new Opportunity("contest-1", 1, State.OPEN, today.plusDays(3));
        Opportunity sameDeadline = new Opportunity("contest-1", 2, State.OPEN, old.deadline());
        Opportunity corrected = new Opportunity("contest-1", 3, State.OPEN, today.plusDays(6));
        Opportunity unconfirmed = new Opportunity("contest-1", 4, State.NEEDS_REVIEW, null);
        Opportunity cancelled = new Opportunity("contest-1", 5, State.CANCELLED, null);

        check(change(null, old, false, true).orElseThrow().kind() == Kind.NEW_MATCH);
        check(change(null, old, false, false).isEmpty());
        check(change(null, unconfirmed, false, true).isEmpty());
        check(change(old, sameDeadline, true, true).isEmpty());
        check(change(corrected, old, true, true).isEmpty());
        check(change(old, corrected, false, true).isEmpty());
        Notice change = change(old, corrected, true, true).orElseThrow();
        check(change.kind() == Kind.DEADLINE_CHANGED);
        check(change.previousDeadline().equals(old.deadline()));
        check(change.deadline().equals(corrected.deadline()));
        check(change(corrected, unconfirmed, true, true).orElseThrow().kind() == Kind.NEEDS_REVIEW);
        check(change(unconfirmed, cancelled, true, true).orElseThrow().kind() == Kind.CANCELLED);

        Notice before = reminder(old, today, 3, true).orElseThrow();
        check(before.kind() == Kind.DEADLINE_APPROACHING);
        check(before.deadline().equals(today.plusDays(3)));
        check(before.key().equals(reminder(sameDeadline, today, 3, true).orElseThrow().key()));
        check(before.key().equals(reminder(old, today.plusDays(1), 3, true).orElseThrow().key()));
        check(!before.key().equals(reminder(corrected, today.plusDays(3), 3, true).orElseThrow().key()));
        check(reminder(unconfirmed, today, 3, true).isEmpty());
        check(reminder(old, today.plusDays(4), 3, true).isEmpty());
        check(reminder(old, today, 3, false).isEmpty());
        System.out.println("OpportunityBriefTest passed");
    }

    private static void check(boolean condition) {
        if (!condition) throw new AssertionError("Unexpected opportunity notice");
    }
}
