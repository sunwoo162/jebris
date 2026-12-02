package jebris.extension.opportunity;

import static jebris.extension.opportunity.SyntheticV1.deadline;
import static jebris.extension.opportunity.SyntheticV1.opportunity;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

import jebris.dto.Notification;
import jebris.extension.ExtensionRouter;
import jebris.service.OpportunityBrief.Interest;
import jebris.util.Json;

public class OpportunityInboxTest {
    private static final long A = 1;
    private static final long B = 2;
    private static final Instant DEC_01 = Instant.parse("2026-12-01T00:00:00Z");
    private static final Instant DEC_10 = Instant.parse("2026-12-10T00:00:00Z"); // 09:00 KST
    private static final Instant DEC_17 = Instant.parse("2026-12-17T00:00:00Z");
    private static final Instant DEC_19 = Instant.parse("2026-12-19T00:00:00Z");

    /** Stub backend: what /v1/ext/opportunity would return, per userRef and intent. */
    private static final class Backend implements ExtensionRouter.Transport {
        final Map<String, List<Object>> lists = new HashMap<>();
        final Map<String, Object> revisions = new HashMap<>();
        final List<Map<String, Object>> requests = new ArrayList<>();

        @Override
        public CompletableFuture<String> send(jebris.extension.ExtensionManifest manifest, String body) {
            Map<String, Object> request = SyntheticV1.parse(body);
            requests.add(request);
            String intent = (String) request.get("intent");
            if (OpportunityExtensionClient.LIST_INTENT.equals(intent)) {
                return CompletableFuture.completedFuture(SyntheticV1.response(intent,
                        lists.getOrDefault((String) request.get("userRef"), List.of())));
            }
            Map<String, Object> slots = Json.asMap(request.get("slots"));
            Object item = revisions.get(slots.get("opportunityId") + "@" + slots.get("revision"));
            return CompletableFuture.completedFuture(SyntheticV1.response(intent,
                    item == null ? List.of() : List.of(item)));
        }

        void revision(Map<String, Object> document) {
            revisions.put(document.get("opportunityId") + "@" + document.get("revision"), document);
        }
    }

    private static final Map<Long, String> REFS = Map.of(A, "usr_fixture-a", B, "usr_fixture-b");

    public static void main(String[] args) throws Exception {
        recommendationIsIdempotent();
        eventsAreIdempotentAndOrdered();
        reviewCancelAndReconfirm();
        remindersDeduplicateAcrossRuns();
        dismissedAndUnavailable();
        crashBetweenNoticeAndSnapshot();
        noCrossUserExposure();
        System.out.println("OpportunityInboxTest passed");
    }

    private static OpportunityInbox inbox(InMemoryNotificationDAO dao, Backend backend,
                                          Map<String, Interest> interests, boolean matches) {
        var client = new OpportunityExtensionClient(SyntheticV1.manifest(), REFS::get, backend);
        return new OpportunityInbox(dao, client, (member, id) -> new OpportunityPreferences.Preference(
                interests.getOrDefault(member + ":" + id, Interest.MATCH_ONLY), matches));
    }

    private static Map<String, Object> rev1() {
        return opportunity("OPP-1", 1, "open", "합성 장학금",
                deadline("DL-school", "school_nomination", "2026-12-14", null, 1),
                deadline("DL-app", "application", "2026-12-20", null, 1));
    }

    private static Map<String, Object> rev2Moved() {
        return opportunity("OPP-1", 2, "open", "합성 장학금",
                deadline("DL-school", "school_nomination", "2026-12-14", null, 1),
                deadline("DL-app", "application", "2026-12-22", "2026-12-22T18:00:00+09:00", 2));
    }

