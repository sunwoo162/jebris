package jebris.service;

import static jebris.service.BriefingPolicyTest.check;
import static jebris.service.BriefingPolicyTest.expect;
import static jebris.service.BriefingPolicyTest.kst;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import jebris.dao.InterestDAO.DeliveryMode;
import jebris.dto.InterestSettings;
import jebris.dto.InterestState;
import jebris.service.BriefingPolicy.Priority;
import jebris.service.BriefingService.Delivery;
import jebris.service.BriefingService.Dispatch;

/** Dispatch rules over in-memory stores with an injected clock (no Oracle, no Servlet API). */
public class BriefingServiceTest {
    private static final long A = 1;
    private static final long B = 2;

    /** Clock the test moves by hand; deliberately in UTC so Seoul conversion is exercised. */
    static final class MovableClock extends Clock {
        Instant now;

        MovableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static final class Fixture {
        final BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
        final InterestMemoryDAO interests = new InterestMemoryDAO();
        final MovableClock clock;
        final BriefingService service;

        Fixture(String kstNow) {
            clock = new MovableClock(kst(kstNow));
            service = new BriefingService(notifications, interests, clock);
        }

        void at(String kstNow) {
            clock.now = kst(kstNow);
        }

        void settings(long member, java.util.function.Consumer<InterestSettings> change) {
            InterestSettings s = InterestSettings.defaults(member);
            change.accept(s);
            interests.saveSettings(s);
        }
    }

    public static void main(String[] args) throws Exception {
        examDaysHoldRoutineOnly();
        quietHoursHoldImportantUntilMorning();
        routineNoticesAreBundledOncePerDay();
        importantNoticesAreSeparate();
        briefingOffMeansNoBriefing();
        briefingDuringQuietHoursWaits();
        criticalBreaksQuietOnlyWhenOptedIn();
        voiceIsOptIn();
        dismissedAndExpiredStayInInbox();
        readNoticesAreNotPushed();
        concurrentDispatchDeliversOnce();
        noCrossMemberExposure();
        statusForUi();
        rejectsInvalidMember();
        System.out.println("BriefingServiceTest passed");
    }

    private static void examDaysHoldRoutineOnly() throws Exception {
        Fixture f = new Fixture("2026-12-02T12:00");
        f.notifications.add(A, "ROUTINE", "NEW_MATCH", "2026-12-20", null);
        f.notifications.add(A, "URGENT", "DEADLINE_APPROACHING", "2026-12-02", null);
        BriefingService service = new BriefingService(f.notifications, f.interests, f.clock,
                (member, day) -> member == A && day.equals(LocalDate.of(2026, 12, 2)));
        Dispatch exam = service.dispatch(A);
        check(exam.briefing() == null, "exam day holds routine briefing");
        expect(1, exam.immediate().size(), "urgent deadline still delivered");
        check(exam.nextCheckAt().isAfter(f.clock.instant()), "exam policy must not schedule a busy loop");
        f.at("2026-12-03T12:00");
        expect(1, service.dispatch(A).briefing().items().size(), "held routine resumes once after exam");
        Fixture quiet = new Fixture("2026-12-02T07:00");
        quiet.settings(A, settings -> {
            settings.setQuietOn(true);
            settings.setQuietEndMinute(8 * 60);
        });
        quiet.notifications.add(A, "ROUTINE", "NEW_MATCH", "2026-12-20", null);
        quiet.notifications.add(A, "IMPORTANT", "NEEDS_REVIEW", null, null);
        BriefingService quietService = new BriefingService(quiet.notifications, quiet.interests, quiet.clock, (member, day) -> true);
        expect(kst("2026-12-02T07:01"), quietService.dispatch(A).nextCheckAt(), "exam recheck never delays a quiet-hour alert");
        Fixture off = new Fixture("2026-12-02T12:00");
        off.settings(A, settings -> settings.setBriefingOn(false));
        off.notifications.add(A, "ROUTINE", "NEW_MATCH", "2026-12-20", null);
        Dispatch disabled = new BriefingService(off.notifications, off.interests, off.clock, (member, day) -> true).dispatch(A);
        expect(1, disabled.inboxOnly(), "disabled briefing retains inbox-only handling on exam day");
    }

