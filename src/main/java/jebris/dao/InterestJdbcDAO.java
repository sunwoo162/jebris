package jebris.dao;

import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jebris.dto.InterestSettings;
import jebris.dto.InterestState;
import jebris.util.DBUtil;

/**
 * INTEREST_OPPORTUNITY, INTEREST_SETTING, BRIEFING_RUN, NOTIFICATION_DELIVERY (sql/04_interest_briefing.sql).
 * 모든 조회·수정 SQL은 member_id = ? 조건을 붙인다. 값은 PreparedStatement로만 넘긴다.
 */
public class InterestJdbcDAO implements InterestDAO {

    /** ORA-00001: unique constraint violated */
    private static final int ORA_UNIQUE = 1;

    private static final String INTEREST_COLUMNS = "member_id, opportunity_id, tracked, saved, applying, dismissed,"
            + " updated_at";
    private static final String SETTING_COLUMNS = "member_id, recommend_on, briefing_on, briefing_minute, quiet_on,"
            + " quiet_start_minute, quiet_end_minute, voice_on, urgent_in_quiet";

    static final String SELECT_INTEREST = "SELECT " + INTEREST_COLUMNS + " FROM INTEREST_OPPORTUNITY"
            + " WHERE member_id = ? AND opportunity_id = ?";
    static final String SELECT_INTERESTS = "SELECT * FROM (SELECT " + INTEREST_COLUMNS + " FROM INTEREST_OPPORTUNITY"
            + " WHERE member_id = ? ORDER BY updated_at DESC, opportunity_id) WHERE ROWNUM <= ?";
    static final String UPDATE_INTEREST = "UPDATE INTEREST_OPPORTUNITY SET tracked = ?, saved = ?, applying = ?,"
            + " dismissed = ?, updated_at = SYSTIMESTAMP WHERE member_id = ? AND opportunity_id = ?";
    static final String INSERT_INTEREST = "INSERT INTO INTEREST_OPPORTUNITY (member_id, opportunity_id, tracked,"
            + " saved, applying, dismissed) VALUES (?, ?, ?, ?, ?, ?)";
    static final String DELETE_INTEREST = "DELETE FROM INTEREST_OPPORTUNITY WHERE member_id = ? AND opportunity_id = ?";

    static final String SELECT_SETTING = "SELECT " + SETTING_COLUMNS + " FROM INTEREST_SETTING WHERE member_id = ?";
    static final String UPDATE_SETTING = "UPDATE INTEREST_SETTING SET recommend_on = ?, briefing_on = ?,"
            + " briefing_minute = ?, quiet_on = ?, quiet_start_minute = ?, quiet_end_minute = ?, voice_on = ?,"
            + " urgent_in_quiet = ?, updated_at = SYSTIMESTAMP WHERE member_id = ?";
    static final String INSERT_SETTING = "INSERT INTO INTEREST_SETTING (member_id, recommend_on, briefing_on,"
            + " briefing_minute, quiet_on, quiet_start_minute, quiet_end_minute, voice_on, urgent_in_quiet)"
            + " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    static final String SELECT_DELIVERED = "SELECT notification_id FROM NOTIFICATION_DELIVERY"
            + " WHERE member_id = ? AND notification_id >= ?";
    static final String INSERT_DELIVERY = "INSERT INTO NOTIFICATION_DELIVERY (member_id, notification_id, mode,"
            + " briefing_date) VALUES (?, ?, ?, ?)";
    static final String INSERT_BRIEFING = "INSERT INTO BRIEFING_RUN (member_id, briefing_date, notice_count)"
            + " VALUES (?, ?, ?)";
    static final String COUNT_BRIEFING = "SELECT COUNT(*) FROM BRIEFING_RUN WHERE member_id = ? AND briefing_date = ?";
    static final String SELECT_BRIEFING_IDS = "SELECT notification_id FROM NOTIFICATION_DELIVERY"
            + " WHERE member_id = ? AND briefing_date = ? ORDER BY notification_id";