    private static void recommendationIsIdempotent() throws Exception {
        var dao = new InMemoryNotificationDAO();
        var backend = new Backend();
        backend.lists.put("usr_fixture-a", List.of(rev1()));
        var inbox = inbox(dao, backend, Map.of(), true);
        var first = inbox.sync(A, DEC_10);
        eq(new OpportunityInbox.SyncResult(true, 1, 0, 1), first, "first sync creates NEW_MATCH");
        var second = inbox.sync(A, DEC_10);
        eq(new OpportunityInbox.SyncResult(true, 1, 0, 0), second, "re-sent snapshot creates nothing");
        Notification row = only(dao.all());
        eq("OPP-1:NEW_MATCH:first", row.getNoticeKey(), "OpportunityBrief key");
        eq("NEW_MATCH", row.getKind(), "kind");
        eq("2026-12-20", row.getDeadlineAt(), "application deadline");
        eq("「합성 장학금」 공고가 조건에 맞아요 (신청 마감 12월 20일).", row.getMessage(), "message");
        eq("usr_fixture-a", backend.requests.get(0).get("userRef"), "only the member's opaque ref is sent");
    }

    private static void eventsAreIdempotentAndOrdered() throws Exception {
        var dao = new InMemoryNotificationDAO();
        var backend = new Backend();
        backend.lists.put("usr_fixture-a", List.of(rev1()));
        backend.revision(rev2Moved());
        var inbox = inbox(dao, backend, Map.of(A + ":OPP-1", Interest.SAVED), true);
        inbox.sync(A, DEC_01);
        String event = SyntheticV1.event("EVT-2", "opportunity.revised", "OPP-1", 2, 1);
        eq(new OpportunityInbox.SyncResult(true, 1, 0, 1), inbox.handleEvent(A, event, DEC_01), "event fetches rev 2");
        int calls = backend.requests.size();
        eq(new OpportunityInbox.SyncResult(true, 0, 0, 0), inbox.handleEvent(A, event, DEC_01), "re-sent event");
        eq(calls, backend.requests.size(), "a re-sent event makes no backend call");
        String stale = SyntheticV1.event("EVT-1", "opportunity.created", "OPP-1", 1, 0);
        eq(new OpportunityInbox.SyncResult(true, 0, 0, 0), inbox.handleEvent(A, stale, DEC_01), "older event");
        eq(new OpportunityInbox.SyncResult(true, 0, 1, 0), inbox.handleEvent(A, "{\"schemaVersion\":1}", DEC_01),
                "malformed event rejected");
        Notification changed = dao.all().stream().filter(n -> n.getKind().equals("DEADLINE_CHANGED"))
                .findFirst().orElseThrow();
        eq("OPP-1:DEADLINE_CHANGED:2", changed.getNoticeKey(), "revision key");
        eq("2026-12-20", changed.getPreviousDeadlineAt(), "previous deadline");
        eq("2026-12-22T18:00", changed.getDeadlineAt(), "new Seoul deadline");
        eq("「합성 장학금」 신청 마감이 바뀌었어요 (12월 20일 → 12월 22일 18:00).", changed.getMessage(), "message");
        eq(2, dao.all().size(), "NEW_MATCH + DEADLINE_CHANGED only");

        backend.revisions.clear();
        String unknown = SyntheticV1.event("EVT-3", "opportunity.revised", "OPP-1", 3, 2);
        eq(false, inbox.handleEvent(A, unknown, DEC_01).available(), "missing revision is unavailable");
        eq(2L, dao.findSnapshot(A, "OPP-1").getRevision(), "snapshot not advanced without the document");
    }

    private static void reviewCancelAndReconfirm() throws Exception {
        var dao = new InMemoryNotificationDAO();
        var backend = new Backend();
        var inbox = inbox(dao, backend, Map.of(A + ":OPP-1", Interest.APPLYING), false);
        inbox.ingest(A, doc(rev1()), DEC_10);
        var review = opportunity("OPP-1", 2, "needs_review", "합성 장학금",
                deadline("DL-school", "school_nomination", "2026-12-14", null, 1),
                deadline("DL-app", "application", "2026-12-20", null, 1));
        eq(1, inbox.ingest(A, doc(review), DEC_10), "NEEDS_REVIEW");
        var reopened = opportunity("OPP-1", 3, "open", "합성 장학금",
                deadline("DL-school", "school_nomination", "2026-12-14", null, 1),
                deadline("DL-app", "application", "2026-12-20", null, 1));
        eq(1, inbox.ingest(A, doc(reopened), DEC_10), "RECONFIRMED");
        eq(1, inbox.ingest(A, doc(SyntheticV1.tombstone("OPP-1", 4)), DEC_10), "tombstone CANCELLED");
        List<String> kinds = dao.all().stream().map(Notification::getKind).toList();
        eq(List.of("NEEDS_REVIEW", "RECONFIRMED", "CANCELLED"), kinds, "no NEW_MATCH without a match");
        Notification cancelled = dao.all().get(2);
        eq("합성 장학금", cancelled.getTitle(), "tombstone keeps the stored title");
        eq("OPP-1:CANCELLED:4", cancelled.getNoticeKey(), "cancel key");
        eq(0, inbox.remind(A, DEC_17), "no reminders for a cancelled opportunity");
        eq(3L, dao.findSnapshot(A, "OPP-1").getLastOpenRevision(), "last open revision kept after tombstone");
    }

