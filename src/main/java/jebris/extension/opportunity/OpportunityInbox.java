package jebris.extension.opportunity;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import jebris.dao.NotificationDAO;
import jebris.dto.Notification;
import jebris.dto.NotificationSnapshot;
import jebris.service.OpportunityBrief;
import jebris.service.OpportunityBrief.Deadline;
import jebris.service.OpportunityBrief.DeadlineKind;
import jebris.service.OpportunityBrief.Notice;
import jebris.service.OpportunityBrief.Opportunity;
import jebris.service.OpportunityBrief.State;
import jebris.util.Json;

/**
 * Persistent opportunity inbox: v1 snapshots and events → {@link OpportunityBrief} → NOTIFICATION rows.
 *
 * <p>Idempotent by construction: a snapshot at or below the member's stored revision is ignored, and
 * every row is keyed by the member and {@link Notice#key()}, so re-sent events and repeated reminder
 * runs never add rows. The notice is written before the snapshot advances, so a crash in between is
 * repaired by the next delivery of the same revision.
 *
 * <p>Every method takes the signed-in member id and touches only that member's rows. The UI (P2-G)
 * should call {@link #list}, {@link #unreadCount}, {@link #markRead} and {@link #markAllRead} with the
 * session member id only, never with an id from the request.
 */
public final class OpportunityInbox {
    public static final List<Integer> DEFAULT_LEAD_DAYS = List.of(0, 1, 3, 7);
    public static final int MAX_LIST = 100;
    static final int MAX_SNAPSHOT_BYTES = 4000;
    private static final System.Logger LOG = System.getLogger(OpportunityInbox.class.getName());

    private final NotificationDAO dao;
    private final OpportunityExtensionClient client;
    private final OpportunityPreferences preferences;
    private final List<Integer> leadDays;

    public OpportunityInbox(NotificationDAO dao, OpportunityExtensionClient client, OpportunityPreferences preferences) {
        this(dao, client, preferences, DEFAULT_LEAD_DAYS);
    }

    public OpportunityInbox(NotificationDAO dao, OpportunityExtensionClient client, OpportunityPreferences preferences,
                            List<Integer> leadDays) {
        this.dao = Objects.requireNonNull(dao);
        this.client = Objects.requireNonNull(client);
        this.preferences = Objects.requireNonNull(preferences);
        if (leadDays.isEmpty() || leadDays.stream().anyMatch(days -> days == null || days < 0 || days > 365)) {
            throw new IllegalArgumentException("Invalid reminder lead days");
        }
        this.leadDays = leadDays.stream().distinct().sorted().toList();
    }

    /** available=false when the extension is disabled, unlinked or failing; reminders still run. */
    public record SyncResult(boolean available, int received, int rejected, int created) {}

    // ---------- 받기: 스냅샷·이벤트 → 알림 ----------

    /** Pulls the member's opportunities from the backend, records change notices, then reminders. */
    public SyncResult sync(long memberId, Instant now) throws SQLException {
        requireMember(memberId);
        OpportunityExtensionClient.Batch batch;
        try {
            batch = client.list(memberId, null);
        } catch (OpportunityUnavailableException e) {
            return new SyncResult(false, 0, 0, remind(memberId, now));
        }
        int created = 0;
        for (OpportunityDocument document : batch.items()) {
            created += ingest(memberId, document, now);
        }
        created += remind(memberId, now);
        return new SyncResult(true, batch.items().size(), batch.rejected(), created);
    }