    /** REQ-NOTI-012: 22:00~07:00, event at 23:00 → nothing pushed at 23:00, delivered after 07:00. */
    private static void quietHoursHoldImportantUntilMorning() throws Exception {
        Fixture f = new Fixture("2026-12-02T23:00");
        long id = f.notifications.add(A, "OPP-1", "CANCELLED", null, null);
        Dispatch night = f.service.dispatch(A);
        check(night.immediate().isEmpty(), "no push during quiet hours");
        expect(1, night.held(), "held");
        expect(kst("2026-12-03T07:00"), night.nextCheckAt(), "come back when quiet hours end");
        check(f.interests.mode(A, id) == null, "not claimed while held");

        f.at("2026-12-03T06:59:59");
        expect(1, f.service.dispatch(A).held(), "still held one second before the end");

        f.at("2026-12-03T07:00");
        Dispatch morning = f.service.dispatch(A);
        expect(1, morning.immediate().size(), "released at quiet end");
        expect(id, morning.immediate().get(0).notification().getNotificationId(), "the cancelled notice");
        expect(Priority.CRITICAL, morning.immediate().get(0).priority(), "cancellation is critical");
        check(morning.briefing() != null, "the 07:00 briefing is also due");
        check(morning.briefing().items().isEmpty(), "but the cancellation is not bundled into it");
        expect(DeliveryMode.IMMEDIATE, f.interests.mode(A, id), "claimed once as immediate");
        check(f.service.dispatch(A).immediate().isEmpty(), "not sent twice");
        expect(1, f.notifications.countUnread(A), "still in the inbox (REQ-NOTI-011)");
    }

    /** REQ-NOTI-010: 5 new matches → one briefing; REQ-JEB-016: same day → no second briefing. */
    private static void routineNoticesAreBundledOncePerDay() throws Exception {
        Fixture f = new Fixture("2026-12-02T06:00");
        for (int i = 1; i <= 5; i++) {
            f.notifications.add(A, "OPP-" + i, "NEW_MATCH", "2026-12-20", null);
        }
        f.notifications.add(A, "OPP-6", "DEADLINE_APPROACHING", "2026-12-05", null);
        Dispatch early = f.service.dispatch(A);
        check(early.briefing() == null, "06:00 is inside quiet hours, before the briefing");
        check(early.immediate().isEmpty(), "routine notices are never pushed alone");
        expect(kst("2026-12-02T07:00"), early.nextCheckAt(), "come back at the briefing time");

        f.at("2026-12-02T07:05");
        Dispatch morning = f.service.dispatch(A);
        check(morning.briefing() != null, "briefing generated");
        expect(LocalDate.of(2026, 12, 2), morning.briefing().date(), "Seoul delivery date");
        expect(6, morning.briefing().items().size(), "all routine notices bundled");
        expect(5, morning.briefing().counts().get("NEW_MATCH"), "5 new matches");
        expect("오늘 브리핑이에요. 새 추천 5건, 다가오는 마감 1건이 있어요.", morning.briefing().summary(), "summary");
        expect(kst("2026-12-03T07:00"), morning.nextCheckAt(), "next is tomorrow's briefing");

        f.notifications.add(A, "OPP-7", "NEW_MATCH", "2026-12-20", null);
        f.at("2026-12-02T12:00");
        Dispatch noon = f.service.dispatch(A);
        check(noon.briefing() == null, "one briefing per day");
        check(noon.immediate().isEmpty(), "late new match waits for tomorrow");
        expect(6, f.service.todayBriefing(A).items().size(), "today's briefing unchanged");

        f.at("2026-12-03T07:00");
        Dispatch tomorrow = f.service.dispatch(A);
        expect(1, tomorrow.briefing().items().size(), "late notice appears once in the next briefing");
        expect("OPP-7", tomorrow.briefing().items().get(0).getOpportunityId(), "the late one");
        f.at("2026-12-04T07:00");
        check(f.service.dispatch(A).briefing().items().isEmpty(), "no duplicate on the following day");
        expect("오늘은 새 소식이 없어요.", f.service.todayBriefing(A).summary(), "empty briefing summary");
    }

