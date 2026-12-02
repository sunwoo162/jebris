package jebris.dao;

import java.sql.SQLException;
import java.util.List;

import jebris.dto.Notification;
import jebris.dto.NotificationSnapshot;

/**
 * 알림함 저장소. 모든 메서드는 memberId를 받아 그 회원의 행만 읽고 바꾼다.
 * 운영 구현은 {@link NotificationJdbcDAO}, 테스트는 메모리 구현을 쓴다.
 */
public interface NotificationDAO {

    /** (member_id, notice_key)가 이미 있으면 아무것도 하지 않고 false를 돌려준다. */
    boolean insertIfAbsent(Notification notification) throws SQLException;

    /** 최신순. unreadOnly면 읽지 않은 알림만. limit은 1 이상 */
    List<Notification> findByMember(long memberId, boolean unreadOnly, int limit) throws SQLException;

    int countUnread(long memberId) throws SQLException;

    /** 본인 알림이면 1(이미 읽었어도 1), 없거나 다른 회원의 알림이면 0 */
    int markRead(long memberId, long notificationId) throws SQLException;

    int markAllRead(long memberId) throws SQLException;

    NotificationSnapshot findSnapshot(long memberId, String opportunityId) throws SQLException;

    List<NotificationSnapshot> findSnapshots(long memberId) throws SQLException;

    /** 저장된 revision보다 클 때만 쓴다. 썼으면 true */
    boolean saveSnapshot(NotificationSnapshot snapshot) throws SQLException;
}