    /**
     * Handles one v1 event (feed item or webhook body already verified by its receiver).
     * Non-opportunity events are ignored; an event at or below the stored revision makes no call.
     */
    public SyncResult handleEvent(long memberId, String eventJson, Instant now) throws SQLException {
        requireMember(memberId);
        Optional<OpportunityEvent> parsed;
        try {
            parsed = OpportunityEvent.fromV1(OpportunityDocument.object(Json.parse(eventJson)));
        } catch (RuntimeException e) {
            return new SyncResult(true, 0, 1, 0);
        }
        if (parsed.isEmpty()) {
            return new SyncResult(true, 0, 0, 0);
        }
        OpportunityEvent event = parsed.get();
        NotificationSnapshot stored = dao.findSnapshot(memberId, event.opportunityId());
        if (stored != null && stored.getRevision() >= event.revision()) {
            return new SyncResult(true, 0, 0, 0);
        }
        OpportunityDocument document;
        try {
            document = client.get(memberId, event.opportunityId(), event.revision());
        } catch (OpportunityUnavailableException e) {
            return new SyncResult(false, 0, 0, 0);
        }
        return new SyncResult(true, 1, 0, ingest(memberId, document, now));
    }

    /** Records the change notice (if any) for one snapshot and advances the member's stored revision. */
    public int ingest(long memberId, OpportunityDocument document, Instant now) throws SQLException {
        requireMember(memberId);
        Opportunity current = document.opportunity();
        NotificationSnapshot stored = dao.findSnapshot(memberId, current.id());
        if (stored != null && stored.getRevision() >= current.revision()) {
            return 0;
        }
        Opportunity prior = stored == null ? null : restore(stored, false);
        Opportunity lastOpen = stored == null || stored.getLastOpenRevision() == 0 ? null : restore(stored, true);
        String title = document.title() != null ? document.title()
                : stored != null ? stored.getTitle() : current.id();
        NotificationSnapshot next = snapshot(memberId, current, title,
                current.state() == State.OPEN ? current : lastOpen);
        if (tooLarge(next.getDeadlines()) || tooLarge(next.getLastOpenDeadlines())) {
            LOG.log(System.Logger.Level.WARNING, "기회 마감 정보가 너무 커서 알림함에 반영하지 않아요: {0}", current.id());
            return 0;
        }
        OpportunityPreferences.Preference preference = preferences.preference(memberId, current.id());
        Optional<Notice> notice = OpportunityBrief.change(prior, lastOpen, current, now,
                preference.interest(), preference.matches());
        int created = 0;
        if (notice.isPresent() && dao.insertIfAbsent(row(memberId, current.revision(), title, notice.get(), now))) {
            created++;
        }
        dao.saveSnapshot(next);
        return created;
    }

    /**
     * Deadline reminders for the member's stored OPEN opportunities. Each deadline occurrence gets at
     * most one notice per run, from the smallest lead window that contains it (e.g. D-1 beats D-7).
     * Lead 0 gives a separate same-day notice, because OpportunityBrief keys include the lead days.
     */
    public int remind(long memberId, Instant now) throws SQLException {
        requireMember(memberId);
        int created = 0;
        for (NotificationSnapshot stored : dao.findSnapshots(memberId)) {
            if (stored.getMemberId() != memberId || !State.OPEN.name().equals(stored.getState())) {
                continue;
            }
            Opportunity opportunity = restore(stored, false);
            var interest = preferences.preference(memberId, opportunity.id()).interest();
            Set<String> covered = new HashSet<>();
            for (int lead : leadDays) {
                for (Notice notice : OpportunityBrief.reminders(opportunity, now, lead, interest)) {
                    if (covered.add(notice.deadlines().get(0).id())
                            && dao.insertIfAbsent(row(memberId, opportunity.revision(), stored.getTitle(), notice, now))) {
                        created++;
                    }
                }
            }
        }
        return created;
    }

    // ---------- 화면용 (P2-G가 세션 회원 id로 호출) ----------

    public List<Notification> list(long memberId, boolean unreadOnly, int limit) throws SQLException {
        requireMember(memberId);
        List<Notification> rows = dao.findByMember(memberId, unreadOnly, Math.max(1, Math.min(limit, MAX_LIST)));
        // Defense in depth: never hand another member's row to the caller even if a store misbehaves.
        return rows.stream().filter(row -> row.getMemberId() == memberId).toList();
    }