    /** Deadline changes are delivered individually: two changes → two deliveries, never bundled. */
    private static void importantNoticesAreSeparate() throws Exception {
        Fixture f = new Fixture("2026-12-02T10:00");
        f.notifications.add(A, "OPP-1", "DEADLINE_CHANGED", "2026-12-10", "2026-12-15");
        f.notifications.add(A, "OPP-2", "DEADLINE_CHANGED", "2026-12-20", "2026-12-15");
        f.notifications.add(A, "OPP-3", "NEEDS_REVIEW", null, null);
        f.notifications.add(A, "OPP-4", "DEADLINE_APPROACHING", "2026-12-02T18:00", null);
        f.notifications.add(A, "OPP-5", "NEW_MATCH", "2026-12-20", null);
        Dispatch d = f.service.dispatch(A);
        List<Delivery> now = d.immediate();
        expect(4, now.size(), "four separate deliveries");
        expect(Priority.CRITICAL, now.get(0).priority(), "moved earlier");
        expect(Priority.IMPORTANT, now.get(1).priority(), "moved later");
        expect(Priority.IMPORTANT, now.get(2).priority(), "needs review");
        expect(Priority.CRITICAL, now.get(3).priority(), "deadline today");
        check(d.briefing() != null && d.briefing().items().size() == 1, "only the new match is bundled");
        expect("NEW_MATCH", d.briefing().items().get(0).getKind(), "bundled kind");
    }

    private static void briefingOffMeansNoBriefing() throws Exception {
        Fixture f = new Fixture("2026-12-02T08:00");
        f.settings(A, s -> s.setBriefingOn(false));
        long id = f.notifications.add(A, "OPP-1", "NEW_MATCH", "2026-12-20", null);
        f.notifications.add(A, "OPP-2", "CANCELLED", null, null);
        Dispatch d = f.service.dispatch(A);
        check(d.briefing() == null, "no briefing when off");
        expect(1, d.immediate().size(), "important still delivered");
        expect(1, d.inboxOnly(), "routine stays in the inbox only");
        expect(DeliveryMode.INBOX, f.interests.mode(A, id), "claimed as inbox-only");
        check(d.nextCheckAt() == null, "nothing scheduled");
        for (String t : new String[] {"2026-12-03T07:00", "2026-12-04T09:00"}) {
            f.at(t);
            check(f.service.dispatch(A).briefing() == null, "still no briefing " + t);
        }
        check(f.service.todayBriefing(A) == null, "no today briefing");
        check(f.interests.briefings.isEmpty(), "zero BRIEFING_RUN rows");

        f.settings(A, s -> s.setBriefingOn(true));
        f.at("2026-12-05T07:00");
        check(f.service.dispatch(A).briefing().items().isEmpty(), "old routine notices do not flood the briefing");
    }

