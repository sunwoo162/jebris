package jebris.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

import jebris.dto.Notification;
import jebris.dto.NotificationSnapshot;
import jebris.util.DBUtil;

/**
 * NOTIFICATION, NOTIFICATION_OPPORTUNITY 테이블 (sql/03_notification_inbox.sql).
 * 모든 조회·수정 SQL은 member_id = ? 조건을 붙인다. 값은 PreparedStatement로만 넘긴다.
 */
public class NotificationJdbcDAO implements NotificationDAO {

    /** ORA-00001: unique constraint violated */
    private static final int ORA_UNIQUE = 1;

    private static final String COLUMNS = "notification_id, member_id, notice_key, opportunity_id, opportunity_rev,"
            + " kind, title, message, deadline_at, previous_deadline_at, created_at, read_at";
    private static final String SNAPSHOT_COLUMNS = "member_id, opportunity_id, revision, state, title, deadlines,"
            + " last_open_revision, last_open_deadlines, updated_at";

    static final String INSERT_NOTIFICATION = "INSERT INTO NOTIFICATION (notification_id, member_id, notice_key,"
            + " opportunity_id, opportunity_rev, kind, title, message, deadline_at, previous_deadline_at)"
            + " VALUES (seq_notification.NEXTVAL, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
    static final String SELECT_ALL = "SELECT * FROM (SELECT " + COLUMNS + " FROM NOTIFICATION WHERE member_id = ?"
            + " ORDER BY created_at DESC, notification_id DESC) WHERE ROWNUM <= ?";
    static final String SELECT_UNREAD = "SELECT * FROM (SELECT " + COLUMNS + " FROM NOTIFICATION WHERE member_id = ?"
            + " AND read_at IS NULL ORDER BY created_at DESC, notification_id DESC) WHERE ROWNUM <= ?";
    static final String COUNT_UNREAD = "SELECT COUNT(*) FROM NOTIFICATION WHERE member_id = ? AND read_at IS NULL";
    static final String MARK_READ = "UPDATE NOTIFICATION SET read_at = COALESCE(read_at, SYSTIMESTAMP)"
            + " WHERE member_id = ? AND notification_id = ?";
    static final String MARK_ALL_READ = "UPDATE NOTIFICATION SET read_at = SYSTIMESTAMP"
            + " WHERE member_id = ? AND read_at IS NULL";
    static final String SELECT_SNAPSHOT = "SELECT " + SNAPSHOT_COLUMNS + " FROM NOTIFICATION_OPPORTUNITY"
            + " WHERE member_id = ? AND opportunity_id = ?";
    static final String SELECT_SNAPSHOTS = "SELECT " + SNAPSHOT_COLUMNS + " FROM NOTIFICATION_OPPORTUNITY"
            + " WHERE member_id = ? ORDER BY opportunity_id";
    static final String UPDATE_SNAPSHOT = "UPDATE NOTIFICATION_OPPORTUNITY SET revision = ?, state = ?, title = ?,"
            + " deadlines = ?, last_open_revision = ?, last_open_deadlines = ?, updated_at = SYSTIMESTAMP"
            + " WHERE member_id = ? AND opportunity_id = ? AND revision < ?";
    static final String INSERT_SNAPSHOT = "INSERT INTO NOTIFICATION_OPPORTUNITY (member_id, opportunity_id, revision,"
            + " state, title, deadlines, last_open_revision, last_open_deadlines) VALUES (?, ?, ?, ?, ?, ?, ?, ?)";

