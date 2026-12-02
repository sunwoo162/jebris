package jebris.service;

import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;

import jebris.dao.InterestDAO;
import jebris.dto.InterestSettings;
import jebris.dto.InterestState;

/**
 * 회원의 기회 결정(관심·저장·지원 중·관심 없음)과 알림 설정을 읽고 바꾼다.
 *
 * <p>화면(P2-C2·P2-G)은 세션의 회원 id로만 부른다. 요청에 담긴 회원 id를 쓰지 않는다.
 * 네 표시는 서로 독립이다: 관심 없음을 눌러도 저장·지원 중은 그대로이며, 그 경우
 * OpportunityBrief는 DISMISSED_WITH_ACTIVE_INTEREST로 변경·취소 알림만 계속 보낸다 (D12).
 */
public final class InterestService {
    public static final int MAX_LIST = 500;
    private static final Pattern OPPORTUNITY_ID = Pattern.compile("[A-Za-z0-9_-]{1,120}");

    /** 화면 버튼 하나에 대응하는 동작 */
    public enum Action { TRACK, UNTRACK, SAVE, UNSAVE, APPLY, STOP_APPLYING, DISMISS, UNDISMISS }

    /** 목록 필터. ALL은 표시가 하나라도 켜진 기회 */
    public enum Filter { ALL, TRACKED, SAVED, APPLYING, DISMISSED }

    private final InterestDAO dao;

    public InterestService(InterestDAO dao) {
        this.dao = Objects.requireNonNull(dao);
    }

    /** 저장된 결정. 없으면 네 표시가 모두 꺼진 상태(MATCH_ONLY)를 돌려준다. */
    public InterestState interest(long memberId, String opportunityId) throws SQLException {
        requireMember(memberId);
        requireOpportunity(opportunityId);
        InterestState stored = dao.findInterest(memberId, opportunityId);
        if (stored == null || stored.getMemberId() != memberId || !opportunityId.equals(stored.getOpportunityId())) {
            return new InterestState(memberId, opportunityId);
        }
        return stored;
    }

    /** 동작 하나를 적용하고 바뀐 상태를 돌려준다. 같은 동작을 반복해도 결과는 같다. */
    public InterestState apply(long memberId, String opportunityId, Action action) throws SQLException {
        Objects.requireNonNull(action, "action");
        InterestState next = interest(memberId, opportunityId).copy();
        switch (action) {
            case TRACK -> next.setTracked(true);
            case UNTRACK -> next.setTracked(false);
            case SAVE -> next.setSaved(true);
            case UNSAVE -> next.setSaved(false);
            case APPLY -> next.setApplying(true);
            case STOP_APPLYING -> next.setApplying(false);
            case DISMISS -> next.setDismissed(true);
            case UNDISMISS -> next.setDismissed(false);
        }
        dao.saveInterest(next);
        return next;
    }

    /** 설정 화면의 "관심 없음 목록", 저장 목록 등. 최근 바뀐 순 */
    public List<InterestState> list(long memberId, Filter filter) throws SQLException {
        requireMember(memberId);
        Objects.requireNonNull(filter, "filter");
        return dao.findInterests(memberId, MAX_LIST).stream()
                .filter(s -> s.getMemberId() == memberId && !s.isEmpty())
                .filter(s -> switch (filter) {
                    case ALL -> true;
                    case TRACKED -> s.isTracked();
                    case SAVED -> s.isSaved();
                    case APPLYING -> s.isApplying();
                    case DISMISSED -> s.isDismissed();
                })
                .toList();
    }

    /** 저장된 설정. 없으면 기본값 */
    public InterestSettings settings(long memberId) throws SQLException {
        requireMember(memberId);
        InterestSettings stored = dao.findSettings(memberId);
        return stored == null || stored.getMemberId() != memberId ? InterestSettings.defaults(memberId) : stored;
    }

    /** 설정을 검사해 저장한다. memberId는 인자 값으로 덮어쓴다 (요청 본문의 회원 id를 믿지 않는다). */
    public InterestSettings updateSettings(long memberId, InterestSettings settings) throws SQLException {
        requireMember(memberId);
        InterestSettings next = Objects.requireNonNull(settings, "settings").copy();
        next.setMemberId(memberId);
        next.validate();
        dao.saveSettings(next);
        return next;
    }

    static void requireMember(long memberId) {
        if (memberId <= 0) {
            throw new IllegalArgumentException("Invalid member");
        }
    }

    static void requireOpportunity(String opportunityId) {
        if (opportunityId == null || !OPPORTUNITY_ID.matcher(opportunityId).matches()) {
            throw new IllegalArgumentException("Invalid opportunity");
        }
    }
}
