package jebris.dao;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import jebris.service.SchoolCalendar.School;
import jebris.util.DBUtil;

public final class SchoolCalendarDAO {
    public School find(long memberId) throws SQLException {
        try (Connection conn = DBUtil.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT office_code, school_code, grade FROM SCHOOL_CALENDAR_OPTIN WHERE member_id=?")) {
            ps.setLong(1, memberId);
            try (ResultSet rows = ps.executeQuery()) {
                return rows.next() ? new School(rows.getString(1), rows.getString(2), rows.getInt(3)) : null;
            }
        }
    }
    public void set(long memberId, boolean optedIn, School school) throws SQLException {
        try (Connection conn = DBUtil.getConnection()) {
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement lock = conn.prepareStatement("SELECT member_id FROM MEMBER WHERE member_id=? FOR UPDATE")) {
                    lock.setLong(1, memberId);
                    try (ResultSet rows = lock.executeQuery()) { if (!rows.next()) throw new SQLException("Member missing"); }
                }
                try (PreparedStatement delete = conn.prepareStatement("DELETE FROM SCHOOL_CALENDAR_OPTIN WHERE member_id=?")) {
                    delete.setLong(1, memberId);
                    delete.executeUpdate();
                }
                if (optedIn) {
                    try (PreparedStatement insert = conn.prepareStatement("INSERT INTO SCHOOL_CALENDAR_OPTIN VALUES (?,?,?,?)")) {
                        insert.setLong(1, memberId);
                        insert.setString(2, school.office());
                        insert.setString(3, school.school());
                        insert.setInt(4, school.grade());
                        insert.executeUpdate();
                    }
                }
                conn.commit();
            } catch (SQLException | RuntimeException e) {
                conn.rollback();
                throw e;
            }
        }
    }
}