    @Override
    public boolean insertIfAbsent(Notification n) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(INSERT_NOTIFICATION)) {
            ps.setLong(1, n.getMemberId());
            ps.setString(2, n.getNoticeKey());
            ps.setString(3, n.getOpportunityId());
            ps.setLong(4, n.getOpportunityRevision());
            ps.setString(5, n.getKind());
            ps.setString(6, n.getTitle());
            ps.setString(7, n.getMessage());
            ps.setString(8, n.getDeadlineAt());
            ps.setString(9, n.getPreviousDeadlineAt());
            return ps.executeUpdate() == 1;
        } catch (SQLIntegrityConstraintViolationException e) {
            // 같은 알림 키의 재전송·반복 리마인더. 외래 키 위반 등 다른 제약 오류는 그대로 던진다.
            if (e.getErrorCode() == ORA_UNIQUE) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public List<Notification> findByMember(long memberId, boolean unreadOnly, int limit) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(unreadOnly ? SELECT_UNREAD : SELECT_ALL)) {
            ps.setLong(1, memberId);
            ps.setInt(2, limit);
            List<Notification> result = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    result.add(notification(rs));
                }
            }
            return result;
        }
    }

    @Override
    public int countUnread(long memberId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(COUNT_UNREAD)) {
            ps.setLong(1, memberId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    @Override
    public int markRead(long memberId, long notificationId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(MARK_READ)) {
            ps.setLong(1, memberId);
            ps.setLong(2, notificationId);
            return ps.executeUpdate();
        }
    }

    @Override
    public int markAllRead(long memberId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(MARK_ALL_READ)) {
            ps.setLong(1, memberId);
            return ps.executeUpdate();
        }
    }

    @Override
    public NotificationSnapshot findSnapshot(long memberId, String opportunityId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_SNAPSHOT)) {
            ps.setLong(1, memberId);
            ps.setString(2, opportunityId);
            List<NotificationSnapshot> result = snapshots(ps);
            return result.isEmpty() ? null : result.get(0);
        }
    }

    @Override
    public List<NotificationSnapshot> findSnapshots(long memberId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_SNAPSHOTS)) {
            ps.setLong(1, memberId);
            return snapshots(ps);
        }
    }

    @Override
    public boolean saveSnapshot(NotificationSnapshot s) throws SQLException {
        try (Connection conn = DBUtil.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(UPDATE_SNAPSHOT)) {
                ps.setLong(1, s.getRevision());
                ps.setString(2, s.getState());
                ps.setString(3, s.getTitle());
                ps.setString(4, s.getDeadlines());
                setRevision(ps, 5, s.getLastOpenRevision());
                ps.setString(6, s.getLastOpenDeadlines());
                ps.setLong(7, s.getMemberId());
                ps.setString(8, s.getOpportunityId());
                ps.setLong(9, s.getRevision());
                if (ps.executeUpdate() == 1) {
                    return true;
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(INSERT_SNAPSHOT)) {
                ps.setLong(1, s.getMemberId());
                ps.setString(2, s.getOpportunityId());
                ps.setLong(3, s.getRevision());
                ps.setString(4, s.getState());
                ps.setString(5, s.getTitle());
                ps.setString(6, s.getDeadlines());
                setRevision(ps, 7, s.getLastOpenRevision());
                ps.setString(8, s.getLastOpenDeadlines());
                return ps.executeUpdate() == 1;
            } catch (SQLIntegrityConstraintViolationException e) {
                // 같거나 더 새 revision이 이미 있다 (재전송이나 동시 동기화).
                if (e.getErrorCode() == ORA_UNIQUE) {
                    return false;
                }
                throw e;
            }
        }
    }

    private static void setRevision(PreparedStatement ps, int index, long revision) throws SQLException {
        if (revision > 0) {
            ps.setLong(index, revision);
        } else {
            ps.setNull(index, Types.NUMERIC);
        }
    }

    private static Notification notification(ResultSet rs) throws SQLException {
        Notification n = new Notification();
        n.setNotificationId(rs.getLong("notification_id"));
        n.setMemberId(rs.getLong("member_id"));
        n.setNoticeKey(rs.getString("notice_key"));
        n.setOpportunityId(rs.getString("opportunity_id"));
        n.setOpportunityRevision(rs.getLong("opportunity_rev"));
        n.setKind(rs.getString("kind"));
        n.setTitle(rs.getString("title"));
        n.setMessage(rs.getString("message"));
        n.setDeadlineAt(rs.getString("deadline_at"));
        n.setPreviousDeadlineAt(rs.getString("previous_deadline_at"));
        Timestamp created = rs.getTimestamp("created_at");
        n.setCreatedAt(created == null ? null : created.toLocalDateTime());
        Timestamp read = rs.getTimestamp("read_at");
        n.setReadAt(read == null ? null : read.toLocalDateTime());
        return n;
    }

    private static List<NotificationSnapshot> snapshots(PreparedStatement ps) throws SQLException {
        List<NotificationSnapshot> result = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                NotificationSnapshot s = new NotificationSnapshot();
                s.setMemberId(rs.getLong("member_id"));
                s.setOpportunityId(rs.getString("opportunity_id"));
                s.setRevision(rs.getLong("revision"));
                s.setState(rs.getString("state"));
                s.setTitle(rs.getString("title"));
                s.setDeadlines(rs.getString("deadlines"));
                s.setLastOpenRevision(rs.getLong("last_open_revision"));
                s.setLastOpenDeadlines(rs.getString("last_open_deadlines"));
                Timestamp updated = rs.getTimestamp("updated_at");
                s.setUpdatedAt(updated == null ? null : updated.toLocalDateTime());
                result.add(s);
            }
        }
        return result;
    }
}
