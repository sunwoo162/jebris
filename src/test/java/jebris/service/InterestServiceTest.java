package jebris.service;

import static jebris.service.BriefingPolicyTest.check;
import static jebris.service.BriefingPolicyTest.expect;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jebris.dto.InterestSettings;
import jebris.dto.InterestState;
import jebris.dto.Notification;
import jebris.extension.opportunity.OpportunityDocument;
import jebris.extension.opportunity.OpportunityExtensionClient;
import jebris.extension.opportunity.OpportunityInbox;
import jebris.extension.opportunity.OpportunityPreferences;
import jebris.service.InterestService.Action;
import jebris.service.InterestService.Filter;
import jebris.service.OpportunityBrief.Deadline;
import jebris.service.OpportunityBrief.DeadlineKind;
import jebris.service.OpportunityBrief.Interest;
import jebris.service.OpportunityBrief.Opportunity;
import jebris.service.OpportunityBrief.State;

/** Interest storage, settings, and the P2-C inbox actually producing notices through InterestPreferences. */
public class InterestServiceTest {
    private static final long A = 1;
    private static final long B = 2;
    private static final Instant DEC_01 = Instant.parse("2026-12-01T00:00:00Z");

    public static void main(String[] args) throws Exception {
        actionsMapToBriefInterest();
        listsAndClearing();
        settingsAreValidated();
        rejectsInvalidInput();
        noneYieldsNothingButStoredPreferencesDo();
        savedReceivesChangesUnsavedDoesNot();
        dismissedBlocksEverythingUnlessSavedOrApplying();
        recommendationsCanBeTurnedOff();
        decisionsAreScopedToTheMember();
        System.out.println("InterestServiceTest passed");
    }

    private static void actionsMapToBriefInterest() throws Exception {
        InterestService service = new InterestService(new InterestMemoryDAO());
        expect(Interest.MATCH_ONLY, service.interest(A, "OPP-1").toInterest(), "no row");
        expect(Interest.TRACKED, service.apply(A, "OPP-1", Action.TRACK).toInterest(), "interested");
        expect(Interest.SAVED, service.apply(A, "OPP-1", Action.SAVE).toInterest(), "saved");
        expect(Interest.SAVED, service.apply(A, "OPP-1", Action.SAVE).toInterest(), "idempotent");
        expect(Interest.APPLYING, service.apply(A, "OPP-1", Action.APPLY).toInterest(), "applying");
        expect(Interest.DISMISSED_WITH_ACTIVE_INTEREST, service.apply(A, "OPP-1", Action.DISMISS).toInterest(),
                "dismiss keeps saved/applying (D12)");
        service.apply(A, "OPP-1", Action.UNSAVE);
        expect(Interest.DISMISSED_WITH_ACTIVE_INTEREST, service.apply(A, "OPP-1", Action.UNSAVE).toInterest(),
                "still applying");
        expect(Interest.DISMISSED, service.apply(A, "OPP-1", Action.STOP_APPLYING).toInterest(), "only dismissed");
        expect(Interest.TRACKED, service.apply(A, "OPP-1", Action.UNDISMISS).toInterest(), "back to tracked");
        expect(Interest.MATCH_ONLY, service.apply(A, "OPP-1", Action.UNTRACK).toInterest(), "cleared");
        expect(Interest.MATCH_ONLY, service.interest(A, "OPP-1").toInterest(), "persisted");
    }

    private static void listsAndClearing() throws Exception {
        InterestMemoryDAO dao = new InterestMemoryDAO();
        InterestService service = new InterestService(dao);
        service.apply(A, "OPP-1", Action.SAVE);
        service.apply(A, "OPP-2", Action.DISMISS);
        service.apply(A, "OPP-3", Action.APPLY);
        service.apply(B, "OPP-9", Action.DISMISS);
        expect(List.of("OPP-2"), ids(service.list(A, Filter.DISMISSED)), "dismissed list");
        expect(List.of("OPP-1"), ids(service.list(A, Filter.SAVED)), "saved list");
        expect(List.of("OPP-3"), ids(service.list(A, Filter.APPLYING)), "applying list");
        expect(List.of("OPP-3", "OPP-2", "OPP-1"), ids(service.list(A, Filter.ALL)), "newest first, own rows only");
        service.apply(A, "OPP-2", Action.UNDISMISS);
        check(dao.findInterest(A, "OPP-2") == null, "all flags off → row deleted");
        expect(List.of("OPP-9"), ids(service.list(B, Filter.ALL)), "B sees only B");
    }

    private static List<String> ids(List<InterestState> states) {
        return states.stream().map(InterestState::getOpportunityId).toList();
    }

