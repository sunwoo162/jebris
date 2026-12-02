package jebris.service;

import java.sql.SQLException;
import java.util.Objects;

import jebris.dto.InterestSettings;
import jebris.dto.InterestState;
import jebris.extension.opportunity.OpportunityPreferences;
import jebris.service.OpportunityBrief.Interest;

/**
 * DB에 저장된 회원 결정으로 P2-C 알림함의 {@link OpportunityPreferences}를 채운다.
 * OpportunityInbox 생성 시 {@code OpportunityPreferences.NONE} 대신 이 객체를 넘기면 알림이 생긴다.
 *
 * <p>interest: INTEREST_OPPORTUNITY의 네 표시 → {@link Interest#fromPreferences}.
 * <p>matches: 회원이 새 추천을 켰는지(INTEREST_SETTING.recommend_on, 기본 켜짐) [가정].
 * 백엔드는 회원의 userRef로 기회 목록을 주고, 지금 계약에는 자격·분야 필드가 알림함까지 오지 않아
 * 개인 프로필 × 기회 조건 비교를 여기서 할 수 없다. 관심 없음 기회는 Interest가 추천을 막는다.
 */
public final class InterestPreferences implements OpportunityPreferences {

    private final InterestService interests;

    public InterestPreferences(InterestService interests) {
        this.interests = Objects.requireNonNull(interests);
    }

    @Override
    public Preference preference(long memberId, String opportunityId) throws SQLException {
        InterestState state = interests.interest(memberId, opportunityId);
        InterestSettings settings = interests.settings(memberId);
        Interest interest = state.toInterest();
        return new Preference(interest, settings.isRecommendOn());
    }
}