    /** Briefing set to 06:30 inside 22:00~07:00 → delivered at 07:00; 23:00 briefing → next 07:00. */
    private static void briefingDuringQuietHoursWaits() throws Exception {
        Fixture f = new Fixture("2026-12-02T06:30");
        f.settings(A, s -> s.setBriefingMinute(6 * 60 + 30));
        f.notifications.add(A, "OPP-1", "NEW_MATCH", "2026-12-20", null);
        check(f.service.dispatch(A).briefing() == null, "06:30 is quiet");
        f.at("2026-12-02T07:00");
        expect(1, f.service.dispatch(A).briefing().items().size(), "delivered at quiet end");

        Fixture g = new Fixture("2026-12-02T23:00");
        g.settings(A, s -> s.setBriefingMinute(23 * 60));
        g.notifications.add(A, "OPP-1", "NEW_MATCH", "2026-12-20", null);
        Dispatch night = g.service.dispatch(A);
        check(night.briefing() == null, "23:00 is quiet");
        expect(kst("2026-12-03T07:00"), night.nextCheckAt(), "next morning");
        g.at("2026-12-03T00:30");
        check(g.service.dispatch(A).briefing() == null, "after midnight still quiet");
        g.at("2026-12-03T07:00");
        Dispatch morning = g.service.dispatch(A);
        expect(LocalDate.of(2026, 12, 3), morning.briefing().date(), "keyed by Seoul delivery date");

        // missed the whole slot and the dispatcher only runs at 22:30 (quiet): no briefing at night
        Fixture h = new Fixture("2026-12-02T22:30");
        h.notifications.add(A, "OPP-1", "NEW_MATCH", "2026-12-20", null);
        Dispatch late = h.service.dispatch(A);
        check(late.briefing() == null, "never brief during quiet hours");
        expect(kst("2026-12-03T07:00"), late.nextCheckAt(), "tomorrow's slot");
    }

    private static void criticalBreaksQuietOnlyWhenOptedIn() throws Exception {
        Fixture f = new Fixture("2026-12-02T23:00");
        f.settings(A, s -> {
            s.setUrgentInQuiet(true);
            s.setVoiceOn(true);
        });
        f.notifications.add(A, "OPP-1", "CANCELLED", null, null);
        f.notifications.add(A, "OPP-2", "DEADLINE_CHANGED", "2026-12-25", "2026-12-20");
        Dispatch d = f.service.dispatch(A);
        expect(1, d.immediate().size(), "only the critical one breaks through");
        check(!d.immediate().get(0).voice(), "never spoken during quiet hours");
        expect(1, d.held(), "moved-later change is held");
    }

    /** REQ-NOTI-014 / REQ-JEB-017: voice off by default. */
    private static void voiceIsOptIn() throws Exception {
        Fixture f = new Fixture("2026-12-02T08:00");
        f.notifications.add(A, "OPP-1", "CANCELLED", null, null);
        Dispatch d = f.service.dispatch(A);
        check(!d.immediate().get(0).voice(), "default: no voice");
        check(!d.briefing().voice(), "default: briefing not spoken");

        Fixture g = new Fixture("2026-12-02T08:00");
        g.settings(A, s -> s.setVoiceOn(true));
        g.notifications.add(A, "OPP-1", "CANCELLED", null, null);
        Dispatch v = g.service.dispatch(A);
        check(v.immediate().get(0).voice(), "opted in: spoken");
        check(v.briefing().voice(), "opted in: briefing spoken");
    }

    /** D12 at delivery time, and reminders whose deadline already passed. */
    private static void dismissedAndExpiredStayInInbox() throws Exception {
        Fixture f = new Fixture("2026-12-02T10:00");
        long dismissedId = f.notifications.add(A, "OPP-1", "DEADLINE_CHANGED", "2026-12-10", "2026-12-15");
        long savedId = f.notifications.add(A, "OPP-2", "DEADLINE_CHANGED", "2026-12-10", "2026-12-15");
        long expiredId = f.notifications.add(A, "OPP-3", "DEADLINE_APPROACHING", "2026-12-01", null);
        InterestState dismissed = new InterestState(A, "OPP-1");
        dismissed.setDismissed(true);
        f.interests.saveInterest(dismissed);
        InterestState dismissedButSaved = new InterestState(A, "OPP-2");
        dismissedButSaved.setDismissed(true);
        dismissedButSaved.setSaved(true);
        f.interests.saveInterest(dismissedButSaved);

        Dispatch d = f.service.dispatch(A);
        expect(1, d.immediate().size(), "only the saved one is delivered");
        expect(savedId, d.immediate().get(0).notification().getNotificationId(), "D12: saved keeps change notices");
        expect(2, d.inboxOnly(), "dismissed + expired are inbox-only");
        expect(DeliveryMode.INBOX, f.interests.mode(A, dismissedId), "dismissed");
        expect(DeliveryMode.INBOX, f.interests.mode(A, expiredId), "expired");
        check(d.briefing().items().isEmpty(), "and not bundled either");
    }

