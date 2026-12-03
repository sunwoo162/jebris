package jebris.extension.opportunity;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import jebris.dto.Notification;
import jebris.dto.NotificationSnapshot;
import jebris.extension.opportunity.InboxSyncScheduler.State;
import jebris.extension.opportunity.InboxSyncScheduler.Status;

public class InboxViewTest {
    public static void main(String[] args) {
        check(InboxView.unreadOnly("unread"), "unread filter");
        for (String other : new String[] {null, "", "UNREAD", "all", "unread "}) {
            check(!InboxView.unreadOnly(other), "only the exact value filters: " + other);
        }

        check(InboxView.notificationId("42") == 42, "positive id");
        for (String bad : new String[] {null, "", "0", "-1", "01", "1e3", "abc", "9999999999999999999", " 4"}) {
            check(InboxView.notificationId(bad) == 0, "rejects id " + bad);
        }

        check("마감 변경".equals(InboxView.kindLabel("DEADLINE_CHANGED")), "label");
        check("취소".equals(InboxView.kindLabel("CANCELLED")), "label");
        check("알림".equals(InboxView.kindLabel("<script>")) && "OTHER".equals(InboxView.kindClass("<script>")),
                "unknown kinds never reach a class attribute");
        check("NEW_MATCH".equals(InboxView.kindClass("NEW_MATCH")), "known kind class");
        check(InboxView.important("CANCELLED") && InboxView.important("DEADLINE_CHANGED")
                && !InboxView.important("NEW_MATCH"), "important kinds");

        check("12월 13일 23:59".equals(InboxView.deadline("2026-12-13T23:59")), "deadline with time");
        check("1월 5일".equals(InboxView.deadline("2027-01-05")), "date-only deadline");
        check("".equals(InboxView.deadline(null)) && "곧".equals(InboxView.deadline("곧")), "other values as-is");

        Notification n = new Notification();
        n.setNotificationId(9);
        n.setMemberId(3);
        n.setKind("DEADLINE_CHANGED");
        n.setTitle("<b>합성</b>");
        n.setMessage("「<b>합성</b>」 신청 마감이 바뀌었어요.");
        n.setDeadlineAt("2026-12-13");
        n.setCreatedAt(LocalDateTime.of(2026, 12, 2, 7, 2));
        Map<String, Object> item = InboxView.item(n);
        check(item.get("id").equals(9L) && Boolean.FALSE.equals(item.get("read")), "id and unread");
        check("2026-12-02 07:02".equals(item.get("createdAt")), "created format");
        check("12월 13일".equals(item.get("deadline")), "deadline text");
        check(!item.containsKey("memberId"), "the API never echoes the member id");
        check(n.getMessage().equals(item.get("message")), "raw text: escaping happens at render (H.e / textContent)");
        n.setReadAt(LocalDateTime.now());
        check(Boolean.TRUE.equals(InboxView.items(List.of(n)).get(0).get("read")), "read flag");

        n.setOpportunityId("OPP-synthetic");
        n.setOpportunityRevision(4);
        check(InboxView.preparation(n, Map.of()).isEmpty(), "missing current source cannot be prepared");
        NotificationSnapshot latest = new NotificationSnapshot();
        latest.setOpportunityId("OPP-synthetic");
        latest.setMemberId(3);
        latest.setRevision(5);
        latest.setState("OPEN");
        var snapshots = Map.of(latest.getOpportunityId(), latest);
        check(InboxView.items(List.of(n), snapshots).get(0).get("preparation")
                        .equals(Map.of("opportunityId", "OPP-synthetic", "revision", 5L)),
                "a historical notice still uses the latest open revision");
        latest.setState("CANCELLED");
        check(InboxView.preparation(n, snapshots).isEmpty(), "a newer cancellation hides the old notice action");
        latest.setState("NEEDS_REVIEW");
        check(InboxView.preparation(n, snapshots).isEmpty(), "unverified current notices do not offer preparation");
        latest.setState("OPEN");
        latest.setMemberId(99);
        check(InboxView.preparation(n, snapshots).isEmpty(), "a different member's snapshot is not used");

        Instant t = Instant.parse("2026-12-02T00:00:00Z");
        check("disabled".equals(InboxView.sync(new State(Status.AVAILABLE, t, t), false).get("state")),
                "backend off is explained, not shown as a failure");
        Map<String, Object> down = InboxView.sync(new State(Status.UNAVAILABLE, t, t), true);
        check("unavailable".equals(down.get("state")) && ((String) down.get("message")).contains("저장된 알림"),
                "unavailable shows stored notices gently");
        check("unavailable".equals(InboxView.sync(new State(Status.FAILED, t, t), true).get("state")), "failed");
        Map<String, Object> running = InboxView.sync(new State(Status.RUNNING, t, null), true);
        check("pending".equals(running.get("state")) && Boolean.TRUE.equals(running.get("running")), "pending");
        check(Boolean.TRUE.equals(InboxView.sync(new State(Status.RUNNING, t, null), false).get("running")),
                "reminder-only sync still lets the page refresh once");
        check("".equals(InboxView.sync(new State(Status.AVAILABLE, t, t), true).get("message")), "fresh: quiet");
        System.out.println("InboxViewTest passed");
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