    private static void remindersDeduplicateAcrossRuns() throws Exception {
        var dao = new InMemoryNotificationDAO();
        var inbox = inbox(dao, new Backend(), Map.of(A + ":OPP-1", Interest.TRACKED), false);
        inbox.ingest(A, doc(rev1()), DEC_10);
        eq(0, dao.all().size(), "tracked without match: no recommendation");
        eq(1, inbox.remind(A, DEC_10), "D-4 school nomination enters the 7-day window");
        eq(0, inbox.remind(A, DEC_10), "same run again adds nothing");
        eq("OPP-1:DEADLINE_APPROACHING:DL-school:1:2026-12-14:7", dao.all().get(0).getNoticeKey(), "reminder key");
        eq("「합성 장학금」 학교 추천 마감까지 4일 남았어요 (12월 14일).", dao.all().get(0).getMessage(), "D-4 message");
        eq(1, inbox.remind(A, DEC_17), "application D-3 (school deadline already passed)");
        eq(0, inbox.remind(A, DEC_17), "repeat");
        eq(1, inbox.remind(A, DEC_19), "application D-1 uses the smallest window only");
        eq(0, inbox.remind(A, DEC_19), "repeat");
        eq(List.of("OPP-1:DEADLINE_APPROACHING:DL-school:1:2026-12-14:7",
                "OPP-1:DEADLINE_APPROACHING:DL-app:1:2026-12-20:3",
                "OPP-1:DEADLINE_APPROACHING:DL-app:1:2026-12-20:1"),
                dao.all().stream().map(Notification::getNoticeKey).toList(), "one reminder per window");
        eq(1, inbox.remind(A, Instant.parse("2026-12-20T05:00:00Z")), "D-0 has its own window");
        eq("OPP-1:DEADLINE_APPROACHING:DL-app:1:2026-12-20:0", dao.all().get(3).getNoticeKey(), "D-0 key");
        eq("「합성 장학금」 신청 마감이 오늘이에요 (12월 20일).", dao.all().get(3).getMessage(), "D-0 message");
        eq(0, inbox.remind(A, Instant.parse("2026-12-20T15:00:00Z")), "after the Seoul day ends");
    }

    private static void dismissedAndUnavailable() throws Exception {
        var dao = new InMemoryNotificationDAO();
        var backend = new Backend();
        backend.lists.put("usr_fixture-a", List.of(rev1()));
        var inbox = inbox(dao, backend, Map.of(A + ":OPP-1", Interest.DISMISSED), true);
        inbox.sync(A, DEC_10);
        backend.revision(rev2Moved());
        inbox.handleEvent(A, SyntheticV1.event("EVT-2", "opportunity.revised", "OPP-1", 2, 1), DEC_17);
        eq(0, dao.all().size(), "D12: dismissed gets no recommendation, change or reminder");

        var offline = new OpportunityInbox(dao, OpportunityExtensionClient.disabled(), OpportunityPreferences.NONE);
        eq(new OpportunityInbox.SyncResult(false, 0, 0, 0), offline.sync(A, DEC_10), "disabled by default");
        eq(new OpportunityInbox.SyncResult(false, 0, 0, 0),
                offline.handleEvent(B, SyntheticV1.event("EVT-9", "opportunity.created", "OPP-9", 1, 0), DEC_10),
                "event without a client is unavailable");
    }