    private static void readNoticesAreNotPushed() throws Exception {
        Fixture f = new Fixture("2026-12-02T10:00");
        long id = f.notifications.add(A, "OPP-1", "CANCELLED", null, null);
        f.notifications.markRead(A, id);
        check(f.service.dispatch(A).immediate().isEmpty(), "already seen in the inbox");
    }

    private static void concurrentDispatchDeliversOnce() throws Exception {
        Fixture f = new Fixture("2026-12-02T08:00");
        f.notifications.add(A, "OPP-1", "CANCELLED", null, null);
        f.notifications.add(A, "OPP-2", "NEW_MATCH", "2026-12-20", null);
        // a second service instance sharing the same stores (e.g. two app nodes or overlapping runs)
        BriefingService other = new BriefingService(f.notifications, f.interests, f.clock);
        Dispatch first = f.service.dispatch(A);
        Dispatch second = other.dispatch(A);
        expect(1, first.immediate().size() + second.immediate().size(), "one push in total");
        expect(1, (first.briefing() == null ? 0 : 1) + (second.briefing() == null ? 0 : 1), "one briefing in total");
    }

    private static void noCrossMemberExposure() throws Exception {
        Fixture f = new Fixture("2026-12-02T08:00");
        f.notifications.add(A, "OPP-1", "CANCELLED", null, null);
        f.notifications.add(B, "OPP-1", "NEW_MATCH", "2026-12-20", null);
        InterestState bDismissed = new InterestState(B, "OPP-1");
        bDismissed.setDismissed(true);
        f.interests.saveInterest(bDismissed);
        f.settings(B, s -> s.setBriefingOn(false));

        Dispatch a = f.service.dispatch(A);
        expect(1, a.immediate().size(), "B's dismissal does not affect A");
        check(a.immediate().stream().allMatch(x -> x.notification().getMemberId() == A), "only A's rows");
        check(a.briefing() != null, "B's briefing-off setting does not affect A");
        Dispatch b = f.service.dispatch(B);
        check(b.immediate().isEmpty() && b.briefing() == null, "B gets nothing of A's");
        check(f.service.todayBriefing(B) == null, "no briefing for B");
    }

    private static void statusForUi() throws Exception {
        Fixture f = new Fixture("2026-12-02T23:30");
        BriefingService.Status night = f.service.status(A);
        check(night.quietNow(), "quiet now");
        expect(kst("2026-12-03T07:00"), night.quietEndsAt(), "ends at 07:00");
        expect(kst("2026-12-03T07:00"), night.nextBriefingAt(), "next briefing");
        check(!night.todayBriefed(), "not briefed");
        f.at("2026-12-03T07:10");
        f.service.dispatch(A);
        BriefingService.Status morning = f.service.status(A);
        check(!morning.quietNow() && morning.quietEndsAt() == null, "not quiet");
        check(morning.todayBriefed(), "briefed");
        expect(kst("2026-12-04T07:00"), morning.nextBriefingAt(), "tomorrow");
    }

    private static void rejectsInvalidMember() throws Exception {
        Fixture f = new Fixture("2026-12-02T08:00");
        for (long bad : new long[] {0, -1}) {
            try {
                f.service.dispatch(bad);
                throw new AssertionError("member " + bad + " must be rejected");
            } catch (IllegalArgumentException expected) {
                // ok
            }
        }
    }
}