    private static void settingsAreValidated() throws Exception {
        InterestMemoryDAO dao = new InterestMemoryDAO();
        InterestService service = new InterestService(dao);
        InterestSettings defaults = service.settings(A);
        check(defaults.isRecommendOn() && defaults.isBriefingOn() && defaults.isQuietOn(), "defaults on");
        check(!defaults.isVoiceOn() && !defaults.isUrgentInQuiet(), "voice and quiet break-through off");
        expect(7 * 60, defaults.getBriefingMinute(), "07:00");
        expect(22 * 60, defaults.getQuietStartMinute(), "22:00");
        expect(7 * 60, defaults.getQuietEndMinute(), "07:00");

        InterestSettings forged = InterestSettings.defaults(B); // body claims another member
        forged.setBriefingMinute(8 * 60);
        InterestSettings saved = service.updateSettings(A, forged);
        expect(A, saved.getMemberId(), "member id comes from the session");
        expect(8 * 60, service.settings(A).getBriefingMinute(), "saved for A");
        expect(7 * 60, service.settings(B).getBriefingMinute(), "B untouched");

        InterestSettings bad = InterestSettings.defaults(A);
        bad.setQuietStartMinute(7 * 60);
        rejects(() -> service.updateSettings(A, bad), "empty quiet window");
        bad.setQuietOn(false);
        service.updateSettings(A, bad); // allowed when quiet hours are off
        InterestSettings late = InterestSettings.defaults(A);
        late.setBriefingMinute(24 * 60);
        rejects(() -> service.updateSettings(A, late), "minute out of range");
        late.setBriefingMinute(-1);
        rejects(() -> service.updateSettings(A, late), "negative minute");
    }

    private static void rejectsInvalidInput() {
        InterestService service = new InterestService(new InterestMemoryDAO());
        rejects(() -> service.apply(0, "OPP-1", Action.SAVE), "member 0");
        rejects(() -> service.apply(A, "OPP 1; DROP", Action.SAVE), "bad opportunity id");
        rejects(() -> service.apply(A, null, Action.SAVE), "null opportunity id");
        rejects(() -> service.apply(A, "x".repeat(121), Action.SAVE), "too long opportunity id");
        rejects(() -> service.settings(-1), "negative member");
    }

    // ---------- P2-C inbox wired to stored preferences ----------

    private static Opportunity open(String id, long revision, String applicationDate, long changedAt) {
        return Opportunity.withDeadlines(id, revision, State.OPEN, List.of(
                new Deadline("DL-app", DeadlineKind.STUDENT_APPLICATION, LocalDate.parse(applicationDate), null,
                        changedAt)));
    }

    private static Opportunity cancelled(String id, long revision) {
        return Opportunity.withDeadlines(id, revision, State.CANCELLED, List.of());
    }

    private static int ingest(OpportunityInbox inbox, long member, Opportunity opportunity) throws Exception {
        return inbox.ingest(member, new OpportunityDocument(opportunity, "합성 장학금"), DEC_01);
    }

    private static OpportunityInbox inbox(BriefingMemoryNotifications notifications, OpportunityPreferences prefs) {
        return new OpportunityInbox(notifications, OpportunityExtensionClient.disabled(), prefs);
    }

    private static List<String> kinds(BriefingMemoryNotifications notifications, long member) {
        return notifications.all().stream().filter(n -> n.getMemberId() == member)
                .sorted(java.util.Comparator.comparingLong(Notification::getNotificationId))
                .map(Notification::getKind).toList();
    }

    private static void noneYieldsNothingButStoredPreferencesDo() throws Exception {
        BriefingMemoryNotifications before = new BriefingMemoryNotifications();
        ingest(inbox(before, OpportunityPreferences.NONE), A, open("OPP-1", 1, "2026-12-20", 1));
        check(before.all().isEmpty(), "P2-C default NONE: no notices");

        BriefingMemoryNotifications after = new BriefingMemoryNotifications();
        InterestService service = new InterestService(new InterestMemoryDAO());
        OpportunityInbox inbox = inbox(after, new InterestPreferences(service));
        expect(1, ingest(inbox, A, open("OPP-1", 1, "2026-12-20", 1)), "new match with stored defaults");
        expect(List.of("NEW_MATCH"), kinds(after, A), "kind");
        expect(0, ingest(inbox, A, open("OPP-1", 1, "2026-12-20", 1)), "re-delivery does not duplicate");
    }

