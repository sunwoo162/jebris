package jebris.extension.opportunity;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jebris.dao.NotificationDAO;
import jebris.dto.Notification;
import jebris.dto.NotificationSnapshot;

/** Test double with the same contract as NotificationJdbcDAO and sql/03 (unique member + notice key). */
class InMemoryNotificationDAO implements NotificationDAO {
    final Map<String, Notification> rows = new LinkedHashMap<>();
    final Map<String, NotificationSnapshot> snapshots = new LinkedHashMap<>();
    int failNextSnapshotSaves;
    private long sequence;

    @Override
    public boolean insertIfAbsent(Notification n) {
        String key = n.getMemberId() + "\u0000" + n.getNoticeKey();
        if (rows.containsKey(key)) {
            return false;
        }
        Notification copy = copy(n);
        copy.setNotificationId(++sequence);
        copy.setCreatedAt(LocalDateTime.of(2026, 12, 1, 0, 0).plusSeconds(sequence));
        rows.put(key, copy);
        return true;
    }

    @Override
    public List<Notification> findByMember(long memberId, boolean unreadOnly, int limit) {
        return rows.values().stream()
                .filter(n -> n.getMemberId() == memberId && (!unreadOnly || n.getReadAt() == null))
                .sorted(Comparator.comparing(Notification::getCreatedAt).reversed())
                .limit(limit)
                .map(InMemoryNotificationDAO::copy)
                .toList();
    }

    @Override
    public int countUnread(long memberId) {
        return (int) rows.values().stream().filter(n -> n.getMemberId() == memberId && n.getReadAt() == null).count();
    }

    @Override
    public int markRead(long memberId, long notificationId) {
        for (Notification n : rows.values()) {
            if (n.getMemberId() == memberId && n.getNotificationId() == notificationId) {
                if (n.getReadAt() == null) {
                    n.setReadAt(LocalDateTime.of(2026, 12, 2, 0, 0));
                }
                return 1;
            }
        }
        return 0;
    }

    @Override
    public int markAllRead(long memberId) {
        int count = 0;
        for (Notification n : rows.values()) {
            if (n.getMemberId() == memberId && n.getReadAt() == null) {
                n.setReadAt(LocalDateTime.of(2026, 12, 2, 0, 0));
                count++;
            }
        }
        return count;
    }

    @Override
    public NotificationSnapshot findSnapshot(long memberId, String opportunityId) {
        NotificationSnapshot s = snapshots.get(memberId + "\u0000" + opportunityId);
        return s == null ? null : copy(s);
    }

    @Override
    public List<NotificationSnapshot> findSnapshots(long memberId) {
        List<NotificationSnapshot> result = new ArrayList<>();
        for (NotificationSnapshot s : snapshots.values()) {
            if (s.getMemberId() == memberId) {
                result.add(copy(s));
            }
        }
        return result;
    }

    @Override
    public boolean saveSnapshot(NotificationSnapshot s) throws SQLException {
        if (failNextSnapshotSaves > 0) {
            failNextSnapshotSaves--;
            throw new SQLException("simulated failure after the notice insert");
        }
        if (s.getDeadlines() == null || s.getTitle() == null || s.getTitle().isEmpty()
                || (s.getLastOpenRevision() > 0) != (s.getLastOpenDeadlines() != null)
                || s.getLastOpenRevision() > s.getRevision()) {
            throw new SQLException("violates sql/03 NOT NULL or CHECK constraints");
        }
        String key = s.getMemberId() + "\u0000" + s.getOpportunityId();
        NotificationSnapshot existing = snapshots.get(key);
        if (existing != null && existing.getRevision() >= s.getRevision()) {
            return false;
        }
        snapshots.put(key, copy(s));
        return true;
    }

    List<Notification> all() {
        return rows.values().stream().map(InMemoryNotificationDAO::copy).toList();
    }

    private static Notification copy(Notification n) {
        Notification c = new Notification();
        c.setNotificationId(n.getNotificationId());
        c.setMemberId(n.getMemberId());
        c.setNoticeKey(n.getNoticeKey());
        c.setOpportunityId(n.getOpportunityId());
        c.setOpportunityRevision(n.getOpportunityRevision());
        c.setKind(n.getKind());
        c.setTitle(n.getTitle());
        c.setMessage(n.getMessage());
        c.setDeadlineAt(n.getDeadlineAt());
        c.setPreviousDeadlineAt(n.getPreviousDeadlineAt());
        c.setCreatedAt(n.getCreatedAt());
        c.setReadAt(n.getReadAt());
        return c;
    }

    private static NotificationSnapshot copy(NotificationSnapshot s) {
        NotificationSnapshot c = new NotificationSnapshot();
        c.setMemberId(s.getMemberId());
        c.setOpportunityId(s.getOpportunityId());
        c.setRevision(s.getRevision());
        c.setState(s.getState());
        c.setTitle(s.getTitle());
        c.setDeadlines(s.getDeadlines());
        c.setLastOpenRevision(s.getLastOpenRevision());
        c.setLastOpenDeadlines(s.getLastOpenDeadlines());
        c.setUpdatedAt(s.getUpdatedAt());
        return c;
    }
}