    @Override
    public InterestState findInterest(long memberId, String opportunityId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_INTEREST)) {
            ps.setLong(1, memberId);
            ps.setString(2, opportunityId);
            List<InterestState> rows = interests(ps);
            return rows.isEmpty() ? null : rows.get(0);
        }
    }

    @Override
    public List<InterestState> findInterests(long memberId, int limit) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_INTERESTS)) {
            ps.setLong(1, memberId);
            ps.setInt(2, limit);
            return interests(ps);
        }
    }

    @Override
    public void saveInterest(InterestState s) throws SQLException {
        try (Connection conn = DBUtil.getConnection()) {
            if (s.isEmpty()) {
                try (PreparedStatement ps = conn.prepareStatement(DELETE_INTEREST)) {
                    ps.setLong(1, s.getMemberId());
                    ps.setString(2, s.getOpportunityId());
                    ps.executeUpdate();
                }
                return;
            }
            if (updateInterest(conn, s)) {
                return;
            }
            try (PreparedStatement ps = conn.prepareStatement(INSERT_INTEREST)) {
                ps.setLong(1, s.getMemberId());
                ps.setString(2, s.getOpportunityId());
                ps.setInt(3, flag(s.isTracked()));
                ps.setInt(4, flag(s.isSaved()));
                ps.setInt(5, flag(s.isApplying()));
                ps.setInt(6, flag(s.isDismissed()));
                ps.executeUpdate();
            } catch (SQLIntegrityConstraintViolationException e) {
                // 동시에 같은 행을 만든 요청이 있었다. 마지막 결정으로 덮어쓴다.
                if (e.getErrorCode() != ORA_UNIQUE || !updateInterest(conn, s)) {
                    throw e;
                }
            }
        }
    }

    private static boolean updateInterest(Connection conn, InterestState s) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_INTEREST)) {
            ps.setInt(1, flag(s.isTracked()));
            ps.setInt(2, flag(s.isSaved()));
            ps.setInt(3, flag(s.isApplying()));
            ps.setInt(4, flag(s.isDismissed()));
            ps.setLong(5, s.getMemberId());
            ps.setString(6, s.getOpportunityId());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public InterestSettings findSettings(long memberId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_SETTING)) {
            ps.setLong(1, memberId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                InterestSettings s = new InterestSettings();
                s.setMemberId(rs.getLong("member_id"));
                s.setRecommendOn(rs.getInt("recommend_on") == 1);
                s.setBriefingOn(rs.getInt("briefing_on") == 1);
                s.setBriefingMinute(rs.getInt("briefing_minute"));
                s.setQuietOn(rs.getInt("quiet_on") == 1);
                s.setQuietStartMinute(rs.getInt("quiet_start_minute"));
                s.setQuietEndMinute(rs.getInt("quiet_end_minute"));
                s.setVoiceOn(rs.getInt("voice_on") == 1);
                s.setUrgentInQuiet(rs.getInt("urgent_in_quiet") == 1);
                return s;
            }
        }
    }

    @Override
    public void saveSettings(InterestSettings s) throws SQLException {
        try (Connection conn = DBUtil.getConnection()) {
            if (updateSettings(conn, s)) {
                return;
            }
            try (PreparedStatement ps = conn.prepareStatement(INSERT_SETTING)) {
                ps.setLong(1, s.getMemberId());
                ps.setInt(2, flag(s.isRecommendOn()));
                ps.setInt(3, flag(s.isBriefingOn()));
                ps.setInt(4, s.getBriefingMinute());
                ps.setInt(5, flag(s.isQuietOn()));
                ps.setInt(6, s.getQuietStartMinute());
                ps.setInt(7, s.getQuietEndMinute());
                ps.setInt(8, flag(s.isVoiceOn()));
                ps.setInt(9, flag(s.isUrgentInQuiet()));
                ps.executeUpdate();
            } catch (SQLIntegrityConstraintViolationException e) {
                if (e.getErrorCode() != ORA_UNIQUE || !updateSettings(conn, s)) {
                    throw e;
                }
            }
        }
    }

    private static boolean updateSettings(Connection conn, InterestSettings s) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_SETTING)) {
            ps.setInt(1, flag(s.isRecommendOn()));
            ps.setInt(2, flag(s.isBriefingOn()));
            ps.setInt(3, s.getBriefingMinute());
            ps.setInt(4, flag(s.isQuietOn()));
            ps.setInt(5, s.getQuietStartMinute());
            ps.setInt(6, s.getQuietEndMinute());
            ps.setInt(7, flag(s.isVoiceOn()));
            ps.setInt(8, flag(s.isUrgentInQuiet()));
            ps.setLong(9, s.getMemberId());
            return ps.executeUpdate() == 1;
        }
    }

    @Override
    public Set<Long> findDeliveredIds(long memberId, long fromNotificationId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_DELIVERED)) {
            ps.setLong(1, memberId);
            ps.setLong(2, fromNotificationId);
            Set<Long> ids = new HashSet<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        }
    }

    @Override
    public boolean claimDelivery(long memberId, long notificationId, DeliveryMode mode, LocalDate briefingDate)
            throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(INSERT_DELIVERY)) {
            ps.setLong(1, memberId);
            ps.setLong(2, notificationId);
            ps.setString(3, mode.name());
            if (briefingDate == null) {
                ps.setNull(4, Types.DATE);
            } else {
                ps.setDate(4, Date.valueOf(briefingDate));
            }
            return ps.executeUpdate() == 1;
        } catch (SQLIntegrityConstraintViolationException e) {
            // 다른 실행이 먼저 정했다. 외래 키 위반(다른 회원의 알림 등)은 그대로 던진다.
            if (e.getErrorCode() == ORA_UNIQUE) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public boolean insertBriefingIfAbsent(long memberId, LocalDate briefingDate, int noticeCount) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(INSERT_BRIEFING)) {
            ps.setLong(1, memberId);
            ps.setDate(2, Date.valueOf(briefingDate));
            ps.setInt(3, noticeCount);
            return ps.executeUpdate() == 1;
        } catch (SQLIntegrityConstraintViolationException e) {
            if (e.getErrorCode() == ORA_UNIQUE) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public boolean briefingExists(long memberId, LocalDate briefingDate) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(COUNT_BRIEFING)) {
            ps.setLong(1, memberId);
            ps.setDate(2, Date.valueOf(briefingDate));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() && rs.getInt(1) > 0;
            }
        }
    }

    @Override
    public List<Long> findBriefingNotificationIds(long memberId, LocalDate briefingDate) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement(SELECT_BRIEFING_IDS)) {
            ps.setLong(1, memberId);
            ps.setDate(2, Date.valueOf(briefingDate));
            List<Long> ids = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
            return ids;
        }
    }

    private static int flag(boolean value) {
        return value ? 1 : 0;
    }

    private static List<InterestState> interests(PreparedStatement ps) throws SQLException {
        List<InterestState> result = new ArrayList<>();
        try (ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                InterestState s = new InterestState(rs.getLong("member_id"), rs.getString("opportunity_id"));
                s.setTracked(rs.getInt("tracked") == 1);
                s.setSaved(rs.getInt("saved") == 1);
                s.setApplying(rs.getInt("applying") == 1);
                s.setDismissed(rs.getInt("dismissed") == 1);
                Timestamp updated = rs.getTimestamp("updated_at");
                s.setUpdatedAt(updated == null ? null : updated.toLocalDateTime());
                result.add(s);
            }
        }
        return result;
    }
}