    /** REQ-JEB-014: saved → change notice 1; not saved → 0. */
    private static void savedReceivesChangesUnsavedDoesNot() throws Exception {
        BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
        InterestService service = new InterestService(new InterestMemoryDAO());
        OpportunityInbox inbox = inbox(notifications, new InterestPreferences(service));
        ingest(inbox, A, open("OPP-1", 1, "2026-12-20", 1));
        ingest(inbox, A, open("OPP-2", 1, "2026-12-20", 1));
        service.apply(A, "OPP-1", Action.SAVE);
        expect(1, ingest(inbox, A, open("OPP-1", 2, "2026-12-15", 2)), "saved: deadline change notice");
        expect(0, ingest(inbox, A, open("OPP-2", 2, "2026-12-15", 2)), "unsaved: no change notice");
        expect(List.of("NEW_MATCH", "NEW_MATCH", "DEADLINE_CHANGED"), kinds(notifications, A), "kinds");
    }

    /** REQ-JEB-012 + D12. */
    private static void dismissedBlocksEverythingUnlessSavedOrApplying() throws Exception {
        BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
        InterestService service = new InterestService(new InterestMemoryDAO());
        OpportunityInbox inbox = inbox(notifications, new InterestPreferences(service));

        service.apply(A, "OPP-D", Action.DISMISS);
        expect(0, ingest(inbox, A, open("OPP-D", 1, "2026-12-20", 1)), "dismissed: no recommendation");
        expect(0, ingest(inbox, A, open("OPP-D", 2, "2026-12-15", 2)), "dismissed: no change notice");
        expect(0, ingest(inbox, A, cancelled("OPP-D", 3)), "dismissed: no cancel notice");

        service.apply(A, "OPP-S", Action.SAVE);
        ingest(inbox, A, open("OPP-S", 1, "2026-12-20", 1));
        service.apply(A, "OPP-S", Action.DISMISS);
        expect(1, ingest(inbox, A, open("OPP-S", 2, "2026-12-15", 2)), "dismissed but saved: change notice");
        expect(1, ingest(inbox, A, cancelled("OPP-S", 3)), "dismissed but saved: cancel notice");

        service.apply(A, "OPP-P", Action.APPLY);
        ingest(inbox, A, open("OPP-P", 1, "2026-12-20", 1));
        service.apply(A, "OPP-P", Action.DISMISS);
        expect(1, ingest(inbox, A, cancelled("OPP-P", 2)), "dismissed but applying: cancel notice");

        check(notifications.all().stream().noneMatch(n -> "OPP-D".equals(n.getOpportunityId())), "nothing for OPP-D");
        // reminders follow the same rule
        BriefingMemoryNotifications reminders = new BriefingMemoryNotifications();
        OpportunityInbox remindInbox = inbox(reminders, new InterestPreferences(service));
        service.apply(A, "OPP-R", Action.TRACK);
        ingest(remindInbox, A, open("OPP-R", 1, "2026-12-02", 1));
        int before = reminders.all().size();
        expect(1, remindInbox.remind(A, DEC_01), "tracked: D-1 reminder");
        service.apply(A, "OPP-R", Action.DISMISS);
        BriefingMemoryNotifications fresh = new BriefingMemoryNotifications();
        OpportunityInbox dismissedInbox = inbox(fresh, new InterestPreferences(service));
        ingest(dismissedInbox, A, open("OPP-R", 1, "2026-12-02", 1));
        expect(0, dismissedInbox.remind(A, DEC_01), "dismissed: no reminder");
        check(before >= 1, "tracked opportunity was recommended first");
    }

    private static void recommendationsCanBeTurnedOff() throws Exception {
        BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
        InterestService service = new InterestService(new InterestMemoryDAO());
        InterestSettings off = InterestSettings.defaults(A);
        off.setRecommendOn(false);
        service.updateSettings(A, off);
        OpportunityInbox inbox = inbox(notifications, new InterestPreferences(service));
        expect(0, ingest(inbox, A, open("OPP-1", 1, "2026-12-20", 1)), "no new match when recommendations are off");
        service.apply(A, "OPP-1", Action.SAVE);
        expect(1, ingest(inbox, A, open("OPP-1", 2, "2026-12-15", 2)), "saved still gets changes");
    }

    private static void decisionsAreScopedToTheMember() throws Exception {
        BriefingMemoryNotifications notifications = new BriefingMemoryNotifications();
        InterestService service = new InterestService(new InterestMemoryDAO());
        OpportunityInbox inbox = inbox(notifications, new InterestPreferences(service));
        service.apply(A, "OPP-1", Action.DISMISS);
        expect(0, ingest(inbox, A, open("OPP-1", 1, "2026-12-20", 1)), "A dismissed");
        expect(1, ingest(inbox, B, open("OPP-1", 1, "2026-12-20", 1)), "B unaffected");
        expect(Interest.MATCH_ONLY, service.interest(B, "OPP-1").toInterest(), "B has no row");
    }

    private static void rejects(ThrowingRunnable action, String description) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        } catch (Exception other) {
            throw new AssertionError(description + ": unexpected " + other, other);
        }
        throw new AssertionError(description + ": expected IllegalArgumentException");
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
