package jebris.dto;

import java.time.LocalDateTime;

import jebris.service.OpportunityBrief.Interest;

/**
 * INTEREST_OPPORTUNITY 테이블 한 행: 회원이 기회 하나에 대해 고른 결정 (D12).
 * 네 표시는 서로 독립이다. 관심 없음(dismissed)을 눌러도 저장·지원 중 표시는 지우지 않는다.
 * 행이 없으면 네 표시 모두 false인 것과 같다 (Interest.MATCH_ONLY).
 */
public class InterestState {

    private long memberId;
    private String opportunityId;
    /** "관심" — 변경 알림을 받는다 (OpportunityBrief의 tracked) */
    private boolean tracked;
    private boolean saved;
    private boolean applying;
    private boolean dismissed;
    private LocalDateTime updatedAt;

    public InterestState() {}

    public InterestState(long memberId, String opportunityId) {
        this.memberId = memberId;
        this.opportunityId = opportunityId;
    }

    /** OpportunityBrief가 쓰는 관심 단계로 바꾼다. */
    public Interest toInterest() {
        return Interest.fromPreferences(tracked, dismissed, saved, applying);
    }

    /** 네 표시가 모두 꺼져 있으면 저장할 필요가 없다. */
    public boolean isEmpty() {
        return !tracked && !saved && !applying && !dismissed;
    }

    public InterestState copy() {
        InterestState c = new InterestState(memberId, opportunityId);
        c.tracked = tracked;
        c.saved = saved;
        c.applying = applying;
        c.dismissed = dismissed;
        c.updatedAt = updatedAt;
        return c;
    }

    public long getMemberId() { return memberId; }
    public void setMemberId(long memberId) { this.memberId = memberId; }

    public String getOpportunityId() { return opportunityId; }
    public void setOpportunityId(String opportunityId) { this.opportunityId = opportunityId; }

    public boolean isTracked() { return tracked; }
    public void setTracked(boolean tracked) { this.tracked = tracked; }

    public boolean isSaved() { return saved; }
    public void setSaved(boolean saved) { this.saved = saved; }

    public boolean isApplying() { return applying; }
    public void setApplying(boolean applying) { this.applying = applying; }

    public boolean isDismissed() { return dismissed; }
    public void setDismissed(boolean dismissed) { this.dismissed = dismissed; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