    /** Missing or inaccessible snapshots hide actions without losing the notification list. */
    public Map<String, NotificationSnapshot> preparationSnapshots(long memberId) {
        requireMember(memberId);
        var byOpportunity = new HashMap<String, NotificationSnapshot>();
        try {
            for (NotificationSnapshot snapshot : dao.findSnapshots(memberId)) {
                if (snapshot.getMemberId() == memberId) byOpportunity.put(snapshot.getOpportunityId(), snapshot);
            }
        } catch (SQLException e) {
            System.getLogger(OpportunityInbox.class.getName()).log(System.Logger.Level.WARNING,
                    "Unable to load preparation snapshots");
        }
        return byOpportunity;
    }

    public int unreadCount(long memberId) throws SQLException {
        requireMember(memberId);
        return dao.countUnread(memberId);
    }

    /** true only when the notification exists and belongs to this member. */
    public boolean markRead(long memberId, long notificationId) throws SQLException {
        requireMember(memberId);
        return notificationId > 0 && dao.markRead(memberId, notificationId) == 1;
    }

    public int markAllRead(long memberId) throws SQLException {
        requireMember(memberId);
        return dao.markAllRead(memberId);
    }

    // ---------- 내부 ----------

    private static void requireMember(long memberId) {
        if (memberId <= 0) {
            throw new IllegalArgumentException("Invalid member");
        }
    }

    private static boolean tooLarge(String json) {
        return json != null && json.getBytes(StandardCharsets.UTF_8).length > MAX_SNAPSHOT_BYTES;
    }

    private static NotificationSnapshot snapshot(long memberId, Opportunity current, String title, Opportunity lastOpen) {
        NotificationSnapshot s = new NotificationSnapshot();
        s.setMemberId(memberId);
        s.setOpportunityId(current.id());
        s.setRevision(current.revision());
        s.setState(current.state().name());
        s.setTitle(title);
        s.setDeadlines(encode(current.deadlines()));
        s.setLastOpenRevision(lastOpen == null ? 0 : lastOpen.revision());
        s.setLastOpenDeadlines(lastOpen == null ? null : encode(lastOpen.deadlines()));
        return s;
    }