    private static void crashBetweenNoticeAndSnapshot() throws Exception {
        var dao = new InMemoryNotificationDAO();
        var backend = new Backend();
        backend.lists.put("usr_fixture-a", List.of(rev1()));
        var inbox = inbox(dao, backend, Map.of(), true);
        dao.failNextSnapshotSaves = 1;
        try {
            inbox.sync(A, DEC_10);
            throw new AssertionError("expected the simulated failure");
        } catch (SQLException expected) {
            // notice inserted, snapshot not advanced
        }
        eq(null, dao.findSnapshot(A, "OPP-1"), "snapshot not stored");
        eq(new OpportunityInbox.SyncResult(true, 1, 0, 0), inbox.sync(A, DEC_10), "redelivery repairs without dup");
        eq(1, dao.all().size(), "exactly one notice");
        eq(1L, dao.findSnapshot(A, "OPP-1").getRevision(), "snapshot advanced on retry");
    }

    private static void noCrossUserExposure() throws Exception {
        var dao = new InMemoryNotificationDAO();
        var backend = new Backend();
        backend.lists.put("usr_fixture-a", List.of(rev1()));
        backend.lists.put("usr_fixture-b", List.of(rev1()));
        var inbox = inbox(dao, backend, Map.of(), true);
        inbox.sync(A, DEC_10);
        eq(null, dao.findSnapshot(B, "OPP-1"), "A's sync does not advance B's snapshot");
        inbox.sync(B, DEC_10);
        eq(2, dao.all().size(), "same notice key is stored once per member");
        long aId = inbox.list(A, false, 10).get(0).getNotificationId();
        long bId = inbox.list(B, false, 10).get(0).getNotificationId();
        check(aId != bId, "separate rows");

        check(inbox.list(A, false, 10).stream().allMatch(n -> n.getMemberId() == A), "A lists only A");
        eq(false, inbox.markRead(A, bId), "A cannot mark B's notification");
        eq(1, inbox.unreadCount(B), "B's notification still unread");
        eq(1, inbox.markAllRead(A), "A marks all of A's");
        eq(1, inbox.unreadCount(B), "B unaffected by A's mark-all");
        eq(0, inbox.unreadCount(A), "A read");
        eq(true, inbox.markRead(B, bId), "B can mark its own");
        eq(true, inbox.markRead(B, bId), "idempotent");
        eq(false, inbox.markRead(B, 0), "invalid id");
        eq(0, inbox.list(A, true, 10).size(), "unread filter");
        eq(1, inbox.list(A, false, 0).size(), "limit clamped to at least one");

        // A store that leaks rows must still not expose them through the service.
        var leaky = new InMemoryNotificationDAO() {
            @Override
            public List<Notification> findByMember(long memberId, boolean unreadOnly, int limit) {
                return all();
            }
        };
        leaky.rows.putAll(dao.rows);
        var guarded = new OpportunityInbox(leaky, OpportunityExtensionClient.disabled(), OpportunityPreferences.NONE);
        check(guarded.list(A, false, 10).stream().allMatch(n -> n.getMemberId() == A)
                && guarded.list(A, false, 10).size() == 1, "service filters foreign rows");

        for (long invalid : new long[] {0, -1}) {
            try {
                inbox.list(invalid, false, 10);
                throw new AssertionError("member id must be positive");
            } catch (IllegalArgumentException expected) {
                // rejected before any store access
            }
        }
        eq(List.of("usr_fixture-a", "usr_fixture-b"),
                backend.requests.stream().map(r -> (String) r.get("userRef")).toList(), "one ref per own sync");
    }

    private static OpportunityDocument doc(Map<String, Object> body) {
        return OpportunityDocumentTest.parse(body);
    }

    private static Notification only(List<Notification> rows) {
        eq(1, rows.size(), "exactly one row");
        return rows.get(0);
    }

    private static void check(boolean condition, String description) {
        if (!condition) {
            throw new AssertionError(description);
        }
    }

    private static void eq(Object expected, Object actual, String reason) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(reason + ": expected " + expected + ", got " + actual);
        }
    }
}
