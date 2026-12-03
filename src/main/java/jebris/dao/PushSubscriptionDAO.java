package jebris.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

import jebris.service.PushEnrollment;
import jebris.util.DBUtil;

public final class PushSubscriptionDAO implements PushEnrollment.Store {
    private static final int MAX_DEVICE_RECORDS_PER_MEMBER = 128;
    private static final String SAVE = """
            MERGE INTO PUSH_SUBSCRIPTION s
            USING (SELECT ? member_id, ? device_id, ? endpoint_url, ? endpoint_hash,
                          ? browser_key, ? auth_token FROM dual) n
            ON (s.member_id = n.member_id AND s.device_id = n.device_id)
            WHEN MATCHED THEN UPDATE SET s.endpoint_url = n.endpoint_url, s.endpoint_hash = n.endpoint_hash,
              s.browser_key = n.browser_key, s.auth_token = n.auth_token, s.updated_at = SYSTIMESTAMP
              WHERE s.revoked_at IS NULL
            WHEN NOT MATCHED THEN INSERT (member_id, device_id, endpoint_url, endpoint_hash, browser_key, auth_token)
              VALUES (n.member_id, n.device_id, n.endpoint_url, n.endpoint_hash, n.browser_key, n.auth_token)
            """;
    private static final String REVOKE = """
            MERGE INTO PUSH_SUBSCRIPTION s
            USING (SELECT ? member_id, ? device_id FROM dual) n
            ON (s.member_id = n.member_id AND s.device_id = n.device_id)
            WHEN MATCHED THEN UPDATE SET s.endpoint_url = NULL, s.endpoint_hash = NULL,
              s.browser_key = NULL, s.auth_token = NULL, s.revoked_at = SYSTIMESTAMP, s.updated_at = SYSTIMESTAMP
              WHERE s.revoked_at IS NULL
            WHEN NOT MATCHED THEN INSERT (member_id, device_id, revoked_at)
              VALUES (n.member_id, n.device_id, SYSTIMESTAMP)
            """;

    @Override
    public boolean save(long memberId, String deviceId, PushEnrollment.Subscription subscription) throws SQLException {
        try (Connection conn = DBUtil.getConnection()) {
            conn.setAutoCommit(false);
            try {
                lockMember(conn, memberId);
                if (!canWrite(conn, memberId, deviceId, true)) {
                    conn.rollback();
                    return false;
                }
                int changed;
                try (PreparedStatement ps = conn.prepareStatement(SAVE)) {
                    ps.setLong(1, memberId);
                    ps.setString(2, deviceId);
                    ps.setString(3, subscription.endpoint());
                    ps.setString(4, subscription.endpointHash());
                    ps.setString(5, subscription.publicKey());
                    ps.setString(6, subscription.auth());
                    changed = ps.executeUpdate();
                }
                conn.commit();
                return changed == 1;
            } catch (SQLException e) {
                conn.rollback();
                if (e.getErrorCode() == 1) {
                    return false;
                }
                throw e;
            }
        }
    }

    @Override
    public void remove(long memberId, String deviceId, boolean recordUnknownDevice) throws SQLException {
        try (Connection conn = DBUtil.getConnection()) {
            conn.setAutoCommit(false);
            try {
                lockMember(conn, memberId);
                if (!canWrite(conn, memberId, deviceId, recordUnknownDevice)) {
                    conn.rollback();
                    return;
                }
                try (PreparedStatement ps = conn.prepareStatement(REVOKE)) {
                    ps.setLong(1, memberId);
                    ps.setString(2, deviceId);
                    ps.executeUpdate();
                }
                conn.commit();
            } catch (SQLException e) {
                conn.rollback();
                throw e;
            }
        }
    }

    private static boolean canWrite(Connection conn, long memberId, String deviceId, boolean allowNew) throws SQLException {
        String sql = """
                SELECT COUNT(*), COUNT(CASE WHEN device_id = ? THEN 1 END)
                FROM PUSH_SUBSCRIPTION WHERE member_id = ?
                """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, deviceId);
            ps.setLong(2, memberId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(2) > 0 || (allowNew && rs.getInt(1) < MAX_DEVICE_RECORDS_PER_MEMBER);
            }
        }
    }

    private static void lockMember(Connection conn, long memberId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT member_id FROM MEMBER WHERE member_id = ? FOR UPDATE")) {
            ps.setLong(1, memberId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new SQLException("missing subscription member");
                }
            }
        }
    }
}