    static String encode(List<Deadline> deadlines) {
        List<Object> entries = new ArrayList<>();
        for (Deadline d : deadlines) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("id", d.id());
            entry.put("kind", d.kind().name());
            entry.put("date", d.date().toString());
            entry.put("time", d.time() == null ? null : d.time().toString());
            entry.put("changedAt", d.changedAtRevision());
            entries.add(entry);
        }
        return Json.stringify(entries);
    }

    static Opportunity restore(NotificationSnapshot s, boolean lastOpen) {
        try {
            String json = lastOpen ? s.getLastOpenDeadlines() : s.getDeadlines();
            List<Deadline> deadlines = new ArrayList<>();
            for (Object item : Json.asList(Json.parse(json))) {
                Map<String, Object> entry = Json.asMap(item);
                Object time = entry.get("time");
                deadlines.add(new Deadline((String) entry.get("id"), DeadlineKind.valueOf((String) entry.get("kind")),
                        LocalDate.parse((String) entry.get("date")), time == null ? null : LocalTime.parse((String) time),
                        (Long) entry.get("changedAt")));
            }
            return lastOpen
                    ? new Opportunity(s.getOpportunityId(), s.getLastOpenRevision(), State.OPEN, null, deadlines)
                    : new Opportunity(s.getOpportunityId(), s.getRevision(), State.valueOf(s.getState()), null, deadlines);
        } catch (RuntimeException e) {
            throw new IllegalStateException("Stored opportunity snapshot is unreadable", e);
        }
    }

    private static Notification row(long memberId, long revision, String title, Notice notice, Instant now) {
        Notification n = new Notification();
        n.setMemberId(memberId);
        n.setNoticeKey(notice.key());
        n.setOpportunityId(notice.opportunityId());
        n.setOpportunityRevision(revision);
        n.setKind(notice.kind().name());
        n.setTitle(title);
        String quoted = "「" + title + "」 ";
        switch (notice.kind()) {
            case NEW_MATCH -> {
                Deadline application = application(notice.deadlines());
                n.setDeadlineAt(application == null ? null : value(application));
                n.setMessage(quoted + "공고가 조건에 맞아요"
                        + (application == null ? "." : " (신청 마감 " + spoken(application) + ")."));
            }
            case DEADLINE_CHANGED -> {
                Map<String, Deadline> before = new HashMap<>();
                notice.previousDeadlines().forEach(d -> before.put(d.id(), d));
                List<Deadline[]> moved = new ArrayList<>();
                for (Deadline after : notice.deadlines()) {
                    Deadline old = before.get(after.id());
                    if (old != null && !value(old).equals(value(after))) {
                        moved.add(new Deadline[] {old, after});
                    }
                }
                if (moved.size() == 1 && notice.deadlines().size() == notice.previousDeadlines().size()) {
                    Deadline old = moved.get(0)[0];
                    Deadline after = moved.get(0)[1];
                    n.setPreviousDeadlineAt(value(old));
                    n.setDeadlineAt(value(after));
                    n.setMessage(quoted + label(after.kind()) + "이 바뀌었어요 (" + spoken(old) + " → "
                            + spoken(after) + ").");
                } else {
                    Deadline application = application(notice.deadlines());
                    Deadline previous = application(notice.previousDeadlines());
                    n.setDeadlineAt(application == null ? null : value(application));
                    n.setPreviousDeadlineAt(previous == null ? null : value(previous));
                    n.setMessage(quoted + "마감 일정이 바뀌었어요. 공고에서 새 일정을 확인해 주세요.");
                }
            }
            case NEEDS_REVIEW -> n.setMessage(quoted + "공고 내용을 다시 확인하고 있어요. 확인되면 알려 드릴게요.");
            case CANCELLED -> n.setMessage(quoted + "공고가 취소되었거나 더 이상 진행되지 않아요.");
            case RECONFIRMED -> n.setMessage(quoted + "공고 내용이 다시 확인되었어요.");
            case DEADLINE_APPROACHING -> {
                Deadline deadline = notice.deadlines().get(0);
                long days = ChronoUnit.DAYS.between(now.atZone(OpportunityBrief.KST).toLocalDate(), deadline.date());
                n.setDeadlineAt(value(deadline));
                n.setMessage(quoted + label(deadline.kind()) + (days <= 0 ? "이 오늘이에요" : "까지 " + days + "일 남았어요")
                        + " (" + spoken(deadline) + ").");
            }
        }
        return n;
    }

    private static Deadline application(List<Deadline> deadlines) {
        return deadlines.stream().filter(d -> d.kind() == DeadlineKind.STUDENT_APPLICATION)
                .max((a, b) -> value(a).compareTo(value(b))).orElse(null);
    }

    private static String label(DeadlineKind kind) {
        return switch (kind) {
            case SCHOOL_NOMINATION -> "학교 추천 마감";
            case STUDENT_APPLICATION -> "신청 마감";
            case FINAL_ROUND -> "결선 마감";
            case OTHER -> "마감";
        };
    }

    /** "yyyy-MM-dd" or "yyyy-MM-ddTHH:mm" in Seoul time. */
    static String value(Deadline deadline) {
        return deadline.time() == null ? deadline.date().toString() : deadline.date() + "T" + deadline.time();
    }

    private static String spoken(Deadline deadline) {
        String date = deadline.date().getMonthValue() + "월 " + deadline.date().getDayOfMonth() + "일";
        return deadline.time() == null ? date : date + " " + deadline.time();
    }
}
