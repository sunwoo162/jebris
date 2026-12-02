package jebris.dao;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import jebris.dto.InterestSettings;
import jebris.dto.InterestState;

/**
 * 관심·설정·브리핑 전달 기록 저장소 (sql/04_interest_briefing.sql).
 * 모든 메서드는 memberId를 받아 그 회원의 행만 읽고 바꾼다.
 * 운영 구현은 {@link InterestJdbcDAO}, 테스트는 메모리 구현을 쓴다.
 */
public interface InterestDAO {

    /** 전달 방식. INBOX는 푸시·브리핑 없이 알림함에만 둔다 (관심 없음, 지난 마감, 브리핑 꺼짐). */
    enum DeliveryMode { IMMEDIATE, BRIEFING, INBOX }

    /** 없으면 null */
    InterestState findInterest(long memberId, String opportunityId) throws SQLException;

    /** 최근 바뀐 순. limit은 1 이상 */
    List<InterestState> findInterests(long memberId, int limit) throws SQLException;

    /** 행을 만들거나 바꾼다. 네 표시가 모두 꺼져 있으면 행을 지운다. */
    void saveInterest(InterestState state) throws SQLException;

    /** 없으면 null (호출자가 InterestSettings.defaults를 쓴다) */
    InterestSettings findSettings(long memberId) throws SQLException;

    void saveSettings(InterestSettings settings) throws SQLException;

    /** 이 회원의 notification_id &gt;= fromNotificationId 중 이미 전달 방식이 정해진 알림 id */
    Set<Long> findDeliveredIds(long memberId, long fromNotificationId) throws SQLException;

    /**
     * 알림 하나의 전달 방식을 한 번만 정한다. 이미 정해졌으면 false (동시 실행에서도 한 번).
     * briefingDate는 BRIEFING일 때만 값이 있다.
     */
    boolean claimDelivery(long memberId, long notificationId, DeliveryMode mode, LocalDate briefingDate)
            throws SQLException;

    /** 그 날짜(서울, 전달일)의 브리핑을 처음 만들 때만 true. 같은 날 두 번째는 false */
    boolean insertBriefingIfAbsent(long memberId, LocalDate briefingDate, int noticeCount) throws SQLException;

    boolean briefingExists(long memberId, LocalDate briefingDate) throws SQLException;

    /** 그 날짜 브리핑에 묶인 알림 id (오름차순) */
    List<Long> findBriefingNotificationIds(long memberId, LocalDate briefingDate) throws SQLException;
}
